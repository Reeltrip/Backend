package com.reeltrip.domain.place.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.reeltrip.global.exception.BusinessException;

class PlaceDetailsRateLimiterTest {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Test
    @DisplayName("회원마다 분당 한도를 넘으면 429이고, 다음 분이나 다른 회원은 다시 부를 수 있다.")
    void perMinuteLimit() {
        // given: 분당 2회, 하루 100회
        var at = Instant.parse("2026-12-24T03:00:10Z");
        var limiter = new PlaceDetailsRateLimiter(Clock.fixed(at, SEOUL), 2, 100);
        // when / then
        limiter.check(1L);
        limiter.check(1L);
        assertThatThrownBy(() -> limiter.check(1L)).isInstanceOf(BusinessException.class)
                .hasMessage("장소 정보를 너무 자주 불러왔어요. 잠시 후 다시 시도해 주세요.");
        assertThatCode(() -> limiter.check(2L)).doesNotThrowAnyException();
        var nextMinute = new PlaceDetailsRateLimiter(Clock.fixed(at.plusSeconds(60), SEOUL), 2, 100);
        assertThatCode(() -> nextMinute.check(1L)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("하루 한도는 서울 자정에 다시 센다.")
    void perDayLimitResetsAtSeoulMidnight() {
        // given: 하루 1회. 서울 23:59와 다음 날 00:00
        var mutable = new MutableClock(Instant.parse("2026-12-24T14:59:00Z"));
        var limiter = new PlaceDetailsRateLimiter(mutable, 100, 1);
        limiter.check(1L);
        mutable.now = Instant.parse("2026-12-24T14:59:30Z");
        assertThatThrownBy(() -> limiter.check(1L)).isInstanceOf(BusinessException.class);
        // when: 서울 자정이 지나면
        mutable.now = Instant.parse("2026-12-24T15:00:00Z");
        // then
        assertThatCode(() -> limiter.check(1L)).doesNotThrowAnyException();
    }

    private static final class MutableClock extends Clock {
        Instant now;
        MutableClock(Instant now) { this.now = now; }
        @Override public ZoneId getZone() { return SEOUL; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }
}
