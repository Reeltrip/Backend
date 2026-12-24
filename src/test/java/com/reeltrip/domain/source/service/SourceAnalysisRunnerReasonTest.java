package com.reeltrip.domain.source.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import com.reeltrip.global.exception.BusinessException;
import com.reeltrip.global.exception.ErrorCode;

class SourceAnalysisRunnerReasonTest {

    @Test @DisplayName("수집 실패 로그에는 수집기가 남긴 실패 문구를 남겨 원인을 알 수 있게 한다.")
    void fetchFailureKeepsCollectorMessage() {
        // given: 수집기는 원래 예외를 원인으로 담아 던져요
        var error=new BusinessException(ErrorCode.SOURCE_FETCH_FAILED,new IOException("공개 캡션이 없어요."));
        // when / then
        assertThat(SourceAnalysisRunner.reason(error)).isEqualTo("공개 캡션이 없어요.");
    }

    @Test @DisplayName("Gemini 응답 오류는 본문에 요청 내용이 섞일 수 있어 실패 문구를 남기지 않는다.")
    void geminiFailureHidesResponseBody() {
        // given
        var response=HttpClientErrorException.create(HttpStatus.BAD_REQUEST,"bad",null,"요청 내용".getBytes(),null);
        var error=new BusinessException(ErrorCode.AI_EXTRACTION_FAILED,response);
        // when / then
        assertThat(SourceAnalysisRunner.reason(error)).isNull();
    }
}
