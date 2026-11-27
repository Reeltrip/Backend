// BE 2가 뼈대로 먼저 만듦 (2026-11-12). BE 1이 이어서 구현
package com.reeltrip.global.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * 링크 분석·재설정 메일은 메모리 대기열 대신 DB 테이블 큐로 옮겼어요(SourceAnalysisRunner, PasswordResetWorker).
 * 두 작업자가 각자 고정 스레드를 둬서 여기에는 풀을 두지 않아요.
 */
@Configuration
@EnableAsync
public class AsyncConfig {
}
