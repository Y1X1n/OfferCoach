package com.offercoach.interview.session.application;

import com.offercoach.common.cache.RedisKeys;
import com.offercoach.common.error.BizException;
import com.offercoach.common.error.ErrorCode;
import com.offercoach.interview.config.InterviewProperties;
import com.offercoach.interview.session.application.port.InterviewAnswerRepository;
import com.offercoach.interview.session.application.port.InterviewQuestionRepository;
import com.offercoach.interview.session.application.port.InterviewSessionRepository;
import com.offercoach.interview.session.domain.InterviewAnswer;
import com.offercoach.interview.session.domain.InterviewQuestion;
import com.offercoach.interview.session.domain.InterviewSession;
import com.offercoach.interview.session.domain.SessionStatus;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 回答提交：校验会话与题目状态，落库后签发 5 分钟评分流令牌。
 */
@Service
public class AnswerService {

    private static final Logger log = LoggerFactory.getLogger(AnswerService.class);

    private static final int STREAM_TOKEN_BYTES = 32;
    private static final long STREAM_TOKEN_TTL_SECONDS = 300L;
    private static final String INPUT_MODE_TEXT = "TEXT";
    private static final String INPUT_MODE_VOICE = "VOICE";
    private static final String OPERATION = "ANSWER";

    private final InterviewSessionRepository sessionRepository;
    private final InterviewQuestionRepository questionRepository;
    private final InterviewAnswerRepository answerRepository;
    private final InterviewProperties properties;
    private final StringRedisTemplate redisTemplate;
    private final ApplicationEventPublisher eventPublisher;
    private final InterviewRequests requests;
    private final SecureRandom secureRandom = new SecureRandom();

    public AnswerService(
            InterviewSessionRepository sessionRepository,
            InterviewQuestionRepository questionRepository,
            InterviewAnswerRepository answerRepository,
            InterviewProperties properties,
            StringRedisTemplate redisTemplate,
            ApplicationEventPublisher eventPublisher,
            InterviewRequests requests) {
        this.sessionRepository = sessionRepository;
        this.questionRepository = questionRepository;
        this.answerRepository = answerRepository;
        this.properties = properties;
        this.redisTemplate = redisTemplate;
        this.eventPublisher = eventPublisher;
        this.requests = requests;
    }

    /** 文本作答及其重放。 */
    @Transactional
    public Submitted submit(
            long userId,
            long sessionId,
            long questionId,
            String answerText,
            Integer durationMs,
            String inputMode,
            String idempotencyKey) {
        InterviewSession session = lockSession(userId, sessionId);
        String text = answerText == null ? "" : answerText.strip();
        String mode = inputMode == null || inputMode.isBlank()
                ? INPUT_MODE_TEXT
                : inputMode.strip().toUpperCase(Locale.ROOT);
        var attempt = requests.begin(
                userId,
                sessionId,
                OPERATION,
                idempotencyKey,
                "TEXT-API\n" + questionId + "\n" + durationMs + "\n" + mode + "\n" + text);
        if (attempt.resultId() != null) {
            return replay(session, attempt.resultId());
        }
        requireAnswerable(session, questionId);
        if (!INPUT_MODE_TEXT.equals(mode) && !INPUT_MODE_VOICE.equals(mode)) {
            throw new BizException(
                    ErrorCode.VALIDATION_FAILED, Map.of("fields", Map.of("inputMode", "仅支持 TEXT 或 VOICE")));
        }
        return persist(
                session,
                questionId,
                text,
                durationMs,
                mode,
                null,
                INPUT_MODE_VOICE.equals(mode) ? "DONE" : "NONE",
                attempt);
    }

    /** 语音请求先登记原始音频摘要，转写在事务外进行。 */
    @Transactional
    public VoiceRequest beginVoice(long userId, long sessionId, long questionId, String key, String payload) {
        InterviewSession session = lockSession(userId, sessionId);
        var attempt = requests.begin(userId, sessionId, OPERATION, key, "AUDIO-API\n" + questionId + "\n" + payload);
        if (attempt.resultId() != null) {
            return new VoiceRequest(attempt, replay(session, attempt.resultId()));
        }
        requireAnswerable(session, questionId);
        return new VoiceRequest(attempt, null);
    }

    @Transactional
    public Submitted submitVoice(
            long userId,
            long sessionId,
            long questionId,
            String text,
            Integer durationMs,
            String audioKey,
            InterviewRequests.Attempt attempt) {
        InterviewSession session = lockSession(userId, sessionId);
        requireAnswerable(session, questionId);
        return persist(session, questionId, text, durationMs, INPUT_MODE_VOICE, audioKey, "DONE", attempt);
    }

    private InterviewSession lockSession(long userId, long sessionId) {
        return sessionRepository
                .findOwnedForUpdate(userId, sessionId)
                .orElseThrow(() -> new BizException(ErrorCode.RESOURCE_NOT_FOUND, Map.of("sessionId", sessionId)));
    }

    private void requireAnswerable(InterviewSession session, long questionId) {
        InterviewQuestion question = questionRepository
                .findOwned(session.id(), questionId)
                .orElseThrow(() -> new BizException(ErrorCode.RESOURCE_NOT_FOUND, Map.of("questionId", questionId)));
        answerRepository.findByQuestionId(questionId).ifPresent(answer -> {
            throw duplicate(answer.id());
        });
        if (!SessionStatus.IN_PROGRESS.equals(session.status())) {
            throw new BizException(ErrorCode.STATE_CONFLICT, Map.of("status", session.status()));
        }
        if (!question.isAnswerableAt(session.currentSeq())
                || question.isFollowUp() && questionRepository.hasOpenOriginals(session.id())) {
            throw new BizException(ErrorCode.STATE_CONFLICT, Map.of("reason", "NOT_CURRENT_QUESTION"));
        }
    }

    private Submitted replay(InterviewSession session, long answerId) {
        InterviewAnswer answer = loadOwned(session.userId(), session.id(), answerId);
        return new Submitted(answer.id(), answer.status(), null, 0L);
    }

    private static BizException duplicate(long answerId) {
        return new BizException(ErrorCode.DUPLICATE_ANSWER, Map.of("answerId", Long.toString(answerId)));
    }

    private Submitted persist(
            InterviewSession session,
            long questionId,
            String text,
            Integer durationMs,
            String mode,
            String audioKey,
            String asrStatus,
            InterviewRequests.Attempt attempt) {
        if (text.length() < properties.getMinAnswerLength() || text.length() > properties.getMaxAnswerLength()) {
            throw new BizException(
                    ErrorCode.VALIDATION_FAILED,
                    Map.of(
                            "fields",
                            Map.of(
                                    "answerText",
                                    "回答长度需为 " + properties.getMinAnswerLength() + "-"
                                            + properties.getMaxAnswerLength())));
        }
        long userId = session.userId();
        long sessionId = session.id();
        long answerId = answerRepository.insert(new InterviewAnswer(
                0, sessionId, questionId, userId, mode, text, durationMs, "SCORING", null, audioKey, asrStatus));
        if (answerId == 0) {
            Optional<InterviewAnswer> raced = answerRepository.findByQuestionId(questionId);
            if (raced.isPresent()) {
                throw duplicate(raced.get().id());
            }
            throw new BizException(ErrorCode.STATE_CONFLICT);
        }
        if (!questionRepository.markAnswered(questionId)) {
            throw new BizException(ErrorCode.STATE_CONFLICT, Map.of("reason", "QUESTION_CLOSED"));
        }
        int nextSeq = questionRepository.nextOpenSeq(sessionId, session.questionCount() + 1);
        if (!sessionRepository.advanceQuestion(sessionId, nextSeq, true)) {
            throw new BizException(ErrorCode.STATE_CONFLICT, Map.of("reason", "STATE_CHANGED"));
        }
        questionRepository.markAsked(sessionId, nextSeq);
        requests.complete(attempt, answerId);

        String token = newToken();
        try {
            redisTemplate
                    .opsForValue()
                    .set(
                            RedisKeys.aiStreamToken(token),
                            userId + ":" + answerId,
                            Duration.ofSeconds(STREAM_TOKEN_TTL_SECONDS));
        } catch (RuntimeException exception) {
            // 评分流令牌只是"可选的实时通道"：反馈同样可以用 GET /answers/{id}/feedback 轮询拿到，
            // 且 SSE 默认关闭。为了写一个 Redis 键而抛异常，会让外层 @Transactional 回滚——
            // 用户刚敲完的整段回答直接丢失，代价远大于收益。这里降级为不发放令牌（stream 为 null）。
            log.warn(
                    "评分流令牌写入失败，本次不提供实时流（轮询仍可用）：answerId={} reason={}",
                    answerId,
                    exception.getClass().getSimpleName());
            token = null;
        }
        eventPublisher.publishEvent(new AnswerSubmitted(userId, sessionId, answerId));
        return new Submitted(answerId, "SCORING", token, STREAM_TOKEN_TTL_SECONDS);
    }

    public AnswerView detail(long userId, long sessionId, long answerId) {
        InterviewAnswer answer = loadOwned(userId, sessionId, answerId);
        return new AnswerView(
                answer.id(),
                answer.sessionId(),
                answer.questionId(),
                answer.inputMode(),
                answer.answerText(),
                answer.durationMs(),
                answer.status(),
                answer.submittedAt());
    }

    public InterviewAnswer loadOwned(long userId, long sessionId, long answerId) {
        return answerRepository
                .findOwned(userId, sessionId, answerId)
                .orElseThrow(() -> new BizException(ErrorCode.RESOURCE_NOT_FOUND, Map.of("answerId", answerId)));
    }

    private String newToken() {
        byte[] random = new byte[STREAM_TOKEN_BYTES];
        secureRandom.nextBytes(random);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(random);
    }

    public record VoiceRequest(InterviewRequests.Attempt attempt, Submitted replay) {}

    public record Submitted(long answerId, String status, String token, long expiresIn) {}

    public record AnswerView(
            long id,
            long sessionId,
            long questionId,
            String inputMode,
            String answerText,
            Integer durationMs,
            String status,
            java.time.OffsetDateTime submittedAt) {}
}
