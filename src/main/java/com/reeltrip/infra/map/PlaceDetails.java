package com.reeltrip.infra.map;

import java.util.List;

/**
 * 카드 상세에 보일 Google 장소 값 (12-24 STO-05). DB·메모리에 저장하지 않고 응답으로만 내려요(Maps 약관 3.2.3(b)).
 * status·googlePlaceId·movedPlaceId·좌표는 PlaceLocation과 같은 뜻이에요. 값이 없으면 null·빈 목록이에요.
 */
public record PlaceDetails(PlaceLocation location, String address, List<String> openingHours, Integer reviewCount,
        String priceText, String googleMapsUri) {

    public static PlaceDetails of(PlaceLocation location) {
        return new PlaceDetails(location, null, List.of(), null, null, null);
    }
}
