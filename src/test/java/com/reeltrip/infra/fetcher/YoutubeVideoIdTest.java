package com.reeltrip.infra.fetcher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.reeltrip.global.exception.BusinessException;

class YoutubeVideoIdTest {

    @ParameterizedTest
    @ValueSource(strings = {"https://www.youtube.com/watch?v=abcDEF12345",
            "https://youtube.com/watch?app=desktop&v=abcDEF12345&t=42s",
            "https://m.youtube.com/watch?v=abcDEF12345&list=PL123",
            "https://music.youtube.com/watch?v=abcDEF12345",
            "https://WWW.YOUTUBE.COM/shorts/abcDEF12345?si=share-token",
            "https://www.youtube.com/shorts/abcDEF12345/",
            "https://youtu.be/abcDEF12345?t=42", "http://www.youtu.be/abcDEF12345?si=x"})
    @DisplayName("일반·쇼츠·단축 주소와 공유·시점 파라미터가 달라도 같은 영상 ID가 된다.")
    void parse_variants_sameId(String url) {
        // given / when / then
        assertThat(YoutubeVideoId.parse(url)).isEqualTo("abcDEF12345");
    }

    @Test
    @DisplayName("대소문자만 다른 영상 ID는 다른 영상으로 남는다.")
    void parse_keepsCase() {
        // given / when / then
        assertThat(YoutubeVideoId.parse("https://youtu.be/ABCdef12345")).isEqualTo("ABCdef12345");
        assertThat(YoutubeVideoId.parse("https://youtu.be/ABCdef12345"))
                .isNotEqualTo(YoutubeVideoId.parse("https://youtu.be/abcDEF12345"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://www.youtube.com/watch?v=abcDEF12345&v=zzzDEF12345",
            "https://www.youtube.com/watch?v=", "https://www.youtube.com/watch?v=abcDEF1234",
            "https://www.youtube.com/embed/abcDEF12345", "https://www.youtube.com/live/abcDEF12345",
            "https://www.youtube.com/channel/UC123", "https://evil.test/watch?v=abcDEF12345",
            "https://www.instagram.com/reel/abcDEF12345"})
    @DisplayName("v가 겹치거나 비었거나 지원하지 않는 경로·플랫폼이면 SOURCE_FETCH_FAILED로 거부하고, find는 빈 값이다.")
    void parse_unsupported_rejected(String url) {
        // given / when / then
        assertThatThrownBy(() -> YoutubeVideoId.parse(url)).isInstanceOf(BusinessException.class);
        assertThat(YoutubeVideoId.find(url)).isEmpty();
    }
}
