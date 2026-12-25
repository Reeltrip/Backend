package com.reeltrip.infra.map;

import java.io.IOException;

/** 장소 ID로 Place Details를 불러요 (12-24 STO-05). 일시 오류(429·5xx·시간 초과·키 없음)는 IOException이에요. */
public interface PlaceDetailsClient {
    /** 좌표만 받아요. field mask id,location,movedPlaceId → Place Details Essentials SKU */
    PlaceLocation findLocation(String googlePlaceId) throws IOException;
}
