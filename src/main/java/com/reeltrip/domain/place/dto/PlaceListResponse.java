package com.reeltrip.domain.place.dto;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import com.reeltrip.domain.place.entity.Category;
import com.reeltrip.domain.place.entity.Place;

/** GET /places 응답 (S3-1). categoryCounts는 8개 키를 0 포함 모두 담아요. */
public record PlaceListResponse(
        List<Item> places,
        Map<Category, Long> categoryCounts,
        int page,
        int size,
        long totalCount
) {

    public record Item(
            Long placeId,
            Category category,
            String name,
            String address,
            Double latitude,
            Double longitude,
            String imageUrl,
            String sourceUrl,
            // 원본 출처 배지 (SRC-01). 직접 추가한 카드는 MANUAL
            CardPlatform platform,
            String priceText,
            Integer reviewCount,
            // 카드 한 줄 요약에 바로 쓰는 값이에요. 목록 카드마다 상세를 따로 부르지 않게 같이 내려줘요.
            String openingHours,
            String accessText,
            String subType,
            String applicableRegion,
            String cost,
            // 사진 없는 카드의 지도 마커를 FE가 Google 사진으로 그릴 때 써요 (#91). 없으면 null
            String googlePlaceId
    ) {

        /** now: 30일 지난 Google 좌표를 null로 내리는 기준 시각 (12-24 STO-05) */
        public static Item from(Place place, LocalDateTime now) {
            return new Item(place.getPlaceId(), place.getCategory(), place.getName(), place.getAddress(),
                    PlaceResponse.toDouble(place.freshLatitude(now)), PlaceResponse.toDouble(place.freshLongitude(now)),
                    place.getImageUrl(), place.getSourceUrl(), CardPlatform.of(place), place.getPriceText(), place.getReviewCount(),
                    place.getOpeningHours(), place.getAccessText(),
                    place.getSubType(), place.getApplicableRegion(), place.getCost(), place.getGooglePlaceId());
        }
    }
}
