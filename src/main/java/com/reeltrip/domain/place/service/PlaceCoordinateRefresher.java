package com.reeltrip.domain.place.service;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.reeltrip.domain.place.entity.Place;
import com.reeltrip.domain.place.repository.PlaceCoordinateRepository;
import com.reeltrip.domain.source.service.SourceDraftCoordinateCleaner;
import com.reeltrip.infra.map.PlaceDetailsClient;
import com.reeltrip.infra.map.PlaceLocation;
import com.reeltrip.infra.map.PlacesClient;
import com.reeltrip.infra.map.PlacesQuotaExceededException;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;

/**
 * Google 좌표 30일 갱신·삭제 (12-24 STO-05). Places 좌표는 받은 지 30일이 지나면 지워야 해요(Maps Service Specific Terms §15.3).
 * 10분마다 ① 30일 지난 좌표를 지우고 ② 27일 지난(또는 비어 있는) 카드의 좌표를 장소 ID로 다시 받아요.
 * 27일에 시작해서 Google이 잠깐 실패해도 지우기 전 3일 동안 다시 시도해요.
 * Google을 부르는 동안에는 DB 연결을 잡지 않아요. 카드는 잠깐 잡아 두고(lease) 결과는 짧은 트랜잭션으로 써요.
 */
@Component
public class PlaceCoordinateRefresher {
    private static final Logger log = LoggerFactory.getLogger(PlaceCoordinateRefresher.class);

    /** 받은 지 이 날 수가 지나면 다시 받아요. Place.COORDINATE_TTL_DAYS(30)보다 짧아야 해요. */
    static final int REFRESH_AFTER_DAYS = 27;
    static final int BATCH_SIZE = 100;
    /** 집은 카드를 잡아 두는 시간. 작업이 죽어도 이 시간이 지나면 다시 집어요. */
    static final Duration LEASE = Duration.ofMinutes(15);
    /** 429·5xx·시간 초과 뒤 다시 시도할 때까지 */
    static final Duration RETRY_AFTER_ERROR = Duration.ofHours(1);
    /** 장소를 다시 찾지 못한 카드는 매번 부르지 않게 하루 쉬어요. */
    static final Duration RETRY_AFTER_NOT_FOUND = Duration.ofDays(1);
    /** Google 하루 할당량은 태평양 시간 자정에 다시 채워져요. */
    static final ZoneId QUOTA_RESET_ZONE = ZoneId.of("America/Los_Angeles");

    private final PlaceCoordinateRepository coordinates;
    private final SourceDraftCoordinateCleaner drafts;
    private final PlaceDetailsClient details;
    private final PlacesClient places;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final boolean isRefreshEnabled;
    private final boolean isPurgeEnabled;
    private final int dailyCallLimit;
    private final long refreshTokenDays;
    private final Duration interval;
    private final ScheduledThreadPoolExecutor scheduler =
            new ScheduledThreadPoolExecutor(1, Thread.ofPlatform().daemon().name("place-coordinates-", 0).factory());

    private LocalDate callDay;
    private int callsToday;
    /** 하루 할당량 429를 받으면 이 시각(다음 태평양 시간 자정)까지 갱신만 멈춰요. 30일 지난 좌표 정리는 계속 돌아요. */
    private Instant quotaPausedUntil;
    /** 이번 회차에 429를 받았는지. 받으면 남은 카드는 부르지 않고 놓아줘요. */
    private boolean isQuotaHitThisRun;

    public PlaceCoordinateRefresher(PlaceCoordinateRepository coordinates, SourceDraftCoordinateCleaner drafts,
            PlaceDetailsClient details, PlacesClient places,
            TransactionTemplate transactions, Clock clock,
            @Value("${app.places.coordinate-refresh.enabled:true}") boolean isRefreshEnabled,
            @Value("${app.places.coordinate-purge.enabled:true}") boolean isPurgeEnabled,
            @Value("${app.places.coordinate-refresh.daily-limit:2000}") int dailyCallLimit,
            @Value("${app.places.coordinate-refresh.interval:PT10M}") Duration interval,
            @Value("${app.jwt.refresh-token-days:14}") long refreshTokenDays) {
        this.coordinates = coordinates;
        this.drafts = drafts;
        this.details = details;
        this.places = places;
        this.transactions = transactions;
        this.clock = clock;
        this.isRefreshEnabled = isRefreshEnabled;
        this.isPurgeEnabled = isPurgeEnabled;
        this.dailyCallLimit = dailyCallLimit;
        this.interval = interval;
        this.refreshTokenDays = refreshTokenDays;
    }

    @PostConstruct
    void start() {
        if (!isRefreshEnabled && !isPurgeEnabled) {
            return;
        }
        scheduler.scheduleWithFixedDelay(this::runQuietly, 1, Math.max(1, interval.toMinutes()), TimeUnit.MINUTES);
    }

    @PreDestroy
    void stop() {
        scheduler.shutdownNow();
    }

    private void runQuietly() {
        try {
            runOnce();
        } catch (RuntimeException e) {
            log.warn("좌표 갱신 작업이 실패했어요: type={}", e.getClass().getSimpleName());
        }
    }

    /** 한 번 돌아요. 테스트는 이 메서드를 직접 불러요. 돌려주는 값은 Google 호출 수예요. */
    public synchronized int runOnce() {
        LocalDateTime now = LocalDateTime.now(clock);
        if (isPurgeEnabled) {
            Integer purged = transactions.execute(status -> coordinates.purgeExpired(Place.coordinateCutoff(now)));
            int cleanedDrafts = drafts.removeExpiredCoordinates(Place.coordinateCutoff(now), BATCH_SIZE);
            if ((purged != null && purged > 0) || cleanedDrafts > 0) {
                log.info("30일 지난 Google 좌표를 지웠어요: cards={}, drafts={}", purged, cleanedDrafts);
            }
        }
        if (!isRefreshEnabled || isQuotaPaused()) {
            return 0;
        }
        int calls = 0;
        isQuotaHitThisRun = false;
        for (Target target : claim(now)) {
            if (isQuotaHitThisRun || !hasCallBudget(now, 1)) {
                transactions.executeWithoutResult(status -> coordinates.postpone(target.placeId(), null));
                continue;
            }
            calls += refresh(target, now);
        }
        return calls;
    }

    /** 갱신할 카드를 집어 잡아 둬요. 짧은 트랜잭션이에요. */
    private List<Target> claim(LocalDateTime now) {
        List<Target> claimed = transactions.execute(status -> {
            List<Place> rows = coordinates.findRefreshTargetsForUpdateSkipLocked(now,
                    now.minusDays(REFRESH_AFTER_DAYS), activeTokenCutoff(now),
                    now.toLocalDate().minusDays(Place.COORDINATE_TTL_DAYS), BATCH_SIZE);
            if (rows.isEmpty()) {
                return List.<Target>of();
            }
            coordinates.lease(rows.stream().map(Place::getPlaceId).toList(), now.plus(LEASE));
            return rows.stream().map(place -> new Target(place.getPlaceId(), place.getGooglePlaceId(),
                    place.getName(), place.getCity())).toList();
        });
        return claimed == null ? List.of() : claimed;
    }

    /**
     * 최근 30일 안에 로그인한 회원인지 가르는 기준. 리프레시 토큰 만료는 로그인 시각 + refreshTokenDays로 정해지고
     * 재발급해도 늘지 않아요(AuthService). 그래서 로그인 ≥ now−30일 ⇔ 만료 ≥ now−30일+refreshTokenDays예요.
     * 로그아웃하면 토큰 행이 지워져 쉬는 회원으로 봐요. 다시 로그인하면 다음 작업에서 채워요.
     */
    LocalDateTime activeTokenCutoff(LocalDateTime now) {
        return now.minusDays(Place.COORDINATE_TTL_DAYS).plusDays(refreshTokenDays);
    }

    private int refresh(Target target, LocalDateTime now) {
        int calls = 0;
        try {
            calls++;
            PlaceLocation location = details.findLocation(target.googlePlaceId());
            if (location.status() == PlaceLocation.Status.MOVED && hasCallBudget(now, 1)) {
                calls++;
                location = details.findLocation(location.movedPlaceId());
            }
            if (location.status() == PlaceLocation.Status.NOT_FOUND) {
                // 낡은 ID예요. 카드 이름+도시로 다시 찾아요(IDs Only라 무료). 찾으면 새 ID의 좌표를 받아요.
                String query = target.name() + (target.city() == null ? "" : " " + target.city());
                String newId = places.searchIds(query.substring(0, Math.min(query.length(), 200))).stream()
                        .filter(id -> !id.equals(target.googlePlaceId())).findFirst().orElse(null);
                if (newId != null && hasCallBudget(now, 1)) {
                    calls++;
                    location = details.findLocation(newId);
                }
            }
            if (location.status() != PlaceLocation.Status.FOUND) {
                transactions.executeWithoutResult(status ->
                        coordinates.postpone(target.placeId(), now.plus(RETRY_AFTER_NOT_FOUND)));
                log.info("장소 좌표를 다시 찾지 못했어요: placeId={}", target.placeId());
                return countCalls(now, calls);
            }
            PlaceLocation found = location;
            transactions.executeWithoutResult(status -> coordinates.applyRefresh(target.placeId(), found.googlePlaceId(),
                    PlaceValidator.toCoordinate(found.latitude()), PlaceValidator.toCoordinate(found.longitude()), now, null));
        } catch (PlacesQuotaExceededException e) {
            // 카드 문제가 아니라 할당량 문제라 이 카드도 바로 놓아줘요. 하루 한도면 태평양 시간 자정까지, 분당 한도면 이번 회차만 멈춰요.
            transactions.executeWithoutResult(status -> coordinates.postpone(target.placeId(), null));
            isQuotaHitThisRun = true;
            if (e.isDaily()) {
                quotaPausedUntil = nextQuotaReset();
            }
            log.warn("장소 정보 할당량을 넘어 좌표 갱신을 멈춰요: daily={}, until={}", e.isDaily(), quotaPausedUntil);
        } catch (IOException | RuntimeException e) {
            transactions.executeWithoutResult(status -> coordinates.postpone(target.placeId(), now.plus(RETRY_AFTER_ERROR)));
            log.warn("장소 좌표를 갱신하지 못했어요: placeId={}, type={}", target.placeId(), e.getClass().getSimpleName());
        }
        return countCalls(now, calls);
    }

    private boolean isQuotaPaused() {
        if (quotaPausedUntil == null) {
            return false;
        }
        if (clock.instant().isBefore(quotaPausedUntil)) {
            return true;
        }
        quotaPausedUntil = null;
        return false;
    }

    /** 다음 태평양 시간 자정 */
    Instant nextQuotaReset() {
        return clock.instant().atZone(QUOTA_RESET_ZONE).toLocalDate().plusDays(1).atStartOfDay(QUOTA_RESET_ZONE).toInstant();
    }

    /** 하루 호출 한도(인스턴스별). 서울 자정에 다시 세요. */
    private boolean hasCallBudget(LocalDateTime now, int needed) {
        resetIfNewDay(now);
        return callsToday + needed <= dailyCallLimit;
    }

    private int countCalls(LocalDateTime now, int calls) {
        resetIfNewDay(now);
        callsToday += calls;
        return calls;
    }

    private void resetIfNewDay(LocalDateTime now) {
        if (!now.toLocalDate().equals(callDay)) {
            callDay = now.toLocalDate();
            callsToday = 0;
        }
    }

    private record Target(Long placeId, String googlePlaceId, String name, String city) {
    }
}
