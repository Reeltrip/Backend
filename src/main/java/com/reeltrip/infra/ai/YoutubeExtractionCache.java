package com.reeltrip.infra.ai;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * 유튜브 영상 분석 결과 캐시(S1-2). 같은 영상·같은 요청이면 Gemini를 다시 부르지 않아요.
 * 회원·링크·원본 주소는 없고 공개 영상에서 나온 카드 초안만 있어요. 설명란 원문은 저장하지 않고 요청 해시만 둬요.
 * 저장·조회는 CachingLlmClient가 YoutubeExtractionCacheRepository의 SQL로 해요(동시 저장 충돌을 DB에서 처리).
 */
@Entity
@Table(name = "youtube_extraction_cache",
        uniqueConstraints = @UniqueConstraint(name = "UK_youtube_extraction_cache_video_input",
                columnNames = {"video_id", "input_hash"}),
        indexes = @Index(name = "IDX_youtube_extraction_cache_expires_at", columnList = "expires_at"))
public class YoutubeExtractionCache {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "youtube_extraction_cache_id")
    private Long youtubeExtractionCacheId;

    // 영상 ID는 대소문자를 구분해요. 운영 DB 컬럼은 utf8mb4_bin(docs/schema.sql)
    @Column(name = "video_id", nullable = false, length = 11)
    private String videoId;

    @Column(name = "input_hash", nullable = false, length = 64, columnDefinition = "CHAR(64)")
    private String inputHash;

    @Column(name = "result_json", nullable = false, columnDefinition = "TEXT")
    private String resultJson;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    protected YoutubeExtractionCache() {
    }

    public String getResultJson() {
        return resultJson;
    }
}
