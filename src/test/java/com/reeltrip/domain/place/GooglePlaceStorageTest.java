package com.reeltrip.domain.place;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.reeltrip.domain.place.entity.Category;
import com.reeltrip.domain.place.entity.Place;
import com.reeltrip.domain.place.repository.PlaceRepository;
import com.reeltrip.domain.plan.entity.Plan;
import com.reeltrip.domain.plan.entity.PlanRole;
import com.reeltrip.domain.plan.repository.PlanRepository;
import com.reeltrip.domain.source.entity.Platform;
import com.reeltrip.domain.source.entity.Source;
import com.reeltrip.domain.source.entity.SourceLink;
import com.reeltrip.domain.source.repository.SourceLinkRepository;
import com.reeltrip.domain.source.repository.SourceRepository;
import com.reeltrip.domain.user.entity.User;
import com.reeltrip.domain.user.repository.UserRepository;
import com.reeltrip.global.security.JwtProvider;
import com.reeltrip.support.TestFixtures;

import jakarta.persistence.EntityManager;

/**
 * 12-24 STO-05: Google 값은 장소 ID와 좌표(30일)만 저장하고, 30일 지난 좌표는 어디에도 내려가지 않는다.
 * 시각은 DB 값을 직접 옮겨서 만들어요(Clock을 바꾸지 않음).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class GooglePlaceStorageTest {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired JwtProvider jwtProvider;
    @Autowired UserRepository userRepository;
    @Autowired PlaceRepository placeRepository;
    @Autowired PlanRepository planRepository;
    @Autowired SourceRepository sourceRepository;
    @Autowired SourceLinkRepository sourceLinkRepository;
    @Autowired EntityManager em;

    User me;
    String token;

    @BeforeEach
    void setUp() {
        me = userRepository.save(TestFixtures.user("google-storage@test.com"));
        token = "Bearer " + jwtProvider.createAccessToken(me.getUserId());
    }

    @Test
    @DisplayName("장소 검색으로 고른 카드는 요청에 Google 주소·영업시간·리뷰 수가 있어도 버리고 장소 ID와 좌표만 받은 시각과 함께 저장한다.")
    void manualGoogleCard_dropsGoogleContent() throws Exception {
        // given: 장소 검색 결과를 그대로 담은 직접 추가 카드
        Map<String, Object> card = PlaceTestFixtures.foodCard("하카타 잇소");
        card.put("googlePlaceId", "ChIJmanual");
        card.put("openingHours", "11:00-24:00");
        card.put("reviewCount", 6500);
        LocalDateTime before = LocalDateTime.now().minusSeconds(1);
        // when
        long placeId = savedId(postPlaces(List.of(card)).andExpect(status().isCreated()));
        // then
        Place place = reload(placeId);
        assertThat(place.getAddress()).isNull();
        assertThat(place.getOpeningHours()).isNull();
        assertThat(place.getReviewCount()).isNull();
        assertThat(place.getGooglePlaceId()).isEqualTo("ChIJmanual");
        assertThat(place.getName()).isEqualTo("하카타 잇소");
        assertThat(place.getPriceText()).isEqualTo("¥960~980"); // 사용자가 넣은 가격은 저장
        assertThat(place.getLatitude()).isEqualByComparingTo("33.5889");
        assertThat(place.getCoordinatesFetchedAt()).isAfter(before);
    }

    @Test
    @DisplayName("장소 ID가 없는 직접 추가 카드는 사용자 입력이라 주소를 저장하고 좌표 받은 시각을 적지 않는다.")
    void manualCardWithoutPlaceId_keepsUserAddress() throws Exception {
        // given
        Map<String, Object> card = PlaceTestFixtures.foodCard("직접 쓴 가게");
        // when
        long placeId = savedId(postPlaces(List.of(card)).andExpect(status().isCreated()));
        // then
        Place place = reload(placeId);
        assertThat(place.getAddress()).isEqualTo("福岡市博多区博多駅東3-1-6");
        assertThat(place.getCoordinatesFetchedAt()).isNull();
        assertThat(place.hasFreshCoordinates(LocalDateTime.now())).isTrue();
    }

    @Test
    @DisplayName("분석이 끝난 지 30일 지난 초안은 장소 ID가 있으면 좌표 없이 저장되고, 장소 ID도 주소도 없으면 빠진다.")
    void expiredDraft_savedWithoutCoordinates() throws Exception {
        // given: 31일 전에 끝난 분석 링크의 초안 두 장
        SourceLink link = sourceLink();
        em.createNativeQuery("update source_link set updated_at = :at where source_link_id = :id")
                .setParameter("at", LocalDateTime.now().minusDays(31)).setParameter("id", link.getSourceLinkId())
                .executeUpdate();
        em.clear();
        Map<String, Object> withId = aiCard(link, "ChIJdraft");
        Map<String, Object> withoutId = aiCard(link, null);
        // when
        String body = postPlaces(List.of(withId, withoutId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.places.length()").value(1))
                .andExpect(jsonPath("$.skipped[0].index").value(1))
                .andReturn().getResponse().getContentAsString();
        // then
        Place place = reload(objectMapper.readTree(body).at("/places/0/placeId").asLong());
        assertThat(place.getGooglePlaceId()).isEqualTo("ChIJdraft");
        assertThat(place.getLatitude()).isNull();
        assertThat(place.getCoordinatesFetchedAt()).isNull();
    }

    @Test
    @DisplayName("분석이 막 끝난 초안의 좌표는 분석이 끝난 시각을 받은 시각으로 저장한다.")
    void freshDraft_keepsCoordinatesWithAnalysisTime() throws Exception {
        // given
        SourceLink link = sourceLink();
        LocalDateTime analyzedAt = LocalDateTime.now().minusDays(2).withNano(0);
        em.createNativeQuery("update source_link set updated_at = :at where source_link_id = :id")
                .setParameter("at", analyzedAt).setParameter("id", link.getSourceLinkId()).executeUpdate();
        em.clear();
        // when
        long placeId = savedId(postPlaces(List.of(aiCard(link, "ChIJfresh"))).andExpect(status().isCreated()));
        // then
        Place place = reload(placeId);
        assertThat(place.getLatitude()).isEqualByComparingTo("33.5889");
        assertThat(place.getCoordinatesFetchedAt()).isEqualTo(analyzedAt);
    }

    @Test
    @DisplayName("사용자가 고친 주소·영업시간은 저장하고, 리뷰 수는 고칠 수 없다.")
    void patch_keepsUserEditsButIgnoresReviewCount() throws Exception {
        // given
        Place place = placeRepository.save(TestFixtures.place(me, null, TestFixtures.foodContent("가게", "후쿠오카")));
        em.flush();
        // when
        mockMvc.perform(patch("/places/{id}", place.getPlaceId()).header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"address\":\"내가 쓴 주소\",\"openingHours\":\"매일 10시\",\"reviewCount\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.address").value("내가 쓴 주소"))
                .andExpect(jsonPath("$.openingHours").value("매일 10시"))
                .andExpect(jsonPath("$.reviewCount").value(6500));
    }

    @Test
    @DisplayName("받은 지 30일 지난 Google 좌표는 갱신 작업이 돌기 전에도 목록·상세·반경 필터·계획 보기·경로에 쓰지 않는다.")
    void expiredCoordinates_hiddenEverywhere() throws Exception {
        // given: 31일 전에 받은 좌표가 있는 카드와 그 카드를 쓴 공유 계획
        Place place = placeRepository.save(TestFixtures.place(me, null, TestFixtures.foodContent("오래된 가게", "후쿠오카")));
        Plan plan = Plan.create(me, "후쿠오카", TestFixtures.date(11, 14), TestFixtures.date(11, 15), "후쿠오카",
                null, null, null);
        plan.addMember(me, PlanRole.OWNER);
        plan.addDay(1, TestFixtures.date(11, 14)).addNode(place, 0);
        planRepository.save(plan);
        em.flush();
        em.createNativeQuery("update place set coordinates_fetched_at = :at where place_id = :id")
                .setParameter("at", LocalDateTime.now().minusDays(31)).setParameter("id", place.getPlaceId())
                .executeUpdate();
        em.clear();
        // when / then
        mockMvc.perform(get("/places").header("Authorization", token))
                .andExpect(jsonPath("$.places[0].latitude").doesNotExist())
                .andExpect(jsonPath("$.places[0].googlePlaceId").value("ChIJ-test"));
        mockMvc.perform(get("/places").param("latitude", "33.5889").param("longitude", "130.4245")
                        .header("Authorization", token))
                .andExpect(jsonPath("$.totalCount").value(0));
        mockMvc.perform(get("/places/{id}", place.getPlaceId()).header("Authorization", token))
                .andExpect(jsonPath("$.latitude").doesNotExist());
        mockMvc.perform(get("/plans/{id}", plan.getPlanId()).header("Authorization", token))
                .andExpect(jsonPath("$.days[0].nodes[0].latitude").doesNotExist())
                .andExpect(jsonPath("$.days[0].nodes[0].name").value("오래된 가게"));
        mockMvc.perform(get("/routes").param("from", place.getPlaceId().toString())
                        .param("to", place.getPlaceId().toString()).header("Authorization", token))
                .andExpect(status().is4xxClientError());
    }

    @Test
    @DisplayName("좌표는 받은 지 딱 30일까지 쓰고 그보다 1초라도 지나면 쓰지 않는다. 받은 시각 없는 Google 좌표는 쓰지 않는다.")
    void coordinateFreshnessBoundary() {
        // given
        LocalDateTime now = LocalDateTime.of(2026, 12, 24, 12, 0);
        Place google = TestFixtures.place(me, null, TestFixtures.foodContent("가게", "후쿠오카"));
        Place user = Place.create(me, null, PlaceTestFixtures.placeAt(Category.FOOD, "직접", 33.0, 130.0));
        Place unknown = Place.create(me, null, TestFixtures.foodContent("시각 모름", "후쿠오카"));
        // when / then
        google.recordCoordinates(google.getLatitude(), google.getLongitude(), now.minusDays(30));
        assertThat(google.hasFreshCoordinates(now)).isTrue();
        google.recordCoordinates(google.getLatitude(), google.getLongitude(), now.minusDays(30).minusSeconds(1));
        assertThat(google.hasFreshCoordinates(now)).isFalse();
        assertThat(google.freshLatitude(now)).isNull();
        assertThat(user.hasFreshCoordinates(now)).isTrue();
        assertThat(unknown.hasFreshCoordinates(now)).isFalse();
        google.recordCoordinates(null, new BigDecimal("1"), now);
        assertThat(google.getCoordinatesFetchedAt()).isNull();
    }

    private Map<String, Object> aiCard(SourceLink link, String googlePlaceId) {
        Map<String, Object> card = PlaceTestFixtures.foodCard("AI 카드");
        card.put("sourceLinkId", link.getSourceLinkId());
        card.put("sourceUrl", "https://www.youtube.com/shorts/test");
        card.put("googlePlaceId", googlePlaceId);
        if (googlePlaceId == null) {
            card.remove("address");
        }
        return card;
    }

    private SourceLink sourceLink() {
        Source source = sourceRepository.save(Source.create(me));
        SourceLink link = sourceLinkRepository.save(SourceLink.create(source, "https://www.youtube.com/shorts/test",
                Platform.YOUTUBE));
        em.flush();
        return link;
    }

    private ResultActions postPlaces(List<Map<String, Object>> cards) throws Exception {
        return mockMvc.perform(post("/places").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(Map.of("places", cards))));
    }

    private long savedId(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString()).at("/places/0/placeId").asLong();
    }

    private Place reload(long placeId) {
        em.flush();
        em.clear();
        return placeRepository.findById(placeId).orElseThrow();
    }
}
