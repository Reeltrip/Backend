package com.reeltrip.domain.source;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import com.reeltrip.domain.source.dto.SourceCreateRequest;
import com.reeltrip.domain.source.entity.AnalysisStatus;
import com.reeltrip.domain.source.entity.Platform;
import com.reeltrip.domain.source.service.*;
import com.reeltrip.domain.user.repository.UserRepository;
import com.reeltrip.global.exception.ErrorCode;
import com.reeltrip.infra.ai.FakeLlmClient;
import com.reeltrip.infra.fetcher.FetchedContent;
import com.reeltrip.support.TestFixtures;

@SpringBootTest(properties = {
        "app.analysis.enabled=false", "spring.datasource.url=${REELTRIP_ANALYSIS_MYSQL_URL}",
        "spring.datasource.username=root", "spring.datasource.password=",
        "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver", "spring.jpa.hibernate.ddl-auto=validate"
})
@EnabledIfEnvironmentVariable(named = "REELTRIP_ANALYSIS_MYSQL_URL",
        matches = "jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/reeltrip_analysis.*")
class AnalysisMySqlTest {
    @Autowired SourceService service;
    @Autowired AnalysisStateService state;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;

    @Test
    @DisplayName("MySQL에서 임대 없이 분석 중인 링크는 마지막 갱신 3분 뒤에 다시 집는다.")
    void waitsForLegacyClaimsToExpire() {
        var owner = users.save(TestFixtures.user(UUID.randomUUID() + "@example.test"));
        var receipt = service.createSource(owner.getUserId(),
                new SourceCreateRequest(List.of("https://youtu.be/abcDEF12345")));
        String update = "update source_link set status = 'ANALYZING',"
                + " updated_at = DATE_SUB(created_at, INTERVAL ? MINUTE) where source_id = ?";
        jdbc.update(update, 1, receipt.sourceId());
        assertThat(state.claim(1).work()).isEmpty();

        jdbc.update(update, 4, receipt.sourceId());
        var work = state.claim(1).work();
        assertThat(work).hasSize(1);
        assertThat(work.getFirst().attempt()).isEqualTo(1);
        state.fail(work.getFirst().linkId(), work.getFirst().attempt(), ErrorCode.SOURCE_FETCH_FAILED);
    }

    @Test
    @DisplayName("MySQL REPEATABLE READ에서 동시 링크 완료·부분 실패의 마지막 집계가 유실되지 않는다.")
    void concurrentFinalAggregation() throws Exception {
        var owner = users.save(TestFixtures.user(UUID.randomUUID() + "@example.test"));
        var drafts = new FakeLlmClient().extractCards(new FetchedContent(Platform.YOUTUBE,
                "https://youtu.be/abcDEF12345", null, null)).cards();
        try (var pool = Executors.newFixedThreadPool(2)) {
            for (int round = 0; round < 6; round++) {
                var receipt = service.createSource(owner.getUserId(), new SourceCreateRequest(List.of(
                        "https://youtu.be/abcDEF12345", "https://youtu.be/abcDEF12346")));
                var ids = state.claim(2).work();
                var ready = new CountDownLatch(2);
                var start = new CountDownLatch(1);
                boolean partial = round % 2 == 0;
                Future<?> left = pool.submit(() -> { await(ready, start); complete(ids.getFirst(), drafts); });
                Future<?> right = pool.submit(() -> {
                    await(ready, start);
                    if (partial) { state.fail(ids.getLast().linkId(), ids.getLast().attempt(), ErrorCode.SOURCE_FETCH_FAILED); }
                    else { complete(ids.getLast(), drafts); }
                });
                assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
                start.countDown();
                left.get(10, TimeUnit.SECONDS);
                right.get(10, TimeUnit.SECONDS);
                var result = service.getSource(owner.getUserId(), receipt.sourceId());
                assertThat(result.status()).isEqualTo(AnalysisStatus.DONE);
                assertThat(result.title()).isEqualTo("후쿠오카 여행");
                assertThat(result.sourceLinks()).allMatch(link -> link.status() == AnalysisStatus.DONE || link.status() == AnalysisStatus.FAILED);
                assertThat(result.sourceLinks().stream().filter(link -> link.status() == AnalysisStatus.DONE).count()).isEqualTo(partial ? 1 : 2);
            }
        }
    }

    @Test
    @DisplayName("MySQL에서 동시에 집는 두 작업자는 SKIP LOCKED로 같은 링크를 집지 않는다.")
    void concurrentClaimsSkipLockedRows() throws Exception {
        // given
        var owner = users.save(TestFixtures.user(UUID.randomUUID() + "@example.test"));
        service.createSource(owner.getUserId(), new SourceCreateRequest(List.of(
                "https://youtu.be/abcDEF12345", "https://youtu.be/abcDEF12346", "https://youtu.be/abcDEF12347",
                "https://youtu.be/abcDEF12348")));
        try (var pool = Executors.newFixedThreadPool(2)) {
            var ready = new CountDownLatch(2);
            var start = new CountDownLatch(1);
            // when
            Future<List<AnalysisStateService.Work>> a = pool.submit(() -> { await(ready, start); return state.claim(2).work(); });
            Future<List<AnalysisStateService.Work>> b = pool.submit(() -> { await(ready, start); return state.claim(2).work(); });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            var picked = new java.util.ArrayList<Long>();
            a.get(10, TimeUnit.SECONDS).forEach(work -> picked.add(work.linkId()));
            b.get(10, TimeUnit.SECONDS).forEach(work -> picked.add(work.linkId()));
            // then: 겹치지 않고 모두 첫 시도예요
            assertThat(picked).doesNotHaveDuplicates().hasSize(4);
        }
    }

    private void complete(AnalysisStateService.Work work, List<com.reeltrip.infra.ai.PlaceDraft> drafts) {
        state.complete(work.linkId(), work.attempt(), drafts);
    }

    private static void await(CountDownLatch ready, CountDownLatch start) {
        ready.countDown();
        try { if (!start.await(5, TimeUnit.SECONDS)) { throw new IllegalStateException("start timeout"); } }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
    }
}
