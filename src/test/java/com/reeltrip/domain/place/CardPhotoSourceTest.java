package com.reeltrip.domain.place;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.reeltrip.domain.place.service.PlaceImageArchiver;
import com.reeltrip.domain.source.entity.Platform;
import com.reeltrip.domain.source.entity.Source;
import com.reeltrip.domain.source.entity.SourceLink;
import com.reeltrip.domain.source.repository.SourceLinkRepository;
import com.reeltrip.domain.source.repository.SourceRepository;
import com.reeltrip.domain.user.entity.User;
import com.reeltrip.domain.user.repository.UserRepository;
import com.reeltrip.global.security.JwtProvider;
import com.reeltrip.support.TestFixtures;

/** 12-21 STO-02(외부 사진 복사 중단)과 SRC-01(카드 출처) */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class CardPhotoSourceTest {
    private static final String INSTAGRAM_URL = "https://www.instagram.com/reel/DAbc123/";

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired JwtProvider jwtProvider;
    @Autowired UserRepository userRepository;
    @Autowired SourceRepository sourceRepository;
    @Autowired SourceLinkRepository sourceLinkRepository;
    @Autowired PlaceImageArchiver archiver;

    User me;
    String bearer;

    @BeforeEach
    void setUp() {
        me = userRepository.save(TestFixtures.user("photo-source@test.com"));
        bearer = "Bearer " + jwtProvider.createAccessToken(me.getUserId());
    }

    @Test
    @DisplayName("사진 없는 인스타 AI 카드도 저장되고, 저장·목록·상세·계획 보기 응답에서 imageUrl은 null, 출처는 INSTAGRAM이다.")
    void aiCardWithoutPhoto_savedAndServedEverywhere() throws Exception {
        // given: 인스타 링크에서 나온 사진 없는 카드
        SourceLink link = saveLink(INSTAGRAM_URL, Platform.INSTAGRAM);
        Map<String, Object> card = PlaceTestFixtures.foodCard("사진 없는 라멘");
        card.remove("imageUrl");
        card.put("sourceLinkId", link.getSourceLinkId());
        card.put("sourceUrl", INSTAGRAM_URL);
        // when: 모두 저장
        String body = send(post("/places"), Map.of("places", List.of(card)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.skipped").isEmpty())
                .andExpect(jsonPath("$.places[0].platform").value("INSTAGRAM"))
                .andReturn().getResponse().getContentAsString();
        long placeId = objectMapper.readTree(body).at("/places/0/placeId").asLong();
        // then: 목록·상세
        mockMvc.perform(get("/places").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.places[0].imageUrl").value((Object) null))
                .andExpect(jsonPath("$.places[0].platform").value("INSTAGRAM"));
        mockMvc.perform(get("/places/{placeId}", placeId).header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imageUrl").value((Object) null))
                .andExpect(jsonPath("$.platform").value("INSTAGRAM"));
        // then: 계획 노드로 넣어도 계획 보기가 깨지지 않음
        long planId = objectMapper.readTree(send(post("/plans"),
                Map.of("name", "오사카", "startDate", "2026-12-10", "endDate", "2026-12-10", "city", "오사카"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("planId").asLong();
        send(put("/plans/" + planId + "/days/1"),
                Map.of("nodes", List.of(Map.of("placeId", placeId, "alternativePlaceIds", List.of())), "isCompleted", false))
                .andExpect(status().isOk());
        mockMvc.perform(get("/plans/" + planId).header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days[0].nodes[0].imageUrl").value((Object) null));
    }

    @Test
    @DisplayName("직접 추가한 카드의 출처는 MANUAL이고, 원본 링크를 적어도 MANUAL이다. 유튜브 AI 카드는 YOUTUBE다.")
    void platformBadge_manualAndYoutube() throws Exception {
        // given
        Map<String, Object> manual = PlaceTestFixtures.foodCard("직접 추가");
        manual.put("sourceUrl", "https://www.youtube.com/watch?v=abcDEF12345");
        SourceLink link = saveLink("https://youtu.be/abcDEF12345", Platform.YOUTUBE);
        Map<String, Object> youtube = PlaceTestFixtures.foodCard("유튜브 카드");
        youtube.put("sourceLinkId", link.getSourceLinkId());
        youtube.put("sourceUrl", "https://youtu.be/abcDEF12345");
        // when / then
        send(post("/places"), Map.of("places", List.of(manual, youtube)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.places[0].platform").value("MANUAL"))
                .andExpect(jsonPath("$.places[1].platform").value("YOUTUBE"));
    }

    @Test
    @DisplayName("외부 사진을 저장소로 옮기는 기능은 기본으로 꺼져 있어 인스타 사진도 옮길 대상이 아니다.")
    void imageArchive_offByDefault() {
        assertThat(archiver.needsArchive("https://scontent.cdninstagram.com/v/1.jpg?oe=1")).isFalse();
        assertThat(archiver.archive("https://scontent.cdninstagram.com/v/1.jpg?oe=1"))
                .isEqualTo("https://scontent.cdninstagram.com/v/1.jpg?oe=1");
    }

    private SourceLink saveLink(String url, Platform platform) {
        Source source = sourceRepository.save(Source.create(me));
        return sourceLinkRepository.save(SourceLink.create(source, url, platform));
    }

    private ResultActions send(MockHttpServletRequestBuilder request, Object body) throws Exception {
        return mockMvc.perform(request.header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body)));
    }
}
