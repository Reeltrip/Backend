// BE 2가 뼈대로 먼저 만듦 (2026-11-12). BE 1이 이어서 구현
package com.reeltrip.infra.fetcher;

import com.reeltrip.domain.source.entity.Platform;

/**
 * 링크에서 가져온 내용. BE 1(infra/fetcher)이 만들어 BE 2의 LlmClient.extractCards에 넘겨요.
 * 정의는 docs/work-split.md 그대로예요.
 */
public record FetchedContent(
        Platform platform,   // YOUTUBE, INSTAGRAM, NAVER_BLOG, ETC
        String url,
        String text,         // 본문·캡션. 유튜브는 제목·설명란·태그 정리본(키가 없거나 못 받으면 null, Gemini가 영상을 직접 읽음)
        String thumbnailUrl, // 장소 사진을 못 찾았을 때 대신 쓸 사진
        Integer videoDurationSec, // 유튜브 영상 길이(초). 모르면 null, 그 밖 플랫폼은 항상 null
        Image image          // 글과 같이 Gemini에 보여 줄 대표 사진. 지금은 인스타 썸네일만, 못 받으면 null
) {

    public FetchedContent(Platform platform, String url, String text, String thumbnailUrl) {
        this(platform, url, text, thumbnailUrl, null, null);
    }

    public FetchedContent(Platform platform, String url, String text, String thumbnailUrl, Integer videoDurationSec) {
        this(platform, url, text, thumbnailUrl, videoDurationSec, null);
    }

    /**
     * 분석하는 동안만 메모리에 두는 사진(인스타 약관 때문에 DB·Storage에 저장하지 않아요).
     * 로그·toString에 사진 내용이 찍히지 않게 크기만 보여 줘요.
     */
    public record Image(byte[] bytes, String mimeType) {
        @Override public String toString() {
            return "Image[" + mimeType + ", " + (bytes == null ? 0 : bytes.length) + " bytes]";
        }
    }
}
