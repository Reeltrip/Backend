package com.reeltrip.infra.map;

import java.io.IOException;

/**
 * Google Places가 429(할당량 초과)를 돌려줬어요 (12-24 STO-05).
 * 하루 할당량은 태평양 시간 자정에 다시 채워져요. 분당 한도인지 알 수 없으면 하루 한도로 봐요(더 안전해서).
 */
public class PlacesQuotaExceededException extends IOException {
    private final boolean isDaily;

    public PlacesQuotaExceededException(boolean isDaily) {
        super(isDaily ? "장소 정보 하루 할당량을 다 썼어요." : "장소 정보 분당 한도를 넘었어요.");
        this.isDaily = isDaily;
    }

    public boolean isDaily() {
        return isDaily;
    }

    /** 429 응답 본문으로 분당 한도인지 가려요. quota_limit·quota_unit·message에 분 단위 표시가 있을 때만 분당이에요. */
    static PlacesQuotaExceededException fromBody(String body) {
        String text = body == null ? "" : body;
        boolean isPerMinute = text.contains("PerMinute") || text.contains("/min/") || text.contains("per minute");
        return new PlacesQuotaExceededException(!isPerMinute);
    }
}
