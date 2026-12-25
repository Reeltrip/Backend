package com.reeltrip.infra.map;

import java.io.IOException;

/** 장소 ID로 Place Details를 불러요 (12-24 STO-05). 일시 오류(429·5xx·시간 초과·키 없음)는 IOException이에요. */
public interface PlaceDetailsClient {
    /** 좌표만 받아요. field mask id,location,movedPlaceId → Place Details Essentials SKU */
    PlaceLocation findLocation(String googlePlaceId) throws IOException;

    /**
     * 카드 상세에 보일 Google 값. 영업시간·리뷰 수·가격 때문에 Place Details Enterprise SKU예요.
     * 같은 요청으로 좌표도 받아 좌표 갱신을 같이 해요(가장 높은 SKU 하나로만 과금돼서 추가 요금 없음).
     */
    PlaceDetails findDetails(String googlePlaceId) throws IOException;
}
