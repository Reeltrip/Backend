package com.reeltrip.domain.source.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import com.reeltrip.domain.source.event.SourceAnalysisRequested;

@Component
@ConditionalOnProperty(name="app.analysis.enabled",havingValue="true",matchIfMissing=true)
public class SourceAnalysisListener {
    private final SourceAnalysisRunner runner;
    public SourceAnalysisListener(SourceAnalysisRunner runner) { this.runner=runner; }
    // 링크는 이미 커밋돼 DB 큐에 있어요. 깨우기를 놓쳐도 30초 폴링이 집어요.
    @TransactionalEventListener(phase=TransactionPhase.AFTER_COMMIT)
    public void accepted(SourceAnalysisRequested event) { runner.wake(); }
}
