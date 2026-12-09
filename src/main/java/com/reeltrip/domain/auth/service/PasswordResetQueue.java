package com.reeltrip.domain.auth.service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import com.reeltrip.domain.auth.entity.PasswordResetRequest;
import com.reeltrip.domain.auth.repository.PasswordResetRequestRepository;

/** password_reset_request 테이블을 큐로 다뤄요. 트랜잭션은 모두 짧고, SMTP는 이 밖에서 보내요. */
@Service
public class PasswordResetQueue {
    static final Duration MAX_AGE = Duration.ofMinutes(30);
    static final int MAX_ATTEMPTS = 3;
    private static final Duration RETENTION = Duration.ofDays(1);
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final List<Duration> RETRY_DELAYS = List.of(Duration.ofSeconds(30), Duration.ofMinutes(2));
    private final PasswordResetRequestRepository requests;
    private final Clock clock;

    public PasswordResetQueue(PasswordResetRequestRepository requests, Clock clock) {
        this.requests = requests; this.clock = clock;
    }

    /** 회원을 조회하지 않고 INSERT 한 번만 해요. 가입 여부가 응답 시간에 드러나지 않아요. */
    @Transactional
    public void accept(String email) {
        requests.save(PasswordResetRequest.accept(email, LocalDateTime.now(clock)));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public List<Job> claim(int limit) {
        LocalDateTime now = LocalDateTime.now(clock);
        return requests.findReadyForUpdateSkipLocked(now, now.minus(MAX_AGE), limit).stream()
                .map(request -> new Job(request.getPasswordResetRequestId(), request.getEmail(), request.startAttempt(now.plus(LEASE))))
                .toList();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void finish(Long id, int attempt) {
        current(id, attempt).ifPresent(request -> request.finish(PasswordResetRequest.Status.DONE, LocalDateTime.now(clock)));
    }

    /** 발송 실패예요. 시도가 남았으면 뒤로 미루고, 다 썼으면 이메일 원문을 지우고 끝내요. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void retry(Long id, int attempt) {
        current(id, attempt).ifPresent(request -> {
            LocalDateTime now = LocalDateTime.now(clock);
            if (request.getAttempts() >= MAX_ATTEMPTS) { request.finish(PasswordResetRequest.Status.FAILED, now); }
            else { request.retryAt(now.plus(RETRY_DELAYS.get(Math.min(request.getAttempts(), RETRY_DELAYS.size()) - 1))); }
        });
    }

    /** 접수 30분이 지난 미처리 요청을 만료시키고, 접수 후 하루가 지난 완료·실패·만료 행을 지워요. */
    @Transactional
    public int expire() {
        LocalDateTime now = LocalDateTime.now(clock);
        int expired = requests.expireOlderThan(now.minus(MAX_AGE), now);
        requests.deleteFinishedOlderThan(now.minus(RETENTION));
        return expired;
    }

    // 임대가 끝나 다른 작업자가 다시 집었으면 시도 번호가 달라요. 늦게 끝난 이전 시도는 기록하지 않아요.
    private java.util.Optional<PasswordResetRequest> current(Long id, int attempt) {
        return requests.findById(id).filter(request -> request.getStatus() == PasswordResetRequest.Status.PENDING
                && request.getAttempts() == attempt);
    }

    public record Job(Long id, String email, int attempt) {
        @Override public String toString() { return "Job[id=" + id + ", attempt=" + attempt + "]"; }
    }
}
