package com.reeltrip.infra.fetcher.web;

import java.io.IOException;

/** 링크 서버가 5xx로 답했어요. 잠깐의 문제일 수 있어 링크 분석이 다시 시도해요(AnalysisFailure). */
public class UpstreamServerErrorException extends IOException {

    public UpstreamServerErrorException(int status) {
        super("링크 서버가 응답하지 못했어요. status=" + status);
    }
}
