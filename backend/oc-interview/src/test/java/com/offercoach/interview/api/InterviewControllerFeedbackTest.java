package com.offercoach.interview.api;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.offercoach.common.error.BizException;
import com.offercoach.identity.security.CurrentUser;
import com.offercoach.interview.feedback.application.FeedbackService;
import com.offercoach.interview.feedback.domain.AnswerFeedback;
import com.offercoach.interview.session.application.AnswerService;
import com.offercoach.interview.session.application.InterviewSessionService;
import com.offercoach.interview.session.application.QuestionSpeechService;
import com.offercoach.interview.session.application.VoiceAnswerService;
import com.offercoach.interview.session.domain.InterviewAnswer;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 反馈查询：状态端点用 200 + status 表达生成中/失败/拒绝；旧反馈端点未生成时仍返回 404。
 */
class InterviewControllerFeedbackTest {

    private static final long USER_ID = 7L;
    private static final long SESSION_ID = 100L;
    private static final long ANSWER_ID = 40001L;

    private AnswerService answerService;
    private FeedbackService feedbackService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        InterviewSessionService sessionService = mock(InterviewSessionService.class);
        answerService = mock(AnswerService.class);
        VoiceAnswerService voiceAnswerService = mock(VoiceAnswerService.class);
        QuestionSpeechService questionSpeechService = mock(QuestionSpeechService.class);
        feedbackService = mock(FeedbackService.class);
        CurrentUser currentUser = mock(CurrentUser.class);
        when(currentUser.userId()).thenReturn(USER_ID);
        when(answerService.loadOwned(anyLong(), anyLong(), anyLong())).thenReturn(answer("SCORING"));
        mvc = MockMvcBuilders.standaloneSetup(new InterviewController(
                        sessionService,
                        answerService,
                        voiceAnswerService,
                        questionSpeechService,
                        feedbackService,
                        currentUser,
                        mock(Executor.class)))
                .setControllerAdvice(new TestExceptionHandler())
                .build();
    }

    @Test
    void scoringAnswerReturnsScoringStatus() throws Exception {
        when(feedbackService.findLatest(USER_ID, ANSWER_ID)).thenReturn(Optional.empty());

        mvc.perform(get("/api/v1/interviews/{id}/answers/{answerId}/feedback/status", SESSION_ID, ANSWER_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SCORING"));
    }

    @Test
    void readyFeedbackReturnsReadyStatus() throws Exception {
        when(answerService.loadOwned(USER_ID, SESSION_ID, ANSWER_ID)).thenReturn(answer("SCORED"));
        when(feedbackService.findLatest(USER_ID, ANSWER_ID)).thenReturn(Optional.of(feedback()));

        mvc.perform(get("/api/v1/interviews/{id}/answers/{answerId}/feedback/status", SESSION_ID, ANSWER_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"));
    }

    @Test
    void failedAnswerReturnsFailedStatusInsteadOfScoringForever() throws Exception {
        when(answerService.loadOwned(USER_ID, SESSION_ID, ANSWER_ID)).thenReturn(answer("FAILED"));
        when(feedbackService.findLatest(USER_ID, ANSWER_ID)).thenReturn(Optional.empty());

        mvc.perform(get("/api/v1/interviews/{id}/answers/{answerId}/feedback/status", SESSION_ID, ANSWER_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"));
    }

    @Test
    void rejectedAnswerReturnsRejectedStatus() throws Exception {
        when(answerService.loadOwned(USER_ID, SESSION_ID, ANSWER_ID)).thenReturn(answer("REJECTED"));
        when(feedbackService.findLatest(USER_ID, ANSWER_ID)).thenReturn(Optional.of(feedback()));

        mvc.perform(get("/api/v1/interviews/{id}/answers/{answerId}/feedback/status", SESSION_ID, ANSWER_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));
    }

    @Test
    void legacyFeedbackEndpointStillReturnsNotFoundWhileScoring() throws Exception {
        when(feedbackService.findLatest(USER_ID, ANSWER_ID)).thenReturn(Optional.empty());

        mvc.perform(get("/api/v1/interviews/{id}/answers/{answerId}/feedback", SESSION_ID, ANSWER_ID))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void readyFeedbackReturnsResult() throws Exception {
        when(answerService.loadOwned(USER_ID, SESSION_ID, ANSWER_ID)).thenReturn(answer("SCORED"));
        when(feedbackService.findLatest(USER_ID, ANSWER_ID)).thenReturn(Optional.of(feedback()));

        mvc.perform(get("/api/v1/interviews/{id}/answers/{answerId}/feedback", SESSION_ID, ANSWER_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feedbackId").value("50001"))
                .andExpect(jsonPath("$.overallScore").value(7.5))
                .andExpect(jsonPath("$.dimensions.content").value(8.0));
    }

    private static InterviewAnswer answer(String status) {
        return new InterviewAnswer(
                ANSWER_ID,
                SESSION_ID,
                200L,
                USER_ID,
                "TEXT",
                "先核对需求，再拆分任务",
                30,
                status,
                OffsetDateTime.now(),
                null,
                null);
    }

    private static AnswerFeedback feedback() {
        return new AnswerFeedback(
                50001L,
                ANSWER_ID,
                SESSION_ID,
                USER_ID,
                1,
                "req-50001",
                new BigDecimal("7.5"),
                Map.of("content", new BigDecimal("8.0")),
                List.of("结构清晰"),
                List.of(),
                List.of(),
                "改写稿",
                "model",
                "provider",
                false,
                OffsetDateTime.now());
    }

    @RestControllerAdvice
    static class TestExceptionHandler {

        @ExceptionHandler(BizException.class)
        ResponseEntity<Map<String, Object>> handle(BizException exception) {
            return ResponseEntity.status(exception.errorCode().httpStatus())
                    .body(Map.of(
                            "code", exception.errorCode().code(),
                            "message", exception.errorCode().message()));
        }
    }
}
