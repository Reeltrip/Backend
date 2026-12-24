package com.reeltrip.domain.source.service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import com.reeltrip.domain.source.entity.Platform;
import com.reeltrip.infra.ai.ExtractionResult;
import com.reeltrip.infra.ai.PlaceDraft;
import com.reeltrip.infra.fetcher.FetchedContent;
import com.reeltrip.infra.map.PlaceDetailsClient;
import com.reeltrip.infra.map.PlaceLocation;
import com.reeltrip.infra.map.PlacesClient;

/**
 * 링크 분석 카드 초안에 Google 장소 ID와 좌표만 채워요 (12-24 STO-05).
 * Places 약관상 장소 ID만 계속 둘 수 있고 좌표는 30일까지, 주소·영업시간·리뷰 수·가격은 저장할 수 없어요.
 * 그래서 Text Search는 ID만(무료 SKU), 좌표는 Place Details Essentials로 받아요. 주소 등은 카드 상세에서 그때그때 불러와요.
 */
@Service
public class PlaceEnrichmentService {
    /** 링크 하나에서 보강할 장소 카드 수. 카드당 Google 호출 2번이에요. */
    static final int MAX_ENRICHED_CARDS=10;

    private final PlacesClient places;
    private final PlaceDetailsClient details;
    private final boolean enabled;
    // AI는 좌표를 만들지 않아서(LLM이 지어낸 위치 방지) 보강이 꺼져 있으면 장소 카드를 저장할 수 없어요. 그래서 기본은 켬.
    public PlaceEnrichmentService(PlacesClient places,PlaceDetailsClient details,
            @Value("${app.maps.persist-enrichment:true}") boolean enabled) {
        this.places=places; this.details=details; this.enabled=enabled;
    }

    public List<PlaceDraft> enrich(Long linkId,FetchedContent content,ExtractionResult result) {
        var drafts=new ArrayList<PlaceDraft>();
        int attempts=0;
        for(var draft:result.cards()) {
            PlaceLocation place=null;
            if(enabled && draft.category().isPlace() && attempts<MAX_ENRICHED_CARDS && !Thread.currentThread().isInterrupted()) {
                attempts++;
                String city=draft.city()==null?result.city():draft.city();
                place=locate(draft.name()+(city==null?"":" "+city));
            }
            drafts.add(new PlaceDraft(linkId,draft.category(),draft.name(),draft.address(),
                    place==null?draft.latitude():place.latitude(),place==null?draft.longitude():place.longitude(),
                    place==null?draft.googlePlaceId():place.googlePlaceId(),draft.city()==null?result.city():draft.city(),
                    draft.imageUrl()==null?fallbackImage(content):draft.imageUrl(),content.url(),draft.sourceTimestampSec(),
                    draft.keyPoints(),draft.priceText(),draft.reviewCount(),draft.openingHours(),draft.accessText(),draft.memo(),
                    draft.subType(),draft.applicableRegion(),draft.cost(),draft.benefit(),draft.method(),draft.placeText(),draft.caution()));
        }
        return List.copyOf(drafts);
    }

    /** 첫 검색 결과의 좌표. 가게가 옮겼으면 새 ID로 한 번 더 받아요. 못 찾거나 실패하면 null(초안만 유지). */
    private PlaceLocation locate(String query) {
        try {
            String id=places.searchIds(query.substring(0,Math.min(query.length(),200))).stream().findFirst().orElse(null);
            if(id==null) { return null; }
            var location=details.findLocation(id);
            if(location.status()==PlaceLocation.Status.MOVED) { location=details.findLocation(location.movedPlaceId()); }
            return location.status()==PlaceLocation.Status.FOUND?location:null;
        } catch(IOException | RuntimeException ignored) {
            return null; // 정보가 없으면 초안을 유지해요.
        }
    }

    /**
     * 장소 사진을 못 찾았을 때 대신 쓸 원본 사진. 유튜브 썸네일만 써요.
     * 인스타·네이버 사진은 서버에 두지 않아요(12-21 STO-02). 카드에는 Google 장소 사진이나 카테고리 기본 이미지가 보여요.
     */
    private static String fallbackImage(FetchedContent content) {
        return content.platform()==Platform.YOUTUBE?content.thumbnailUrl():null;
    }
}
