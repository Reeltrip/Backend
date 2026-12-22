package com.reeltrip.domain.auth.service;

import org.springframework.stereotype.Component;

/** 요청을 DB에 접수(커밋)한 뒤 작업자를 깨워요. 계정 조회·SMTP는 작업자에서만 해요. */
@Component
public class PasswordResetDispatcher {
    private final PasswordResetQueue queue;
    private final PasswordResetWorker worker;

    public PasswordResetDispatcher(PasswordResetQueue queue, PasswordResetWorker worker) {
        this.queue = queue; this.worker = worker;
    }

    public void request(String email) {
        queue.accept(email);
        worker.wake();
    }
}
