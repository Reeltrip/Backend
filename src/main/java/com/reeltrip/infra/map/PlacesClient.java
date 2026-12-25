package com.reeltrip.infra.map;

import java.io.IOException;
import java.util.List;

public interface PlacesClient {
    List<MapsPlace> search(String query) throws IOException;

    /**
     * 검색어로 장소 ID만 찾아요 (Text Search IDs Only, 무료 SKU). 링크 분석 보강과 낡은 ID를 다시 찾을 때 써요 (12-24 STO-05).
     * 주소·영업시간 같은 Google 값은 받지 않아요. 기본 구현은 search를 써서 기존 가짜 구현도 그대로 동작해요.
     */
    default List<String> searchIds(String query) throws IOException {
        return search(query).stream().map(MapsPlace::googlePlaceId).toList();
    }
}
