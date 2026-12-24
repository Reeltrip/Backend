package com.reeltrip.infra.fetcher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.reeltrip.global.exception.BusinessException;
import com.reeltrip.infra.ai.ExtractionPrompt;
import com.reeltrip.infra.ai.GeminiLlmClient;
import com.sun.net.httpserver.HttpServer;

/**
 * 수집(oEmbed + videos.list) → Gemini 요청까지 이어서 확인해요. videos.list는 로컬 고정 응답 서버, Gemini는 가짜 서버예요.
 * 제목·설명란을 못 받으면(실패·빈 응답·키 없음) 지금과 똑같은 요청(영상 + 요청 문장 한 줄, fps 없음)이 나가야 해요.
 */
class YoutubeMetadataGeminiContractTest {

    private static final String VIDEO_ONLY_REQUEST = "이 영상에 나온 여행 정보를 카드로 정리해 줘.";
    private static final String URL = "https://www.youtube.com/shorts/abcDEF12345?si=share";

    private HttpServer youtube;
    private ExecutorService executor;
    private final AtomicReference<String[]> response = new AtomicReference<>();
    private final YoutubeOembedClient oembed = mock(YoutubeOembedClient.class);
    private final SourceUrlClassifier urls = new SourceUrlClassifier();
    private MockRestServiceServer gemini;
    private GeminiLlmClient llm;

    @BeforeEach
    void setUp() throws IOException {
        youtube = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        executor = Executors.newVirtualThreadPerTaskExecutor();
        youtube.setExecutor(executor);
        youtube.createContext("/youtube/v3/videos", exchange -> {
            String[] statusAndBody = response.get();
            byte[] bytes = statusAndBody[1].getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(Integer.parseInt(statusAndBody[0]), bytes.length);
            try (var out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        youtube.start();
        when(oembed.fetch("abcDEF12345")).thenReturn(Optional.empty());
        var builder = RestClient.builder();
        gemini = MockRestServiceServer.bindTo(builder).build();
        llm = new GeminiLlmClient(builder, "test-only-key", "test-model", new ObjectMapper(), ExtractionPrompt.load());
    }

    @AfterEach
    void tearDown() {
        youtube.stop(0);
        executor.shutdownNow();
    }

    @Test
    @DisplayName("제목·설명란을 받으면 Gemini 요청 글에 [영상 정보]로 들어가고, 8분 영상은 초당 0.5장으로 본다.")
    void metadata_reachesGeminiRequest() throws Exception {
        // given
        response.set(new String[] {"200", fixture("youtube-videos-normal.json")});
        gemini.expect(jsonPath("$.contents[0].parts[0].file_data.file_uri").value("https://www.youtube.com/watch?v=abcDEF12345"))
                .andExpect(jsonPath("$.contents[0].parts[0].videoMetadata.fps").value(0.5))
                .andExpect(jsonPath("$.contents[0].parts[1].text").value(allOf(
                        containsString(VIDEO_ONLY_REQUEST), containsString("[영상 정보]"),
                        containsString("제목: 오사카 2박 3일 먹방"), containsString("태그: 오사카, 일본여행"),
                        containsString("0:42 이치란 라멘"), not(containsString("coupang")))))
                .andRespond(withSuccess(new ClassPathResource("gemini/normal.json"), MediaType.APPLICATION_JSON));

        // when
        var content = fetcher("test-only-youtube-key").fetch(URL);
        var result = llm.extractCards(content);

        // then
        gemini.verify();
        assertThat(content.videoDurationSec()).isEqualTo(485);
        assertThat(result.cards().getFirst().sourceUrl()).isEqualTo(URL);
    }

    @Test
    @DisplayName("videos.list가 실패하면 지금처럼 영상만 넘긴다.")
    void dataApiFailure_videoOnly() throws Exception {
        response.set(new String[] {"403", "{\"error\":{\"code\":403}}"});
        assertVideoOnlyRequest(fetcher("test-only-youtube-key"));
    }

    @Test
    @DisplayName("videos.list가 빈 items를 주면 지금처럼 영상만 넘긴다.")
    void dataApiEmpty_videoOnly() throws Exception {
        response.set(new String[] {"200", fixture("youtube-videos-empty.json")});
        assertVideoOnlyRequest(fetcher("test-only-youtube-key"));
    }

    @Test
    @DisplayName("YOUTUBE_API_KEY가 없으면 videos.list를 부르지 않고 지금처럼 영상만 넘긴다.")
    void noKey_videoOnly() throws Exception {
        response.set(new String[] {"500", "{}"});
        assertVideoOnlyRequest(fetcher(""));
    }

    @Test
    @DisplayName("oEmbed가 비공개·삭제 영상이라고 하면 제목·설명란을 받아도 링크는 실패한다.")
    void privateVideo_failsEvenWithMetadata() throws Exception {
        // given
        response.set(new String[] {"200", fixture("youtube-videos-normal.json")});
        when(oembed.fetch("abcDEF12345")).thenThrow(SourceUrlClassifier.failed());

        // when / then
        assertThatThrownBy(() -> fetcher("test-only-youtube-key").fetch(URL)).isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("videos.list가 일부 공개 영상이라고 하면 Gemini를 부르지 않고 SOURCE_UNLISTED로 실패한다 (12-21 COL-03).")
    void unlistedVideo_failsBeforeGemini() throws Exception {
        // given
        response.set(new String[] {"200", fixture("youtube-videos-unlisted.json")});

        // when / then
        assertThatThrownBy(() -> fetcher("test-only-youtube-key").fetch(URL))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(com.reeltrip.global.exception.ErrorCode.SOURCE_UNLISTED);
        gemini.verify();
    }

    private void assertVideoOnlyRequest(SourceContentFetcher fetcher) {
        // given: 지금과 똑같은 요청(영상 part에 fps 없음, 요청 문장 한 줄)
        gemini.expect(jsonPath("$.contents[0].parts[0].file_data.file_uri").value("https://www.youtube.com/watch?v=abcDEF12345"))
                .andExpect(jsonPath("$.contents[0].parts[0].videoMetadata").doesNotExist())
                .andExpect(jsonPath("$.contents[0].parts[1].text").value(VIDEO_ONLY_REQUEST))
                .andRespond(withSuccess(new ClassPathResource("gemini/normal.json"), MediaType.APPLICATION_JSON));

        // when
        var content = fetcher.fetch(URL);
        var result = llm.extractCards(content);

        // then
        gemini.verify();
        assertThat(content.text()).isNull();
        assertThat(content.videoDurationSec()).isNull();
        assertThat(result.cards()).hasSize(2);
    }

    private SourceContentFetcher fetcher(String key) {
        URI endpoint = URI.create("http://127.0.0.1:" + youtube.getAddress().getPort() + "/youtube/v3/videos");
        var details = new YoutubeDataClient(new ObjectMapper(), YoutubeOembedClient.newClient(), key, endpoint,
                Duration.ofSeconds(2));
        return new SourceContentFetcher(urls, List.of(new YoutubeContentFetcher(urls, oembed, details)));
    }

    private static String fixture(String name) throws IOException {
        return new ClassPathResource("fetcher/" + name).getContentAsString(StandardCharsets.UTF_8);
    }
}
