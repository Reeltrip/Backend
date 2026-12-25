// BE 2가 뼈대로 먼저 만듦 (2026-11-12). BE 1이 이어서 구현
package com.reeltrip.domain.source.repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import com.reeltrip.domain.source.entity.AnalysisStatus;
import com.reeltrip.domain.source.entity.SourceLink;

public interface SourceLinkRepository extends JpaRepository<SourceLink, Long> {

    List<SourceLink> findAllBySource_SourceIdOrderBySourceLinkIdAsc(Long sourceId);

    @Query("select l.source.sourceId from SourceLink l where l.sourceLinkId=:id")
    Optional<Long> parentId(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from SourceLink l where l.source.sourceId=:id order by l.sourceLinkId")
    List<SourceLink> findAllForUpdate(@Param("id") Long id);

    /** 중복 링크 판정(12-21 COL-06)용. 그 회원이 접수해 아직 분석이 끝나지 않은 링크 주소 */
    @Query("select l.url from SourceLink l where l.source.user.userId = :userId and l.status in :statuses")
    List<String> findUrlsByUserIdAndStatusIn(@Param("userId") Long userId,
            @Param("statuses") Collection<AnalysisStatus> statuses);

    /** 하루 분석 한도(12-21 COL-07)용. from 이후 접수한 링크 수, 중복으로 접수 즉시 실패한 링크는 빼요 */
    @Query("select count(l) from SourceLink l where l.source.user.userId = :userId and l.source.createdAt >= :from"
            + " and (l.failCode is null or l.failCode <> :skippedCode)")
    long countAnalyzedSince(@Param("userId") Long userId, @Param("from") LocalDateTime from,
            @Param("skippedCode") String skippedCode);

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

    /**
     * 분석이 끝난 지 30일 지난 초안 중 좌표 키가 남은 링크 (12-24 STO-05). 좌표 키를 지우면 다시 걸리지 않아요.
     * 분석이 끝난 시각은 DONE 뒤로 바뀌지 않는 updated_at으로 봐요.
     */
    @Query(value = "select source_link_id from source_link where status = 'DONE' and updated_at < :cutoff"
            + " and draft_json like '%\"latitude\"%' order by source_link_id limit :limit", nativeQuery = true)
    List<Long> findIdsWithExpiredDraftCoordinates(@Param("cutoff") LocalDateTime cutoff, @Param("limit") int limit);

    @Query(value = "select draft_json from source_link where source_link_id = :id", nativeQuery = true)
    Optional<String> findDraftJson(@Param("id") Long id);

    /** 초안 JSON만 바꿔요. updated_at은 분석이 끝난 시각이라 건드리지 않아요. */
    @Modifying
    @Query(value = "update source_link set draft_json = :draftJson where source_link_id = :id", nativeQuery = true)
    int replaceDraftJson(@Param("id") Long id, @Param("draftJson") String draftJson);
}
