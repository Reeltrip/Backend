package com.reeltrip.infra.fetcher;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

import com.reeltrip.domain.source.entity.Platform;
import com.reeltrip.global.exception.BusinessException;

/**
 * 유튜브 주소 → 영상 ID. 수집기·Gemini 주소·분석 캐시가 같은 규칙을 쓰게 한곳에 둬요.
 * `youtu.be/{id}`, `/shorts/{id}`, `/watch?v={id}`만 받고 si·t·list 같은 다른 파라미터는 무시해요.
 * 영상 ID는 대소문자가 다르면 다른 영상이라 바꾸지 않아요.
 */
public final class YoutubeVideoId {

    private static final Pattern VIDEO_ID = Pattern.compile("[A-Za-z0-9_-]{11}");
    private static final SourceUrlClassifier URLS = new SourceUrlClassifier();

    private YoutubeVideoId() {
    }

    /** 지원하지 않는 주소면 SOURCE_FETCH_FAILED */
    public static String parse(String url) {
        if (URLS.classify(url) != Platform.YOUTUBE) {
            throw SourceUrlClassifier.failed();
        }
        return fromUri(SourceUrlClassifier.parse(url));
    }

    /** 예외 없이 확인할 때 */
    public static Optional<String> find(String url) {
        try {
            return Optional.of(parse(url));
        } catch (BusinessException e) {
            return Optional.empty();
        }
    }

    public static boolean isValid(String videoId) {
        return videoId != null && VIDEO_ID.matcher(videoId).matches();
    }

    private static String fromUri(URI uri) {
        String path = uri.getRawPath();
        String id = null;
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        if ((host.equals("youtu.be") || host.equals("www.youtu.be")) && path.length() > 1) {
            id = path.substring(1).replaceFirst("/$", "");
        } else if (path.startsWith("/shorts/")) {
            id = path.substring("/shorts/".length()).replaceFirst("/$", "");
        } else if (path.equals("/watch") && uri.getRawQuery() != null) {
            try {
                for (String parameter : uri.getRawQuery().split("&")) {
                    String[] parts = parameter.split("=", 2);
                    if (URLDecoder.decode(parts[0], StandardCharsets.UTF_8).equals("v")) {
                        if (id != null || parts.length != 2) {
                            throw SourceUrlClassifier.failed();
                        }
                        id = URLDecoder.decode(parts[1], StandardCharsets.UTF_8);
                    }
                }
            } catch (IllegalArgumentException e) {
                throw SourceUrlClassifier.failed();
            }
        }
        if (!isValid(id)) {
            throw SourceUrlClassifier.failed();
        }
        return id;
    }
}
