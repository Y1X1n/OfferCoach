package com.offercoach.interview.session.application;

import com.offercoach.ai.tools.api.ToolDtos;
import com.offercoach.ai.tools.error.ToolException;
import com.offercoach.ai.tools.gateway.AiToolGateway;
import com.offercoach.common.error.BizException;
import com.offercoach.common.error.ErrorCode;
import com.offercoach.common.trace.TraceContext;
import com.offercoach.interview.storage.FileStorage;
import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * 语音作答编排：会话与题目校验 → 音频落盘 → ASR 转写 → 复用文本作答链路提交。
 *
 * <p>转写失败时返回 ASR_FAILED 且不写回答、不扣额度，前端回退文本输入。</p>
 */
@Service
public class VoiceAnswerService {

    private static final Logger log = LoggerFactory.getLogger(VoiceAnswerService.class);
    private static final long MAX_AUDIO_BYTES = 8L * 1024 * 1024;
    private static final int MAX_DURATION_MS = 120_000;
    private static final String AUDIO_EXT_WAV = "wav";
    private static final byte[] WAV_RIFF = {'R', 'I', 'F', 'F'};
    private static final byte[] WAV_WAVE = {'W', 'A', 'V', 'E'};
    private static final byte[] OGG_OPUS = {'O', 'g', 'g', 'S'};

    private final AnswerService answerService;
    private final FileStorage fileStorage;
    private final InterviewRequests requests;
    private final AiToolGateway toolGateway;

    public VoiceAnswerService(
            AnswerService answerService,
            FileStorage fileStorage,
            AiToolGateway toolGateway,
            InterviewRequests requests) {
        this.answerService = answerService;
        this.fileStorage = fileStorage;
        this.toolGateway = toolGateway;
        this.requests = requests;
    }

    /**
     * 提交语音回答；返回与文本作答一致的结果，供前端轮询反馈。
     */
    public AnswerService.Submitted submit(
            long userId,
            long sessionId,
            long questionId,
            MultipartFile file,
            Integer durationMs,
            String idempotencyKey) {
        if (file == null || file.isEmpty()) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, Map.of("fields", Map.of("file", "音频为空")));
        }
        if (file.getSize() > MAX_AUDIO_BYTES) {
            throw new BizException(ErrorCode.FILE_TOO_LARGE, Map.of("maxBytes", MAX_AUDIO_BYTES));
        }
        if (durationMs != null && durationMs > MAX_DURATION_MS) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, Map.of("fields", Map.of("durationMs", "录音不得超过 120 秒")));
        }
        byte[] audio;
        try {
            audio = file.getBytes();
        } catch (IOException exception) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, Map.of("fields", Map.of("file", "音频读取失败")));
        }
        requireSupportedAudio(audio);
        String contentType = normalizeContentType(file.getContentType());
        String fileName = "answer-" + questionId + "." + AUDIO_EXT_WAV;

        var request = answerService.beginVoice(
                userId,
                sessionId,
                questionId,
                idempotencyKey,
                durationMs + "\n" + contentType + "\n" + InterviewRequests.digest(audio));
        if (request.replay() != null) {
            return request.replay();
        }
        try {
            return transcribeAndSubmit(
                    userId, sessionId, questionId, durationMs, audio, contentType, fileName, request.attempt());
        } catch (RuntimeException exception) {
            try {
                requests.release(request.attempt());
            } catch (RuntimeException releaseFailure) {
                exception.addSuppressed(releaseFailure);
            }
            throw exception;
        }
    }

    private AnswerService.Submitted transcribeAndSubmit(
            long userId,
            long sessionId,
            long questionId,
            Integer durationMs,
            byte[] audio,
            String contentType,
            String fileName,
            InterviewRequests.Attempt attempt) {
        ToolDtos.AsrResult transcribed;
        TraceContext.putSessionId(sessionId);
        try {
            transcribed = toolGateway.transcribe(userId, audio, fileName, contentType);
        } catch (ToolException exception) {
            log.warn("语音作答转写失败：questionId={} kind={}", questionId, exception.kind());
            throw new BizException(
                    ErrorCode.ASR_FAILED,
                    Map.of(
                            "reason",
                            exception.kind().name(),
                            "retryable",
                            exception.kind().retryable()));
        }
        String text = transcribed.text() == null ? "" : transcribed.text().strip();
        if (text.isEmpty()) {
            throw new BizException(ErrorCode.ASR_FAILED, Map.of("reason", "EMPTY_TRANSCRIPT"));
        }

        String audioKey = "voice/" + userId + "/" + UUID.randomUUID() + "." + AUDIO_EXT_WAV;
        fileStorage.store(audioKey, audio);
        try {
            Integer effectiveDuration = transcribed.durationMs() != null ? transcribed.durationMs() : durationMs;
            return answerService.submitVoice(userId, sessionId, questionId, text, effectiveDuration, audioKey, attempt);
        } catch (RuntimeException exception) {
            fileStorage.delete(audioKey);
            throw exception;
        }
    }

    private static String normalizeContentType(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            return "audio/wav";
        }
        String normalized = contentType.toLowerCase(Locale.ROOT);
        return normalized.startsWith("audio/") ? normalized : "audio/wav";
    }

    /**
     * 魔数校验：仅接受 16-bit PCM WAV 或 Ogg Opus（对齐 DeepSeek ASR 的入参约束）。
     */
    static void requireSupportedAudio(byte[] content) {
        boolean wav = matches(content, 0, WAV_RIFF) && matches(content, 8, WAV_WAVE);
        boolean ogg = matches(content, 0, OGG_OPUS);
        if (!wav && !ogg) {
            throw new BizException(
                    ErrorCode.VALIDATION_FAILED, Map.of("fields", Map.of("file", "仅支持 WAV 或 Ogg Opus 音频")));
        }
    }

    private static boolean matches(byte[] content, int offset, byte[] prefix) {
        if (content.length < offset + prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (content[offset + i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }
}
