package com.reeltrip.domain.source.service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.reeltrip.domain.source.repository.SourceLinkRepository;
import com.reeltrip.global.config.TimeConfig;
import com.reeltrip.global.exception.BusinessException;
import com.reeltrip.global.exception.ErrorCode;

/**
 * 회원당 하루 분석 링크 수 (12-21 COL-07). 서울 시각 0시에 다시 세요.
 * 중복이라 접수 즉시 실패한 링크는 Gemini를 부르지 않아 세지 않아요. 분석이 실패한 링크는 호출 비용이 들어서 세요.
 * 관리자·데모 계정과 ANALYSIS_LIMIT_EXEMPT_USER_IDS는 빼요. 한도가 0이면 꺼요.
 */
@Component
public class AnalysisDailyLimit {

    private final SourceLinkRepository links;
    private final Clock clock;
    private final int limit;
    private final Set<Long> exemptUserIds;

    public AnalysisDailyLimit(SourceLinkRepository links, Clock clock,
                              @Value("${app.analysis.daily-link-limit:30}") int limit,
                              @Value("${app.analysis.limit-exempt-user-ids:}") String exempt,
                              @Value("${ADMIN_USER_IDS:}") String admins,
                              @Value("${DEMO_USER_IDS:}") String demos) {
        this.links = links;
        this.clock = clock;
        this.limit = limit;
        this.exemptUserIds = new HashSet<>();
        for (String ids : new String[] {exempt, admins, demos}) {
            exemptUserIds.addAll(parse(ids));
        }
    }

    /** 이번에 분석할 링크 수를 더해 한도를 넘으면 요청 전체를 막아요. 호출 전에 회원 행을 잠가 같은 회원 요청을 줄 세워요. */
    public void check(Long userId, int newLinks) {
        if (limit <= 0 || newLinks == 0 || exemptUserIds.contains(userId)) {
            return;
        }
        LocalDateTime todayStart = LocalDate.now(clock.withZone(TimeConfig.SEOUL)).atStartOfDay();
        long used = links.countAnalyzedSince(userId, todayStart, ErrorCode.DUPLICATE_SOURCE.name());
        if (used + newLinks > limit) {
            throw new BusinessException(ErrorCode.DAILY_ANALYSIS_LIMIT_EXCEEDED);
        }
    }

    private static Set<Long> parse(String value) {
        if (value == null || value.isBlank()) {
            return Set.of();
        }
        var ids = new HashSet<Long>();
        Arrays.stream(value.split(",")).map(String::strip).filter(id -> !id.isEmpty()).forEach(id -> {
            try {
                ids.add(Long.valueOf(id));
            } catch (NumberFormatException e) {
                throw new IllegalStateException("분석 한도 예외 회원 ID 형식이 잘못됐어요.");
            }
        });
        return ids;
    }
}
