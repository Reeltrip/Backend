package com.reeltrip.infra.fetcher;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.TextNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/** 실제 YouTube 대신 로컬 고정 응답 서버로 videos.list 호출·실패 처리를 확인해요. */
class YoutubeDataClientHttpTest {

    private static final String KEY = "test-only-youtube-key";

    private HttpServer server;
    private ExecutorService executor;
    private final AtomicInteger hits = new AtomicInteger();
    private final AtomicReference<HttpExchange> lastExchange = new AtomicReference<>();
    private final AtomicReference<Handler> handler = new AtomicReference<>();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        executor = Executors.newVirtualThreadPerTaskExecutor();
        server.setExecutor(executor);
        server.createContext("/youtube/v3/videos", exchange -> {
            hits.incrementAndGet();
            lastExchange.set(exchange);
            handler.get().handle(exchange);
        });
        server.start();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
        executor.shutdownNow();
    }

    @Test
    @DisplayName("videos.list 응답의 제목·설명란·태그·길이를 읽고, 키는 주소가 아니라 헤더로만 보낸다.")
    void fetch_normal_readsDetails() throws Exception {
        // given
        handler.set(exchange -> respond(exchange, 200, fixture("youtube-videos-normal.json")));

        // when
        Optional<YoutubeDataClient.Details> details = client(KEY, Duration.ofSeconds(2)).fetch("abcDEF12345")
                .get(5, TimeUnit.SECONDS);

        // then
        assertThat(details).isPresent();
        assertThat(details.get().title()).isEqualTo("오사카 2박 3일 먹방");
        assertThat(details.get().description()).contains("0:42 이치란 라멘");
        assertThat(details.get().tags()).containsExactly("오사카", "일본여행");
        assertThat(details.get().durationSec()).isEqualTo(8 * 60 + 5);
        assertThat(details.get().privacyStatus()).isEqualTo("public");
        assertThat(details.get().isUnlisted()).isFalse();
        URI requested = lastExchange.get().getRequestURI();
        assertThat(requested.getQuery()).contains("part=snippet,contentDetails,status", "status(privacyStatus)", "id=abcDEF12345")
                .doesNotContain(KEY);
        assertThat(lastExchange.get().getRequestHeaders().getFirst(YoutubeDataClient.API_KEY_HEADER)).isEqualTo(KEY);
    }

    @Test
    @DisplayName("비공개·삭제 영상처럼 items가 비면 빈 값이다.")
    void fetch_emptyItems_empty() throws Exception {
        // given
        handler.set(exchange -> respond(exchange, 200, fixture("youtube-videos-empty.json")));

        // when / then
        assertThat(client(KEY, Duration.ofSeconds(2)).fetch("abcDEF12345").get(5, TimeUnit.SECONDS)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 403, 404, 500, 503})
    @DisplayName("할당량 초과(403)·서버 오류 같은 실패 응답이면 예외 없이 빈 값이다.")
    void fetch_errorStatus_empty(int status) throws Exception {
        // given
        handler.set(exchange -> respond(exchange, status, "{\"error\":{\"code\":" + status + "}}"));

        // when / then
        assertThat(client(KEY, Duration.ofSeconds(2)).fetch("abcDEF12345").get(5, TimeUnit.SECONDS)).isEmpty();
    }

    @Test
    @DisplayName("JSON이 아니거나 64KiB를 넘는 응답이면 빈 값이다.")
    void fetch_brokenOrHugeBody_empty() throws Exception {
        // given / when / then
        handler.set(exchange -> respond(exchange, 200, "<html>not json"));
        assertThat(client(KEY, Duration.ofSeconds(2)).fetch("abcDEF12345").get(5, TimeUnit.SECONDS)).isEmpty();

        handler.set(exchange -> respond(exchange, 200, "{\"items\":[\"" + "a".repeat(YoutubeDataClient.MAX_BYTES) + "\"]}"));
        assertThat(client(KEY, Duration.ofSeconds(2)).fetch("abcDEF12345").get(5, TimeUnit.SECONDS)).isEmpty();
    }

    @Test
    @DisplayName("응답이 제한 시간 안에 오지 않으면 기다리지 않고 빈 값이다.")
    void fetch_slow_timesOut() throws Exception {
        // given: 2초 뒤에야 응답하는 서버, 제한 300ms
        handler.set(exchange -> {
            try {
                Thread.sleep(2_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            respond(exchange, 200, fixture("youtube-videos-normal.json"));
        });

        // when
        long start = System.nanoTime();
        Optional<YoutubeDataClient.Details> details = client(KEY, Duration.ofMillis(300)).fetch("abcDEF12345")
                .get(5, TimeUnit.SECONDS);

        // then
        assertThat(details).isEmpty();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(1_500));
    }

    @Test
    @DisplayName("YOUTUBE_API_KEY가 없거나 영상 ID가 이상하면 호출하지 않고 빈 값이다.")
    void fetch_noKeyOrInvalidId_noCall() throws Exception {
        // given
        handler.set(exchange -> respond(exchange, 200, fixture("youtube-videos-normal.json")));

        // when / then
        assertThat(client("", Duration.ofSeconds(2)).fetch("abcDEF12345").get(1, TimeUnit.SECONDS)).isEmpty();
        assertThat(client(KEY, Duration.ofSeconds(2)).fetch("../evil").get(1, TimeUnit.SECONDS)).isEmpty();
        assertThat(hits).hasValue(0);
    }

    @Test
    @DisplayName("길이는 ISO 8601에서 초로 바꾸고, 라이브(P0D)나 읽을 수 없는 값은 모름(null)이다.")
    void durationSec_parsesIso8601() {
        // given / when / then
        assertThat(YoutubeDataClient.durationSec(TextNode.valueOf("PT59S"))).isEqualTo(59);
        assertThat(YoutubeDataClient.durationSec(TextNode.valueOf("PT15M51S"))).isEqualTo(951);
        assertThat(YoutubeDataClient.durationSec(TextNode.valueOf("PT1H2M3S"))).isEqualTo(3723);
        assertThat(YoutubeDataClient.durationSec(TextNode.valueOf("P1DT1S"))).isEqualTo(86_401);
        assertThat(YoutubeDataClient.durationSec(TextNode.valueOf("P0D"))).isNull();
        assertThat(YoutubeDataClient.durationSec(TextNode.valueOf("eight minutes"))).isNull();
    }

    private YoutubeDataClient client(String key, Duration timeout) {
        URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/youtube/v3/videos");
        return new YoutubeDataClient(new ObjectMapper(), YoutubeOembedClient.newClient(), key, endpoint, timeout);
    }

    private static String fixture(String name) throws IOException {
        return new ClassPathResource("fetcher/" + name).getContentAsString(StandardCharsets.UTF_8);
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var out = exchange.getResponseBody()) {
            out.write(bytes);
        } catch (IOException ignored) {
            // 클라이언트가 먼저 끊은 경우
        }
    }

    @FunctionalInterface
    private interface Handler {
        void handle(HttpExchange exchange) throws IOException;
    }
}
