package com.reeltrip.infra.ai;

import java.util.Base64;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.reeltrip.domain.source.entity.Platform;
import com.reeltrip.global.exception.BusinessException;
import com.reeltrip.global.exception.ErrorCode;
import com.reeltrip.infra.fetcher.FetchedContent;
import com.reeltrip.infra.fetcher.YoutubeVideoId;

/**
 * Gemini generateContent로 링크 내용 → 카드 초안 (S1-2 분석, S2-1 생성 결과).
 * 유튜브는 영상 주소를 file_data로 넘겨 Gemini가 영상을 직접 보게 하고, 제목·설명란(content.text)이 있으면 같이 넘겨요.
 * 긴 영상은 초당 프레임 수를 줄여요(VideoFrameRate). 그 밖은 BE 1이 가져온 본문을 넘기고, 대표 사진(content.image)이 있으면 같이 넘겨요.
 * 형식이 깨진 응답만 한 번 다시 호출하고, 시간 초과·4xx·5xx는 바로 AI_EXTRACTION_FAILED예요.
 * 예외: 유튜브 영상 입력을 Gemini가 400·403으로 거부하면 제목·설명란 글만으로 한 번 더 불러요(12-21 COL-03).
 * 429·5xx·연결 실패는 잠깐의 장애라 대체하지 않고 작업 큐 재시도에 맡겨요.
 */
public class GeminiLlmClient implements LlmClient {

    static final String BASE_URL = "https://generativelanguage.googleapis.com/v1beta";
    static final String API_KEY_HEADER = "x-goog-api-key";
    private static final int MAX_ATTEMPTS = 2;

    private static final Logger log = LoggerFactory.getLogger(GeminiLlmClient.class);

    private final RestClient restClient;
    private final String model;
    private final ObjectMapper objectMapper;
    private final ExtractionPrompt prompt;
    private final ExtractionResponseParser parser;
    private final VideoFrameRate frameRate;

    public GeminiLlmClient(RestClient.Builder builder, String apiKey, String model, ObjectMapper objectMapper,
            ExtractionPrompt prompt) {
        this(builder, apiKey, model, objectMapper, prompt, VideoFrameRate.DEFAULT);
    }

    /** builder에는 시간 제한이 걸린 요청 팩토리를 미리 넣어서 넘겨요 (GeminiConfig). 테스트는 가짜 서버를 묶어 넘겨요. */
    public GeminiLlmClient(RestClient.Builder builder, String apiKey, String model, ObjectMapper objectMapper,
            ExtractionPrompt prompt, VideoFrameRate frameRate) {
        // 키는 주소가 아니라 헤더로 보내서 접속 기록에 남지 않게 해요.
        this.restClient = builder.baseUrl(BASE_URL).defaultHeader(API_KEY_HEADER, apiKey).build();
        this.model = model;
        this.objectMapper = objectMapper;
        this.prompt = prompt;
        this.parser = new ExtractionResponseParser(objectMapper);
        this.frameRate = frameRate;
    }

    /** 모델·프롬프트·영상 주소·제목·설명란·fps가 모두 담긴 값. 유튜브 분석 캐시 키를 만들 때 써요(CachingLlmClient). */
    String requestFingerprint(FetchedContent content) {
        return model + "\n" + buildRequestBody(content, content.platform() == Platform.YOUTUBE);
    }

    @Override
    public ExtractionResult extractCards(FetchedContent content) {
        return extract(content).result();
    }

    /** usedTextFallback이면 영상을 보지 못한 결과예요. CachingLlmClient가 이런 결과는 저장하지 않아요. */
    record Extraction(ExtractionResult result, boolean usedTextFallback) { }

    Extraction extract(FetchedContent content) {
        boolean isVideo = content.platform() == Platform.YOUTUBE;
        if (isVideo ? isBlank(content.url()) : isBlank(content.text())) {
            // 넘길 내용이 없으면 부르지 않아요 (S1-3 실패 화면).
            throw new BusinessException(ErrorCode.AI_EXTRACTION_FAILED);
        }
        try {
            return new Extraction(callAndParse(buildRequestBody(content, isVideo), content, isVideo), false);
        } catch (BusinessException e) {
            if (!isVideo || isBlank(content.text()) || !isInputRejected(e.getCause())) {
                throw e;
            }
            log.warn("Gemini가 영상 입력을 거부해 제목·설명란만으로 다시 분석해요. status={}",
                    ((RestClientResponseException) e.getCause()).getStatusCode().value());
            // 영상 시점은 알 수 없어서 sourceTimestampSec은 비워요(isVideo=false로 읽음).
            return new Extraction(callAndParse(buildRequestBody(content, false), content, false), true);
        }
    }

    private static boolean isInputRejected(Throwable cause) {
        if (cause instanceof RestClientResponseException response) {
            int status = response.getStatusCode().value();
            return status == 400 || status == 403;
        }
        return false;
    }

    private ExtractionResult callAndParse(String requestBody, FetchedContent content, boolean isVideo) {
        for (int attempt = 1; ; attempt++) {
            String responseBody = call(requestBody, content.platform());
            try {
                return parser.parse(extractText(responseBody), content.url(), isVideo);
            } catch (MalformedLlmResponseException e) {
                log.warn("Gemini 응답 형식이 맞지 않아요. platform={}, attempt={}, reason={}",
                        content.platform(), attempt, e.getMessage());
                if (attempt >= MAX_ATTEMPTS) {
                    throw new BusinessException(ErrorCode.AI_EXTRACTION_FAILED, e);
                }
            }
        }
    }

    private String call(String requestBody, Platform platform) {
        try {
            return restClient.post()
                    .uri("/models/{model}:generateContent", model)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(requestBody)
                    .retrieve()
                    .body(String.class);
        } catch (RestClientResponseException e) {
            // 응답 본문에는 요청 내용이 섞일 수 있어 상태 코드만 남겨요.
            log.warn("Gemini 호출이 실패했어요. platform={}, status={}", platform, e.getStatusCode().value());
            throw new BusinessException(ErrorCode.AI_EXTRACTION_FAILED, e);
        } catch (RestClientException e) {
            log.warn("Gemini 호출이 실패했어요(시간 초과·연결 실패). platform={}, error={}",
                    platform, e.getClass().getSimpleName());
            throw new BusinessException(ErrorCode.AI_EXTRACTION_FAILED, e);
        }
    }

    String buildRequestBody(FetchedContent content, boolean isVideo) {
        ObjectNode root = objectMapper.createObjectNode();

        root.putObject("systemInstruction").putArray("parts").addObject().put("text", prompt.systemInstruction());

        ObjectNode userContent = root.putArray("contents").addObject();
        userContent.put("role", "user");
        ArrayNode parts = userContent.putArray("parts");
        if (isVideo) {
            ObjectNode video = parts.addObject();
            video.putObject("file_data").put("file_uri", normalizeYoutubeUrl(content.url()));
            double fps = frameRate.fpsFor(content.videoDurationSec());
            if (fps != VideoFrameRate.GEMINI_DEFAULT_FPS) {
                // videoMetadata는 file_data와 같은 part에 둬요(Gemini Part 레퍼런스).
                video.putObject("videoMetadata").put("fps", fps);
            }
            parts.addObject().put("text", prompt.videoRequest(content.text()));
        } else {
            if (content.image() != null) {
                // 사진을 글보다 앞에 둬요(Gemini 문서 권장 순서). 사진은 이 요청에만 담고 저장하지 않아요.
                parts.addObject().putObject("inline_data")
                        .put("mime_type", content.image().mimeType())
                        .put("data", Base64.getEncoder().encodeToString(content.image().bytes()));
            }
            parts.addObject().put("text", prompt.textRequest(content));
        }

        root.putObject("generationConfig").put("responseMimeType", "application/json");
        try {
            return objectMapper.writeValueAsString(root);
        } catch (JsonProcessingException e) {
            throw new BusinessException(ErrorCode.AI_EXTRACTION_FAILED, e);
        }
    }

    /** candidates[0].content.parts의 text를 이어 붙여요. 생각 과정(thought) 조각은 빼요. */
    private String extractText(String responseBody) {
        JsonNode root;
        try {
            root = objectMapper.readTree(responseBody == null ? "" : responseBody);
        } catch (JsonProcessingException e) {
            throw new MalformedLlmResponseException("Gemini 응답이 JSON이 아니에요", e);
        }
        JsonNode parts = root == null ? null : root.path("candidates").path(0).path("content").path("parts");
        if (parts == null || !parts.isArray() || parts.isEmpty()) {
            String finishReason = root == null ? null : root.path("candidates").path(0).path("finishReason").asText(null);
            throw new MalformedLlmResponseException("응답에 내용이 없어요. finishReason=" + finishReason);
        }
        StringBuilder text = new StringBuilder();
        for (JsonNode part : parts) {
            if (!part.path("thought").asBoolean(false) && part.path("text").isTextual()) {
                text.append(part.path("text").asText());
            }
        }
        return text.toString();
    }

    /** 쇼츠·짧은 주소를 Gemini 문서 예시와 같은 watch?v= 모양으로 바꿔요. 수집기·캐시와 같은 규칙(YoutubeVideoId) */
    static String normalizeYoutubeUrl(String url) {
        return YoutubeVideoId.find(url.strip()).map(id -> "https://www.youtube.com/watch?v=" + id).orElse(url.strip());
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
