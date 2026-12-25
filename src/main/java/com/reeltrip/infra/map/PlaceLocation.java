package com.reeltrip.infra.map;

/**
 * 장소 ID로 받은 좌표 (12-24 STO-05). Places 좌표는 30일까지만 둘 수 있어서 이 값으로 주기적으로 다시 받아요.
 * FOUND: googlePlaceId(Google이 돌려준 지금 ID)와 좌표가 있어요.
 * MOVED: 가게가 옮겨 새 ID(movedPlaceId)만 있어요. 좌표는 새 ID로 다시 받아요.
 * NOT_FOUND: 낡은 ID예요(Google 404). 이름·도시로 다시 찾아야 해요.
 */
public record PlaceLocation(Status status, String googlePlaceId, Double latitude, Double longitude, String movedPlaceId) {
    public enum Status { FOUND, MOVED, NOT_FOUND }

    public static PlaceLocation found(String googlePlaceId, double latitude, double longitude) {
        return new PlaceLocation(Status.FOUND, googlePlaceId, latitude, longitude, null);
    }

    public static PlaceLocation moved(String movedPlaceId) {
        return new PlaceLocation(Status.MOVED, null, null, null, movedPlaceId);
    }

    public static PlaceLocation notFound() {
        return new PlaceLocation(Status.NOT_FOUND, null, null, null, null);
    }
}
