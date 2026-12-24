package com.reeltrip.infra.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.reeltrip.domain.place.entity.Category;
import com.reeltrip.domain.source.entity.Platform;
import com.reeltrip.infra.fetcher.FetchedContent;

/**
 * 유튜브 분석 캐시. Gemini는 모의 객체, 저장은 테스트 H2(MySQL 모드)에 실제로 커밋해요.
 * 동시 저장을 보려고 테스트 트랜잭션 없이 돌리고 끝나면 지워요.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class CachingLlmClientTest {

    private static final String SHORTS = "https://www.youtube.com/shorts/abcDEF12345?si=first-user";
    private static final String WATCH = "https://youtu.be/abcDEF12345?si=second-user&t=10";

    @Autowired YoutubeExtractionCacheRepository repository;
    @Autowired JdbcTemplate jdbc;

    private final GeminiLlmClient gemini = mock(GeminiLlmClient.class);
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-20T00:00:00Z"));
    private CachingLlmClient client;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM youtube_extraction_cache");
        // 실제 지문은 Gemini 요청 본문이에요. 여기서는 제목·설명란만 바뀌게 흉내 내요.
        when(gemini.requestFingerprint(any())).thenAnswer(call -> "model\n" + ((FetchedContent) call.getArgument(0)).text());
        when(gemini.extractCards(any())).thenAnswer(call -> result(((FetchedContent) call.getArgument(0)).url()));
        // 캐시는 대체 분석 여부까지 받는 extract를 불러요. 테스트는 extractCards 흉내를 그대로 써요.
        when(gemini.extract(any())).thenAnswer(call ->
                new GeminiLlmClient.Extraction(gemini.extractCards(call.getArgument(0)), false));
        client = new CachingLlmClient(gemini, repository, new ObjectMapper(), clock, Duration.ofDays(30));
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM youtube_extraction_cache");
    }

    @Test
    @DisplayName("같은 영상을 주소 모양만 바꿔 다시 분석하면 Gemini를 다시 부르지 않고, 카드의 원본 링크는 이번에 넣은 주소다.")
    void sameVideo_secondTime_fromCache() {
        // given: 첫 사용자가 쇼츠 주소로 분석
        client.extractCards(youtube(SHORTS, "설명란"));

        // when: 다른 사용자가 단축 주소로 같은 영상을 분석하면
        ExtractionResult second = client.extractCards(youtube(WATCH, "설명란"));

        // then
        verify(gemini, times(1)).extractCards(any());
        assertThat(second.city()).isEqualTo("오사카");
        assertThat(second.cards()).extracting(PlaceDraft::name).containsExactly("이치란 라멘");
        assertThat(second.cards()).allSatisfy(card -> assertThat(card.sourceUrl()).isEqualTo(WATCH));
        assertThat(second.cards().getFirst().sourceTimestampSec()).isEqualTo(42);
        assertThat(jdbc.queryForObject("SELECT result_json FROM youtube_extraction_cache", String.class))
                .doesNotContain("si=", "first-user");
    }

    @Test
    @DisplayName("30일이 지난 결과는 쓰지 않고 다시 분석한다.")
    void expired_callsGeminiAgain() {
        // given
        client.extractCards(youtube(SHORTS, "설명란"));

        // when: 30일 1초 뒤
        clock.advance(Duration.ofDays(30).plusSeconds(1));
        client.extractCards(youtube(SHORTS, "설명란"));

        // then: 다시 불렀고, 덮어써서 행은 하나
        verify(gemini, times(2)).extractCards(any());
        assertThat(rowCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("설명란이 바뀌면(요청이 달라지면) 다시 분석한다.")
    void changedMetadata_callsGeminiAgain() {
        // given / when
        client.extractCards(youtube(SHORTS, "설명란"));
        client.extractCards(youtube(SHORTS, "고친 설명란"));

        // then
        verify(gemini, times(2)).extractCards(any());
    }

    @Test
    @DisplayName("카드가 0장이면 저장하지 않아 다음에 다시 시도한다.")
    void emptyCards_notCached() {
        // given
        doReturn(new ExtractionResult(null, List.of())).when(gemini).extractCards(any());

        // when
        client.extractCards(youtube(SHORTS, null));
        client.extractCards(youtube(SHORTS, null));

        // then
        verify(gemini, times(2)).extractCards(any());
        assertThat(rowCount()).isZero();
    }

    @Test
    @DisplayName("유튜브가 아닌 링크는 캐시를 거치지 않는다.")
    void notYoutube_bypassesCache() {
        // given
        var blog = new FetchedContent(Platform.NAVER_BLOG, "https://blog.naver.com/trip/1", "본문", null);

        // when
        client.extractCards(blog);
        client.extractCards(blog);

        // then
        verify(gemini, times(2)).extractCards(any());
        verify(gemini, never()).requestFingerprint(any());
        assertThat(rowCount()).isZero();
    }

    @Test
    @DisplayName("캐시 저장소가 고장 나도 분석은 Gemini 결과로 성공한다.")
    void brokenStore_stillAnalyzes() {
        // given
        var broken = mock(YoutubeExtractionCacheRepository.class);
        when(broken.findByVideoIdAndInputHashAndExpiresAtAfter(any(), any(), any()))
                .thenThrow(new IllegalStateException("db down"));
        when(broken.upsert(any(), any(), any(), any(), any())).thenThrow(new IllegalStateException("db down"));
        var withBroken = new CachingLlmClient(gemini, broken, new ObjectMapper(), clock, Duration.ofDays(30));

        // when
        ExtractionResult result = withBroken.extractCards(youtube(SHORTS, "설명란"));

        // then
        assertThat(result.cards()).hasSize(1);
    }

    @Test
    @DisplayName("같은 영상이 동시에 두 번 들어와 둘 다 저장해도 중복 키로 실패하지 않고 행은 하나만 남는다.")
    void concurrentSave_noDuplicateKeyFailure() throws Exception {
        for (int round = 0; round < 5; round++) {
            // given: 두 분석이 거의 동시에 끝남
            jdbc.update("DELETE FROM youtube_extraction_cache");
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                List<Future<Integer>> saves = new ArrayList<>();
                for (int i = 0; i < 2; i++) {
                    String json = "{\"city\":\"오사카\",\"cards\":[{\"name\":\"try-" + i + "\"}]}";
                    Callable<Integer> save = () -> {
                        start.await();
                        return repository.upsert("abcDEF12345", "a".repeat(64), json,
                                java.time.LocalDateTime.now(clock), java.time.LocalDateTime.now(clock).plusDays(30));
                    };
                    saves.add(pool.submit(save));
                }

                // when
                start.countDown();
                for (Future<Integer> save : saves) {
                    save.get();
                }
            } finally {
                pool.shutdownNow();
            }

            // then: 예외 없이 끝났고 한 행
            assertThat(rowCount()).as("round %d", round).isEqualTo(1);
        }
    }

    @Test
    @DisplayName("같은 영상을 캐시 클라이언트로 동시에 분석해도 둘 다 카드를 받는다.")
    void concurrentExtract_bothSucceed() throws Exception {
        // given
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<ExtractionResult>> runs = new ArrayList<>();
            for (String url : List.of(SHORTS, WATCH)) {
                runs.add(pool.submit(() -> {
                    start.await();
                    return client.extractCards(youtube(url, "설명란"));
                }));
            }

            // when
            start.countDown();

            // then
            for (Future<ExtractionResult> run : runs) {
                assertThat(run.get().cards()).hasSize(1);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(rowCount()).isEqualTo(1);
    }

    private int rowCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM youtube_extraction_cache", Integer.class);
    }

    @Test
    @DisplayName("영상 입력이 거부돼 제목·설명란만으로 만든 결과는 저장하지 않아서 다음에는 영상을 다시 분석한다.")
    void textFallbackResult_notCached() {
        // given: Gemini가 대체 분석 결과를 돌려줌
        doAnswer(call -> new GeminiLlmClient.Extraction(result(SHORTS), true)).when(gemini).extract(any());

        // when
        client.extractCards(youtube(SHORTS, "설명란"));
        client.extractCards(youtube(SHORTS, "설명란"));

        // then
        verify(gemini, times(2)).extract(any());
        assertThat(rowCount()).isZero();
    }

    private static FetchedContent youtube(String url, String metadata) {
        return new FetchedContent(Platform.YOUTUBE, url, metadata, null, 480);
    }

    private static ExtractionResult result(String sourceUrl) {
        PlaceDraft card = new PlaceDraft(null, Category.FOOD, "이치란 라멘", null, null, null, null, "오사카", null,
                sourceUrl, 42, List.of("돈코츠 라멘"), "¥980", null, null, null, null, null, null, null, null, null,
                null, null);
        return new ExtractionResult("오사카", List.of(card));
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> now;

        MutableClock(Instant start) {
            this.now = new AtomicReference<>(start);
        }

        void advance(Duration duration) {
            now.updateAndGet(value -> value.plus(duration));
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("Asia/Seoul");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }
}
