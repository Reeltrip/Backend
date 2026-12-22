package com.reeltrip.domain.auth.entity;

import java.time.LocalDateTime;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/**
 * 비밀번호 재설정 메일 요청 하나. 200을 주기 전에 저장해서 재시작해도 잃지 않아요.
 * 가입 여부와 관계없이 같은 모양으로 저장하고, 회원 확인·발송은 작업자가 해요.
 */
@Entity
@Table(name = "password_reset_request",
        indexes = @Index(name = "idx_password_reset_request_queue", columnList = "status, requested_at"))
public class PasswordResetRequest {

    public enum Status { PENDING, DONE, FAILED, EXPIRED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "password_reset_request_id")
    private Long passwordResetRequestId;

    @Column(name = "email", length = 255)
    private String email;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "lease_until")
    private LocalDateTime leaseUntil;

    @Column(name = "next_attempt_at")
    private LocalDateTime nextAttemptAt;

    @Column(name = "requested_at", nullable = false, updatable = false)
    private LocalDateTime requestedAt;

    @Column(name = "processed_at")
    private LocalDateTime processedAt;

    protected PasswordResetRequest() { }

    public static PasswordResetRequest accept(String email, LocalDateTime now) {
        PasswordResetRequest result = new PasswordResetRequest();
        result.email = Objects.requireNonNull(email);
        result.status = Status.PENDING;
        result.requestedAt = Objects.requireNonNull(now);
        return result;
    }

    public int startAttempt(LocalDateTime leaseUntil) {
        if (status != Status.PENDING) {
            throw new IllegalStateException("대기 중인 요청만 처리할 수 있어요.");
        }
        attempts++;
        this.leaseUntil = leaseUntil;
        nextAttemptAt = null;
        return attempts;
    }

    public void retryAt(LocalDateTime nextAttemptAt) {
        leaseUntil = null;
        this.nextAttemptAt = nextAttemptAt;
    }

    /** 끝낸 요청은 이메일 원문을 바로 지워요. */
    public void finish(Status result, LocalDateTime now) {
        if (result == Status.PENDING) {
            throw new IllegalArgumentException("끝낸 상태가 필요해요.");
        }
        status = result;
        email = null;
        leaseUntil = null;
        nextAttemptAt = null;
        processedAt = now;
    }

    public Long getPasswordResetRequestId() { return passwordResetRequestId; }
    public String getEmail() { return email; }
    public Status getStatus() { return status; }
    public int getAttempts() { return attempts; }
    public LocalDateTime getLeaseUntil() { return leaseUntil; }
    public LocalDateTime getRequestedAt() { return requestedAt; }
    public LocalDateTime getProcessedAt() { return processedAt; }
}
