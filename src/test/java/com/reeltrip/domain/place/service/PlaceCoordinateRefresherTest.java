package com.reeltrip.domain.place.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.reeltrip.domain.auth.entity.RefreshToken;
import com.reeltrip.domain.auth.repository.RefreshTokenRepository;
import com.reeltrip.domain.place.entity.Place;
import com.reeltrip.domain.place.repository.PlaceCoordinateRepository;
import com.reeltrip.domain.place.repository.PlaceRepository;
import com.reeltrip.domain.plan.entity.Plan;
import com.reeltrip.domain.plan.entity.PlanRole;
import com.reeltrip.domain.plan.repository.PlanRepository;
import com.reeltrip.domain.source.entity.Platform;
import com.reeltrip.domain.source.entity.Source;
import com.reeltrip.domain.source.entity.SourceLink;
import com.reeltrip.domain.source.repository.SourceLinkRepository;
import com.reeltrip.domain.source.repository.SourceRepository;
import com.reeltrip.domain.source.service.SourceDraftCoordinateCleaner;
import com.reeltrip.domain.user.entity.User;
import com.reeltrip.domain.user.repository.UserRepository;
import com.reeltrip.infra.map.PlaceDetailsClient;
import com.reeltrip.infra.map.PlaceLocation;
import com.reeltrip.infra.map.PlacesClient;
import com.reeltrip.infra.map.PlacesQuotaExceededException;
import com.reeltrip.support.TestFixtures;

import jakarta.persistence.EntityManager;

/** 12-24 STO-05 좌표 30일 갱신·삭제. 실제 Google 대신 가짜 클라이언트, 시각은 고정 Clock이에요. */
@SpringBootTest
@Transactional
class PlaceCoordinateRefresherTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 24, 12, 0);

    @Autowired PlaceCoordinateRepository coordinates;
    @Autowired SourceDraftCoordinateCleaner drafts;
    @Autowired PlaceRepository placeRepository;
    @Autowired PlanRepository planRepository;
    @Autowired UserRepository userRepository;
    @Autowired RefreshTokenRepository refreshTokens;
    @Autowired SourceRepository sourceRepository;
    @Autowired SourceLinkRepository sourceLinkRepository;
    @Autowired TransactionTemplate transactions;
    @Autowired ObjectMapper mapper;
    @Autowired EntityManager em;

    PlaceDetailsClient details = mock(PlaceDetailsClient.class);
    PlacesClient places = mock(PlacesClient.class);
    User active;
    User resting;

    @BeforeEach
    void setUp() {
        active = userRepository.save(TestFixtures.user("coord-active@test.com"));
        resting = userRepository.save(TestFixtures.user("coord-resting@test.com"));
        loggedInAt(active, NOW.minusDays(1));
    }

    @Test
    @DisplayName("최근 로그인한 회원의 카드는 27일이 지나면 좌표를 다시 받고, 받은 시각과 바뀐 장소 ID를 저장한다.")
    void refreshesActiveUsersCard() throws Exception {
        // given
        Place place = card(active, "ChIJold", NOW.minusDays(28));
        when(details.findLocation("ChIJold")).thenReturn(PlaceLocation.found("ChIJcurrent", 34.1, 135.2));
        // when
        refresher(2000).runOnce();
        // then
        Place reloaded = reload(place);
        assertThat(reloaded.getLatitude()).isEqualByComparingTo("34.1");
        assertThat(reloaded.getGooglePlaceId()).isEqualTo("ChIJcurrent");
        assertThat(reloaded.getCoordinatesFetchedAt()).isEqualTo(NOW);
    }

    @Test
    @DisplayName("받은 지 27일이 안 된 좌표는 다시 받지 않는다.")
    void skipsRecentCoordinates() throws Exception {
        // given
        card(active, "ChIJrecent", NOW.minusDays(26));
        // when
        refresher(2000).runOnce();
        // then
        verify(details, never()).findLocation("ChIJrecent");
    }

    @Test
    @DisplayName("쉬는 회원의 카드는 비용 때문에 갱신하지 않지만, 끝나지 않은 계획에 들어간 카드는 갱신한다.")
    void restingUserOnlyRefreshedWhenUsedInPlan() throws Exception {
        // given
        card(resting, "ChIJidle", NOW.minusDays(28));
        Place planned = card(resting, "ChIJplanned", NOW.minusDays(28));
        Plan plan = Plan.create(resting, "오사카", NOW.toLocalDate().plusDays(3), NOW.toLocalDate().plusDays(5), "오사카",
                null, null, null);
        plan.addMember(resting, PlanRole.OWNER);
        plan.addDay(1, NOW.toLocalDate().plusDays(3)).addNode(planned, 0);
        planRepository.save(plan);
        em.flush();
        when(details.findLocation("ChIJplanned")).thenReturn(PlaceLocation.found("ChIJplanned", 34.0, 135.0));
        // when
        refresher(2000).runOnce();
        // then
        verify(details, never()).findLocation("ChIJidle");
        verify(details, times(1)).findLocation("ChIJplanned");
    }

    @Test
    @DisplayName("가게가 옮겼으면 새 장소 ID로 좌표를 받고 ID를 바꾼다.")
    void followsMovedPlace() throws Exception {
        // given
        Place place = card(active, "ChIJmovedFrom", NOW.minusDays(28));
        when(details.findLocation("ChIJmovedFrom")).thenReturn(PlaceLocation.moved("ChIJmovedTo"));
        when(details.findLocation("ChIJmovedTo")).thenReturn(PlaceLocation.found("ChIJmovedTo", 35.5, 139.5));
        // when
        refresher(2000).runOnce();
        // then
        assertThat(reload(place).getGooglePlaceId()).isEqualTo("ChIJmovedTo");
        assertThat(reload(place).getLatitude()).isEqualByComparingTo("35.5");
    }

    @Test
    @DisplayName("낡은 장소 ID(Google 404)는 카드 이름과 도시로 다시 찾아 새 ID의 좌표를 받는다.")
    void researchesObsoletePlaceId() throws Exception {
        // given
        Place place = card(active, "ChIJobsolete", NOW.minusDays(28));
        when(details.findLocation("ChIJobsolete")).thenReturn(PlaceLocation.notFound());
        when(places.searchIds("가게 후쿠오카")).thenReturn(List.of("ChIJobsolete", "ChIJfound"));
        when(details.findLocation("ChIJfound")).thenReturn(PlaceLocation.found("ChIJfound", 33.6, 130.4));
        // when
        refresher(2000).runOnce();
        // then
        assertThat(reload(place).getGooglePlaceId()).isEqualTo("ChIJfound");
        verify(places, never()).search(anyString());
    }

    @Test
    @DisplayName("Google이 실패하면 좌표를 그대로 두고 한 시간 뒤에 다시 시도한다.")
    void keepsCoordinatesAndRetriesLaterOnError() throws Exception {
        // given
        Place place = card(active, "ChIJerror", NOW.minusDays(28));
        when(details.findLocation("ChIJerror")).thenThrow(new IOException("429"));
        // when
        refresher(2000).runOnce();
        refresher(2000).runOnce();
        // then
        verify(details, times(1)).findLocation("ChIJerror");
        assertThat(reload(place).getLatitude()).isEqualByComparingTo("33.5889");
        assertThat(reload(place).getCoordinatesFetchedAt()).isEqualTo(NOW.minusDays(28));
        // when: 한 시간 뒤
        refresherAt(NOW.plusHours(1).plusMinutes(1), 2000).runOnce();
        // then
        verify(details, times(2)).findLocation("ChIJerror");
    }

    @Test
    @DisplayName("하루 할당량 429를 받으면 남은 갱신을 태평양 시간 자정까지 멈추고, 30일 지난 좌표 정리는 계속 돈다.")
    void dailyQuotaPausesRefreshUntilPacificMidnight() throws Exception {
        // given: 갱신 대상 두 장
        Place first = card(active, "ChIJquotaA", NOW.minusDays(28));
        Place second = card(active, "ChIJquotaB", NOW.minusDays(28));
        when(details.findLocation(anyString())).thenThrow(new PlacesQuotaExceededException(true));
        MutableClock clock = new MutableClock(NOW.atZone(SEOUL).toInstant());
        PlaceCoordinateRefresher refresher = refresherWith(clock);
        // when
        int calls = refresher.runOnce();
        // then: 첫 장에서 멈추고 둘째 장은 부르지 않아요. 두 장 모두 바로 놓아줘요
        assertThat(calls).isEqualTo(1);
        verify(details, times(1)).findLocation(anyString());
        // NOW(서울 12-24 12:00) = 태평양 12-23 19:00 → 다음 자정은 12-24 00:00 PST = 서울 12-24 17:00
        assertThat(refresher.nextQuotaReset()).isEqualTo(LocalDateTime.of(2026, 12, 24, 17, 0).atZone(SEOUL).toInstant());

        // given: 멈춘 동안 30일이 지난 카드가 생겨도
        Place expired = card(resting, "ChIJquotaExpired", NOW.minusDays(31));
        // when: 4시간 59분 뒤 (아직 자정 전)
        clock.at(LocalDateTime.of(2026, 12, 24, 16, 59));
        refresher.runOnce();
        // then: 갱신은 안 부르고 정리는 해요
        verify(details, times(1)).findLocation(anyString());
        assertThat(reload(expired).getLatitude()).isNull();

        // when: 태평양 자정이 지나면
        reset(details);
        when(details.findLocation(anyString())).thenReturn(PlaceLocation.found("ChIJx", 33.0, 130.0));
        clock.at(LocalDateTime.of(2026, 12, 24, 17, 1));
        refresher.runOnce();
        // then: 두 장 모두 다시 받아요
        assertThat(reload(first).getCoordinatesFetchedAt()).isEqualTo(LocalDateTime.of(2026, 12, 24, 17, 1));
        assertThat(reload(second).getCoordinatesFetchedAt()).isEqualTo(LocalDateTime.of(2026, 12, 24, 17, 1));
    }

    @Test
    @DisplayName("분당 한도 429는 이번 회차만 멈추고 다음 회차에 이어서 받는다.")
    void perMinuteQuotaStopsOnlyThisRun() throws Exception {
        // given
        Place place = card(active, "ChIJminute", NOW.minusDays(28));
        when(details.findLocation("ChIJminute")).thenThrow(new PlacesQuotaExceededException(false))
                .thenReturn(PlaceLocation.found("ChIJminute", 33.0, 130.0));
        MutableClock clock = new MutableClock(NOW.atZone(SEOUL).toInstant());
        PlaceCoordinateRefresher refresher = refresherWith(clock);
        // when
        refresher.runOnce();
        clock.at(NOW.plusMinutes(10));
        refresher.runOnce();
        // then
        verify(details, times(2)).findLocation("ChIJminute");
        assertThat(reload(place).getCoordinatesFetchedAt()).isEqualTo(NOW.plusMinutes(10));
    }

    @Test
    @DisplayName("받은 지 30일 지난 Google 좌표는 휴지통 카드까지 지우고, 장소 ID 없는 사용자 좌표는 그대로 둔다.")
    void purgesExpiredCoordinates() {
        // given
        Place expired = card(resting, "ChIJexpired", NOW.minusDays(31));
        Place trashed = card(resting, "ChIJtrashed", NOW.minusDays(31));
        em.createNativeQuery("update place set deleted_at = :at where place_id = :id")
                .setParameter("at", NOW.minusDays(1)).setParameter("id", trashed.getPlaceId()).executeUpdate();
        Place userEntered = placeRepository.save(Place.create(resting, null,
                com.reeltrip.domain.place.PlaceTestFixtures.placeAt(com.reeltrip.domain.place.entity.Category.FOOD, "직접", 33.0, 130.0)));
        em.flush();
        // when
        refresher(2000).runOnce();
        // then
        assertThat(reload(expired).getLatitude()).isNull();
        assertThat(reload(expired).getGooglePlaceId()).isEqualTo("ChIJexpired");
        Object trashedLatitude = em.createNativeQuery("select latitude from place where place_id = :id")
                .setParameter("id", trashed.getPlaceId()).getSingleResult();
        assertThat(trashedLatitude).isNull();
        assertThat(reload(userEntered).getLatitude()).isEqualByComparingTo("33.0");
    }

    @Test
    @DisplayName("하루 호출 한도를 넘으면 그날은 더 부르지 않는다.")
    void stopsAtDailyLimit() throws Exception {
        // given
        card(active, "ChIJlimitA", NOW.minusDays(28));
        card(active, "ChIJlimitB", NOW.minusDays(28));
        when(details.findLocation(anyString())).thenReturn(PlaceLocation.found("ChIJx", 33.0, 130.0));
        // when
        int calls = refresher(1).runOnce();
        // then
        assertThat(calls).isEqualTo(1);
    }

    @Test
    @DisplayName("최근 30일 로그인 판정은 리프레시 토큰 만료가 지금−30일+14일(=지금−16일) 이후인지로 하고 경계값을 포함한다.")
    void activeLoginBoundary() throws Exception {
        // given: 로그인 때 만료를 14일 뒤로 정하고 재발급해도 늘지 않아요(AuthService)
        User edge = userRepository.save(TestFixtures.user("coord-edge@test.com"));
        User late = userRepository.save(TestFixtures.user("coord-late@test.com"));
        refreshTokens.save(RefreshToken.create(edge, "hash-edge", NOW.minusDays(30), NOW.minusDays(16)));
        refreshTokens.save(RefreshToken.create(late, "hash-late", NOW.minusDays(30).minusSeconds(1),
                NOW.minusDays(16).minusSeconds(1)));
        card(edge, "ChIJedge", NOW.minusDays(28));
        card(late, "ChIJlate", NOW.minusDays(28));
        when(details.findLocation(anyString())).thenReturn(PlaceLocation.found("ChIJx", 33.0, 130.0));
        // when
        PlaceCoordinateRefresher refresher = refresher(2000);
        refresher.runOnce();
        // then
        assertThat(refresher.activeTokenCutoff(NOW)).isEqualTo(NOW.minusDays(16));
        verify(details, times(1)).findLocation("ChIJedge");
        verify(details, never()).findLocation("ChIJlate");
    }

    @Test
    @DisplayName("분석이 끝난 지 30일 지난 카드 초안의 좌표 키를 지우고 장소 ID는 남긴다. 최근 초안은 그대로다.")
    void removesExpiredDraftCoordinates() throws Exception {
        // given
        String json = "[{\"category\":\"FOOD\",\"name\":\"가게\",\"latitude\":33.5,\"longitude\":130.4,\"googlePlaceId\":\"ChIJd\"}]";
        SourceLink old = doneLink(json, NOW.minusDays(31));
        SourceLink recent = doneLink(json, NOW.minusDays(2));
        // when
        refresher(2000).runOnce();
        // then
        String oldJson = sourceLinkRepository.findDraftJson(old.getSourceLinkId()).orElseThrow();
        assertThat(mapper.readTree(oldJson).get(0).has("latitude")).isFalse();
        assertThat(mapper.readTree(oldJson).get(0).path("googlePlaceId").asText()).isEqualTo("ChIJd");
        assertThat(sourceLinkRepository.findDraftJson(recent.getSourceLinkId()).orElseThrow()).contains("\"latitude\"");
        Object updatedAt = em.createNativeQuery("select updated_at from source_link where source_link_id = :id")
                .setParameter("id", old.getSourceLinkId()).getSingleResult();
        assertThat(updatedAt.toString()).startsWith(NOW.minusDays(31).toLocalDate().toString());
    }

    private PlaceCoordinateRefresher refresher(int dailyLimit) {
        return refresherAt(NOW, dailyLimit);
    }

    private PlaceCoordinateRefresher refresherAt(LocalDateTime at, int dailyLimit) {
        Clock clock = Clock.fixed(at.atZone(SEOUL).toInstant(), SEOUL);
        return new PlaceCoordinateRefresher(coordinates, drafts, details, places, transactions, clock,
                true, true, dailyLimit, Duration.ofMinutes(10), 14);
    }

    private PlaceCoordinateRefresher refresherWith(Clock clock) {
        return new PlaceCoordinateRefresher(coordinates, drafts, details, places, transactions, clock,
                true, true, 2000, Duration.ofMinutes(10), 14);
    }

    /** 한 작업 인스턴스로 시간을 옮겨 가며 돌리려고 써요(멈춤 상태가 인스턴스 메모리에 있어서). */
    private static final class MutableClock extends Clock {
        private Instant instant;

        MutableClock(Instant instant) {
            this.instant = instant;
        }

        void at(LocalDateTime seoulTime) {
            instant = seoulTime.atZone(SEOUL).toInstant();
        }

        @Override
        public ZoneId getZone() {
            return SEOUL;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }

    private void loggedInAt(User user, LocalDateTime loginAt) {
        refreshTokens.save(RefreshToken.create(user, "hash-" + user.getEmail(), loginAt, loginAt.plusDays(14)));
    }

    private Place card(User owner, String googlePlaceId, LocalDateTime fetchedAt) {
        var base = TestFixtures.foodContent("가게", "후쿠오카");
        var content = new com.reeltrip.domain.place.entity.PlaceContent(base.category(), base.name(), null,
                base.latitude(), base.longitude(), googlePlaceId, base.city(), base.imageUrl(), null, null,
                base.keyPoints(), null, null, null, null, null, null, null, null, null, null, null, null);
        Place place = Place.create(owner, null, content);
        place.recordCoordinates(content.latitude(), content.longitude(), fetchedAt);
        Place saved = placeRepository.save(place);
        em.flush();
        return saved;
    }

    private SourceLink doneLink(String json, LocalDateTime finishedAt) {
        Source source = sourceRepository.save(Source.create(active));
        SourceLink link = sourceLinkRepository.save(SourceLink.create(source, "https://youtu.be/abcDEF12345", Platform.YOUTUBE));
        source.markAnalyzing();
        link.startAttempt(null);
        link.markDone(json);
        em.flush();
        em.createNativeQuery("update source_link set updated_at = :at where source_link_id = :id")
                .setParameter("at", finishedAt).setParameter("id", link.getSourceLinkId()).executeUpdate();
        return link;
    }

    private Place reload(Place place) {
        em.flush();
        em.clear();
        return placeRepository.findById(place.getPlaceId()).orElseThrow();
    }
}
