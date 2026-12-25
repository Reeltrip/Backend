package com.reeltrip.domain.source;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import com.reeltrip.domain.place.entity.Category;
import com.reeltrip.domain.source.entity.Platform;
import com.reeltrip.domain.source.service.PlaceEnrichmentService;
import com.reeltrip.infra.ai.ExtractionResult;
import com.reeltrip.infra.ai.PlaceDraft;
import com.reeltrip.infra.fetcher.FetchedContent;
import com.reeltrip.infra.map.PlaceDetailsClient;
import com.reeltrip.infra.map.PlaceLocation;
import com.reeltrip.infra.map.PlacesClient;

class PlaceEnrichmentTest {
    private final PlacesClient places=mock(PlacesClient.class);
    private final PlaceDetailsClient details=mock(PlaceDetailsClient.class);
    private final FetchedContent content=new FetchedContent(Platform.YOUTUBE,"https://youtu.be/abcDEF12345",null,"https://i.ytimg.com/vi/abcDEF12345/hqdefault.jpg");

    @Test @DisplayName("기본 비활성 상태는 Google을 부르지 않고 출처·시점·도시·null을 유지한다.")
    void disabledKeepsDraftAndTrustedSource() {
        // given / when
        var result=new PlaceEnrichmentService(places,details,false).enrich(7L,content,new ExtractionResult("교토",List.of(draft(Category.FOOD))));
        // then
        var card=result.getFirst();
        assertThat(card.sourceLinkId()).isEqualTo(7L); assertThat(card.sourceUrl()).isEqualTo(content.url());
        assertThat(card.sourceTimestampSec()).isEqualTo(42); assertThat(card.city()).isEqualTo("교토");
        assertThat(card.address()).isNull(); assertThat(card.imageUrl()).isEqualTo(content.thumbnailUrl());
        verifyNoInteractions(places,details);
    }

    @Test @DisplayName("분석 카드에는 Google 장소 ID와 좌표만 채우고 주소·영업시간·리뷰 수·Google 가격은 넣지 않는다 (12-24 STO-05).")
    void storesOnlyPlaceIdAndCoordinates() throws Exception {
        // given
        when(places.searchIds(anyString())).thenReturn(List.of("ChIJabc","ChIJother"));
        when(details.findLocation("ChIJabc")).thenReturn(PlaceLocation.found("ChIJabc",35.0,135.0));
        // when
        var cards=new PlaceEnrichmentService(places,details,true).enrich(7L,content,new ExtractionResult("교토",List.of(draft(Category.FOOD),draft(Category.TIP))));
        // then
        var food=cards.getFirst();
        assertThat(food.googlePlaceId()).isEqualTo("ChIJabc");
        assertThat(food.latitude()).isEqualTo(35.0); assertThat(food.longitude()).isEqualTo(135.0);
        assertThat(food.address()).isNull(); assertThat(food.openingHours()).isNull(); assertThat(food.reviewCount()).isNull();
        assertThat(food.name()).isEqualTo("가게"); assertThat(food.priceText()).isEqualTo("¥500");
        assertThat(cards.get(1).googlePlaceId()).isNull();
        verify(places,times(1)).searchIds("가게 교토");
        verify(places,never()).search(anyString());
        verify(details,times(1)).findLocation("ChIJabc");
    }

    @Test @DisplayName("AI가 가격을 못 뽑았으면 Google 가격으로 채우지 않고 비워 둔다. 가격은 상세에서 불러온다.")
    void doesNotFillPriceFromGoogle() throws Exception {
        // given
        when(places.searchIds(anyString())).thenReturn(List.of("ChIJabc"));
        when(details.findLocation("ChIJabc")).thenReturn(PlaceLocation.found("ChIJabc",35.0,135.0));
        // when
        var result=new PlaceEnrichmentService(places,details,true).enrich(7L,content,
                new ExtractionResult("교토",List.of(draft(Category.FOOD,null),draft(Category.FOOD,"¥500"))));
        // then
        assertThat(result).extracting(PlaceDraft::priceText).containsExactly(null,"¥500");
    }

    @Test @DisplayName("가게가 옮겼으면 새 장소 ID로 좌표를 받는다.")
    void followsMovedPlace() throws Exception {
        // given
        when(places.searchIds(anyString())).thenReturn(List.of("ChIJold"));
        when(details.findLocation("ChIJold")).thenReturn(PlaceLocation.moved("ChIJnew"));
        when(details.findLocation("ChIJnew")).thenReturn(PlaceLocation.found("ChIJnew",34.0,135.5));
        // when
        var card=new PlaceEnrichmentService(places,details,true).enrich(7L,content,new ExtractionResult("교토",List.of(draft(Category.FOOD)))).getFirst();
        // then
        assertThat(card.googlePlaceId()).isEqualTo("ChIJnew"); assertThat(card.latitude()).isEqualTo(34.0);
    }

    @Test @DisplayName("장소를 못 찾거나 검색이 실패해도 초안은 남긴다.")
    void searchFailureDoesNotLoseCards() throws Exception {
        // given
        when(places.searchIds(anyString())).thenThrow(new java.io.IOException());
        // when / then
        assertThat(new PlaceEnrichmentService(places,details,true).enrich(7L,content,new ExtractionResult(null,List.of(draft(Category.FOOD)))))
                .hasSize(1).first().satisfies(card->{
                    assertThat(card.googlePlaceId()).isNull(); assertThat(card.latitude()).isNull();
                });
    }

    @Test @DisplayName("장소 ID를 찾은 뒤 좌표 조회가 429·오류로 실패해도 ID는 남겨, 좌표 없이 저장되고 갱신 작업이 채우게 한다.")
    void locationFailureKeepsPlaceId() throws Exception {
        // given
        when(places.searchIds(anyString())).thenReturn(List.of("ChIJabc"));
        when(details.findLocation("ChIJabc")).thenThrow(new com.reeltrip.infra.map.PlacesQuotaExceededException(true));
        // when / then
        assertThat(new PlaceEnrichmentService(places,details,true).enrich(7L,content,new ExtractionResult(null,List.of(draft(Category.FOOD)))))
                .first().satisfies(card->{ assertThat(card.googlePlaceId()).isEqualTo("ChIJabc"); assertThat(card.latitude()).isNull(); });
        // given: 그 밖의 오류
        reset(details); when(details.findLocation("ChIJabc")).thenThrow(new java.io.IOException("500"));
        // when / then
        assertThat(new PlaceEnrichmentService(places,details,true).enrich(7L,content,new ExtractionResult(null,List.of(draft(Category.FOOD)))))
                .first().satisfies(card->assertThat(card.googlePlaceId()).isEqualTo("ChIJabc"));
    }

    @Test @DisplayName("Google이 찾은 장소 ID를 모른다고(404) 하면 지금처럼 ID 없이 초안만 남긴다.")
    void notFoundDropsPlaceId() throws Exception {
        // given
        when(places.searchIds(anyString())).thenReturn(List.of("ChIJgone"));
        when(details.findLocation("ChIJgone")).thenReturn(PlaceLocation.notFound());
        // when / then
        assertThat(new PlaceEnrichmentService(places,details,true).enrich(7L,content,new ExtractionResult(null,List.of(draft(Category.FOOD)))))
                .first().satisfies(card->{ assertThat(card.googlePlaceId()).isNull(); assertThat(card.latitude()).isNull(); });
    }

    @Test @DisplayName("장소 사진을 못 찾으면 유튜브 썸네일만 대신 쓰고, 인스타·네이버 사진은 카드에 넣지 않는다 (12-21 STO-02).")
    void onlyYoutubeThumbnailFillsMissingImage() {
        // given: 같은 초안을 유튜브·인스타·네이버 링크에서 받음
        var service=new PlaceEnrichmentService(places,details,false);
        var instagram=new FetchedContent(Platform.INSTAGRAM,"https://www.instagram.com/reel/ABC/","캡션","https://scontent.cdninstagram.com/v/1.jpg?oe=1");
        var naver=new FetchedContent(Platform.NAVER_BLOG,"https://blog.naver.com/a/1","본문","https://blogthumb.pstatic.net/1.jpg");
        // when
        var fromYoutube=service.enrich(7L,content,new ExtractionResult("교토",List.of(draft(Category.FOOD)))).getFirst();
        var fromInstagram=service.enrich(7L,instagram,new ExtractionResult("교토",List.of(draft(Category.FOOD),draft(Category.TIP))));
        var fromNaver=service.enrich(7L,naver,new ExtractionResult("교토",List.of(draft(Category.FOOD)))).getFirst();
        // then
        assertThat(fromYoutube.imageUrl()).isEqualTo(content.thumbnailUrl());
        assertThat(fromInstagram).extracting(PlaceDraft::imageUrl).containsOnlyNulls();
        assertThat(fromNaver.imageUrl()).isNull();
    }

    private static PlaceDraft draft(Category category,String priceText) {
        return new PlaceDraft(null,category,"가게",null,null,null,null,null,null,"untrusted",42,
                List.of("여행"),priceText,null,null,null,null,null,null,null,null,null,null,null);
    }

    private static PlaceDraft draft(Category category) {
        return new PlaceDraft(null,category,"가게",null,null,null,null,null,null,"untrusted",42,
                List.of("여행"),"¥500",null,null,null,null,null,null,null,null,null,null,null);
    }
}
