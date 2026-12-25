package com.reeltrip.domain.place;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.reeltrip.domain.auth.entity.RefreshToken;
import com.reeltrip.domain.auth.repository.RefreshTokenRepository;
import com.reeltrip.domain.place.entity.Category;
import com.reeltrip.domain.place.entity.Place;
import com.reeltrip.domain.place.repository.PlaceCoordinateRepository;
import com.reeltrip.domain.place.repository.PlaceRepository;
import com.reeltrip.domain.place.service.PlaceCoordinateRefresher;
import com.reeltrip.domain.source.entity.Platform;
import com.reeltrip.domain.source.entity.Source;
import com.reeltrip.domain.source.entity.SourceLink;
import com.reeltrip.domain.source.repository.SourceLinkRepository;
import com.reeltrip.domain.source.repository.SourceRepository;
import com.reeltrip.domain.source.service.PlaceEnrichmentService;
import com.reeltrip.domain.source.service.SourceDraftCoordinateCleaner;
import com.reeltrip.domain.user.entity.User;
import com.reeltrip.domain.user.repository.UserRepository;
import com.reeltrip.global.security.JwtProvider;
import com.reeltrip.infra.ai.ExtractionResult;
import com.reeltrip.infra.ai.PlaceDraft;
import com.reeltrip.infra.fetcher.FetchedContent;
import com.reeltrip.infra.map.PlaceDetailsClient;
import com.reeltrip.infra.map.PlaceLocation;
import com.reeltrip.infra.map.PlacesClient;
import com.reeltrip.infra.map.PlacesQuotaExceededException;
import com.reeltrip.support.TestFixtures;

import jakarta.persistence.EntityManager;

/** 12-24 STO-05: 분석 중 좌표 조회가 할당량(429)에 막혀도 카드는 장소 ID로 저장되고, 갱신 작업이 나중에 좌표를 채운다. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AnalysisQuotaFallbackTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired JwtProvider jwtProvider;
    @Autowired UserRepository userRepository;
    @Autowired RefreshTokenRepository refreshTokens;
    @Autowired PlaceRepository placeRepository;
    @Autowired PlaceCoordinateRepository coordinates;
    @Autowired SourceDraftCoordinateCleaner drafts;
    @Autowired SourceRepository sourceRepository;
    @Autowired SourceLinkRepository sourceLinkRepository;
    @Autowired TransactionTemplate transactions;
    @Autowired EntityManager em;

    PlacesClient places = mock(PlacesClient.class);
    PlaceDetailsClient details = mock(PlaceDetailsClient.class);

    @Test
    @DisplayName("분석 중 좌표 조회가 429면 장소 ID만 초안에 남고, 모두 저장하면 좌표 없이 저장된 뒤 갱신 작업이 좌표를 채운다.")
    void quotaDuringAnalysis_savedWithIdThenRefreshed() throws Exception {
        // given: 방금 로그인한 회원과 끝난 분석 링크
        User me = userRepository.save(TestFixtures.user("quota-fallback@test.com"));
        LocalDateTime now = LocalDateTime.now(SEOUL).withNano(0);
        refreshTokens.save(RefreshToken.create(me, "hash-quota", now, now.plusDays(14)));
        Source source = sourceRepository.save(Source.create(me));
        SourceLink link = sourceLinkRepository.save(SourceLink.create(source, "https://www.youtube.com/shorts/quota",
                Platform.YOUTUBE));
        em.flush();
        when(places.searchIds(anyString())).thenReturn(List.of("ChIJquota"));
        when(details.findLocation("ChIJquota")).thenThrow(new PlacesQuotaExceededException(true));

        // when: 분석 보강
        PlaceDraft draft = new PlaceEnrichmentService(places, details, true).enrich(link.getSourceLinkId(),
                new FetchedContent(Platform.YOUTUBE, "https://www.youtube.com/shorts/quota", null, null),
                new ExtractionResult("후쿠오카", List.of(new PlaceDraft(null, Category.FOOD, "하카타 잇소", null, null, null,
                        null, null, null, null, null, List.of("라멘"), null, null, null, null, null, null, null, null, null,
                        null, null, null)))).getFirst();
        // then: ID는 남고 좌표는 비어요
        assertThat(draft.googlePlaceId()).isEqualTo("ChIJquota");
        assertThat(draft.latitude()).isNull();

        // when: S2-1 모두 저장
        Map<String, Object> card = new HashMap<>();
        card.put("sourceLinkId", link.getSourceLinkId());
        card.put("sourceUrl", draft.sourceUrl());
        card.put("category", "FOOD");
        card.put("name", draft.name());
        card.put("city", draft.city());
        card.put("googlePlaceId", draft.googlePlaceId());
        card.put("keyPoints", draft.keyPoints());
        String body = mockMvc.perform(post("/places")
                        .header("Authorization", "Bearer " + jwtProvider.createAccessToken(me.getUserId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("places", List.of(card)))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.places.length()").value(1))
                .andExpect(jsonPath("$.skipped.length()").value(0))
                .andReturn().getResponse().getContentAsString();
        long placeId = objectMapper.readTree(body).at("/places/0/placeId").asLong();
        // then: 좌표 없이 저장돼요
        assertThat(reload(placeId).getLatitude()).isNull();
        assertThat(reload(placeId).getGooglePlaceId()).isEqualTo("ChIJquota");

        // when: 할당량이 다시 채워진 뒤 갱신 작업이 돌면
        doReturn(PlaceLocation.found("ChIJquota", 33.59, 130.42)).when(details).findLocation("ChIJquota");
        LocalDateTime later = now.plusMinutes(10);
        new PlaceCoordinateRefresher(coordinates, drafts, details, places, transactions,
                Clock.fixed(later.atZone(SEOUL).toInstant(), SEOUL), true, true, 2000, Duration.ofMinutes(10), 14)
                .runOnce();
        // then: 좌표와 받은 시각이 채워져요
        Place refreshed = reload(placeId);
        assertThat(refreshed.getLatitude()).isEqualByComparingTo("33.59");
        assertThat(refreshed.getCoordinatesFetchedAt()).isEqualTo(later);
    }

    private Place reload(long placeId) {
        em.flush();
        em.clear();
        return placeRepository.findById(placeId).orElseThrow();
    }
}
