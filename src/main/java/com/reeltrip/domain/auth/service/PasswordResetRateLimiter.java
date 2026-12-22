package com.reeltrip.domain.auth.service;

import java.time.Clock;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import com.reeltrip.global.exception.BusinessException;
import com.reeltrip.global.exception.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;

/**
 * POST /auth/password-reset의 IP별 요청 제한(기본 분당 5회). 가입 안 된 주소로 접수 행을 끝없이 넣지 못하게 해요.
 * 서버 메모리 카운터라 인스턴스마다 따로 세요(인스턴스 N개면 최대 N배). 재시작하면 처음부터 세요.
 */
@Component
public class PasswordResetRateLimiter {
    private static final Logger IP_LOG = LoggerFactory.getLogger("passwordreset.clientip");
    private static final long WINDOW_MILLIS = 60_000;
    // 서로 다른 IP가 아주 많아도 메모리가 계속 늘지 않게, 넘으면 지난 분의 기록을 지워요.
    private static final int MAX_TRACKED = 10_000;
    private final Clock clock;
    private final int limitPerMinute;
    private final int trustedProxyHops;
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

    public PasswordResetRateLimiter(Clock clock,
            @Value("${app.auth.password-reset.ip-limit-per-minute:5}") int limitPerMinute,
            @Value("${app.auth.password-reset.trusted-proxy-hops:1}") int trustedProxyHops) {
        if (trustedProxyHops < 0) { throw new IllegalArgumentException("프록시 수는 0 이상이어야 해요."); }
        this.clock = clock; this.limitPerMinute = limitPerMinute; this.trustedProxyHops = trustedProxyHops;
    }

    public void check(HttpServletRequest request) {
        long minute = clock.instant().toEpochMilli() / WINDOW_MILLIS;
        if (windows.size() > MAX_TRACKED) { windows.values().removeIf(window -> window.minute() < minute); }
        String ip = clientIp(request);
        IP_LOG.debug("Password reset client IP: {}", ip);
        var window = windows.compute(ip, (key, current) -> current == null || current.minute() != minute
                ? new Window(minute, 1) : new Window(minute, current.count() + 1));
        if (window.count() > limitPerMinute) { throw new BusinessException(ErrorCode.PASSWORD_RESET_TOO_FREQUENT); }
    }

    /**
     * X-Forwarded-For는 맨 앞 값을 클라이언트가 마음대로 넣을 수 있어요. 우리 프록시가 붙인 오른쪽 끝에서
     * trustedProxyHops번째 값을 써요. Cloud Run·Caddy(기본 설정)는 본 주소를 오른쪽 끝에 하나 붙여서 1이에요.
     * 0이면 헤더를 보지 않고 접속한 주소(remoteAddr)만 써요. 헤더가 없거나 값이 모자라도 remoteAddr이에요.
     */
    String clientIp(HttpServletRequest request) {
        String header = request.getHeader("X-Forwarded-For");
        if (trustedProxyHops == 0 || header == null || header.isBlank()) { return request.getRemoteAddr(); }
        String[] hops = header.split(",");
        if (hops.length < trustedProxyHops) { return request.getRemoteAddr(); }
        String ip = hops[hops.length - trustedProxyHops].strip();
        return ip.isEmpty() || ip.length() > 64 ? request.getRemoteAddr() : ip;
    }

    private record Window(long minute, int count) { }
}
