package com.reeltrip.domain.source;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import com.reeltrip.domain.source.entity.Platform;
import com.reeltrip.domain.source.service.PlaceEnrichmentService;
import com.reeltrip.infra.ai.FakeLlmClient;
import com.reeltrip.infra.fetcher.FetchedContent;
import com.reeltrip.infra.map.*;

@SpringBootTest
class PlaceEnrichmentDefaultTest {
    @Autowired PlaceEnrichmentService service;
    @MockitoBean PlacesClient places;
    @MockitoBean PlaceDetailsClient details;

    @Test @DisplayName("환경 변수로 끄지 않은 실제 앱은 장소 카드에 장소 ID·좌표를 채우고 출처는 그대로 둔다. (2026-11-16 BE 2 결정, 12-24 STO-05)")
    void applicationDefaultsToPersistentEnrichment() throws Exception {
        // given
        when(places.searchIds(anyString())).thenReturn(List.of("ChIJabc"));
        when(details.findLocation("ChIJabc")).thenReturn(PlaceLocation.found("ChIJabc",35.0,135.0));
        var content=new FetchedContent(Platform.YOUTUBE,"https://youtu.be/abcDEF12345",null,null);
        // when
        var card=service.enrich(7L,content,new FakeLlmClient().extractCards(content)).getFirst();
        // then
        assertThat(card.sourceLinkId()).isEqualTo(7L);
        assertThat(card.sourceUrl()).isEqualTo(content.url());
        assertThat(card.sourceTimestampSec()).isEqualTo(42);
        assertThat(card.address()).isNull();
        assertThat(card.googlePlaceId()).isEqualTo("ChIJabc");
        assertThat(card.latitude()).isEqualTo(35.0);
        assertThat(card.longitude()).isEqualTo(135.0);
        verify(places, atLeastOnce()).searchIds(anyString());
        verify(places, never()).search(anyString());
    }
}
