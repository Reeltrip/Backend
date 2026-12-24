package com.reeltrip.domain.source.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.reeltrip.domain.source.repository.SourceLinkRepository;
import com.reeltrip.global.config.TimeConfig;
import com.reeltrip.global.exception.BusinessException;

class AnalysisDailyLimitTest {

    private final SourceLinkRepository links = mock(SourceLinkRepository.class);
    // 서울 2026-12-24 00:30 = UTC 2026-12-23 15:30
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-23T15:30:00Z"), TimeConfig.SEOUL);

    @Test
    @DisplayName("서울 날짜의 0시부터 센 링크 수에 이번 요청을 더해 한도를 넘으면 막는다. UTC로는 아직 어제여도 서울 기준이다.")
    void countsFromSeoulMidnight() {
        // given
        when(links.countAnalyzedSince(eq(1L), any(), eq("DUPLICATE_SOURCE"))).thenReturn(28L);
        var limit = new AnalysisDailyLimit(links, clock, 30, "", "", "");
        // when / then
        assertThatCode(() -> limit.check(1L, 2)).doesNotThrowAnyException();
        assertThatThrownBy(() -> limit.check(1L, 3)).isInstanceOf(BusinessException.class);
        verify(links, org.mockito.Mockito.atLeastOnce())
                .countAnalyzedSince(1L, LocalDateTime.parse("2026-12-24T00:00:00"), "DUPLICATE_SOURCE");
    }

    @Test
    @DisplayName("관리자·데모·예외 목록 회원과 한도 0(끔)은 세지도 않는다.")
    void exemptUsersAndDisabled() {
        // given
        var limit = new AnalysisDailyLimit(links, clock, 30, "7, 8", "9", "10");
        var off = new AnalysisDailyLimit(links, clock, 0, "", "", "");
        // when / then
        for (long id : new long[] {7, 8, 9, 10}) {
            assertThatCode(() -> limit.check(id, 100)).doesNotThrowAnyException();
        }
        assertThatCode(() -> off.check(1L, 100)).doesNotThrowAnyException();
        verifyNoInteractions(links);
    }

    @Test
    @DisplayName("예외 회원 ID 설정이 숫자가 아니면 서버가 뜨지 않게 바로 실패한다.")
    void badExemptConfig_failsFast() {
        assertThatThrownBy(() -> new AnalysisDailyLimit(links, clock, 30, "abc", "", ""))
                .isInstanceOf(IllegalStateException.class);
        verify(links, org.mockito.Mockito.never()).countAnalyzedSince(anyLong(), any(), any());
    }
}
