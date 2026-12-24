// BE 2가 뼈대로 먼저 만듦 (2026-11-12). BE 1이 이어서 구현
package com.reeltrip.domain.source.entity;

import java.util.Locale;

/** 링크 종류. source_link.platform과 FetchedContent가 같이 써요. */
public enum Platform {
    YOUTUBE,
    INSTAGRAM,
    NAVER_BLOG,
    ETC;

    /** 호스트(소문자)로 링크 종류를 정해요. 접수(SourceUrlParser)와 카드 출처 표시(SRC-01)가 같은 규칙을 써요. */
    public static Platform fromHost(String host) {
        if (host == null) {
            return ETC;
        }
        String value = host.toLowerCase(Locale.ROOT);
        if (isHost(value, "youtube.com") || isHost(value, "youtu.be")) {
            return YOUTUBE;
        }
        if (isHost(value, "instagram.com")) {
            return INSTAGRAM;
        }
        if (isHost(value, "blog.naver.com") || value.equals("naver.me")) {
            return NAVER_BLOG;
        }
        return ETC;
    }

    private static boolean isHost(String host, String domain) {
        return host.equals(domain) || host.endsWith("." + domain);
    }
}
