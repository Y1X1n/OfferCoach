package com.offercoach.app.interview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.offercoach.ai.AiProvider;
import com.offercoach.ai.AiScene;
import com.offercoach.ai.tools.api.ToolDtos;
import com.offercoach.ai.tools.gateway.AiToolGateway;
import com.offercoach.common.error.BizException;
import com.offercoach.common.error.ErrorCode;
import com.offercoach.identity.security.JwtService;
import com.offercoach.interview.ai.AiGateway;
import com.offercoach.interview.feedback.application.FeedbackService;
import com.offercoach.interview.job.InterviewJobs;
import com.offercoach.interview.qbank.QuestionBankMapper;
import com.offercoach.interview.qbank.QuestionRetriever;
import com.offercoach.interview.report.application.ReportService;
import com.offercoach.interview.report.application.port.InterviewReportRepository;
import com.offercoach.interview.report.domain.InterviewReport;
import com.offercoach.interview.session.application.AnswerService;
import com.offercoach.interview.session.application.FollowUpService;
import com.offercoach.interview.session.application.InterviewSessionService;
import com.offercoach.interview.session.application.QuestionGenerationWorker;
import com.offercoach.interview.session.application.VoiceAnswerService;
import com.offercoach.interview.session.application.port.InterviewSessionRepository;
import com.offercoach.interview.session.domain.InterviewLanguage;
import com.offercoach.interview.session.domain.SessionConfig;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "oc.interview.jobs.dispatch-enabled=false")
@ActiveProfiles("local")
@AutoConfigureMockMvc
class InterviewFlowIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7.2-alpine")).withExposedPorts(6379);

    @DynamicPropertySource
    static void containerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private InterviewSessionRepository sessionRepository;

    @Autowired
    private InterviewSessionService sessionService;

    @Autowired
    private QuestionGenerationWorker worker;

    @Autowired
    private InterviewJobs jobs;

    @Autowired
    private AnswerService answers;

    @Autowired
    private FollowUpService followUps;

    @Autowired
    private ReportService reports;

    @Autowired
    private InterviewReportRepository reportRepository;

    @Autowired
    private FeedbackService feedbacks;

    @Autowired
    private QuestionRetriever questionRetriever;

    @Autowired
    private QuestionBankMapper bankMapper;

    @Autowired
    private VoiceAnswerService voiceAnswers;

    @MockitoBean
    private AiGateway aiGateway;

    @MockitoBean
    private AiToolGateway tools;

    private long userId;
    private long sessionId;

    @BeforeEach
    void createPreparingSession() {
        jdbc.update("UPDATE interview_job SET next_attempt_at = now() + interval '1 day' WHERE status = 'PENDING'");
        userId = jdbc.queryForObject(
                "INSERT INTO app_user (email, password_hash, nickname) VALUES (?, '{noop}unused', 'publication')"
                        + " RETURNING id",
                Long.class,
                "publication-" + UUID.randomUUID() + "@example.com");
        jdbc.update("INSERT INTO user_quota (user_id, interview_credits) VALUES (?, 2)", userId);
        long resumeId = jdbc.queryForObject(
                "INSERT INTO resume (user_id, title, source_type, parse_status) VALUES (?, '测试简历', 'MANUAL', 'READY')"
                        + " RETURNING id",
                Long.class,
                userId);
        long jdId = jdbc.queryForObject(
                "INSERT INTO job_description (user_id, title, raw_text, content_hash)"
                        + " VALUES (?, '注册护士', '患者评估与临床护理', 'test-hash') RETURNING id",
                Long.class,
                userId);
        var config = new SessionConfig(3, "MEDIUM", "STANDARD", "TEXT", 120, "zh-CN");
        sessionId = sessionService
                .create(userId, resumeId, jdId, config, "test-publication")
                .id();
        assertThat(balance()).isEqualTo(1);
        // 控制任务启动时机，随后运行与真实监听器相同的 worker。
        assertThat(sessionRepository.markPreparing(sessionId)).isTrue();
    }

    @Test
    void writingSecondQuestionFailureRollsBackFirstQuestionAndRefundsOnce() throws Exception {
        jdbc.execute("ALTER TABLE interview_question ADD CONSTRAINT test_reject_second_question"
                + " CHECK (session_id <> " + sessionId + " OR seq <> 2)");
        try {
            worker.generate(sessionId);
        } finally {
            jdbc.execute("ALTER TABLE interview_question DROP CONSTRAINT test_reject_second_question");
        }
        sessionService.markGenerationFailed(userId, sessionId, "SESSION_TIMEOUT");
        worker.generate(sessionId);

        assertRefundedClosedSession("FAILED");
        assertThat(sequences()).isEmpty();
        assertApiRefundStatus(true);
        assertThat(jdbc.queryForObject(
                        "SELECT daily_session_count FROM user_quota WHERE user_id = ?", Integer.class, userId))
                .isEqualTo(1);
    }

    @Test
    void readyUpdateFailureRollsBackAllQuestionsAndRefunds() {
        jdbc.execute("ALTER TABLE interview_session ADD CONSTRAINT test_reject_ready" + " CHECK (id <> " + sessionId
                + " OR status <> 'READY')");
        try {
            worker.generate(sessionId);
        } finally {
            jdbc.execute("ALTER TABLE interview_session DROP CONSTRAINT test_reject_ready");
        }

        assertRefundedClosedSession("FAILED");
        assertThat(sequences()).isEmpty();
    }

    @Test
    void abandonDuringGenerationRefundsAndDiscardsLateQuestions() throws Exception {
        CountDownLatch generating = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        pauseGeneration(generating, resume);

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var generation = executor.submit(() -> worker.generate(sessionId));
            try {
                assertThat(generating.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(sessionService.questions(userId, sessionId)).isEmpty();
                var abandon = executor.submit(() -> sessionService.abandon(userId, sessionId));
                abandon.get(3, TimeUnit.SECONDS);
            } finally {
                resume.countDown();
            }
            generation.get(10, TimeUnit.SECONDS);
        }

        assertRefundedClosedSession("ABANDONED");
        assertThat(sequences()).isEmpty();
    }

    @Test
    void concurrentWorkersPublishOnlyOneSetAndAbandonAfterPublicationKeepsCharge() throws Exception {
        CountDownLatch generating = new CountDownLatch(2);
        CountDownLatch resume = new CountDownLatch(1);
        pauseGeneration(generating, resume);

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> worker.generate(sessionId));
            var second = executor.submit(() -> worker.generate(sessionId));
            try {
                assertThat(generating.await(10, TimeUnit.SECONDS)).isTrue();
            } finally {
                resume.countDown();
            }
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        }

        assertThat(sessionService.detail(userId, sessionId).status()).isEqualTo("READY");
        assertThat(sequences()).containsExactly(1, 2, 3);
        sessionService.abandon(userId, sessionId);
        assertThat(sessionService.detail(userId, sessionId).quotaRefunded()).isFalse();
        assertThat(balance()).isEqualTo(1);
        assertThat(refunds()).isZero();
    }

    @Test
    void publishesInSeparateTransactionWhenAfterCommitRunsOnCallerThread() {
        when(aiGateway.available()).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            return false;
        });

        new TransactionTemplate(transactionManager)
                .executeWithoutResult(transaction ->
                        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                            @Override
                            public void afterCommit() {
                                worker.generate(sessionId);
                            }
                        }));

        assertThat(sessionService.detail(userId, sessionId).status()).isEqualTo("READY");
        assertThat(sequences()).containsExactly(1, 2, 3);
    }

    @Test
    void timeoutRefundsUnpublishedLegacyFragmentsAndKeepsThemHidden() {
        insertLegacyFragment();
        assertThat(sessionService.questions(userId, sessionId)).isEmpty();

        sessionService.markGenerationFailed(userId, sessionId, "SESSION_TIMEOUT");

        assertRefundedClosedSession("FAILED");
        assertThat(sequences()).containsExactly(1);
    }

    @Test
    void historicalFailureReportsActualLedgerWithoutCompensatingOnReadOrRetry() throws Exception {
        insertLegacyFragment();
        jdbc.update("UPDATE interview_session SET status = 'FAILED' WHERE id = ?", sessionId);

        sessionService.markGenerationFailed(userId, sessionId, "SESSION_TIMEOUT");

        assertThat(sessionService.detail(userId, sessionId).quotaRefunded()).isFalse();
        assertThat(balance()).isEqualTo(1);
        assertThat(refunds()).isZero();
        assertApiRefundStatus(false);
    }

    @Test
    void followUpRequiresEveryOriginalAndAnswerMustMatchTheCursor() {
        generateAndOpen();
        long parent = questionAt(1);
        answer(parent, "first");
        long early = insertQuestion(4, "FOLLOW_UP");
        jdbc.update("UPDATE interview_session SET question_count = 4 WHERE id = ?", sessionId);
        assertConflict(() -> followUps.add(userId, sessionId, parent, "follow-early"), "ORIGINAL_QUESTIONS_PENDING");
        assertConflict(() -> answer(early, "answer-early"), "NOT_CURRENT_QUESTION");
        assertThat(sessionService.detail(userId, sessionId).currentSeq()).isEqualTo(2);
        assertThat(sessionService.questions(userId, sessionId))
                .extracting(InterviewSessionService.QuestionView::seq)
                .containsExactly(1, 2);
        sessionService.skip(userId, sessionId, questionAt(2));
        sessionService.skip(userId, sessionId, questionAt(3));
        var extra = followUps.add(userId, sessionId, parent, "second-follow");
        assertThat(extra.seq()).isEqualTo(5);
        assertConflict(() -> answer(extra.id(), "later"), "NOT_CURRENT_QUESTION");
        answer(early, "next");
        assertThat(sessionService.detail(userId, sessionId).currentSeq()).isEqualTo(5);
        sessionService.skip(userId, sessionId, extra.id());
        assertThat(sessionService.detail(userId, sessionId).currentSeq()).isEqualTo(6);
    }

    @Test
    void answerReplayUsesTheOriginalIdAndDifferentPayloadConflicts() {
        generateAndOpen();
        long question = questionAt(1);
        long id = answer(question, "answer-key").answerId();
        assertThat(answer(question, "answer-key").answerId()).isEqualTo(id);
        assertThatThrownBy(() ->
                        answers.submit(userId, sessionId, question, "这是另一段不同的回答，用于验证同键冲突。", 1000, "TEXT", "answer-key"))
                .isInstanceOfSatisfying(BizException.class, exception -> assertThat(exception.errorCode())
                        .isEqualTo(ErrorCode.DUPLICATE_REQUEST));
        assertThatThrownBy(() -> answer(question, null)).isInstanceOfSatisfying(BizException.class, exception -> {
            assertThat(exception.errorCode()).isEqualTo(ErrorCode.DUPLICATE_ANSWER);
            assertThat(exception.details()).containsEntry("answerId", Long.toString(id));
        });
        assertThat(sessionService.detail(userId, sessionId).currentSeq()).isEqualTo(2);
    }

    @Test
    void voiceReplayDoesNotTranscribeAgainAndRejectsAChangedRecording() {
        generateAndOpen();
        long question = questionAt(1);
        byte[] audio = {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'A', 'V', 'E'};
        when(tools.transcribe(eq(userId), any(byte[].class), anyString(), eq("audio/wav")))
                .thenReturn(new ToolDtos.AsrResult("test-asr", "我先核对两项指标，再与团队验证方案并记录结果。", 1000));
        var recording = new MockMultipartFile("file", "voice.wav", "audio/wav", audio);
        String key = "voice-replay";
        var submitted = voiceAnswers.submit(userId, sessionId, question, recording, 1000, key);
        assertThat(voiceAnswers
                        .submit(userId, sessionId, question, recording, 1000, key)
                        .answerId())
                .isEqualTo(submitted.answerId());

        byte[] changed = audio.clone();
        changed[4] = 1;
        var otherRecording = new MockMultipartFile("file", "voice.wav", "audio/wav", changed);
        assertThatThrownBy(() -> voiceAnswers.submit(userId, sessionId, question, otherRecording, 1000, key))
                .isInstanceOfSatisfying(BizException.class, exception -> assertThat(exception.errorCode())
                        .isEqualTo(ErrorCode.DUPLICATE_REQUEST));
        verify(tools, times(1)).transcribe(eq(userId), any(byte[].class), anyString(), eq("audio/wav"));
        assertThat(sessionService.detail(userId, sessionId).currentSeq()).isEqualTo(2);
    }

    @Test
    void concurrentAnswerAndSkipOnlyMoveTheCursorOnce() throws Exception {
        generateAndOpen();
        long question = questionAt(1);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var submit = executor.submit(() -> tryTransition(start, () -> answer(question, "concurrent-answer")));
            var skip =
                    executor.submit(() -> tryTransition(start, () -> sessionService.skip(userId, sessionId, question)));
            start.countDown();
            assertThat(List.of(submit.get(10, TimeUnit.SECONDS), skip.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(sessionService.detail(userId, sessionId).currentSeq()).isEqualTo(2);
    }

    @Test
    void followUpReplayAndInFlightDuplicateUseOneModelCallAndOneSlot() throws Exception {
        generateAndOpen();
        long parent = questionAt(1);
        insertAnswer(parent, "SCORED");
        jdbc.update("UPDATE interview_question SET status = 'ANSWERED' WHERE id = ?", parent);
        jdbc.update("UPDATE interview_session SET current_seq = 2, answered_count = 1 WHERE id = ?", sessionId);
        sessionService.skip(userId, sessionId, questionAt(2));
        sessionService.skip(userId, sessionId, questionAt(3));

        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        when(aiGateway.available()).thenReturn(true);
        when(aiGateway.systemPrompt(eq(AiScene.QUESTION_FOLLOW_UP), anyString()))
                .thenReturn("system");
        when(aiGateway.complete(eq(AiScene.QUESTION_FOLLOW_UP), anyString(), anyString()))
                .thenAnswer(invocation -> {
                    started.countDown();
                    assertThat(resume.await(10, TimeUnit.SECONDS)).isTrue();
                    return Optional.of(new AiProvider.AiResult(
                            "{\"text\":\"你用什么证据验证了这个决策？\",\"referencePoints\":[\"验证过程\"]}",
                            "mock",
                            "fixed",
                            10,
                            10,
                            1));
                });
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var request = executor.submit(() -> followUps.add(userId, sessionId, parent, "same-key"));
            try {
                assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
                assertConflict(() -> followUps.add(userId, sessionId, parent, "same-key"), "REQUEST_IN_PROGRESS");
            } finally {
                resume.countDown();
            }
            var response = request.get(10, TimeUnit.SECONDS);
            assertThat(followUps.add(userId, sessionId, parent, "same-key").id())
                    .isEqualTo(response.id());
        }
        verify(aiGateway, times(1)).complete(eq(AiScene.QUESTION_FOLLOW_UP), anyString(), anyString());
        assertThat(sessionService.detail(userId, sessionId).remainingFollowUps())
                .isEqualTo(1);
    }

    @Test
    void reportCountsAllQuestionStatesAndRecalculatesAfterLateFeedback() {
        generateAndOpen();
        long first = insertAnswer(questionAt(1), "SCORED");
        long second = insertAnswer(questionAt(2), "SCORED");
        jdbc.update("UPDATE interview_question SET status = 'ANSWERED' WHERE session_id = ? AND seq <= 2", sessionId);
        jdbc.update("UPDATE interview_question SET status = 'SKIPPED' WHERE session_id = ? AND seq = 3", sessionId);
        insertQuestion(4, "GENERATED");
        long late = insertAnswer(insertQuestion(5, "GENERATED"), "FAILED");
        long rejected = insertAnswer(insertQuestion(6, "FOLLOW_UP"), "REJECTED");
        insertFeedback(first, "8.0");
        insertFeedback(second, "6.0");
        insertFeedback(rejected, "10.0");
        jdbc.update(
                "UPDATE interview_session SET question_count = 6, status = 'REPORT_GENERATING' WHERE id = ?",
                sessionId);

        long id = reportRepository.insertIfAbsent(sessionId, userId);
        jobs.enqueue(InterviewJobs.Kind.REPORT, id, 1, sessionId, userId);
        runReport(id);
        InterviewReport firstRevision = reports.detail(userId, id);
        assertThat(firstRevision.scoringVersion()).isEqualTo(2);
        assertThat(firstRevision.scoringRevision()).isEqualTo(1);
        assertThat(firstRevision.overallScore()).isEqualByComparingTo("35.0");
        assertThat(firstRevision.scoringStats().scoredPerformance()).isEqualByComparingTo("70.0");
        assertThat(firstRevision.scoringStats().scoringCoverage()).isEqualByComparingTo("0.5000");
        assertThat(firstRevision.questionBreakdown())
                .extracting(InterviewReport.BreakdownItem::status)
                .containsExactly("SCORED", "SCORED", "SKIPPED", "UNANSWERED", "SCORING_FAILED", "REJECTED");

        feedbacks.prepare(userId, late);
        feedbacks.prepare(userId, late);
        assertThat(reports.detail(userId, id).status()).isEqualTo("GENERATING");
        runReport(id);
        InterviewReport secondRevision = reports.detail(userId, id);
        assertThat(secondRevision.scoringRevision()).isEqualTo(2);
        assertThat(secondRevision.scoringStats().scoringCoverage()).isEqualByComparingTo("0.7500");
        assertThat(secondRevision.questionBreakdown().get(4).status()).isEqualTo("SCORED");
    }

    private void generateAndOpen() {
        worker.generate(sessionId);
        assertThat(sessionService.questions(userId, sessionId)).hasSize(1);
    }

    private long questionAt(int seq) {
        return jdbc.queryForObject(
                "SELECT id FROM interview_question WHERE session_id = ? AND seq = ?", Long.class, sessionId, seq);
    }

    private long insertQuestion(int seq, String source) {
        return jdbc.queryForObject(
                """
                INSERT INTO interview_question (session_id, seq, dimension, difficulty, question_text, source)
                VALUES (?, ?, 'DEPTH', 'MEDIUM', '请解释你的决策和验证过程', ?) RETURNING id
                """,
                Long.class,
                sessionId,
                seq,
                source);
    }

    private long insertAnswer(long questionId, String status) {
        return jdbc.queryForObject(
                """
                INSERT INTO interview_answer (session_id, question_id, user_id, input_mode, answer_text, status)
                VALUES (?, ?, ?, 'TEXT', '我先核对两项指标，再与团队验证方案并记录结果。', ?) RETURNING id
                """,
                Long.class,
                sessionId,
                questionId,
                userId,
                status);
    }

    private void insertFeedback(long answerId, String score) {
        jdbc.update(
                """
                INSERT INTO answer_feedback (answer_id, session_id, user_id, version, request_id, overall_score,
                    dimensions, model, provider)
                VALUES (?, ?, ?, 1, ?, ?::numeric, jsonb_build_object('content', ?::numeric, 'structure', ?::numeric,
                    'depth', ?::numeric, 'fit', ?::numeric, 'language', ?::numeric), 'fixed', 'mock')
                """,
                answerId,
                sessionId,
                userId,
                "fixture-" + answerId,
                score,
                score,
                score,
                score,
                score,
                score);
    }

    private void runReport(long id) {
        InterviewJobs.Job job = jobs.claim().orElseThrow();
        assertThat(job.kind()).isEqualTo(InterviewJobs.Kind.REPORT);
        assertThat(job.businessId()).isEqualTo(id);
        reports.generateForJob(job);
    }

    @Test
    void committedQuestionTaskIsReclaimedAndRejectsTheStaleWorker() {
        jdbc.update("UPDATE interview_session SET status = 'CREATED' WHERE id = ?", sessionId);
        sessionService.start(userId, sessionId);
        InterviewJobs.Job oldLease = jobs.claim().orElseThrow();
        assertThat(oldLease.businessId()).isEqualTo(sessionId);
        assertThat(jobs.claim()).isEmpty();
        assertThat(jobs.renew(oldLease)).isTrue();
        jdbc.update("UPDATE interview_job SET lease_until = now() - interval '1 second' WHERE id = ?", oldLease.id());

        InterviewJobs.Job newLease = jobs.claim().orElseThrow();
        assertThat(newLease.reclaimed()).isTrue();
        assertThat(newLease.token()).isNotEqualTo(oldLease.token());
        assertThatThrownBy(() -> worker.generateForJob(oldLease)).isInstanceOf(InterviewJobs.LeaseLostException.class);
        assertThat(sequences()).isEmpty();

        worker.generateForJob(newLease);
        assertThat(sequences()).containsExactly(1, 2, 3);
        assertThat(sessionService.detail(userId, sessionId).status()).isEqualTo("READY");
        assertThat(jdbc.queryForObject("SELECT status FROM interview_job WHERE id = ?", String.class, newLease.id()))
                .isEqualTo("DONE");
    }

    @Test
    void reportWithNoScorableFeedbackRequeuesFailedAnswersOnRetry() {
        generateAndOpen();
        long answer = insertAnswer(questionAt(1), "FAILED");
        jdbc.update("UPDATE interview_session SET status = 'REPORT_GENERATING' WHERE id = ?", sessionId);
        long reportId = reportRepository.insertIfAbsent(sessionId, userId);
        jobs.enqueue(InterviewJobs.Kind.REPORT, reportId, 1, sessionId, userId);
        assertThatThrownBy(() -> runReport(reportId)).isInstanceOf(ReportService.EmptyFeedbackException.class);
        assertThat(reports.detail(userId, reportId).lastError()).isEqualTo("NO_SCORABLE_FEEDBACK");

        reports.retry(userId, reportId);
        assertThat(jdbc.queryForObject("SELECT status FROM interview_answer WHERE id = ?", String.class, answer))
                .isEqualTo("SCORING");
        var feedbackJob = jobs.claim().orElseThrow();
        assertThat(feedbackJob.businessId()).isEqualTo(answer);
        feedbacks.prepareForJob(feedbackJob);
        runReport(reportId);
        assertThat(reports.detail(userId, reportId).status()).isEqualTo("READY");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 5, 8, 10, 12, 20})
    void fallbackPublishesDistinctQuestionsAtSupportedCounts(int count) {
        jdbc.update("UPDATE interview_session SET question_count = ? WHERE id = ?", count, sessionId);
        worker.generate(sessionId);

        var stems = jdbc.queryForList(
                "SELECT question_text FROM interview_question WHERE session_id = ? ORDER BY seq",
                String.class,
                sessionId);
        assertThat(stems).hasSize(count).doesNotHaveDuplicates();
        assertThat(jdbc.queryForObject(
                        """
                SELECT count(*) FROM interview_question WHERE session_id = ?
                    AND retrieval_json->>'actualSource' = 'TEMPLATE' AND jsonb_exists(context_json, 'scoringPoints')
                """,
                        Integer.class,
                        sessionId))
                .isEqualTo(count);
    }

    @ParameterizedTest
    @ValueSource(strings = {"zh-CN", "en-US", "ja-JP"})
    void supportedOfflineLanguagesProduceDistinctHardQuestionsAtTheUpperBound(String tag) {
        jdbc.update(
                """
                UPDATE interview_session SET question_count = 20,
                    config = config || jsonb_build_object('language', CAST(? AS text),
                        'difficulty', 'HARD', 'interviewerStyle', 'PRESSURE')
                WHERE id = ?
                """,
                tag,
                sessionId);
        worker.generate(sessionId);
        var language = InterviewLanguage.fromTag(tag).orElseThrow();
        var stems = jdbc.queryForList(
                "SELECT question_text FROM interview_question WHERE session_id = ? ORDER BY seq",
                String.class,
                sessionId);
        assertThat(stems).hasSize(20).doesNotHaveDuplicates().allMatch(language::matchesQuestion);
        assertThat(sessionService.detail(userId, sessionId).status()).isEqualTo("READY");
    }

    @Test
    void unknownLanguageIsRejectedBeforeCharging() {
        var session = sessionRepository.findAny(sessionId).orElseThrow();
        var config = new SessionConfig(3, "MEDIUM", "STANDARD", "TEXT", 120, "unknown");
        assertThatThrownBy(
                        () -> sessionService.create(userId, session.resumeId(), session.jdId(), config, "bad-language"))
                .isInstanceOfSatisfying(BizException.class, exception -> {
                    assertThat(exception.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    assertThat(exception.details()).containsKey("fields");
                });
        assertThat(balance()).isEqualTo(1);
    }

    @Test
    void keywordRecallFindsRelevantQuestionOutsideOldCutoffAndExcludesRecent() {
        jdbc.update(
                """
                INSERT INTO question_bank (title, job_family, dimension, difficulty, stem, source, status, reference_answer)
                SELECT '无关样本 ' || n, '后端', 'DEPTH', 'MEDIUM', '面向对象样本 ' || n, 'MANUAL', 'PUBLISHED', '参考答案'
                FROM generate_series(1, 205) n
                """);
        long relevantId = jdbc.queryForObject(
                """
                INSERT INTO question_bank (title, job_family, dimension, difficulty, stem, source, status, tags)
                VALUES ('Redis故障回放', '后端', 'DEPTH', 'MEDIUM', '说明Redis故障回放和主从一致性', 'MANUAL',
                    'PUBLISHED', ARRAY['redis故障回放']) RETURNING id
                """,
                Long.class);
        assertThat(bankMapper.selectPublishedByFamily("后端", 200))
                .noneMatch(candidate -> candidate.getId() == relevantId);
        var query = new QuestionRetriever.RetrieveQuery(
                "后端", Set.of("redis故障回放"), Set.of("DEPTH"), 8, userId, sessionId, "zh-CN");
        assertThat(questionRetriever.retrieve(query))
                .extracting(QuestionRetriever.RetrievedQuestion::id)
                .containsExactly(relevantId);

        long recentSession = jdbc.queryForObject(
                """
                INSERT INTO interview_session (user_id, resume_id, jd_id, status, config, question_count, idempotency_key)
                SELECT user_id, resume_id, jd_id, 'COMPLETED', config, 1, 'seen-fixture'
                FROM interview_session WHERE id = ? RETURNING id
                """,
                Long.class,
                sessionId);
        jdbc.update(
                """
                INSERT INTO interview_question (session_id, seq, dimension, difficulty, question_text, source, bank_question_id)
                VALUES (?, 1, 'DEPTH', 'MEDIUM', '旧题', 'BANK', ?)
                """,
                recentSession,
                relevantId);
        assertThat(questionRetriever.retrieve(query)).isEmpty();
    }

    private AnswerService.Submitted answer(long questionId, String key) {
        return answers.submit(userId, sessionId, questionId, "我先核对两项指标，再与团队验证方案并记录结果。", 1000, "TEXT", key);
    }

    private static boolean tryTransition(CountDownLatch start, Runnable action) throws InterruptedException {
        assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
        try {
            action.run();
            return true;
        } catch (BizException exception) {
            assertThat(exception.errorCode()).isEqualTo(ErrorCode.STATE_CONFLICT);
            return false;
        }
    }

    private static void assertConflict(Runnable action, String reason) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BizException.class, exception -> {
            assertThat(exception.errorCode()).isEqualTo(ErrorCode.STATE_CONFLICT);
            assertThat(exception.details()).containsEntry("reason", reason);
        });
    }

    private void pauseGeneration(CountDownLatch generating, CountDownLatch resume) {
        when(aiGateway.available()).thenAnswer(invocation -> {
            generating.countDown();
            assertThat(resume.await(10, TimeUnit.SECONDS)).isTrue();
            return false;
        });
    }

    private void insertLegacyFragment() {
        jdbc.update(
                """
                INSERT INTO interview_question (session_id, seq, dimension, difficulty, question_text, source)
                VALUES (?, 1, 'DEPTH', 'MEDIUM', '旧版部分落库题', 'GENERATED')
                """,
                sessionId);
    }

    private void assertRefundedClosedSession(String status) {
        var detail = sessionService.detail(userId, sessionId);
        assertThat(detail.status()).isEqualTo(status);
        assertThat(detail.quotaRefunded()).isTrue();
        assertThat(balance()).isEqualTo(2);
        assertThat(refunds()).isEqualTo(1);
        assertThatThrownBy(() -> sessionService.questions(userId, sessionId)).isInstanceOf(BizException.class);
    }

    private void assertApiRefundStatus(boolean refunded) throws Exception {
        String token = jwtService.issue(userId, "USER").token();
        mockMvc.perform(get("/api/v1/interviews/{id}", sessionId).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quotaRefunded").value(refunded));
    }

    private List<Integer> sequences() {
        return jdbc.queryForList(
                "SELECT seq FROM interview_question WHERE session_id = ? ORDER BY seq", Integer.class, sessionId);
    }

    private int refunds() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM quota_ledger WHERE user_id = ? AND idempotency_key = ?",
                Integer.class,
                userId,
                "interview-refund:" + sessionId);
    }

    private int balance() {
        return jdbc.queryForObject("SELECT interview_credits FROM user_quota WHERE user_id = ?", Integer.class, userId);
    }
}
