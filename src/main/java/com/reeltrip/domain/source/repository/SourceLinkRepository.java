// BE 2가 뼈대로 먼저 만듦 (2026-11-12). BE 1이 이어서 구현
package com.reeltrip.domain.source.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import com.reeltrip.domain.source.entity.SourceLink;

public interface SourceLinkRepository extends JpaRepository<SourceLink, Long> {

    List<SourceLink> findAllBySource_SourceIdOrderBySourceLinkIdAsc(Long sourceId);

    @Query("select l.source.sourceId from SourceLink l where l.sourceLinkId=:id")
    Optional<Long> parentId(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from SourceLink l where l.source.sourceId=:id order by l.sourceLinkId")
    List<SourceLink> findAllForUpdate(@Param("id") Long id);

    // 큐에서 집을 링크. 다른 작업자가 잠근 행은 기다리지 않고 건너뛰어요(MySQL 8.0.1+, H2도 같은 문법).
    @Query(value = "select * from source_link where status = 'PENDING' and (next_attempt_at is null or next_attempt_at <= :now)"
            + " order by source_link_id limit :limit for update skip locked", nativeQuery = true)
    List<SourceLink> findReadyForUpdateSkipLocked(@Param("now") LocalDateTime now, @Param("limit") int limit);

    // 임대가 끝난 분석 중 링크. 강제 종료·크래시로 작업자가 사라진 경우예요.
    // 임대가 없는 행은 006 적용 뒤 이전 버전 서버가 분석을 시작한 행이라, 006의 UPDATE와 같이 마지막 갱신 3분 뒤를 임대 만료로 봐요
    // (coalesce(lease_until, updated_at + 3분) <= now와 같은 조건. 3분 전 시각은 legacyCutoff로 받아 MySQL·H2 문법 차이를 피해요).
    @Query(value = "select * from source_link where status = 'ANALYZING'"
            + " and (lease_until <= :now or (lease_until is null and updated_at <= :legacyCutoff))"
            + " order by source_link_id limit :limit for update skip locked", nativeQuery = true)
    List<SourceLink> findLeaseExpiredForUpdateSkipLocked(@Param("now") LocalDateTime now,
            @Param("legacyCutoff") LocalDateTime legacyCutoff, @Param("limit") int limit);
}
