package com.reeltrip.domain.place.service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.reeltrip.global.exception.BusinessException;
import com.reeltrip.global.exception.ErrorCode;

/**
 * 카드 상세 Google 조회의 회원별 제한 (12-24 STO-05). 기본 분당 30회·하루 300회. 한 번이 Place Details Enterprise 1건이라
 * 비용이 갑자기 늘지 않게 막아요. 서버 메모리 카운터라 인스턴스마다 따로 세요(운영은 1대). 재시작하면 처음부터 세요.
 */
@Component
public class PlaceDetailsRateLimiter {
    private static final long WINDOW_MILLIS = 60_000;
    private static final int MAX_TRACKED = 10_000;

    private final Clock clock;
    private final int limitPerMinute;
    private final int limitPerDay;
    private final ConcurrentHashMap<Long, Counter> counters = new ConcurrentHashMap<>();

    public PlaceDetailsRateLimiter(Clock clock,
            @Value("${app.places.details.limit-per-minute:30}") int limitPerMinute,
            @Value("${app.places.details.limit-per-day:300}") int limitPerDay) {
        this.clock = clock;
        this.limitPerMinute = limitPerMinute;
        this.limitPerDay = limitPerDay;
    }

    /** Google을 부르기 전에 한 번 세요. 넘으면 429예요. */
    public void check(Long userId) {
        long minute = clock.instant().toEpochMilli() / WINDOW_MILLIS;
        LocalDate day = LocalDate.now(clock);
        if (counters.size() > MAX_TRACKED) {
            counters.values().removeIf(counter -> !counter.day().equals(day));
        }
        Counter counter = counters.compute(userId, (key, current) -> {
            if (current == null || !current.day().equals(day)) {
                return new Counter(day, minute, 1, 1);
            }
            int perMinute = current.minute() == minute ? current.perMinute() + 1 : 1;
            return new Counter(day, minute, perMinute, current.perDay() + 1);
        });
        if (counter.perMinute() > limitPerMinute || counter.perDay() > limitPerDay) {
            throw new BusinessException(ErrorCode.PLACE_DETAILS_TOO_FREQUENT);
        }
    }

    private record Counter(LocalDate day, long minute, int perMinute, int perDay) {
    }
}
