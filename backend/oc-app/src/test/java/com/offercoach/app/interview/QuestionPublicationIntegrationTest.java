package com.offercoach.app.interview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.offercoach.common.error.BizException;
import com.offercoach.identity.security.JwtService;
import com.offercoach.interview.ai.AiGateway;
import com.offercoach.interview.session.application.InterviewSessionService;
import com.offercoach.interview.session.application.QuestionGenerationWorker;
import com.offercoach.interview.session.application.port.InterviewSessionRepository;
import com.offercoach.interview.session.domain.SessionConfig;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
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
class QuestionPublicationIntegrationTest {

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

    @MockitoBean
    private AiGateway aiGateway;

    private long userId;
    private long sessionId;

    @BeforeEach
    void createPreparingSession() {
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
