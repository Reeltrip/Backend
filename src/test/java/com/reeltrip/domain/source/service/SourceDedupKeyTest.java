package com.reeltrip.domain.source.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.reeltrip.domain.source.entity.Platform;

class SourceDedupKeyTest {

    @ParameterizedTest
    @CsvSource({
            "YOUTUBE, https://www.youtube.com/shorts/abcDEF12345?si=x, YOUTUBE:abcDEF12345",
            "YOUTUBE, https://youtu.be/abcDEF12345?t=10, YOUTUBE:abcDEF12345",
            "YOUTUBE, https://m.youtube.com/watch?v=abcDEF12345&list=y, YOUTUBE:abcDEF12345",
            "INSTAGRAM, https://www.instagram.com/reel/DAbc123xyz/?igsh=a, INSTAGRAM:DAbc123xyz",
            "INSTAGRAM, https://instagram.com/reels/DAbc123xyz, INSTAGRAM:DAbc123xyz",
            "INSTAGRAM, https://www.instagram.com/p/DAbc123xyz/, INSTAGRAM:DAbc123xyz",
            "INSTAGRAM, https://www.instagram.com/someone/reel/DAbc123xyz/, INSTAGRAM:DAbc123xyz",
            "NAVER_BLOG, https://blog.naver.com/traveler/223000000001, NAVER_BLOG:traveler/223000000001",
            "NAVER_BLOG, https://m.blog.naver.com/traveler/223000000001, NAVER_BLOG:traveler/223000000001",
            "NAVER_BLOG, https://blog.naver.com/PostView.naver?blogId=traveler&logNo=223000000001, NAVER_BLOG:traveler/223000000001"
    })
    @DisplayName("주소 모양과 공유 파라미터가 달라도 같은 영상·게시물·글이면 키가 같다.")
    void sameContentSameKey(Platform platform, String url, String key) {
        assertThat(SourceDedupKey.of(url, platform)).contains(key);
    }

    @ParameterizedTest
    @CsvSource({
            "YOUTUBE, https://www.youtube.com/shorts/demo",
            "INSTAGRAM, https://www.instagram.com/someone/",
            "NAVER_BLOG, https://naver.me/xYz123",
            "NAVER_BLOG, https://blog.naver.com/traveler",
            "ETC, https://example.test/post/1"
    })
    @DisplayName("짧은 주소나 글 하나를 가리키지 않는 주소는 키가 없어 중복 검사를 하지 않는다.")
    void unknownContentNoKey(Platform platform, String url) {
        assertThat(SourceDedupKey.of(url, platform)).isEmpty();
    }

    @org.junit.jupiter.api.Test
    @DisplayName("유튜브 영상 ID는 대소문자가 다르면 다른 영상이다.")
    void youtubeIdIsCaseSensitive() {
        assertThat(SourceDedupKey.of("https://youtu.be/abcDEF12345", Platform.YOUTUBE))
                .isNotEqualTo(SourceDedupKey.of("https://youtu.be/ABCdef12345", Platform.YOUTUBE));
    }
}
