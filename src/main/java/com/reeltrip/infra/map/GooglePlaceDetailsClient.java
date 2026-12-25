package com.reeltrip.infra.map;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.reeltrip.infra.http.BoundedHttp;

/**
 * Place Details (New) 호출 (12-24 STO-05). 한 요청은 field mask 안 가장 높은 SKU 하나로 과금돼요.
 * 좌표 갱신은 id·location·movedPlaceId만 요청해 Essentials SKU예요.
 */
@Component
public class GooglePlaceDetailsClient implements PlaceDetailsClient {
    static final String LOCATION_FIELD_MASK = "id,location,movedPlaceId";
    /** 카드 상세: 영업시간·리뷰 수·가격이 Enterprise SKU라 요청 하나가 Enterprise 1건이에요. 평점·리뷰 본문·사진은 받지 않아요. */
    static final String DETAILS_FIELD_MASK = "id,location,movedPlaceId,formattedAddress,regularOpeningHours.weekdayDescriptions,"
            + "userRatingCount,priceRange,priceLevel,googleMapsUri";
    private static final String BASE = "https://places.googleapis.com/v1/places/";

    private final BoundedHttp http;
    private final ObjectMapper mapper;
    private final String key;
    public GooglePlaceDetailsClient(BoundedHttp http,ObjectMapper mapper,@Value("${GOOGLE_MAPS_API_KEY:}") String key) {
        this.http=http; this.mapper=mapper; this.key=key;
    }

    @Override public PlaceLocation findLocation(String googlePlaceId) throws IOException {
        return location(googlePlaceId,get(googlePlaceId,LOCATION_FIELD_MASK));
    }

    @Override public PlaceDetails findDetails(String googlePlaceId) throws IOException {
        JsonNode root=get(googlePlaceId,DETAILS_FIELD_MASK);
        PlaceLocation location=location(googlePlaceId,root);
        if(location.status()!=PlaceLocation.Status.FOUND) { return PlaceDetails.of(location); }
        var hours=new java.util.ArrayList<String>();
        for(var hour:root.path("regularOpeningHours").path("weekdayDescriptions")) { if(hour.isTextual()) { hours.add(hour.asText()); } }
        String address=root.path("formattedAddress").asText("");
        String mapsUri=root.path("googleMapsUri").asText("");
        return new PlaceDetails(location,address.isBlank()?null:address,java.util.List.copyOf(hours),
                root.path("userRatingCount").canConvertToInt()?root.path("userRatingCount").asInt():null,
                GooglePlacesClient.priceText(root),mapsUri.startsWith("https://")?mapsUri:null);
    }

    private static PlaceLocation location(String googlePlaceId,JsonNode root) throws IOException {
        if(root==null) { return PlaceLocation.notFound(); }
        String moved=root.path("movedPlaceId").asText("");
        if(GooglePlacePhotoClient.PLACE_ID.matcher(moved).matches() && !moved.equals(googlePlaceId)) { return PlaceLocation.moved(moved); }
        String id=root.path("id").asText("");
        var location=root.path("location");
        if(!GooglePlacePhotoClient.PLACE_ID.matcher(id).matches()
                || !location.path("latitude").isNumber() || !location.path("longitude").isNumber()) {
            throw new IOException("장소 좌표 응답이 잘못됐어요.");
        }
        double lat=location.path("latitude").asDouble(),lng=location.path("longitude").asDouble();
        if(!Double.isFinite(lat)||!Double.isFinite(lng)||Math.abs(lat)>90||Math.abs(lng)>180) {
            throw new IOException("장소 좌표 응답이 잘못됐어요.");
        }
        return PlaceLocation.found(id,lat,lng);
    }

    /** 404(낡은 ID)는 null, 429는 PlacesQuotaExceededException이에요. 400은 키 오류일 수도 있어서 낡은 ID로 보지 않고 일시 오류로 둬요. */
    JsonNode get(String googlePlaceId,String fieldMask) throws IOException {
        if(key.isBlank()) { throw new IOException("장소 검색 설정이 필요해요."); }
        if(googlePlaceId==null || !GooglePlacePhotoClient.PLACE_ID.matcher(googlePlaceId).matches()) { throw new IOException("장소 ID가 잘못됐어요."); }
        var request=HttpRequest.newBuilder(URI.create(BASE+googlePlaceId+"?languageCode=ko")).timeout(Duration.ofSeconds(4))
                .header("X-Goog-Api-Key",key).header("X-Goog-FieldMask",fieldMask).GET().build();
        var response=http.send(request,256*1024,Duration.ofSeconds(5));
        if(response.statusCode()==404) { return null; }
        // 429는 할당량 초과예요. 갱신 작업이 그날(또는 이번 회차) 남은 호출을 멈추도록 따로 알려요.
        if(response.statusCode()==429) {
            throw PlacesQuotaExceededException.fromBody(new String(response.body(),java.nio.charset.StandardCharsets.UTF_8));
        }
        if(response.statusCode()!=200) { throw new IOException("장소 정보를 가져오지 못했어요."); }
        var root=mapper.readTree(response.body());
        if(root==null || !root.isObject()) { throw new IOException("장소 정보 응답이 잘못됐어요."); }
        return root;
    }
}
