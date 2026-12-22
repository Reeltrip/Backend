// BE 2가 뼈대로 먼저 만듦 (2026-11-12). BE 1이 이어서 구현
package com.reeltrip.domain.source.entity;

import java.time.Duration;
import java.time.LocalDateTime;

import com.reeltrip.global.common.BaseTimeEntity;
import com.reeltrip.global.exception.ErrorCode;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * 분석할 링크 하나와 그 상태·카드 초안 (ERD source_link). place.source_link_id가 이 테이블을 가리켜요.
 * 이 행이 곧 분석 작업 큐예요. 작업자가 임대(lease_until)를 잡고 시도 횟수(attempts)를 올린 뒤 분석해요.
 */
@Entity
@Table(name = "source_link", indexes = @Index(name = "idx_source_link_queue", columnList = "status, next_attempt_at"))
public class SourceLink extends BaseTimeEntity {

    public static final Duration LEGACY_LEASE = Duration.ofMinutes(3);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "source_link_id")
    private Long sourceLinkId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "source_id", nullable = false)
    private Source source;

    @Column(name = "url", nullable = false, length = 2048)
    private String url;

    @Enumerated(EnumType.STRING)
    @Column(name = "platform", nullable = false, length = 20)
    private Platform platform;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private AnalysisStatus status;

    @Column(name = "fail_code", length = 50)
    private String failCode;

    @Column(name = "fail_message", length = 255)
    private String failMessage;

    @Column(name = "draft_json", columnDefinition = "TEXT")
    private String draftJson;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "lease_until")
    private LocalDateTime leaseUntil;

    @Column(name = "next_attempt_at")
    private LocalDateTime nextAttemptAt;

    protected SourceLink() {
    }

    private SourceLink(Source source, String url, Platform platform) {
        this.source = source;
        this.url = url;
        this.platform = platform;
        this.status = AnalysisStatus.PENDING;
    }

    public static SourceLink create(Source source, String url, Platform platform) {
        return new SourceLink(source, url, platform);
    }

    /** 대기 중이거나 임대가 끝난 분석 중 링크를 이번 작업자가 가져가요. 시도 횟수가 이번 작업의 번호예요. */
    public int startAttempt(LocalDateTime leaseUntil) {
        if (status != AnalysisStatus.PENDING && status != AnalysisStatus.ANALYZING) {
            throw new IllegalStateException("끝난 링크는 다시 분석할 수 없어요.");
        }
        status = AnalysisStatus.ANALYZING;
        attempts++;
        this.leaseUntil = leaseUntil;
        nextAttemptAt = null;
        return attempts;
    }

    /** 다음 시도 시각까지 대기로 돌려요. 서버 종료로 내려놓을 때는 지금 시각을 넘겨 바로 다시 가져가게 해요. */
    public void returnToQueue(LocalDateTime nextAttemptAt) {
        if (status != AnalysisStatus.ANALYZING) {
            throw new IllegalStateException("분석 중인 링크만 대기로 돌릴 수 있어요.");
        }
        status = AnalysisStatus.PENDING;
        leaseUntil = null;
        this.nextAttemptAt = nextAttemptAt;
    }

    /** 임대가 없으면 이전 버전 서버가 시작한 분석이에요. 마지막 갱신 3분 뒤를 만료로 봐요(006 SQL과 같은 규칙). */
    public boolean isLeaseExpired(LocalDateTime now) {
        if (leaseUntil != null) {
            return !now.isBefore(leaseUntil);
        }
        return getUpdatedAt() != null && !now.isBefore(getUpdatedAt().plus(LEGACY_LEASE));
    }

    public void markDone(String draftJson) {
        if (status != AnalysisStatus.ANALYZING) {
            throw new IllegalStateException("분석 중인 링크만 완료할 수 있어요.");
        }
        if (draftJson == null || draftJson.isBlank()) {
            throw new IllegalArgumentException("카드 초안 JSON이 필요해요.");
        }
        this.draftJson = draftJson;
        failCode = null;
        failMessage = null;
        leaseUntil = null;
        nextAttemptAt = null;
        status = AnalysisStatus.DONE;
    }

    public void markFailed(ErrorCode errorCode) {
        if (status == AnalysisStatus.DONE || status == AnalysisStatus.FAILED) {
            throw new IllegalStateException("종료한 링크는 다시 변경할 수 없어요.");
        }
        failCode = errorCode.name();
        failMessage = errorCode.getMessage();
        draftJson = null;
        leaseUntil = null;
        nextAttemptAt = null;
        status = AnalysisStatus.FAILED;
    }

    public Long getSourceLinkId() {
        return sourceLinkId;
    }

    public Source getSource() {
        return source;
    }

    public String getUrl() {
        return url;
    }

    public Platform getPlatform() {
        return platform;
    }

    public AnalysisStatus getStatus() {
        return status;
    }

    public String getFailCode() {
        return failCode;
    }

    public String getFailMessage() {
        return failMessage;
    }

    public String getDraftJson() {
        return draftJson;
    }

    public int getAttempts() {
        return attempts;
    }

    public LocalDateTime getLeaseUntil() {
        return leaseUntil;
    }

    public LocalDateTime getNextAttemptAt() {
        return nextAttemptAt;
    }
}
