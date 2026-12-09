package com.reeltrip.domain.auth;

import static org.mockito.Mockito.*;
import org.junit.jupiter.api.*;
import org.mockito.InOrder;
import com.reeltrip.domain.auth.service.*;

class PasswordResetDispatcherTest {
    @Test @DisplayName("요청은 DB 접수 뒤 작업자를 깨우기만 하고 계정 조회·SMTP는 요청 스레드에서 하지 않는다.")
    void acceptsBeforeWork() {
        // given
        var queue=mock(PasswordResetQueue.class); var worker=mock(PasswordResetWorker.class);
        // when
        new PasswordResetDispatcher(queue,worker).request("private@example.test");
        // then
        InOrder order=inOrder(queue,worker);
        order.verify(queue).accept("private@example.test");
        order.verify(worker).wake();
        verifyNoMoreInteractions(worker);
    }
}
