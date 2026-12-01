package com.offercoach.interview.session.application;

import com.offercoach.common.error.BizException;
import com.offercoach.common.error.ErrorCode;
import com.offercoach.interview.session.application.port.InterviewRequestRepository;
import com.offercoach.interview.session.application.port.InterviewRequestRepository.Scope;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** 调用方先锁定会话，再登记请求或同时提交业务结果和重放记录。 */
@Service
public class InterviewRequests {

    private static final int MAX_KEY_LENGTH = 128;
    private final InterviewRequestRepository repository;

    public InterviewRequests(InterviewRequestRepository repository) {
        this.repository = repository;
    }

    public Attempt begin(long userId, long sessionId, String operation, String key, String payload) {
        if (key == null || key.isBlank()) {
            return new Attempt(null, null, null);
        }
        if (key.length() > MAX_KEY_LENGTH) {
            throw new BizException(
                    ErrorCode.VALIDATION_FAILED, Map.of("fields", Map.of("Idempotency-Key", "长度需 <= 128")));
        }
        Scope scope = new Scope(userId, sessionId, operation, key.strip());
        String hash = digest(payload.getBytes(StandardCharsets.UTF_8));
        var existing = repository.find(scope).orElse(null);
        if (existing != null) {
            if (!hash.equals(existing.hash())) {
                throw new BizException(ErrorCode.DUPLICATE_REQUEST);
            }
            if (existing.resultId() != null) {
                return new Attempt(scope, null, existing.resultId());
            }
            if (existing.running()) {
                throw processing();
            }
        }
        UUID token = UUID.randomUUID();
        repository.start(scope, hash, token);
        return new Attempt(scope, token, null);
    }

    public void complete(Attempt attempt, long resultId) {
        if (attempt.scope() != null && !repository.complete(attempt.scope(), attempt.token(), resultId)) {
            throw processing();
        }
    }

    public void release(Attempt attempt) {
        if (attempt.scope() != null) {
            repository.release(attempt.scope(), attempt.token());
        }
    }

    static String digest(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static BizException processing() {
        return new BizException(ErrorCode.STATE_CONFLICT, Map.of("reason", "REQUEST_IN_PROGRESS", "retryable", true));
    }

    public record Attempt(Scope scope, UUID token, Long resultId) {}
}
