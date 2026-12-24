package com.reeltrip.domain.source.service;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.reeltrip.global.exception.ErrorCode;
import com.reeltrip.infra.ai.LlmClient;
import com.reeltrip.infra.fetcher.SourceContentFetcher;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;

/**
 * source_link 테이블을 큐로 쓰는 분석 작업자. 접수 직후 깨우기(wake)로 바로 집고, 30초 폴링은 놓친 작업을 줍는 용도예요.
 * 작업이 DB에 있어서 재배포·재시작 뒤에도 이어서 처리하고, 인스턴스가 여러 개여도 SKIP LOCKED로 같은 링크를 두 번 집지 않아요.
 */
@Component
@ConditionalOnProperty(name="app.analysis.enabled",havingValue="true",matchIfMissing=true)
public class SourceAnalysisRunner {
    private static final Logger log=LoggerFactory.getLogger(SourceAnalysisRunner.class);
    private final AnalysisStateService state;
    private final SourceContentFetcher fetcher;
    private final LlmClient llm;
    private final PlaceEnrichmentService enrichment;
    private final Duration timeout;
    private final Duration pollInterval;
    private final Semaphore slots;
    private final ExecutorService workers;
    private final ConcurrentHashMap<Long,Running> jobs=new ConcurrentHashMap<>();
    // 폴링과 기한 타이머를 한 스레드에서 돌려요. 폴링이 동시에 두 번 돌지 않아요.
    private final ScheduledThreadPoolExecutor scheduler=new ScheduledThreadPoolExecutor(1,Thread.ofPlatform().daemon().name("analysis-queue-",0).factory());
    private volatile boolean isStopping;

    public SourceAnalysisRunner(AnalysisStateService state,SourceContentFetcher fetcher,LlmClient llm,PlaceEnrichmentService enrichment,
            @Value("${app.analysis.concurrency:2}") int concurrency,@Value("${app.analysis.link-timeout:PT90S}") Duration timeout,
            @Value("${app.analysis.poll-interval:PT30S}") Duration pollInterval) {
        if(timeout.toMillis()<1 || timeout.compareTo(Duration.ofSeconds(90))>0) { throw new IllegalArgumentException("분석 기한은 90초 이하여야 해요."); }
        // DB 연결 풀이 작아서(3개) 분석 동시 실행은 1~4개로 제한해요. 외부 호출 중에는 연결을 잡지 않아요.
        if(concurrency<1 || concurrency>4) { throw new IllegalArgumentException("분석 동시 실행은 1~4개여야 해요."); }
        this.state=state; this.fetcher=fetcher; this.llm=llm; this.enrichment=enrichment; this.timeout=timeout; this.pollInterval=pollInterval;
        slots=new Semaphore(concurrency);
        workers=Executors.newFixedThreadPool(concurrency,Thread.ofPlatform().name("analysis-",0).factory());
        scheduler.setRemoveOnCancelPolicy(true);
    }

    @PostConstruct
    public void start() {
        scheduler.scheduleWithFixedDelay(this::pollQuietly,0,pollInterval.toMillis(),TimeUnit.MILLISECONDS);
    }

    /** 접수 커밋 직후·작업 하나가 끝난 직후 불러요. 폴링 간격을 기다리지 않고 바로 집어요. */
    public void wake() {
        try { scheduler.execute(this::pollQuietly); }
        catch(RejectedExecutionException stopped) { /* 종료 중이면 다음 서버가 집어요. */ }
    }

    /** 빈 자리만큼 집어서 실행해요. 테스트는 이 메서드를 직접 불러요. */
    public synchronized void poll() {
        if(isStopping) { return; }
        int free=slots.availablePermits();
        if(free<1) { return; }
        var claimed=state.claim(free);
        for(Long id:claimed.abandoned()) { state.fail(id,ErrorCode.SOURCE_ANALYSIS_TIMEOUT); }
        for(var work:claimed.work()) { dispatch(work); }
    }

    private void pollQuietly() {
        try { poll(); }
        catch(RuntimeException e) { log.warn("분석 큐를 읽지 못했어요: type={}",e.getClass().getSimpleName()); }
    }

    private void dispatch(AnalysisStateService.Work work) {
        Long id=work.linkId();
        if(!slots.tryAcquire()) {
            // 빈 자리만큼만 집어서 생기지 않아야 해요. 생기면 바로 대기로 돌려 다른 작업자가 집게 해요.
            state.release(id,work.attempt());
            return;
        }
        FutureTask<Void> job=new FutureTask<>(()->{ analyze(work); return null; });
        var running=new Running(work,job);
        jobs.put(id,running);
        var expiry=scheduler.schedule(()->{
            // 기한 초과는 재시도 대상이에요. 먼저 DB에 기록한 뒤 끊어서, 끊긴 작업의 기록은 시도 번호 검사로 무시돼요.
            try { state.retry(id,work.attempt(),ErrorCode.SOURCE_ANALYSIS_TIMEOUT); }
            catch(RuntimeException e) { log.warn("분석 기한 기록 실패: sourceLinkId={}, type={}",id,e.getClass().getSimpleName()); }
            finally { job.cancel(true); }
        },timeout.toMillis(),TimeUnit.MILLISECONDS);
        try {
            workers.execute(()->{
                try {
                    job.run();
                    // 시작 전에 취소된 작업은 analyze가 돌지 않아요. 종료 중이면 여기서 내려놓아요.
                    if(isStopping) { Thread.interrupted(); state.release(id,work.attempt()); }
                } finally { expiry.cancel(false); jobs.remove(id,running); slots.release(); }
                if(!isStopping) { wake(); }
            });
        } catch(RejectedExecutionException rejected) {
            expiry.cancel(false); jobs.remove(id,running); slots.release();
            state.release(id,work.attempt());
        }
    }

    private void analyze(AnalysisStateService.Work work) {
        Long id=work.linkId();
        try {
            state.markStarted(id);
            var content=fetcher.fetch(work.url());
            var result=llm.extractCards(content);
            if(result.cards().isEmpty()) {
                // 캡션·본문 원문은 남기지 않고 길이와 사진 유무만 남겨요(AI_NO_PLACE_FOUND 원인 추적용).
                log.warn("카드 0장: sourceLinkId={}, attempt={}, platform={}, textLength={}, hasImage={}, hasCity={}",
                        id,work.attempt(),content.platform(),content.text()==null?0:content.text().length(),
                        content.image()!=null,result.city()!=null);
            }
            state.complete(id,work.attempt(),enrichment.enrich(id,content,result));
        } catch(Exception e) {
            // 끊긴 스레드는 DB 연결을 빌릴 때 실패할 수 있어 인터럽트 표시를 지운 뒤 기록해요.
            Thread.interrupted();
            if(isStopping) {
                // 재배포 SIGTERM으로 끊긴 작업은 실패가 아니에요. 대기로 돌려 다음 서버가 이어서 해요.
                log.info("서버 종료로 분석을 내려놓아요: sourceLinkId={}, attempt={}",id,work.attempt());
                state.release(id,work.attempt());
                return;
            }
            var failure=AnalysisFailure.of(e);
            log.warn("링크 분석 실패: sourceLinkId={}, attempt={}, code={}, retry={}, type={}, cause={}, reason={}",
                    id,work.attempt(),failure.code().name(),failure.isRetryable(),e.getClass().getSimpleName(),
                    rootCause(e).getClass().getSimpleName(),reason(e));
            if(failure.isRetryable()) { state.retry(id,work.attempt(),failure.code()); }
            else { state.fail(id,work.attempt(),failure.code()); }
        }
    }

    private static Throwable rootCause(Throwable error) {
        Throwable cause=error;
        while(cause.getCause()!=null && cause.getCause()!=cause) { cause=cause.getCause(); }
        return cause;
    }

    /**
     * 수집기가 던진 IOException 문구만 남겨요("공개 캡션이 없어요." 같은 우리 문구, 소켓 오류).
     * Gemini 응답 예외는 본문에 요청 내용이 섞일 수 있어 문구를 남기지 않아요.
     */
    static String reason(Throwable error) {
        for(Throwable cause=error; cause!=null; cause=cause.getCause()) {
            if(cause instanceof RestClientException) { return null; }
            if(cause instanceof IOException && cause.getMessage()!=null) {
                String message=cause.getMessage().strip();
                return message.length()<=120?message:message.substring(0,120);
            }
            if(cause.getCause()==cause) { break; }
        }
        return null;
    }

    @PreDestroy public void shutdown() {
        isStopping=true;
        scheduler.shutdownNow();
        jobs.values().forEach(running->running.job().cancel(true));
        workers.shutdown();
        try { workers.awaitTermination(5,TimeUnit.SECONDS); }
        catch(InterruptedException e) { Thread.currentThread().interrupt(); }
        // 인터럽트에 반응하지 않고 남은 작업도 대기로 돌려요. 이미 끝났거나 내려놓은 링크는 시도 번호 검사로 그대로예요.
        for(var running:jobs.values()) {
            try { state.release(running.work().linkId(),running.work().attempt()); }
            catch(RuntimeException e) { log.warn("분석 내려놓기 실패: sourceLinkId={}",running.work().linkId()); }
        }
        jobs.clear();
        workers.shutdownNow();
    }

    private record Running(AnalysisStateService.Work work,FutureTask<Void> job) { }
}
