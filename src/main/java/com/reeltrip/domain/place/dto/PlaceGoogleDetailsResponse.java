package com.reeltrip.domain.place.dto;

/**
 * GET /places/{placeId}/google-details (S3-2 카드 보기, 12-24 STO-05). Google에서 그때 불러온 값이에요.
 * 서버는 이 값을 저장하지 않고 응답에 Cache-Control: no-store를 붙여요. 값이 없으면 null이에요.
 * FE는 카드에 사용자가 고친 값이 있으면 그 값을, 없을 때만 이 값을 보여 줘요.
 *
 * @param openingHours  요일별 영업시간을 "; "로 이은 한 줄 (100자에서 요일 단위로 자르고 "…")
 * @param priceText     Google 가격 범위·수준 문구 (예: ¥1,000~2,000, 가격대 보통). 숙소는 항상 null
 * @param googleMapsUri Google 지도 원문 링크 (출처 표시용)
 */
public record PlaceGoogleDetailsResponse(
        Long placeId,
        String googlePlaceId,
        String address,
        String openingHours,
        Integer reviewCount,
        String priceText,
        String googleMapsUri
) {
    public static PlaceGoogleDetailsResponse empty(Long placeId, String googlePlaceId) {
        return new PlaceGoogleDetailsResponse(placeId, googlePlaceId, null, null, null, null, null);
    }
}
