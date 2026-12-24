package com.reeltrip.domain.source;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.time.*;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.HttpServerErrorException;
import com.reeltrip.domain.source.entity.*;
import com.reeltrip.domain.source.repository.*;
import com.reeltrip.domain.source.service.*;
import com.reeltrip.domain.user.repository.UserRepository;
import com.reeltrip.domain.place.repository.PlaceRepository;
import com.reeltrip.global.exception.BusinessException;
import com.reeltrip.global.exception.ErrorCode;
import com.reeltrip.infra.ai.*;
import com.reeltrip.infra.fetcher.*;
import com.reeltrip.infra.map.PlacesClient;
import com.reeltrip.support.TestFixtures;

@SpringBootTest
class SourceAnalysisTest {
    @Autowired AnalysisStateService state;
    @Autowired SourceRepository sources;
    @Autowired SourceLinkRepository links;
    @Autowired UserRepository users;
    @Autowired PlaceRepository places;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @MockitoBean Clock clock;
    private final Instant now=Instant.parse("2026-11-14T03:00:00Z");
    private final FetchedContent content=new FetchedContent(Platform.YOUTUBE,"https://youtu.be/abcDEF12345",null,null);

    @BeforeEach void time() {
        at(now);
        // 같은 H2를 쓰는 다른 테스트가 남긴 대기 링크를 큐에서 빼요. 이 테스트는 큐 전체에서 집어요.
        jdbc.update("update source_link set status='FAILED' where status in ('PENDING','ANALYZING')");
    }

    @Test @DisplayName("일부 링크만 성공해도 초안·시점을 보존하고 전체를 완료하며 카드 저장은 하지 않는다.")
    void aggregatesPartialSuccessAndIgnoresLateCompletion() {
        // given
        var source=create(2); long count=places.count();
        var work=state.claim(2).work();
        var drafts=new PlaceEnrichmentService(mock(PlacesClient.class),mock(com.reeltrip.infra.map.PlaceDetailsClient.class),false)
                .enrich(work.get(0).linkId(),content,new FakeLlmClient().extractCards(content));
        // when
        state.complete(work.get(0).linkId(),work.get(0).attempt(),drafts);
        state.fail(work.get(1).linkId(),work.get(1).attempt(),ErrorCode.SOURCE_FETCH_FAILED);
        state.complete(work.get(1).linkId(),work.get(1).attempt(),drafts);
        // then
        var done=sources.findById(source.getSourceId()).orElseThrow();
        assertThat(done.getStatus()).isEqualTo(AnalysisStatus.DONE); assertThat(done.getTitle()).isEqualTo("후쿠오카 여행");
        assertThat(children(source).getFirst().getDraftJson()).contains("\"sourceTimestampSec\":42", "\"address\":null");
        assertThat(children(source).get(1).getStatus()).isEqualTo(AnalysisStatus.FAILED);
        assertThat(places.count()).isEqualTo(count);
    }

    @Test @DisplayName("모든 링크가 실패하면 전체가 실패하고 접수 날짜를 제목으로 쓴다.")
    void allFailuresFinishSource() {
        // given
        var source=create(2);
        // when
        for(var link:children(source)) { state.fail(link.getSourceLinkId(),ErrorCode.SOURCE_FETCH_FAILED); }
        // then
        var failed=sources.findById(source.getSourceId()).orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(AnalysisStatus.FAILED); assertThat(failed.getTitle()).isEqualTo("2026-11-14 수집");
    }

    @Test @DisplayName("상세 조회는 작업자가 다시 집을 링크를 실패로 바꾸지 않고, 접수 30분이 지난 링크만 끝낸다.")
    void recoverLeavesQueuedWorkToWorker() {
        // given: 하나는 분석 중(임대 끝남), 하나는 대기
        var source=create(2); state.claim(1);
        Long owner=source.getUser().getUserId();
        // when: 예전 기준(3분)을 넘겨도
        at(now.plusSeconds(181));
        state.recover(source.getSourceId(),owner);
        // then
        assertThat(children(source)).extracting(SourceLink::getStatus).containsExactly(AnalysisStatus.ANALYZING,AnalysisStatus.PENDING);
        at(now.plus(Duration.ofMinutes(30)));
        state.recover(source.getSourceId(),owner);
        assertThat(children(source)).extracting(SourceLink::getFailCode).containsOnly("SOURCE_ANALYSIS_TIMEOUT");
        assertThat(sources.findById(source.getSourceId()).orElseThrow().getStatus()).isEqualTo(AnalysisStatus.FAILED);
    }

    @Test @DisplayName("임대가 끝난 분석 중 링크는 다른 작업자가 다시 집고, 늦게 끝난 이전 시도는 결과를 바꾸지 못한다.")
    void reclaimsExpiredLease() {
        // given: 작업자가 집은 뒤 죽었어요(임대 2분)
        var source=create(1);
        var first=state.claim(1).work().getFirst();
        // when / then
        at(now.plusSeconds(119));
        assertThat(state.claim(1).work()).isEmpty();
        at(now.plusSeconds(120));
        var second=state.claim(1).work().getFirst();
        assertThat(second.linkId()).isEqualTo(first.linkId()); assertThat(second.attempt()).isEqualTo(2);
        state.fail(first.linkId(),first.attempt(),ErrorCode.SOURCE_FETCH_FAILED);
        assertThat(children(source).getFirst().getStatus()).isEqualTo(AnalysisStatus.ANALYZING);
        state.complete(second.linkId(),second.attempt(),new FakeLlmClient().extractCards(content).cards());
        assertThat(children(source).getFirst().getStatus()).isEqualTo(AnalysisStatus.DONE);
    }

    @Test @DisplayName("006 적용 뒤 이전 버전 서버가 분석을 시작한(임대 없는) 링크는 마지막 갱신 3분 뒤에만 다시 집는다.")
    void legacyAnalyzingWaitsThreeMinutes() {
        at(now.minusSeconds(60));
        var source = create(1);
        Long id = children(source).getFirst().getSourceLinkId();
        jdbc.update("update source_link set status = 'ANALYZING' where source_link_id = ?", id);

        at(now);
        assertThat(state.claim(1).work()).isEmpty();

        at(now.plusSeconds(180));
        var work = state.claim(1).work();
        assertThat(work).extracting(AnalysisStateService.Work::linkId).containsExactly(id);
        assertThat(work.getFirst().attempt()).isEqualTo(1);
    }

    @Test @DisplayName("시도 3번을 모두 쓴 채 작업자가 사라지면 다시 분석하지 않고 시간 초과로 끝낸다.")
    void abandonsAfterMaxAttempts() {
        // given
        var source=create(1);
        for(int attempt=1;attempt<=3;attempt++) {
            at(now.plus(Duration.ofMinutes(2L*(attempt-1))));
            assertThat(state.claim(1).work().getFirst().attempt()).isEqualTo(attempt);
        }
        // when
        at(now.plus(Duration.ofMinutes(6)));
        var claimed=state.claim(1);
        // then
        assertThat(claimed.work()).isEmpty();
        assertThat(claimed.abandoned()).containsExactly(children(source).getFirst().getSourceLinkId());
        state.fail(claimed.abandoned().getFirst(),ErrorCode.SOURCE_ANALYSIS_TIMEOUT);
        assertThat(children(source).getFirst().getFailCode()).isEqualTo("SOURCE_ANALYSIS_TIMEOUT");
    }

    @Test @DisplayName("잠깐의 실패는 30초·2분 뒤에 다시 시도하고 세 번째도 실패하면 그 이유로 확정한다.")
    void retriesWithBackoffThenFails() {
        // given
        var source=create(1);
        var work=state.claim(1).work().getFirst();
        // when / then: 1번째 실패 → 30초 뒤
        state.retry(work.linkId(),work.attempt(),ErrorCode.AI_EXTRACTION_FAILED);
        var link=children(source).getFirst();
        assertThat(link.getStatus()).isEqualTo(AnalysisStatus.PENDING); assertThat(link.getFailCode()).isNull();
        at(now.plusSeconds(29)); assertThat(state.claim(1).work()).isEmpty();
        at(now.plusSeconds(30)); work=state.claim(1).work().getFirst(); assertThat(work.attempt()).isEqualTo(2);
        // 2번째 실패 → 2분 뒤
        state.retry(work.linkId(),work.attempt(),ErrorCode.AI_EXTRACTION_FAILED);
        at(now.plusSeconds(30+119)); assertThat(state.claim(1).work()).isEmpty();
        at(now.plusSeconds(30+120)); work=state.claim(1).work().getFirst(); assertThat(work.attempt()).isEqualTo(3);
        // 3번째 실패 → 확정
        state.retry(work.linkId(),work.attempt(),ErrorCode.AI_EXTRACTION_FAILED);
        assertThat(children(source).getFirst().getStatus()).isEqualTo(AnalysisStatus.FAILED);
        assertThat(children(source).getFirst().getFailCode()).isEqualTo("AI_EXTRACTION_FAILED");
    }

    @Test @DisplayName("다른 작업자가 잠근 링크는 기다리지 않고 건너뛰며, 잠금이 풀린 뒤 남은 링크를 한 번씩만 집는다.")
    void claimSkipsLockedRows() throws Exception {
        // given: 다른 작업자가 첫 링크를 잠근 채 커밋 전이에요
        // H2 2.3은 보조 인덱스로 훑을 때 SKIP LOCKED + LIMIT이 잠기지 않은 행까지 빈 결과로 돌려줘요(H2 한계).
        // 그래서 여기서는 "기다리지 않음·잠긴 행 제외·중복 없음"만 보고, 동시 작업자 분배는 AnalysisMySqlTest에서 확인해요.
        var source=create(3); var ids=children(source).stream().map(SourceLink::getSourceLinkId).toList();
        var locked=new CountDownLatch(1); var release=new CountDownLatch(1);
        try(var pool=Executors.newSingleThreadExecutor()) {
            Future<?> holder=pool.submit(()->new TransactionTemplate(transactions).executeWithoutResult(status->{
                assertThat(links.findReadyForUpdateSkipLocked(LocalDateTime.of(2026,11,14,12,0),1)).extracting(SourceLink::getSourceLinkId).containsExactly(ids.get(0));
                locked.countDown();
                try { release.await(5,TimeUnit.SECONDS); } catch(InterruptedException e) { Thread.currentThread().interrupt(); }
            }));
            assertThat(locked.await(5,TimeUnit.SECONDS)).isTrue();
            // when
            long started=System.nanoTime();
            var whileLocked=state.claim(3).work();
            var waited=Duration.ofNanos(System.nanoTime()-started);
            release.countDown(); holder.get(10,TimeUnit.SECONDS);
            var afterRelease=state.claim(3).work();
            // then
            assertThat(waited).isLessThan(Duration.ofSeconds(1));
            assertThat(whileLocked).extracting(AnalysisStateService.Work::linkId).doesNotContain(ids.get(0));
            var all=new java.util.ArrayList<Long>();
            whileLocked.forEach(work->all.add(work.linkId())); afterRelease.forEach(work->all.add(work.linkId()));
            assertThat(all).containsExactlyInAnyOrderElementsOf(ids);
            assertThat(state.claim(3).work()).isEmpty();
        }
    }

    @Test @DisplayName("다시 해도 같은 실패(비공개·지원하지 않는 링크)는 바로 확정하고, Gemini 503은 대기로 돌린다.")
    void runnerClassifiesFailures() throws Exception {
        // given
        var source=create(2); var urls=children(source).stream().map(SourceLink::getUrl).toList();
        var fetcher=mock(SourceContentFetcher.class);
        when(fetcher.fetch(urls.get(0))).thenThrow(new BusinessException(ErrorCode.SOURCE_FETCH_FAILED));
        when(fetcher.fetch(urls.get(1))).thenReturn(content);
        LlmClient unavailable=input->{ throw new BusinessException(ErrorCode.AI_EXTRACTION_FAILED,
                HttpServerErrorException.create(HttpStatus.SERVICE_UNAVAILABLE,"unavailable",null,null,null)); };
        var runner=runner(fetcher,unavailable,Duration.ofSeconds(90));
        try {
            // when
            runner.poll();
            awaitUntil(()->children(source).stream().noneMatch(link->link.getStatus()==AnalysisStatus.ANALYZING));
            // then
            var result=children(source);
            assertThat(result.get(0).getStatus()).isEqualTo(AnalysisStatus.FAILED);
            assertThat(result.get(0).getFailCode()).isEqualTo("SOURCE_FETCH_FAILED"); assertThat(result.get(0).getAttempts()).isEqualTo(1);
            assertThat(result.get(1).getStatus()).isEqualTo(AnalysisStatus.PENDING);
            assertThat(result.get(1).getNextAttemptAt()).isEqualTo(LocalDateTime.of(2026,11,14,12,0,30));
        } finally { runner.shutdown(); }
    }

    @Test @DisplayName("Gemini가 정상으로 답했지만 카드가 0장이면 장소 이름 없음으로 바로 실패하고 다시 시도하지 않는다.")
    void noCardsFailsAsNoPlaceFound() throws Exception {
        // given: 캡션에 가게 이름이 없는 인스타 릴스
        var source=create(1); var fetcher=mock(SourceContentFetcher.class);
        when(fetcher.fetch(anyString())).thenReturn(new FetchedContent(Platform.INSTAGRAM,"https://www.instagram.com/reel/Trip_123/","원두사냥 #오사카여행",null));
        LlmClient empty=input->new ExtractionResult("오사카",List.of());
        var runner=runner(fetcher,empty,Duration.ofSeconds(90));
        try {
            // when
            runner.poll();
            awaitUntil(()->children(source).getFirst().getStatus()==AnalysisStatus.FAILED);
            // then
            var link=children(source).getFirst();
            assertThat(link.getFailCode()).isEqualTo("AI_NO_PLACE_FOUND"); assertThat(link.getAttempts()).isEqualTo(1);
            assertThat(link.getNextAttemptAt()).isNull();
            assertThat(sources.findById(source.getSourceId()).orElseThrow().getStatus()).isEqualTo(AnalysisStatus.FAILED);
        } finally { runner.shutdown(); }
    }

    @Test @DisplayName("링크 기한이 지나면 작업을 끊고 다시 시도할 대기로 돌리며 뒤늦은 성공이 덮지 못한다.")
    void timeoutReturnsToQueue() throws Exception {
        // given
        var source=create(1); var fetcher=mock(SourceContentFetcher.class); when(fetcher.fetch(anyString())).thenReturn(content);
        var entered=new CountDownLatch(1);
        LlmClient blocking=input->{ entered.countDown(); try { new CountDownLatch(1).await(5,TimeUnit.SECONDS); }
            catch(InterruptedException e) { Thread.currentThread().interrupt(); } return new FakeLlmClient().extractCards(input); };
        var runner=runner(fetcher,blocking,Duration.ofSeconds(1));
        try {
            // when
            runner.poll(); assertThat(entered.await(2,TimeUnit.SECONDS)).isTrue();
            awaitUntil(()->children(source).getFirst().getStatus()==AnalysisStatus.PENDING);
            Thread.sleep(200);
            // then
            var link=children(source).getFirst();
            assertThat(link.getStatus()).isEqualTo(AnalysisStatus.PENDING); assertThat(link.getAttempts()).isEqualTo(1);
            assertThat(link.getDraftJson()).isNull(); assertThat(link.getNextAttemptAt()).isEqualTo(LocalDateTime.of(2026,11,14,12,0,30));
        } finally { runner.shutdown(); }
    }

    @Test @DisplayName("정상 종료(재배포)로 끊긴 분석은 실패가 아니라 대기로 돌아가고 다음 작업자가 이어서 끝낸다.")
    void shutdownReleasesLease() throws Exception {
        // given
        var source=create(1); var fetcher=mock(SourceContentFetcher.class); when(fetcher.fetch(anyString())).thenReturn(content);
        var entered=new CountDownLatch(1);
        LlmClient blocking=input->{ entered.countDown(); try { new CountDownLatch(1).await(10,TimeUnit.SECONDS); }
            catch(InterruptedException e) { throw new BusinessException(ErrorCode.AI_EXTRACTION_FAILED,new java.io.InterruptedIOException()); }
            return new FakeLlmClient().extractCards(input); };
        var old=runner(fetcher,blocking,Duration.ofSeconds(90));
        old.poll(); assertThat(entered.await(2,TimeUnit.SECONDS)).isTrue();
        // when
        old.shutdown();
        // then
        var link=children(source).getFirst();
        assertThat(link.getStatus()).isEqualTo(AnalysisStatus.PENDING); assertThat(link.getAttempts()).isEqualTo(1);
        assertThat(link.getLeaseUntil()).isNull(); assertThat(link.getFailCode()).isNull();
        var next=runner(fetcher,new FakeLlmClient(),Duration.ofSeconds(90));
        try {
            next.poll();
            awaitUntil(()->children(source).getFirst().getStatus()==AnalysisStatus.DONE);
            assertThat(children(source).getFirst().getAttempts()).isEqualTo(2);
            assertThat(sources.findById(source.getSourceId()).orElseThrow().getStatus()).isEqualTo(AnalysisStatus.DONE);
        } finally { next.shutdown(); }
    }

    private SourceAnalysisRunner runner(SourceContentFetcher fetcher,LlmClient llm,Duration timeout) {
        return new SourceAnalysisRunner(state,fetcher,llm,new PlaceEnrichmentService(mock(PlacesClient.class),mock(com.reeltrip.infra.map.PlaceDetailsClient.class),false),2,timeout,Duration.ofHours(1));
    }
    private void at(Instant instant) { when(clock.instant()).thenReturn(instant); when(clock.getZone()).thenReturn(ZoneId.of("Asia/Seoul")); }
    private static void awaitUntil(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long end=System.nanoTime()+Duration.ofSeconds(5).toNanos();
        while(!condition.getAsBoolean()) {
            if(System.nanoTime()>end) { throw new AssertionError("기다리는 상태가 되지 않았어요."); }
            Thread.sleep(20);
        }
    }
    private Source create(int count) {
        var owner=users.save(TestFixtures.user(UUID.randomUUID()+"@example.test"));
        var source=sources.save(Source.create(owner));
        for(int i=0;i<count;i++) { links.save(SourceLink.create(source,content.url()+"?item="+i,Platform.YOUTUBE)); }
        return source;
    }
    private List<SourceLink> children(Source source) { return links.findAllBySource_SourceIdOrderBySourceLinkIdAsc(source.getSourceId()); }
}
