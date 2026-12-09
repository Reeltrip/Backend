package com.reeltrip.domain.auth.service;

import java.time.Duration;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;

/**
 * 재설정 메일 작업자. 스레드 하나로 한 통씩 보내요(DB 연결 풀 3개 중 하나만 잠깐 써요).
 * 접수 직후 깨우기로 바로 보내고, 30초 폴링은 놓친 요청을 줍고 30분 지난 요청을 정리해요.
 */
@Component
public class PasswordResetWorker {
    private static final Logger log = LoggerFactory.getLogger(PasswordResetWorker.class);
    private final PasswordResetQueue queue;
    private final PasswordResetService service;
    private final Duration pollInterval;
    private final ScheduledThreadPoolExecutor scheduler =
            new ScheduledThreadPoolExecutor(1, Thread.ofPlatform().daemon().name("password-reset-", 0).factory());

    public PasswordResetWorker(PasswordResetQueue queue, PasswordResetService service,
            @Value("${app.auth.password-reset.poll-interval:PT30S}") Duration pollInterval) {
        this.queue = queue; this.service = service; this.pollInterval = pollInterval;
    }

    @PostConstruct
    public void start() {
        scheduler.scheduleWithFixedDelay(this::pollQuietly, 0, pollInterval.toMillis(), TimeUnit.MILLISECONDS);
    }

    public void wake() {
        try { scheduler.execute(this::pollQuietly); }
        catch (RejectedExecutionException stopped) { /* 종료 중이면 다음 서버가 보내요. */ }
    }

    /** 30분 지난 요청을 정리하고 남은 요청을 차례로 보내요. 테스트는 이 메서드를 직접 불러요. */
    public synchronized void poll() {
        queue.expire();
        for (var jobs = queue.claim(1); !jobs.isEmpty() && !scheduler.isShutdown(); jobs = queue.claim(1)) {
            send(jobs.getFirst());
        }
    }

    private void send(PasswordResetQueue.Job job) {
        try {
            service.request(job.email());
            queue.finish(job.id(), job.attempt());
        } catch (RuntimeException error) {
            // 예외 본문·수신 주소·링크는 남기지 않아요.
            log.warn("재설정 메일 작업 실패: requestId={}, attempt={}, type={}", job.id(), job.attempt(), error.getClass().getSimpleName());
            queue.retry(job.id(), job.attempt());
        }
    }

    private void pollQuietly() {
        try { poll(); }
        catch (RuntimeException error) { log.warn("재설정 메일 큐를 읽지 못했어요: type={}", error.getClass().getSimpleName()); }
    }

    @PreDestroy
    public void shutdown() {
        // SMTP 한 통은 5초 제한이라 기다려요. 그래도 끝나지 않으면 임대(2분)가 끝난 뒤 다른 서버가 다시 보내요.
        scheduler.shutdown();
        try { scheduler.awaitTermination(5, TimeUnit.SECONDS); }
        catch (InterruptedException error) { Thread.currentThread().interrupt(); }
        scheduler.shutdownNow();
    }
}
