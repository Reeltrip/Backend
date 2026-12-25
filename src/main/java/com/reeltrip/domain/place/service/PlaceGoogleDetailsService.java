package com.reeltrip.domain.place.service;

import java.io.IOException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.reeltrip.domain.place.dto.PlaceGoogleDetailsResponse;
import com.reeltrip.domain.place.entity.Category;
import com.reeltrip.domain.place.repository.PlaceCoordinateRepository;
import com.reeltrip.domain.place.repository.PlaceRepository;
import com.reeltrip.global.exception.BusinessException;
import com.reeltrip.global.exception.ErrorCode;
import com.reeltrip.infra.map.PlaceDetails;
import com.reeltrip.infra.map.PlaceDetailsClient;
import com.reeltrip.infra.map.PlaceLocation;

/**
 * 카드 상세의 Google 값 (S3-2 카드 보기, 12-24 STO-05). 주소·영업시간·리뷰 수·가격은 저장할 수 없어서(Maps 약관 3.2.3(b))
 * 사용자가 카드를 볼 때만 Google에서 불러와요. 목록·지도·계획 화면은 부르지 않아요.
 * 같은 요청으로 받은 좌표로 카드 좌표를 새로 써요(30일 갱신을 같이 함, 추가 요금 없음).
 * Google을 부르는 동안에는 DB 트랜잭션을 잡지 않아요.
 */
@Service
public class PlaceGoogleDetailsService {
    private static final Logger log = LoggerFactory.getLogger(PlaceGoogleDetailsService.class);
    static final int MAX_OPENING_HOURS_LENGTH = 100;
    private static final String HOURS_SEPARATOR = "; ";
    private static final String CUT_MARK = "…";

    private final PlaceRepository places;
    private final PlaceCoordinateRepository coordinates;
    private final PlaceDetailsClient client;
    private final PlaceDetailsRateLimiter limiter;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final boolean isEnabled;

    public PlaceGoogleDetailsService(PlaceRepository places, PlaceCoordinateRepository coordinates, PlaceDetailsClient client,
            PlaceDetailsRateLimiter limiter, TransactionTemplate transactions, Clock clock,
            @Value("${app.places.details.enabled:true}") boolean isEnabled) {
        this.places = places;
        this.coordinates = coordinates;
        this.client = client;
        this.limiter = limiter;
        this.transactions = transactions;
        this.clock = clock;
        this.isEnabled = isEnabled;
    }

    /** 내 카드만. 남의 카드·없는 카드는 404예요. 교통·팁, 장소 ID 없는 카드, 꺼 둔 상태는 Google을 부르지 않고 빈 값이에요. */
    public PlaceGoogleDetailsResponse getGoogleDetails(Long userId, Long placeId) {
        Target target = transactions.execute(status -> places.findByPlaceIdAndUser_UserId(placeId, userId)
                .map(place -> new Target(place.getPlaceId(), place.getGooglePlaceId(), place.getCategory()))
                .orElseThrow(() -> new BusinessException(ErrorCode.PLACE_NOT_FOUND)));
        if (!isEnabled || !target.category().isPlace() || target.googlePlaceId() == null || target.googlePlaceId().isBlank()) {
            return PlaceGoogleDetailsResponse.empty(placeId, target.googlePlaceId());
        }
        limiter.check(userId);
        PlaceDetails details = fetch(target.googlePlaceId());
        LocalDateTime now = LocalDateTime.now(clock);
        PlaceLocation location = details.location();
        if (location.status() == PlaceLocation.Status.MOVED) {
            // 가게가 옮겼어요. 새 ID로 한 번 더 불러요(드문 일이라 제한 안에서 한 번 더 세요).
            limiter.check(userId);
            details = fetch(location.movedPlaceId());
            location = details.location();
        }
        if (location.status() != PlaceLocation.Status.FOUND) {
            // 낡은 ID예요. 다음 갱신 작업이 이름+도시로 다시 찾게 표시하고 빈 값을 내려요.
            transactions.executeWithoutResult(status -> coordinates.markForRefresh(placeId,
                    now.minusDays(PlaceCoordinateRefresher.REFRESH_AFTER_DAYS)));
            return PlaceGoogleDetailsResponse.empty(placeId, target.googlePlaceId());
        }
        PlaceLocation found = location;
        transactions.executeWithoutResult(status -> coordinates.applyRefresh(placeId, found.googlePlaceId(),
                PlaceValidator.toCoordinate(found.latitude()), PlaceValidator.toCoordinate(found.longitude()), now, null));
        return new PlaceGoogleDetailsResponse(placeId, found.googlePlaceId(), details.address(),
                hours(details.openingHours()), details.reviewCount(),
                target.category() == Category.STAY ? null : details.priceText(), details.googleMapsUri());
    }

    private PlaceDetails fetch(String googlePlaceId) {
        try {
            return client.findDetails(googlePlaceId);
        } catch (IOException | RuntimeException e) {
            log.warn("장소 상세를 불러오지 못했어요: type={}", e.getClass().getSimpleName());
            throw new BusinessException(ErrorCode.PLACE_DETAILS_FAILED, e);
        }
    }

    /** 요일 문구를 이어 붙이되 100자를 넘으면 요일 단위로 끊고 "…"을 붙여요(카드 한 줄 요약 길이, 예전 저장 규칙과 같음). */
    static String hours(List<String> days) {
        String value = String.join(HOURS_SEPARATOR, days);
        if (value.isBlank()) {
            return null;
        }
        if (value.length() <= MAX_OPENING_HOURS_LENGTH) {
            return value;
        }
        var fitted = new StringBuilder();
        for (String day : days) {
            String next = fitted.isEmpty() ? day : fitted + HOURS_SEPARATOR + day;
            if (next.length() + CUT_MARK.length() > MAX_OPENING_HOURS_LENGTH) {
                break;
            }
            fitted.setLength(0);
            fitted.append(next);
        }
        return fitted.isEmpty() ? value.substring(0, MAX_OPENING_HOURS_LENGTH - CUT_MARK.length()) + CUT_MARK : fitted + CUT_MARK;
    }

    private record Target(Long placeId, String googlePlaceId, Category category) {
    }
}
