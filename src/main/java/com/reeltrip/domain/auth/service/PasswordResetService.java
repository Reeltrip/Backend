package com.reeltrip.domain.auth.service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import com.reeltrip.domain.auth.dto.PasswordResetVerifyResponse;
import com.reeltrip.domain.auth.entity.PasswordResetToken;
import com.reeltrip.domain.auth.repository.PasswordResetTokenRepository;
import com.reeltrip.domain.auth.repository.RefreshTokenRepository;
import com.reeltrip.domain.user.repository.UserRepository;
import com.reeltrip.global.config.TimeConfig;
import com.reeltrip.global.exception.BusinessException;
import com.reeltrip.global.exception.ErrorCode;
import com.reeltrip.infra.mail.EmailSender;

@Service
public class PasswordResetService {
    private final UserRepository users;
    private final PasswordResetTokenRepository resets;
    private final RefreshTokenRepository refreshes;
    private final RefreshTokenCodec codec;
    private final PasswordEncoder encoder;
    private final EmailSender mail;
    private final Clock clock;
    private final TransactionTemplate transactions;

    public PasswordResetService(UserRepository users, PasswordResetTokenRepository resets,
            RefreshTokenRepository refreshes, RefreshTokenCodec codec, PasswordEncoder encoder, EmailSender mail, Clock clock,
            PlatformTransactionManager transactionManager) {
        this.users = users; this.resets = resets; this.refreshes = refreshes;
        this.codec = codec; this.encoder = encoder; this.mail = mail; this.clock = clock;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /**
     * PasswordResetWorker에서만 불러요. 회원 확인·60초 제한·토큰 발급을 짧은 트랜잭션으로 커밋한 뒤 SMTP를 보내요.
     * SMTP를 기다리는 동안 DB 연결을 잡지 않아요. 보내지 못하면 새 토큰만 지워 이전 링크를 살리고 곧바로 다시 요청할 수 있게 해요.
     */
    public void request(String email) {
        var issued = transactions.execute(status -> issue(email));
        if (issued == null) { return; }
        try {
            mail.sendPasswordReset(issued.email(), issued.raw(), Duration.ofMinutes(30));
        } catch (RuntimeException error) {
            transactions.executeWithoutResult(status -> resets.deleteById(issued.tokenId()));
            throw error;
        }
        // 보낸 뒤에만 이전 링크를 무효로 해요.
        transactions.executeWithoutResult(status -> resets.deleteAllByUserUserIdExcept(issued.userId(), issued.tokenId()));
    }

    private Issued issue(String email) {
        var user = users.findByEmailForUpdate(email).orElse(null);
        if (user == null) { return null; }
        LocalDateTime now = LocalDateTime.now(clock);
        var latest = resets.findFirstByUserUserIdOrderByCreatedAtDescPasswordResetTokenIdDesc(user.getUserId());
        if (latest.isPresent() && now.isBefore(latest.get().getCreatedAt().plusSeconds(60))) { return null; }
        String raw = codec.generate();
        var saved = resets.saveAndFlush(PasswordResetToken.create(user, raw, now));
        return new Issued(user.getUserId(), user.getEmail(), saved.getPasswordResetTokenId(), raw);
    }

    @Transactional(readOnly = true)
    public PasswordResetVerifyResponse verify(String raw) {
        var reset = resets.findByTokenHash(hash(raw)).orElseThrow(() -> invalid());
        validate(reset, LocalDateTime.now(clock));
        String email = reset.getUser().getEmail();
        int at = email.lastIndexOf('@');
        int visible = email.offsetByCodePoints(0, Math.min(2, email.codePointCount(0, at)));
        return new PasswordResetVerifyResponse(email.substring(0, visible) + "*****" + email.substring(at),
                reset.getExpiresAt().atZone(TimeConfig.SEOUL).toOffsetDateTime());
    }

    @Transactional
    public void confirm(String raw, String newPassword) {
        String hash = hash(raw);
        if (!PasswordPolicy.isValid(newPassword)) { throw new BusinessException(ErrorCode.INVALID_PASSWORD_FORMAT); }
        Long userId = resets.userIdByHash(hash).orElseThrow(() -> invalid());
        var user = users.findByIdForUpdate(userId).orElseThrow(() -> invalid());
        var reset = resets.findByTokenHashForUpdate(hash).orElseThrow(() -> invalid());
        LocalDateTime now = LocalDateTime.now(clock);
        validate(reset, now);
        user.changePassword(encoder.encode(newPassword));
        reset.markUsed(now);
        refreshes.deleteAllByUserUserId(userId);
    }

    private String hash(String raw) {
        if (!codec.isValidFormat(raw)) { throw invalid(); }
        return PasswordResetToken.hashToken(raw);
    }

    private static void validate(PasswordResetToken reset, LocalDateTime now) {
        if (reset.isUsed()) { throw invalid(); }
        if (reset.isExpired(now)) { throw new BusinessException(ErrorCode.RESET_TOKEN_EXPIRED); }
    }

    private static BusinessException invalid() { return new BusinessException(ErrorCode.INVALID_RESET_TOKEN); }

    // 원문 토큰은 메일로만 보내요. toString에 남기지 않아요.
    private record Issued(Long userId, String email, Long tokenId, String raw) {
        @Override public String toString() { return "Issued[userId=" + userId + ", tokenId=" + tokenId + "]"; }
    }
}
