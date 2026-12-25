package com.reeltrip.domain.place.entity;

import java.math.BigDecimal;
import java.util.List;

/**
 * 카드에서 사용자가 쓰거나 고칠 수 있는 값 묶음. Place를 만들거나 통째로 고칠 때 넘겨요.
 * 필수 항목 검사는 PlaceService가 해요 (엔티티는 검사하지 않음).
 */
public record PlaceContent(
        Category category,
        String name,
        String address,
        BigDecimal latitude,
        BigDecimal longitude,
        String googlePlaceId,
        String city,
        String imageUrl,
        String sourceUrl,
        Integer sourceTimestampSec,
        List<String> keyPoints,
        String priceText,
        Integer reviewCount,
        String openingHours,
        String accessText,
        String memo,
        String subType,
        String applicableRegion,
        String cost,
        String benefit,
        String method,
        String placeText,
        String caution
) {
    /** 사진 주소만 바꾼 복사본 (#87 저장소로 옮긴 주소를 넣을 때) */
    public PlaceContent withImageUrl(String newImageUrl) {
        return new PlaceContent(category, name, address, latitude, longitude, googlePlaceId, city, newImageUrl, sourceUrl,
                sourceTimestampSec, keyPoints, priceText, reviewCount, openingHours, accessText, memo, subType,
                applicableRegion, cost, benefit, method, placeText, caution);
    }

    /**
     * Google에서 온 값 중 저장하면 안 되는 것을 비운 복사본 (12-24 STO-05, Maps 약관 3.2.3(b)).
     * 리뷰 수는 Google 값뿐이라 항상 비워요. 장소 ID가 있는 카드의 주소·영업시간은 장소 검색·분석 보강이 넣은
     * Google 값이라 비워요(상세 화면이 GET /places/{placeId}/google-details로 그때그때 불러와요).
     */
    public PlaceContent withoutGoogleContent() {
        boolean fromGoogle = googlePlaceId != null && !googlePlaceId.isBlank();
        return new PlaceContent(category, name, fromGoogle ? null : address, latitude, longitude, googlePlaceId, city,
                imageUrl, sourceUrl, sourceTimestampSec, keyPoints, priceText, null, fromGoogle ? null : openingHours,
                accessText, memo, subType, applicableRegion, cost, benefit, method, placeText, caution);
    }

    /** 좌표만 비운 복사본 (30일 지난 분석 초안의 좌표를 버릴 때) */
    public PlaceContent withoutCoordinates() {
        return new PlaceContent(category, name, address, null, null, googlePlaceId, city, imageUrl, sourceUrl,
                sourceTimestampSec, keyPoints, priceText, reviewCount, openingHours, accessText, memo, subType,
                applicableRegion, cost, benefit, method, placeText, caution);
    }

    public boolean hasGooglePlaceId() {
        return googlePlaceId != null && !googlePlaceId.isBlank();
    }
}
