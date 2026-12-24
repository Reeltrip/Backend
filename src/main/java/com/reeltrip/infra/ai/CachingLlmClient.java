package com.reeltrip.infra.ai;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.reeltrip.domain.source.entity.Platform;
import com.reeltrip.infra.fetcher.FetchedContent;
import com.reeltrip.infra.fetcher.YoutubeVideoId;

/**
 * 유튜브 분석 결과 캐시(S1-2). 같은 영상 ID와 같은 Gemini 요청(모델·프롬프트·제목·설명란·fps)이면 저장한 카드 초안을 돌려줘요.
 * 설명란이나 프롬프트가 바뀌면 요청 해시가 달라져 다시 분석해요. 30일 뒤 만료돼요(YouTube API 데이터 보관 30일 규칙).
 * 삭제·비공개 영상은 이 단계 전에 oEmbed가 실패시켜서 예전 결과가 나가지 않아요.
 * 캐시 읽기·쓰기가 실패해도 분석은 Gemini 결과로 계속해요. 카드 0장은 저장하지 않아 다시 시도할 수 있어요.
 */
public class CachingLlmClient implements LlmClient {

    private static final Logger log = LoggerFactory.getLogger(CachingLlmClient.class);

    private final GeminiLlmClient delegate;
    private final YoutubeExtractionCacheRepository repository;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final Duration ttl;

    public CachingLlmClient(GeminiLlmClient delegate, YoutubeExtractionCacheRepository repository,
            ObjectMapper objectMapper, Clock clock, Duration ttl) {
        this.delegate = delegate;
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.ttl = ttl;
    }

    @Override
    public ExtractionResult extractCards(FetchedContent content) {
        Optional<String> videoId = content.platform() == Platform.YOUTUBE && content.url() != null
                ? YoutubeVideoId.find(content.url()) : Optional.empty();
        if (videoId.isEmpty()) {
            return delegate.extractCards(content);
        }
        String inputHash = sha256(delegate.requestFingerprint(content));
        Optional<ExtractionResult> cached = read(videoId.get(), inputHash);
        if (cached.isPresent()) {
            return withSourceUrl(cached.get(), content.url());
        }
        GeminiLlmClient.Extraction extraction = delegate.extract(content);
        ExtractionResult result = extraction.result();
        // 영상 입력이 거부돼 제목·설명란만으로 만든 결과는 저장하지 않아요. 다음에 영상을 다시 볼 수 있게요.
        if (!result.cards().isEmpty() && !extraction.usedTextFallback()) {
            save(videoId.get(), inputHash, result);
        }
        return result;
    }

    private Optional<ExtractionResult> read(String videoId, String inputHash) {
        try {
            return repository.findByVideoIdAndInputHashAndExpiresAtAfter(videoId, inputHash, LocalDateTime.now(clock))
                    .map(row -> {
                        try {
                            return objectMapper.readValue(row.getResultJson(), ExtractionResult.class);
                        } catch (Exception e) {
                            throw new IllegalStateException(e);
                        }
                    })
                    .filter(result -> result.cards() != null && !result.cards().isEmpty());
        } catch (RuntimeException e) {
            log.warn("유튜브 분석 캐시를 읽지 못했어요. error={}", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private void save(String videoId, String inputHash, ExtractionResult result) {
        try {
            // 원본 주소(공유 토큰 si= 포함)는 요청마다 다르니 빼고 저장해요.
            String json = objectMapper.writeValueAsString(withSourceUrl(result, null));
            LocalDateTime now = LocalDateTime.now(clock);
            repository.deleteExpired(now);
            repository.upsert(videoId, inputHash, json, now, now.plus(ttl));
        } catch (Exception e) {
            log.warn("유튜브 분석 캐시를 저장하지 못했어요. error={}", e.getClass().getSimpleName());
        }
    }

    private static ExtractionResult withSourceUrl(ExtractionResult result, String sourceUrl) {
        List<PlaceDraft> cards = result.cards().stream()
                .map(card -> new PlaceDraft(card.sourceLinkId(), card.category(), card.name(), card.address(),
                        card.latitude(), card.longitude(), card.googlePlaceId(), card.city(), card.imageUrl(),
                        sourceUrl, card.sourceTimestampSec(), card.keyPoints(), card.priceText(), card.reviewCount(),
                        card.openingHours(), card.accessText(), card.memo(), card.subType(), card.applicableRegion(),
                        card.cost(), card.benefit(), card.method(), card.placeText(), card.caution()))
                .toList();
        return new ExtractionResult(result.city(), cards);
    }

    static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
