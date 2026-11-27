package com.reeltrip.domain.source.service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.concurrent.TimeoutException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import com.reeltrip.global.exception.BusinessException;
import com.reeltrip.global.exception.ErrorCode;

/**
 * 링크 분석 실패를 "다시 시도"와 "바로 확정"으로 나눠요.
 * 수집기(SOURCE_FETCH_FAILED)는 원인을 담지 않아 연결 오류도 확정으로 봐요. 잘못된 주소·비공개와 구분할 수 없어서예요.
 */
record AnalysisFailure(ErrorCode code, boolean isRetryable) {

    static AnalysisFailure of(Throwable error) {
        if (error instanceof BusinessException business) {
            ErrorCode code = business.getErrorCode();
            return switch (code) {
                // Gemini는 원인을 담아 던져요: 429·5xx·연결 실패만 다시 시도하고, 형식 오류는 이미 한 번 다시 부른 뒤예요.
                case AI_EXTRACTION_FAILED -> new AnalysisFailure(code, isTransientCall(business.getCause()));
                case SOURCE_ANALYSIS_TIMEOUT, SOURCE_ANALYSIS_BUSY, PLACE_SEARCH_FAILED -> new AnalysisFailure(code, true);
                default -> new AnalysisFailure(code, false);
            };
        }
        // 예상하지 못한 예외(DB 연결 끊김 등)도 잠깐의 문제로 보고 시도 횟수 안에서 다시 해요.
        return new AnalysisFailure(ErrorCode.SOURCE_ANALYSIS_FAILED, true);
    }

    private static boolean isTransientCall(Throwable cause) {
        if (cause instanceof RestClientResponseException response) {
            int status = response.getStatusCode().value();
            return status == 429 || status >= 500;
        }
        return cause instanceof RestClientException || cause instanceof IOException
                || cause instanceof UncheckedIOException || cause instanceof TimeoutException;
    }
}
