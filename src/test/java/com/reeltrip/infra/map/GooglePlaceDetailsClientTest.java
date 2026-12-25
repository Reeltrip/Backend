package com.reeltrip.infra.map;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.reeltrip.infra.http.BoundedHttp;

/** 12-24 STO-05 Place Details·Text Search IDs Only 호출. 실제 Google 대신 저장해 둔 응답 JSON이에요. */
class GooglePlaceDetailsClientTest {
    private final BoundedHttp http=mock(BoundedHttp.class);

    @Test @DisplayName("좌표 갱신은 id·location·movedPlaceId만 요청해 Essentials SKU로 부르고, 키는 헤더에만 넣는다.")
    void locationUsesEssentialsFieldMask() throws Exception {
        // given
        var ok=response(200,"{\"id\":\"ChIJnow\",\"location\":{\"latitude\":34.69,\"longitude\":135.50}}");
        when(http.send(any(),anyInt(),any())).thenReturn(ok);
        // when
        var location=new GooglePlaceDetailsClient(http,new ObjectMapper(),"test-key").findLocation("ChIJold");
        // then
        assertThat(location).isEqualTo(PlaceLocation.found("ChIJnow",34.69,135.50));
        var request=ArgumentCaptor.forClass(HttpRequest.class); verify(http).send(request.capture(),anyInt(),any());
        assertThat(request.getValue().uri().toString()).isEqualTo("https://places.googleapis.com/v1/places/ChIJold?languageCode=ko");
        assertThat(request.getValue().headers().firstValue("X-Goog-FieldMask")).contains("id,location,movedPlaceId");
        assertThat(request.getValue().headers().firstValue("X-Goog-Api-Key")).contains("test-key");
        assertThat(request.getValue().uri().toString()).doesNotContain("test-key");
    }

    @Test @DisplayName("옮긴 가게는 새 ID를, 낡은 ID(404)는 NOT_FOUND를 돌려주고, 400·5xx·이상한 좌표는 일시 오류로 둔다.")
    void movedNotFoundAndErrors() throws Exception {
        // given / when / then
        { var r=response(200,"{\"id\":\"ChIJold\",\"movedPlaceId\":\"ChIJnew\"}"); when(http.send(any(),anyInt(),any())).thenReturn(r); }
        assertThat(client().findLocation("ChIJold")).isEqualTo(PlaceLocation.moved("ChIJnew"));
        { var r=response(404,"{}"); when(http.send(any(),anyInt(),any())).thenReturn(r); }
        assertThat(client().findLocation("ChIJold")).isEqualTo(PlaceLocation.notFound());
        { var r=response(400,"{}"); when(http.send(any(),anyInt(),any())).thenReturn(r); }
        assertThatThrownBy(()->client().findLocation("ChIJold")).isInstanceOf(IOException.class);
        { var r=response(503,"{}"); when(http.send(any(),anyInt(),any())).thenReturn(r); }
        assertThatThrownBy(()->client().findLocation("ChIJold")).isInstanceOf(IOException.class);
        { var r=response(200,"{\"id\":\"ChIJold\",\"location\":{\"latitude\":120,\"longitude\":1}}"); when(http.send(any(),anyInt(),any())).thenReturn(r); }
        assertThatThrownBy(()->client().findLocation("ChIJold")).isInstanceOf(IOException.class);
    }

    @Test @DisplayName("429는 할당량 초과로 알리고, 분당 한도 표시가 있을 때만 분당으로, 그 밖은 하루 한도로 본다.")
    void quotaExceededIsTyped() throws Exception {
        // given / when / then
        String daily="{\"error\":{\"code\":429,\"status\":\"RESOURCE_EXHAUSTED\",\"details\":[{\"metadata\":"
                +"{\"quota_limit\":\"GetPlaceRequestsPerDayPerProject\",\"quota_unit\":\"1/d/{project}\"}}]}}";
        { var r=response(429,daily); when(http.send(any(),anyInt(),any())).thenReturn(r); }
        assertThatThrownBy(()->client().findLocation("ChIJold")).isInstanceOfSatisfying(PlacesQuotaExceededException.class,
                e->assertThat(e.isDaily()).isTrue());
        String minute="{\"error\":{\"code\":429,\"details\":[{\"metadata\":{\"quota_limit\":\"GetPlaceRequestsPerMinutePerProject\"}}]}}";
        { var r=response(429,minute); when(http.send(any(),anyInt(),any())).thenReturn(r); }
        assertThatThrownBy(()->client().findLocation("ChIJold")).isInstanceOfSatisfying(PlacesQuotaExceededException.class,
                e->assertThat(e.isDaily()).isFalse());
        { var r=response(429,""); when(http.send(any(),anyInt(),any())).thenReturn(r); }
        assertThatThrownBy(()->client().findLocation("ChIJold")).isInstanceOfSatisfying(PlacesQuotaExceededException.class,
                e->assertThat(e.isDaily()).isTrue());
    }

    @Test @DisplayName("키가 없거나 장소 ID 형식이 이상하면 Google을 부르지 않는다.")
    void failsClosedBeforeCalling() {
        assertThatThrownBy(()->new GooglePlaceDetailsClient(http,new ObjectMapper(),"").findLocation("ChIJabc")).isInstanceOf(IOException.class);
        assertThatThrownBy(()->client().findLocation("a/../b")).isInstanceOf(IOException.class);
        verifyNoInteractions(http);
    }

    @Test @DisplayName("분석 보강의 장소 검색은 places.id만 요청해 무료 IDs Only SKU로 부르고 형식이 맞는 ID만 돌려준다.")
    void searchIdsUsesIdOnlyMask() throws Exception {
        // given
        { var r=response(200,"{\"places\":[{\"id\":\"ChIJa\"},{\"id\":\"bad/id\"},{\"id\":\"ChIJb\"}]}"); when(http.send(any(),anyInt(),any())).thenReturn(r); }
        // when
        var ids=new GooglePlacesClient(http,new ObjectMapper(),"test-key").searchIds("이치란 후쿠오카");
        // then
        assertThat(ids).containsExactly("ChIJa","ChIJb");
        var request=ArgumentCaptor.forClass(HttpRequest.class); verify(http).send(request.capture(),anyInt(),any());
        assertThat(request.getValue().headers().firstValue("X-Goog-FieldMask")).contains("places.id");
    }

    @Test @DisplayName("카드 상세는 영업시간·리뷰 수·가격까지 한 요청(Enterprise 1건)으로 받고 평점·리뷰 본문·사진은 요청하지 않는다.")
    void detailsUsesSingleEnterpriseRequest() throws Exception {
        // given
        String body="{\"id\":\"ChIJa\",\"location\":{\"latitude\":34.6,\"longitude\":135.5},\"formattedAddress\":\"오사카 주소\","
                +"\"regularOpeningHours\":{\"weekdayDescriptions\":[\"월요일: 10:00~22:00\"]},\"userRatingCount\":120,"
                +"\"priceRange\":{\"startPrice\":{\"currencyCode\":\"JPY\",\"units\":\"1000\"},\"endPrice\":{\"currencyCode\":\"JPY\",\"units\":\"2000\"}},"
                +"\"googleMapsUri\":\"https://maps.google.com/?cid=1\"}";
        { var r=response(200,body); when(http.send(any(),anyInt(),any())).thenReturn(r); }
        // when
        var details=client().findDetails("ChIJa");
        // then
        assertThat(details.location()).isEqualTo(PlaceLocation.found("ChIJa",34.6,135.5));
        assertThat(details.address()).isEqualTo("오사카 주소");
        assertThat(details.openingHours()).containsExactly("월요일: 10:00~22:00");
        assertThat(details.reviewCount()).isEqualTo(120);
        assertThat(details.priceText()).isEqualTo("¥1,000~2,000");
        assertThat(details.googleMapsUri()).isEqualTo("https://maps.google.com/?cid=1");
        var request=ArgumentCaptor.forClass(HttpRequest.class); verify(http,times(1)).send(request.capture(),anyInt(),any());
        String mask=request.getValue().headers().firstValue("X-Goog-FieldMask").orElseThrow();
        assertThat(mask).contains("formattedAddress","regularOpeningHours.weekdayDescriptions","userRatingCount","priceRange","priceLevel","location","googleMapsUri");
        assertThat(mask).doesNotContain("rating,").doesNotContain("reviews").doesNotContain("photos").doesNotContain("displayName");
    }

    private GooglePlaceDetailsClient client() { return new GooglePlaceDetailsClient(http,new ObjectMapper(),"k"); }

    @SuppressWarnings("unchecked")
    private static HttpResponse<byte[]> response(int status,String body) {
        var response=mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(body.getBytes(StandardCharsets.UTF_8));
        return response;
    }
}
