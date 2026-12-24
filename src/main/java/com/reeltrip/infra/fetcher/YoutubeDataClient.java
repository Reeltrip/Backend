package com.reeltrip.infra.fetcher;

import java.io.IOException;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.annotation.PreDestroy;

/**
 * YouTube Data API videos.list(part=snippet,contentDetails,status, 1단위)로 제목·설명란·태그·길이·공개 상태를 받아요.
 * 키가 없거나 실패하면 빈 값이고, 링크 분석은 지금처럼 영상만으로 계속해요. 비공개·삭제 판정은 oEmbed가 해요.
 * 일부 공개(unlisted)는 oEmbed가 통과시키지만 Gemini는 공개 영상만 읽어서, 이 값으로 먼저 걸러요(12-21 COL-03).
 */
@Component
public class YoutubeDataClient {

    static final String ENDPOINT = "https://www.googleapis.com/youtube/v3/videos";
    static final String API_KEY_HEADER = "X-goog-api-key";
    static final int MAX_BYTES = 64 * 1024;
    private static final String PARTS = "snippet,contentDetails,status";
    private static final String FIELDS = "items(snippet(title,description,tags),contentDetails(duration),status(privacyStatus))";
    private static final Logger log = LoggerFactory.getLogger(YoutubeDataClient.class);

    private final ObjectMapper mapper;
    private final HttpClient client;
    private final String apiKey;
    private final URI endpoint;
    private final Duration totalTimeout;

    @Autowired
    public YoutubeDataClient(ObjectMapper mapper, @Value("${app.youtube.api-key:}") String apiKey) {
        this(mapper, YoutubeOembedClient.newClient(), apiKey, URI.create(ENDPOINT), Duration.ofSeconds(3));
    }

    YoutubeDataClient(ObjectMapper mapper, HttpClient client, String apiKey, URI endpoint, Duration totalTimeout) {
        this.mapper = mapper;
        this.client = client;
        this.apiKey = apiKey == null ? "" : apiKey.strip();
        this.endpoint = endpoint;
        this.totalTimeout = totalTimeout;
        if (!isEnabled()) {
            log.warn("YOUTUBE_API_KEY가 비어 있어 유튜브 제목·설명란 없이 영상만 분석해요.");
        }
    }

    @PreDestroy
    void shutdown() {
        client.shutdownNow();
    }

    public boolean isEnabled() {
        return StringUtils.hasText(apiKey);
    }

    /** 예외로 끝나지 않아요. 실패·시간 초과·빈 응답은 모두 Optional.empty() */
    public CompletableFuture<Optional<Details>> fetch(String videoId) {
        if (!isEnabled() || !YoutubeVideoId.isValid(videoId)) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        // 검증한 영상 ID만으로 주소를 만들고, 키는 주소가 아니라 헤더로 보내 접속 기록에 남지 않게 해요.
        URI uri = URI.create(endpoint + "?part=" + encode(PARTS) + "&id=" + videoId + "&fields=" + encode(FIELDS));
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(totalTimeout)
                .header(API_KEY_HEADER, apiKey).header("Accept", "application/json")
                .header("Accept-Encoding", "identity").GET().build();
        CompletableFuture<HttpResponse<byte[]>> pending;
        try {
            pending = client.sendAsync(request, info -> new LimitedBodySubscriber(MAX_BYTES));
        } catch (RuntimeException e) {
            log.warn("YouTube Data API 호출을 시작하지 못했어요. error={}", e.getClass().getSimpleName());
            return CompletableFuture.completedFuture(Optional.empty());
        }
        return pending.orTimeout(totalTimeout.toMillis(), TimeUnit.MILLISECONDS)
                .handle((response, error) -> {
                    if (error != null) {
                        pending.cancel(true);
                        log.warn("YouTube Data API 호출이 실패했어요. error={}", rootName(error));
                        return Optional.<Details>empty();
                    }
                    return read(response);
                });
    }

    private Optional<Details> read(HttpResponse<byte[]> response) {
        if (response.statusCode() != 200) {
            // 403은 할당량 초과·키 제한일 때도 와요. 응답 본문은 남기지 않아요.
            log.warn("YouTube Data API 응답이 실패예요. status={}", response.statusCode());
            return Optional.empty();
        }
        try {
            JsonNode item = mapper.readTree(response.body()).path("items").path(0);
            if (!item.isObject()) {
                return Optional.empty();
            }
            JsonNode snippet = item.path("snippet");
            List<String> tags = new ArrayList<>();
            for (JsonNode tag : snippet.path("tags")) {
                if (tag.isTextual()) {
                    tags.add(tag.asText());
                }
            }
            return Optional.of(new Details(text(snippet.path("title")), text(snippet.path("description")),
                    List.copyOf(tags), durationSec(item.path("contentDetails").path("duration")),
                    text(item.path("status").path("privacyStatus"))));
        } catch (IOException | RuntimeException e) {
            log.warn("YouTube Data API 응답을 읽지 못했어요. error={}", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    /** ISO 8601 길이(PT15M51S, P1DT2H). 라이브의 P0D나 읽을 수 없는 값은 null(길이 모름) */
    static Integer durationSec(JsonNode value) {
        if (!value.isTextual()) {
            return null;
        }
        try {
            long seconds = Duration.parse(value.asText()).getSeconds();
            return seconds > 0 && seconds <= Integer.MAX_VALUE ? (int) seconds : null;
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String text(JsonNode value) {
        return value.isTextual() && !value.asText().isBlank() ? value.asText() : null;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String rootName(Throwable error) {
        Throwable cause = error;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        return cause.getClass().getSimpleName();
    }

    /** durationSec이 null이면 길이를 모르는 것. privacyStatus는 public·unlisted·private, 모르면 null */
    public record Details(String title, String description, List<String> tags, Integer durationSec,
            String privacyStatus) {

        public Details(String title, String description, List<String> tags, Integer durationSec) {
            this(title, description, tags, durationSec, null);
        }

        public boolean isUnlisted() {
            return "unlisted".equals(privacyStatus);
        }
    }
}
