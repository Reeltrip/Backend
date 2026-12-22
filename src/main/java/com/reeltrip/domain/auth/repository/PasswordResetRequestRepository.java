package com.reeltrip.domain.auth.repository;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.reeltrip.domain.auth.entity.PasswordResetRequest;

public interface PasswordResetRequestRepository extends JpaRepository<PasswordResetRequest, Long> {

    // 다른 작업자가 잠근 행은 기다리지 않고 건너뛰어요(MySQL 8.0.1+, H2도 같은 문법).
    @Query(value = "select * from password_reset_request where status = 'PENDING' and requested_at > :cutoff"
            + " and (lease_until is null or lease_until <= :now) and (next_attempt_at is null or next_attempt_at <= :now)"
            + " order by password_reset_request_id limit :limit for update skip locked", nativeQuery = true)
    List<PasswordResetRequest> findReadyForUpdateSkipLocked(@Param("now") LocalDateTime now,
            @Param("cutoff") LocalDateTime cutoff, @Param("limit") int limit);

    /** 접수 뒤 30분이 지나도록 못 보낸 요청은 보내지 않고 이메일 원문을 지워요. 처리 중(임대 중)인 행은 건드리지 않아요. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update PasswordResetRequest r set r.email = null, r.status = com.reeltrip.domain.auth.entity.PasswordResetRequest.Status.EXPIRED,"
            + " r.processedAt = :now, r.leaseUntil = null, r.nextAttemptAt = null"
            + " where r.status = com.reeltrip.domain.auth.entity.PasswordResetRequest.Status.PENDING and r.requestedAt <= :cutoff"
            + " and (r.leaseUntil is null or r.leaseUntil <= :now)")
    int expireOlderThan(@Param("cutoff") LocalDateTime cutoff, @Param("now") LocalDateTime now);

    /** 끝낸 요청(원문 없음)은 하루 뒤 지워 테이블이 계속 커지지 않게 해요. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            delete from PasswordResetRequest r where r.requestedAt <= :cutoff and r.status in (
                com.reeltrip.domain.auth.entity.PasswordResetRequest.Status.DONE,
                com.reeltrip.domain.auth.entity.PasswordResetRequest.Status.FAILED,
                com.reeltrip.domain.auth.entity.PasswordResetRequest.Status.EXPIRED)
            """)
    int deleteFinishedOlderThan(@Param("cutoff") LocalDateTime cutoff);
}
