package com.reeltrip.infra.map;

import java.util.List;

/**
 * Google 장소 사진 한 장이에요. photoUrl은 Google이 잠깐만 열어 주는 주소라 DB·Storage에 저장하지 않아요.
 * 사진이 없으면 photoUrl이 null이에요.
 */
public record MapsPhoto(String photoUrl, List<MapsPlace.Attribution> attributions,
        /** 이 사진을 Google 지도에서 여는 주소(SRC-02 "원본 보기"). 사진 정보에 같이 오는 값이라 호출이 늘지 않아요. 없으면 null */
        String googleMapsUri) {
    public static final MapsPhoto NONE = new MapsPhoto(null, List.of(), null);

    public MapsPhoto(String photoUrl, List<MapsPlace.Attribution> attributions) {
        this(photoUrl, attributions, null);
    }
}
