package com.reeltrip.infra.fetcher;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class YoutubeMetadataTextTest {

    @Test
    @DisplayName("설명란의 링크·이메일·계정 멘션은 빠지고 챕터 시각과 해시태그는 남는다.")
    void build_removesLinksKeepsChapters() {
        // given
        var details = new YoutubeDataClient.Details("오사카 맛집 3곳", """
                📍 이치란 라멘 도톤보리점
                0:42 이치란 라멘
                3:10 구로몬 시장

                협찬 문의: biz@example.com
                쿠팡 할인 링크 https://link.coupang.com/a/xyz
                www.example.com/shop
                인스타 @travel_kim
                #오사카 #도톤보리
                """, List.of("오사카", "일본여행"), 600);

        // when
        String text = YoutubeMetadataText.build(details);

        // then
        assertThat(text).startsWith("제목: 오사카 맛집 3곳\n태그: 오사카, 일본여행\n설명란:\n");
        assertThat(text).contains("0:42 이치란 라멘", "3:10 구로몬 시장", "#오사카 #도톤보리", "📍 이치란 라멘 도톤보리점");
        assertThat(text).doesNotContain("https://", "coupang.com", "www.example", "biz@example.com", "@travel_kim");
    }

    @Test
    @DisplayName("제목 100자·설명란 2,000자·태그 300자를 넘으면 잘라서 넘긴다.")
    void build_cutsLongValues() {
        // given
        var details = new YoutubeDataClient.Details("가".repeat(150), "나".repeat(5_000),
                List.of("다".repeat(200), "라".repeat(200)), null);

        // when
        String text = YoutubeMetadataText.build(details);

        // then
        assertThat(text).contains("가".repeat(YoutubeMetadataText.MAX_TITLE_LENGTH))
                .doesNotContain("가".repeat(YoutubeMetadataText.MAX_TITLE_LENGTH + 1));
        assertThat(text).contains("나".repeat(YoutubeMetadataText.MAX_DESCRIPTION_LENGTH))
                .doesNotContain("나".repeat(YoutubeMetadataText.MAX_DESCRIPTION_LENGTH + 1));
        String tagsLine = text.lines().filter(line -> line.startsWith("태그: ")).findFirst().orElseThrow();
        assertThat(tagsLine.length() - "태그: ".length()).isEqualTo(YoutubeMetadataText.MAX_TAGS_LENGTH);
    }

    @Test
    @DisplayName("제목·설명란·태그가 모두 비면 null이라 영상만 넘긴다.")
    void build_empty_null() {
        // given / when / then
        assertThat(YoutubeMetadataText.build(new YoutubeDataClient.Details(null, "https://only.link", List.of(), 30)))
                .isNull();
        assertThat(YoutubeMetadataText.build(null)).isNull();
    }
}
