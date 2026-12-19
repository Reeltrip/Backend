package com.reeltrip.infra.ai;

import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface YoutubeExtractionCacheRepository extends Repository<YoutubeExtractionCache, Long> {

    Optional<YoutubeExtractionCache> findByVideoIdAndInputHashAndExpiresAtAfter(String videoId, String inputHash,
            LocalDateTime now);

    /** 같은 영상을 동시에 분석해 둘 다 저장해도 유니크(video_id, input_hash)에 걸리지 않게 DB에서 덮어써요. */
    @Transactional
    @Modifying
    @Query(value = "INSERT INTO youtube_extraction_cache (video_id, input_hash, result_json, created_at, expires_at) "
            + "VALUES (:videoId, :inputHash, :resultJson, :createdAt, :expiresAt) "
            + "ON DUPLICATE KEY UPDATE result_json = VALUES(result_json), created_at = VALUES(created_at), "
            + "expires_at = VALUES(expires_at)", nativeQuery = true)
    int upsert(@Param("videoId") String videoId, @Param("inputHash") String inputHash,
            @Param("resultJson") String resultJson, @Param("createdAt") LocalDateTime createdAt,
            @Param("expiresAt") LocalDateTime expiresAt);

    /** 스케줄러가 없어서 저장할 때 조금씩 지워요. */
    @Transactional
    @Modifying
    @Query(value = "DELETE FROM youtube_extraction_cache WHERE expires_at < :now LIMIT 100", nativeQuery = true)
    int deleteExpired(@Param("now") LocalDateTime now);
}
