package com.reeltrip.domain.auth;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.*;
import com.reeltrip.domain.auth.entity.PasswordResetRequest;
import com.reeltrip.domain.auth.repository.PasswordResetRequestRepository;
import com.reeltrip.domain.auth.service.*;
import com.reeltrip.domain.user.entity.User;
import com.reeltrip.domain.user.repository.UserRepository;
import com.reeltrip.global.exception.*;
import com.reeltrip.infra.mail.EmailSender;

@SpringBootTest(properties="app.auth.password-reset.poll-interval=PT1H")
@ExtendWith(OutputCaptureExtension.class)
class PasswordResetQueueTest {
    private static final Instant NOW=Instant.parse("2026-11-16T03:00:00Z");
    @Autowired PasswordResetQueue queue;
    @Autowired PasswordResetWorker worker;
    @Autowired PasswordResetRequestRepository requests;
    @Autowired PasswordEncoder encoder;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean UserRepository users;
    @MockitoBean Clock clock;
    @MockitoBean EmailSender mail;

    @BeforeEach void prepare() {
        time(NOW);
        // 같은 H2를 쓰는 다른 테스트가 남긴 요청을 지워 이 테스트의 작업자가 집지 않게 해요.
        jdbc.update("delete from password_reset_request");
        clearInvocations(users);
    }

    @Test @DisplayName("가입 안 된 이메일도 가입한 이메일과 같은 모양으로 저장하고 접수 때는 회원을 조회하지 않는다.")
    void acceptsUnknownEmailTheSameWay() {
        // given
        var user=account();
        clearInvocations(users);
        String unknown=UUID.randomUUID()+"@example.test";
        // when
        queue.accept(user.getEmail()); queue.accept(unknown);
        // then
        verifyNoInteractions(users);
        var rows=requests.findAll();
        assertThat(rows).hasSize(2).allSatisfy(row->{
            assertThat(row.getStatus()).isEqualTo(PasswordResetRequest.Status.PENDING);
            assertThat(row.getAttempts()).isZero(); assertThat(row.getLeaseUntil()).isNull();
            assertThat(row.getRequestedAt()).isEqualTo(LocalDateTime.of(2026,11,16,12,0));
        });
        assertThat(rows).extracting(PasswordResetRequest::getEmail).containsExactly(user.getEmail(),unknown);
    }

    @Test @DisplayName("작업자는 가입한 주소에만 메일을 보내고 두 요청 모두 처리 직후 이메일 원문을 지운다.")
    void workerSendsAndClearsEmail() {
        // given
        var user=account(); queue.accept(user.getEmail()); queue.accept(UUID.randomUUID()+"@example.test");
        // when
        worker.poll();
        // then
        verify(mail,times(1)).sendPasswordReset(eq(user.getEmail()),anyString(),eq(Duration.ofMinutes(30)));
        verifyNoMoreInteractions(mail);
        assertThat(requests.findAll()).allSatisfy(row->{
            assertThat(row.getStatus()).isEqualTo(PasswordResetRequest.Status.DONE);
            assertThat(row.getEmail()).isNull(); assertThat(row.getProcessedAt()).isNotNull();
        });
    }

    @Test @DisplayName("접수 30분이 지나도록 못 보낸 요청은 보내지 않고 이메일 원문을 지운다.")
    void expiresUnsentRequestsAfterThirtyMinutes() {
        // given
        var user=account(); queue.accept(user.getEmail());
        // when
        time(NOW.plus(Duration.ofMinutes(30)));
        worker.poll();
        // then
        verifyNoInteractions(mail);
        var row=requests.findAll().getFirst();
        assertThat(row.getStatus()).isEqualTo(PasswordResetRequest.Status.EXPIRED); assertThat(row.getEmail()).isNull();
    }

    @Test @DisplayName("끝낸 요청은 접수 하루 뒤 지우고, 아직 대기 중이거나 하루가 안 된 요청은 남긴다.")
    void deletesFinishedRequestsAfterOneDay() {
        LocalDateTime yesterday = LocalDateTime.now(clock);
        time(NOW.plus(Duration.ofDays(1)));
        LocalDateTime today = LocalDateTime.now(clock);
        for (var status : List.of(PasswordResetRequest.Status.DONE,
                PasswordResetRequest.Status.FAILED, PasswordResetRequest.Status.EXPIRED)) {
            var finished = PasswordResetRequest.accept("finished@example.test", yesterday);
            finished.finish(status, yesterday.plusMinutes(30));
            requests.save(finished);
        }
        var recent = PasswordResetRequest.accept("recent@example.test", yesterday.plusSeconds(1));
        recent.finish(PasswordResetRequest.Status.DONE, yesterday.plusMinutes(1));
        var active = PasswordResetRequest.accept("active@example.test", yesterday);
        active.startAttempt(today.plusMinutes(1));
        requests.saveAll(List.of(recent, active));

        queue.expire();

        assertThat(requests.findAll()).extracting(PasswordResetRequest::getPasswordResetRequestId)
                .containsExactlyInAnyOrder(recent.getPasswordResetRequestId(), active.getPasswordResetRequestId());
    }

    @Test @DisplayName("SMTP가 실패하면 30초·2분 뒤 다시 보내고 세 번 모두 실패하면 이메일을 지우고 끝낸다.")
    void retriesSmtpThenGivesUp(CapturedOutput output) {
        // given
        var user=account(); queue.accept(user.getEmail());
        doThrow(new BusinessException(ErrorCode.MAIL_SEND_FAILED)).when(mail).sendPasswordReset(any(),any(),any());
        // when / then
        worker.poll();
        assertThat(requests.findAll().getFirst().getEmail()).isEqualTo(user.getEmail());
        time(NOW.plusSeconds(29)); worker.poll(); verify(mail,times(1)).sendPasswordReset(any(),any(),any());
        time(NOW.plusSeconds(30)); worker.poll(); verify(mail,times(2)).sendPasswordReset(any(),any(),any());
        time(NOW.plusSeconds(30+120)); worker.poll(); verify(mail,times(3)).sendPasswordReset(any(),any(),any());
        var row=requests.findAll().getFirst();
        assertThat(row.getStatus()).isEqualTo(PasswordResetRequest.Status.FAILED); assertThat(row.getEmail()).isNull();
        assertThat(output.getAll()).doesNotContain(user.getEmail());
    }

    private void time(Instant now) { when(clock.instant()).thenReturn(now); when(clock.getZone()).thenReturn(ZoneId.of("Asia/Seoul")); }
    private User account() { return users.save(User.create(UUID.randomUUID()+"@example.test",encoder.encode("ResetOld123"),"재설정",false,LocalDateTime.now(clock))); }
}
