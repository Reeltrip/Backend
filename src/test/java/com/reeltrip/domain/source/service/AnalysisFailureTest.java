package com.reeltrip.domain.source.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import com.reeltrip.global.exception.BusinessException;
import com.reeltrip.global.exception.ErrorCode;

class AnalysisFailureTest {

    @Test
    @DisplayName("Gemini 429·5xx·연결 실패와 예상하지 못한 예외는 다시 시도한다.")
    void transientFailuresAreRetried() {
        // given / when / then
        assertThat(of(gemini(HttpClientErrorException.create(HttpStatus.TOO_MANY_REQUESTS, "", null, null, null)))).isTrue();
        assertThat(of(gemini(HttpServerErrorException.create(HttpStatus.BAD_GATEWAY, "", null, null, null)))).isTrue();
        assertThat(of(gemini(new ResourceAccessException("timeout", new IOException())))).isTrue();
        assertThat(of(new BusinessException(ErrorCode.SOURCE_ANALYSIS_TIMEOUT))).isTrue();
        assertThat(of(new BusinessException(ErrorCode.PLACE_SEARCH_FAILED))).isTrue();
        assertThat(AnalysisFailure.of(new IllegalStateException("db")))
                .isEqualTo(new AnalysisFailure(ErrorCode.SOURCE_ANALYSIS_FAILED, true));
    }

    @Test
    @DisplayName("비공개·지원하지 않는 링크, Gemini 4xx, 형식 오류 반복, 넘길 내용 없음은 바로 확정한다.")
    void permanentFailuresAreFinal() {
        // given / when / then
        assertThat(of(new BusinessException(ErrorCode.SOURCE_FETCH_FAILED))).isFalse();
        assertThat(of(gemini(HttpClientErrorException.create(HttpStatus.BAD_REQUEST, "", null, null, null)))).isFalse();
        assertThat(of(gemini(new IllegalArgumentException("형식이 깨진 응답")))).isFalse();
        assertThat(of(new BusinessException(ErrorCode.AI_EXTRACTION_FAILED))).isFalse();
        assertThat(of(new BusinessException(ErrorCode.INVALID_INPUT))).isFalse();
    }

    private static BusinessException gemini(Throwable cause) {
        return new BusinessException(ErrorCode.AI_EXTRACTION_FAILED, cause);
    }

    private static boolean of(Throwable error) {
        return AnalysisFailure.of(error).isRetryable();
    }
}
