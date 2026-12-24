package com.reeltrip.domain.place.dto;

import java.net.URI;

import com.reeltrip.domain.place.entity.Place;
import com.reeltrip.domain.source.entity.Platform;

/**
 * 카드 원본 출처 (SRC-01). 링크 분석 카드는 원본 링크 종류, 직접 추가한 카드는 MANUAL이에요.
 * 목록에서 source_link를 더 읽지 않으려고 카드에 저장된 원본 주소(source_url)의 호스트로 정해요.
 */
public enum CardPlatform {
    YOUTUBE,
    INSTAGRAM,
    NAVER_BLOG,
    ETC,
    MANUAL;

    public static CardPlatform of(Place place) {
        if (place.getSourceLink() == null) {
            return MANUAL;
        }
        return switch (Platform.fromHost(hostOf(place.getSourceUrl()))) {
            case YOUTUBE -> YOUTUBE;
            case INSTAGRAM -> INSTAGRAM;
            case NAVER_BLOG -> NAVER_BLOG;
            case ETC -> ETC;
        };
    }

    private static String hostOf(String url) {
        if (url == null) {
            return null;
        }
        try {
            return URI.create(url.strip()).getHost();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
