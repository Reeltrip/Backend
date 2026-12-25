package com.reeltrip.domain.place.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.reeltrip.domain.place.PlaceTestFixtures;
import com.reeltrip.domain.place.entity.Category;
import com.reeltrip.domain.place.entity.Place;
import com.reeltrip.domain.place.entity.PlaceContent;
import com.reeltrip.domain.place.repository.PlaceRepository;
import com.reeltrip.domain.user.entity.User;
import com.reeltrip.domain.user.repository.UserRepository;
import com.reeltrip.global.security.JwtProvider;
import com.reeltrip.infra.map.PlaceDetails;
import com.reeltrip.infra.map.PlaceDetailsClient;
import com.reeltrip.infra.map.PlaceLocation;
import com.reeltrip.support.TestFixtures;

import jakarta.persistence.EntityManager;

/** 12-24 STO-05 GET /places/{placeId}/google-details. 실제 Google 대신 가짜 클라이언트예요. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class PlaceGoogleDetailsApiTest {

    private static final List<String> WEEK = List.of("월요일: 오전 11:00~오후 10:00", "화요일: 오전 11:00~오후 10:00",
            "수요일: 오전 11:00~오후 10:00", "목요일: 오전 11:00~오후 10:00", "금요일: 오전 11:00~오후 11:00",
            "토요일: 오전 10:00~오후 11:00", "일요일: 오전 10:00~오후 9:00");

    @Autowired MockMvc mockMvc;
    @Autowired JwtProvider jwtProvider;
    @Autowired UserRepository userRepository;
    @Autowired PlaceRepository placeRepository;
    @Autowired EntityManager em;
    @MockitoBean PlaceDetailsClient client;

    User me;
    User other;
    String token;

    @BeforeEach
    void setUp() {
        me = userRepository.save(TestFixtures.user("details-me@test.com"));
        other = userRepository.save(TestFixtures.user("details-other@test.com"));
        token = "Bearer " + jwtProvider.createAccessToken(me.getUserId());
    }

    @Test
    @DisplayName("내 카드를 보면 Google 주소·영업시간·리뷰 수·가격을 저장하지 않고 내려주고, no-store와 함께 좌표를 새로 쓴다.")
    void ownCard_returnsLiveDetailsAndRefreshesCoordinates() throws Exception {
        // given: 20일 전에 받은 좌표가 있는 카드
        Place place = save(me, TestFixtures.foodContent("이치란", "후쿠오카"));
        em.createNativeQuery("update place set coordinates_fetched_at = :at where place_id = :id")
                .setParameter("at", LocalDateTime.now().minusDays(20)).setParameter("id", place.getPlaceId()).executeUpdate();
        when(client.findDetails("ChIJ-test")).thenReturn(new PlaceDetails(PlaceLocation.found("ChIJ-test", 33.6, 130.41),
                "일본 후쿠오카 하카타구", WEEK, 6500, "¥1,000~2,000", "https://maps.google.com/?cid=1"));
        LocalDateTime before = LocalDateTime.now().minusSeconds(1);
        // when / then
        mockMvc.perform(get("/places/{id}/google-details", place.getPlaceId()).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.placeId").value(place.getPlaceId()))
                .andExpect(jsonPath("$.address").value("일본 후쿠오카 하카타구"))
                .andExpect(jsonPath("$.reviewCount").value(6500))
                .andExpect(jsonPath("$.priceText").value("¥1,000~2,000"))
                .andExpect(jsonPath("$.googleMapsUri").value("https://maps.google.com/?cid=1"));
        // then: 영업시간은 100자 안에서 요일 단위로 잘리고, 카드에는 Google 값이 저장되지 않고 좌표만 새로 써져요
        String hours = mockMvc.perform(get("/places/{id}/google-details", place.getPlaceId()).header("Authorization", token))
                .andReturn().getResponse().getContentAsString();
        assertThat(hours).contains("월요일: 오전 11:00~오후 10:00").contains("…");
        em.clear();
        Place reloaded = placeRepository.findById(place.getPlaceId()).orElseThrow();
        assertThat(reloaded.getAddress()).isEqualTo("福岡市博多区博多駅東3-1-6"); // 예전 값 그대로, Google 값으로 바꾸지 않음
        assertThat(reloaded.getReviewCount()).isEqualTo(6500); // 예전 값(픽스처) 그대로
        assertThat(reloaded.getLatitude()).isEqualByComparingTo("33.6");
        assertThat(reloaded.getCoordinatesFetchedAt()).isAfter(before);
    }

    @Test
    @DisplayName("숙소 카드는 Google 가격을 내려주지 않는다.")
    void stayCard_hidesPrice() throws Exception {
        // given
        var base = TestFixtures.foodContent("호텔", "후쿠오카");
        Place stay = save(me, new PlaceContent(Category.STAY, base.name(), null, base.latitude(), base.longitude(),
                "ChIJ-stay", base.city(), null, null, null, List.of(), null, null, null, null, null,
                null, null, null, null, null, null, null));
        when(client.findDetails("ChIJ-stay")).thenReturn(new PlaceDetails(PlaceLocation.found("ChIJ-stay", 33.6, 130.4),
                "주소", List.of(), 10, "¥30,000~", null));
        // when / then
        mockMvc.perform(get("/places/{id}/google-details", stay.getPlaceId()).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.priceText").doesNotExist())
                .andExpect(jsonPath("$.address").value("주소"));
    }

    @Test
    @DisplayName("남의 카드는 404이고 Google을 부르지 않는다. 로그인하지 않으면 401이다.")
    void othersCard_notFound() throws Exception {
        // given
        Place others = save(other, TestFixtures.foodContent("남의 카드", "후쿠오카"));
        // when / then
        mockMvc.perform(get("/places/{id}/google-details", others.getPlaceId()).header("Authorization", token))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PLACE_NOT_FOUND"));
        mockMvc.perform(get("/places/{id}/google-details", others.getPlaceId()))
                .andExpect(status().isUnauthorized());
        verify(client, never()).findDetails(anyString());
    }

    @Test
    @DisplayName("교통·팁 카드와 장소 ID 없는 카드는 Google을 부르지 않고 빈 값을 내려준다.")
    void noPlaceId_returnsEmptyWithoutCalling() throws Exception {
        // given
        Place tip = save(me, PlaceTestFixtures.tip("교통패스"));
        Place manual = save(me, PlaceTestFixtures.placeAt(Category.FOOD, "직접", 33.0, 130.0));
        // when / then
        mockMvc.perform(get("/places/{id}/google-details", tip.getPlaceId()).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.address").doesNotExist());
        mockMvc.perform(get("/places/{id}/google-details", manual.getPlaceId()).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.googlePlaceId").doesNotExist());
        verify(client, never()).findDetails(anyString());
    }

    @Test
    @DisplayName("Google 호출이 실패하면 502 PLACE_DETAILS_FAILED이고 카드는 그대로다.")
    void googleFailure_badGateway() throws Exception {
        // given
        Place place = save(me, TestFixtures.foodContent("가게", "후쿠오카"));
        when(client.findDetails("ChIJ-test")).thenThrow(new IOException("timeout"));
        // when / then
        mockMvc.perform(get("/places/{id}/google-details", place.getPlaceId()).header("Authorization", token))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("PLACE_DETAILS_FAILED"));
    }

    @Test
    @DisplayName("가게가 옮겼으면 새 ID로 한 번 더 불러 값을 내려주고 장소 ID를 바꾼다.")
    void movedPlace_followsNewId() throws Exception {
        // given
        Place place = save(me, TestFixtures.foodContent("가게", "후쿠오카"));
        when(client.findDetails("ChIJ-test")).thenReturn(PlaceDetails.of(PlaceLocation.moved("ChIJ-new")));
        when(client.findDetails("ChIJ-new")).thenReturn(new PlaceDetails(PlaceLocation.found("ChIJ-new", 33.7, 130.5),
                "새 주소", List.of(), null, null, null));
        // when / then
        mockMvc.perform(get("/places/{id}/google-details", place.getPlaceId()).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.googlePlaceId").value("ChIJ-new"))
                .andExpect(jsonPath("$.address").value("새 주소"));
        em.clear();
        assertThat(placeRepository.findById(place.getPlaceId()).orElseThrow().getGooglePlaceId()).isEqualTo("ChIJ-new");
        verify(client, times(2)).findDetails(anyString());
    }

    @Test
    @DisplayName("낡은 장소 ID면 빈 값을 내려주고, 다음 좌표 갱신이 이름으로 다시 찾게 받은 시각을 27일 전으로 당긴다.")
    void obsoletePlaceId_marksForRefresh() throws Exception {
        // given
        Place place = save(me, TestFixtures.foodContent("가게", "후쿠오카"));
        when(client.findDetails("ChIJ-test")).thenReturn(PlaceDetails.of(PlaceLocation.notFound()));
        // when / then
        mockMvc.perform(get("/places/{id}/google-details", place.getPlaceId()).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.address").doesNotExist());
        em.clear();
        Place reloaded = placeRepository.findById(place.getPlaceId()).orElseThrow();
        assertThat(reloaded.getCoordinatesFetchedAt()).isBefore(LocalDateTime.now().minusDays(26));
        assertThat(reloaded.hasFreshCoordinates(LocalDateTime.now())).isTrue(); // 30일 전까지는 좌표를 그대로 써요
    }

    private Place save(User owner, PlaceContent content) {
        Place place = placeRepository.save(TestFixtures.place(owner, null, content));
        em.flush();
        return place;
    }
}
