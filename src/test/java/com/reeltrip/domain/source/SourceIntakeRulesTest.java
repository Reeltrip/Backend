package com.reeltrip.domain.source;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.reeltrip.domain.place.entity.Category;
import com.reeltrip.domain.place.entity.Place;
import com.reeltrip.domain.place.entity.PlaceContent;
import com.reeltrip.domain.place.repository.PlaceRepository;
import com.reeltrip.domain.source.entity.AnalysisStatus;
import com.reeltrip.domain.source.entity.Platform;
import com.reeltrip.domain.source.entity.Source;
import com.reeltrip.domain.source.entity.SourceLink;
import com.reeltrip.domain.source.repository.SourceLinkRepository;
import com.reeltrip.domain.source.repository.SourceRepository;
import com.reeltrip.domain.user.entity.User;
import com.reeltrip.domain.user.repository.UserRepository;
import com.reeltrip.global.security.JwtProvider;
import com.reeltrip.infra.ai.LlmClient;
import com.reeltrip.support.TestFixtures;

import jakarta.persistence.EntityManager;

/** 12-21 COL-02 지원 출처, COL-06 중복 안내, COL-07 하루 한도 (POST /sources) */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = "app.analysis.daily-link-limit=5")
class SourceIntakeRulesTest {

    private static final String VIDEO = "https://www.youtube.com/shorts/abcDEF12345?si=first";
    private static final String SAME_VIDEO = "https://youtu.be/abcDEF12345?si=second&t=10";
    private static final String REEL = "https://www.instagram.com/reel/DAbc123xyz/?igsh=share";
    private static final String BLOG = "https://m.blog.naver.com/traveler/223000000001";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired UserRepository users;
    @Autowired SourceRepository sources;
    @Autowired SourceLinkRepository links;
    @Autowired PlaceRepository places;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired JwtProvider jwt;
    @MockitoBean LlmClient llm;

    User me;

    @BeforeEach
    void setUp() {
        me = users.save(TestFixtures.user("intake@example.test"));
    }

    @Test
    @DisplayName("지원하지 않는 링크가 하나라도 섞이면 요청 전체를 400 UNSUPPORTED_SOURCE로 받지 않고 아무것도 저장하지 않는다.")
    void unsupportedLink_rejectsWholeRequest() throws Exception {
        // given
        long before = links.count();
        // when / then
        post(me, List.of(VIDEO, "https://tistory.example.test/post/1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_SOURCE"))
                .andExpect(jsonPath("$.message").value("아직 지원하지 않는 링크예요"));
        assertThat(links.count()).isEqualTo(before);
    }

    @Test
    @DisplayName("보관함 카드와 같은 영상은 주소 모양이 달라도 분석하지 않고 그 링크만 '이미 저장된 링크예요'로 실패한다.")
    void savedCardLink_onlyThatLinkFails() throws Exception {
        // given: 보관함에 VIDEO에서 나온 카드
        saveCard(VIDEO, false);
        // when
        long sourceId = accepted(post(me, List.of(SAME_VIDEO, REEL)));
        // then
        var saved = links.findAllBySource_SourceIdOrderBySourceLinkIdAsc(sourceId);
        assertThat(saved).extracting(SourceLink::getUrl).containsExactly(SAME_VIDEO, REEL);
        assertThat(saved.get(0).getStatus()).isEqualTo(AnalysisStatus.FAILED);
        assertThat(saved.get(0).getFailCode()).isEqualTo("DUPLICATE_SOURCE");
        assertThat(saved.get(0).getFailMessage()).isEqualTo("이미 저장된 링크예요");
        assertThat(saved.get(1).getStatus()).isEqualTo(AnalysisStatus.PENDING);
    }

    @Test
    @DisplayName("아직 카드로 저장하기 전 분석 중·대기 중인 링크와 같은 게시물도 중복이다.")
    void inProgressLink_isDuplicate() throws Exception {
        // given: 앞 요청의 인스타 링크가 아직 대기 중
        accepted(post(me, List.of(REEL)));
        // when / then: 같은 게시물 코드만 다시 보내면 모두 중복이라 409, 내역을 새로 만들지 않음
        long before = sources.count();
        post(me, List.of("https://www.instagram.com/someone/reel/DAbc123xyz/"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_SOURCE"));
        assertThat(sources.count()).isEqualTo(before);
    }

    @Test
    @DisplayName("휴지통으로 옮긴 카드의 링크와 분석이 끝난 링크는 중복이 아니라 다시 분석할 수 있다.")
    void trashedCardAndFinishedLink_notDuplicate() throws Exception {
        // given: 휴지통 카드(BLOG)와 이미 끝난 링크(REEL)
        saveCard(BLOG, true);
        Source old = sources.save(Source.create(me));
        SourceLink done = links.save(SourceLink.create(old, REEL, Platform.INSTAGRAM));
        done.markFailed(com.reeltrip.global.exception.ErrorCode.SOURCE_FETCH_FAILED);
        // when
        long sourceId = accepted(post(me, List.of("https://blog.naver.com/PostView.naver?blogId=traveler&logNo=223000000001", REEL)));
        // then
        assertThat(links.findAllBySource_SourceIdOrderBySourceLinkIdAsc(sourceId))
                .allMatch(link -> link.getStatus() == AnalysisStatus.PENDING);
    }

    @Test
    @DisplayName("같은 요청 안에서 같은 영상이 두 번 나오면 첫 번째만 남긴다.")
    void repeatedInRequest_keepsFirst() throws Exception {
        // when
        long sourceId = accepted(post(me, List.of(VIDEO, SAME_VIDEO, BLOG)));
        // then
        assertThat(links.findAllBySource_SourceIdOrderBySourceLinkIdAsc(sourceId))
                .extracting(SourceLink::getUrl).containsExactly(VIDEO, BLOG);
    }

    @Test
    @DisplayName("오늘 분석한 링크와 이번 요청을 합쳐 하루 한도를 넘으면 429로 아무것도 저장하지 않는다.")
    void dailyLimit_exceeded() throws Exception {
        // given: 한도 5개 중 4개를 오늘 이미 접수함
        accepted(post(me, blogs(1, 4)));
        long before = links.count();
        // when / then
        post(me, blogs(5, 6))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("DAILY_ANALYSIS_LIMIT_EXCEEDED"));
        assertThat(links.count()).isEqualTo(before);
        // 딱 한도까지는 받아요
        accepted(post(me, blogs(5, 5)));
    }

    @Test
    @DisplayName("중복으로 접수 즉시 실패한 링크는 하루 한도에 세지 않는다.")
    void duplicateLinks_notCounted() throws Exception {
        // given: 오늘 분석한 링크로 만든 보관함 카드 3장. 그 링크 3개 + 새 링크 1개를 보내 중복 3개가 실패로 남음
        for (int i = 1; i <= 3; i++) {
            saveCard("https://blog.naver.com/saved/" + i, false);
        }
        accepted(post(me, List.of("https://blog.naver.com/saved/1", "https://blog.naver.com/saved/2",
                "https://blog.naver.com/saved/3", "https://blog.naver.com/demo/1")));
        // when / then: 카드를 만든 링크 3개 + 새 링크 1개 = 4개. 중복 3개까지 셌다면 7개라 막혔을 거예요
        accepted(post(me, blogs(2, 2)));
        post(me, blogs(3, 3)).andExpect(status().isTooManyRequests());
    }

    @Test
    @DisplayName("하루 한도는 서울 시각 0시에 다시 세어 어제 접수한 링크는 세지 않는다.")
    void dailyLimit_resetsAtSeoulMidnight() throws Exception {
        // given: 어제 23시 59분(서울)에 5개 접수
        long yesterday = accepted(post(me, blogs(1, 5)));
        em.flush();
        jdbc.update("UPDATE source SET created_at = ? WHERE source_id = ?",
                LocalDateTime.now(com.reeltrip.global.config.TimeConfig.SEOUL).toLocalDate().atStartOfDay().minusMinutes(1),
                yesterday);
        em.clear();
        // when / then
        accepted(post(me, blogs(6, 10)));
    }

    private List<String> blogs(int from, int to) {
        return IntStream.rangeClosed(from, to).mapToObj(i -> "https://blog.naver.com/demo/" + i).toList();
    }

    private void saveCard(String sourceUrl, boolean trashed) {
        Source source = sources.save(Source.create(me));
        SourceLink link = links.save(SourceLink.create(source, sourceUrl, Platform.NAVER_BLOG));
        link.startAttempt(LocalDateTime.now().plusMinutes(1));
        link.markDone("[]");
        Place place = places.save(com.reeltrip.support.TestFixtures.place(me, link, new PlaceContent(Category.FOOD, "카드", "주소",
                new java.math.BigDecimal("34.6"), new java.math.BigDecimal("135.5"), null, "오사카", null, sourceUrl,
                null, List.of(), null, null, null, null, null, null, null, null, null, null, null, null)));
        if (trashed) {
            place.moveToTrash(LocalDateTime.now());
        }
        em.flush();
    }

    private ResultActions post(User user, List<String> urls) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/sources")
                .header("Authorization", "Bearer " + jwt.createAccessToken(user.getUserId()))
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("urls", urls))));
    }

    private long accepted(ResultActions result) throws Exception {
        String body = result.andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).get("sourceId").asLong();
    }
}
