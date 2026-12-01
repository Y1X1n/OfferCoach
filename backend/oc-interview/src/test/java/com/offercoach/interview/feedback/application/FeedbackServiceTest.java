package com.offercoach.interview.feedback.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.offercoach.ai.AiProvider;
import com.offercoach.ai.AiScene;
import com.offercoach.identity.application.quota.QuotaService;
import com.offercoach.interview.ai.AiCallLogger;
import com.offercoach.interview.ai.AiGateway;
import com.offercoach.interview.feedback.application.port.AnswerFeedbackRepository;
import com.offercoach.interview.jd.application.port.JobDescriptionRepository;
import com.offercoach.interview.jd.domain.JobDescription;
import com.offercoach.interview.job.InterviewJobs;
import com.offercoach.interview.report.application.port.InterviewReportRepository;
import com.offercoach.interview.resume.application.port.ResumeRepository;
import com.offercoach.interview.resume.domain.Resume;
import com.offercoach.interview.session.application.QuestionContextBuilder;
import com.offercoach.interview.session.application.QuestionContextBuilder.QuestionContext;
import com.offercoach.interview.session.application.SessionScoringContext;
import com.offercoach.interview.session.application.port.InterviewAnswerRepository;
import com.offercoach.interview.session.application.port.InterviewQuestionRepository;
import com.offercoach.interview.session.application.port.InterviewSessionRepository;
import com.offercoach.interview.session.domain.InterviewAnswer;
import com.offercoach.interview.session.domain.InterviewQuestion;
import com.offercoach.interview.session.domain.InterviewSession;
import com.offercoach.interview.support.JsonCodec;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class FeedbackServiceTest {

    private static final String ANSWER =
            "接到医嘱后我先核对医嘱的完整性、患者身份和药物剂量，再与药房核对药品名称、规格和给药途径；" + "给药前再次核对腕带并让患者自述姓名，给药后观察输液速度和局部反应，有疑问先停下操作向医生核实。";

    private static final String AI_JSON =
            """
            {"assessment":{"alignment":"ON_TOPIC",
              "coverage":[
                {"pointId":"p1","status":"EXPLAINED","evidence":"核对医嘱的完整性、患者身份和药物剂量"},
                {"pointId":"p2","status":"EXPLAINED","evidence":"与药房核对药品名称、规格和给药途径"},
                {"pointId":"p3","status":"EXPLAINED","evidence":"给药后观察输液速度和局部反应"}],
              "ownership":true,"concreteAction":true,"result":false,"reflection":false,
              "riskOrBoundary":true,"motivation":false,"plan":false,
              "structure":"PARTIAL","language":"CLEAR"},
             "strengths":["你写了“先核对医嘱的完整性、患者身份和药物剂量”，核对对象具体"],
             "improvements":["你写了核对步骤，但缺少发现剂量异常后暂停给药并与医生核实的具体做法"],
             "evidence":[{"quote":"先核对医嘱的完整性、患者身份和药物剂量","reason":"这句直接对应题目的核对要求，说明你知道先核对什么"}]}
            """;

    @Mock
    private InterviewSessionRepository sessionRepository;

    @Mock
    private InterviewQuestionRepository questionRepository;

    @Mock
    private InterviewAnswerRepository answerRepository;

    @Mock
    private AnswerFeedbackRepository feedbackRepository;

    @Mock
    private ResumeRepository resumeRepository;

    @Mock
    private JobDescriptionRepository jdRepository;

    @Mock
    private QuestionContextBuilder contextBuilder;

    @Mock
    private QuotaService quotaService;

    @Mock
    private AiGateway aiGateway;

    @Mock
    private AiCallLogger aiCallLogger;

    @Mock
    private InterviewReportRepository reportRepository;

    @Mock
    private InterviewJobs jobs;

    @Mock
    private FeedbackEvidenceVerifier evidenceVerifier;

    @Mock
    private TransactionTemplate transactionTemplate;

    private FeedbackService service;
    private JsonCodec jsonCodec;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.lenient()
                .when(evidenceVerifier.verify(eq(42L), eq(10L), anyList()))
                .thenAnswer(invocation -> {
                    List<FeedbackEvidenceVerifier.Claim> claims = invocation.getArgument(2);
                    Map<String, String> verdicts = new java.util.HashMap<>();
                    for (var claim : claims) {
                        boolean supported =
                                switch (claim.pointId()) {
                                    case "p1" -> claim.quote().contains("患者身份");
                                    case "p2" -> claim.quote().contains("药品")
                                            || claim.quote().contains("药物");
                                    case "p3" -> claim.quote().contains("局部反应");
                                    default -> false;
                                };
                        verdicts.put(claim.pointId(), supported ? "EXPLAINED" : "MISSING");
                    }
                    return Optional.of(verdicts);
                });
        jsonCodec = new JsonCodec(new ObjectMapper());
        service = new FeedbackService(
                sessionRepository,
                questionRepository,
                answerRepository,
                feedbackRepository,
                reportRepository,
                jobs,
                new SessionScoringContext(sessionRepository, jsonCodec),
                evidenceVerifier,
                resumeRepository,
                jdRepository,
                contextBuilder,
                quotaService,
                aiGateway,
                jsonCodec,
                aiCallLogger,
                transactionTemplate);

        InterviewSession session = new InterviewSession(
                10L, 42L, 11L, 12L, "IN_PROGRESS", "{}", 5, 1, 1, null, null, null, null, null, null, null);
        InterviewAnswer answer =
                new InterviewAnswer(5L, 10L, 7L, 42L, "TEXT", ANSWER, null, "SUBMITTED", null, null, null);
        InterviewQuestion question = new InterviewQuestion(
                7L,
                10L,
                1,
                "DEPTH",
                "MEDIUM",
                "作为注册护士，你如何完成一次完整的用药核对？",
                "GENERATED",
                null,
                List.of("核对患者身份", "核对药物", "观察不良反应"),
                "考察用药安全",
                "{}",
                "{}",
                "ANSWERED");
        org.mockito.Mockito.lenient()
                .when(answerRepository.findOwnedByAnswer(42L, 5L))
                .thenReturn(Optional.of(answer));
        when(sessionRepository.findOwned(42L, 10L)).thenReturn(Optional.of(session));
        when(sessionRepository.findOwnedForUpdate(42L, 10L)).thenReturn(Optional.of(session));
        when(questionRepository.findOwned(10L, 7L)).thenReturn(Optional.of(question));
        org.mockito.Mockito.lenient()
                .when(feedbackRepository.findByRequestId("fb:5"))
                .thenReturn(Optional.empty());
        when(feedbackRepository.insertIfAbsent(any())).thenReturn(1);
        when(resumeRepository.findOwned(42L, 11L))
                .thenReturn(Optional.of(
                        Resume.uploaded(42L, "护士简历", "key", "resume.docx", "application/docx", 1024L, "sha", true)));
        when(jdRepository.findOwned(42L, 12L))
                .thenReturn(Optional.of(new JobDescription(
                        12L,
                        42L,
                        "注册护士",
                        null,
                        "JD",
                        "{\"jobFamily\":\"通用\"}",
                        null,
                        null,
                        "hash",
                        null,
                        "MANUAL",
                        null)));
        when(contextBuilder.build(any(), any()))
                .thenReturn(new QuestionContext(
                        "通用",
                        List.of("用药核对", "患者身份"),
                        List.of("静脉穿刺"),
                        List.of("跌倒预防"),
                        "6 年临床护理经验",
                        "注册护士",
                        List.of("用药核对", "患者身份")));
        when(transactionTemplate.execute(any()))
                .thenAnswer(invocation -> ((TransactionCallback<?>) invocation.getArgument(0))
                        .doInTransaction(mock(org.springframework.transaction.TransactionStatus.class)));
    }

    @Test
    void usesAiTextWhenEvidenceQuotesExistInAnswer() {
        when(aiGateway.available()).thenReturn(true);
        when(aiGateway.complete(eq(AiScene.FEEDBACK), anyString(), anyString()))
                .thenReturn(Optional.of(
                        new AiProvider.AiResult(AI_JSON, "openai-compatible", "deepseek-chat", 100, 80, 1200)));

        FeedbackService.Prepared prepared = service.prepare(42L, 5L);

        assertThat(prepared.feedback().strengths().getFirst()).contains("核对对象具体");
        assertThat(prepared.feedback().improvements().getFirst()).contains("缺少发现剂量异常");
        assertThat(prepared.feedback().evidence().getFirst().quote()).contains("核对医嘱的完整性");
        assertThat(prepared.feedback().dimensions()).hasSize(5);
        assertThat(prepared.feedback().dimensions().get("content").doubleValue())
                .isGreaterThanOrEqualTo(8.0);
        assertThat(prepared.feedback().dimensions().get("language").doubleValue())
                .isGreaterThanOrEqualTo(7.0);
        assertThat(prepared.feedback().overallScore().doubleValue()).isGreaterThanOrEqualTo(6.8);
        assertThat(prepared.feedback().degraded()).isFalse();
        assertThat(prepared.feedback().model()).contains("deepseek-chat");
        assertThat(prepared.feedback().provider()).isEqualTo("openai-compatible");
    }

    @Test
    void unsupportedOriginalQuotesAndUnknownPointIdsCannotCreateCoverage() {
        String invalid = AI_JSON.replace("核对医嘱的完整性、患者身份和药物剂量", "有疑问先停下操作向医生核实")
                .replace("与药房核对药品名称、规格和给药途径", "有疑问先停下操作向医生核实")
                .replace("\"pointId\":\"p3\"", "\"pointId\":\"unknown\"");
        when(aiGateway.available()).thenReturn(true);
        when(aiGateway.complete(eq(AiScene.FEEDBACK), anyString(), anyString()))
                .thenReturn(Optional.of(new AiProvider.AiResult(invalid, "fixed", "mock", 0, 0, 0)));

        assertThat(service.prepare(42L, 5L).feedback().degraded()).isTrue();
    }

    @Test
    void repeatingAValidPointIdDoesNotIncreaseTheScore() {
        when(aiGateway.available()).thenReturn(true);
        String onePoint = AI_JSON.replace("\"pointId\":\"p2\"", "\"pointId\":\"unknown\"")
                .replace("\"pointId\":\"p3\"", "\"pointId\":\"unknown\"");
        String duplicates = onePoint.replace("\"pointId\":\"unknown\"", "\"pointId\":\"p1\"");
        when(aiGateway.complete(eq(AiScene.FEEDBACK), anyString(), anyString()))
                .thenReturn(
                        Optional.of(new AiProvider.AiResult(onePoint, "mock", "fixed", 0, 0, 0)),
                        Optional.of(new AiProvider.AiResult(duplicates, "mock", "fixed", 0, 0, 0)));

        var single = service.prepare(42L, 5L).feedback();
        var repeated = service.prepare(42L, 5L).feedback();
        assertThat(repeated.dimensions()).isEqualTo(single.dimensions());
        assertThat(repeated.degraded()).isFalse();
    }

    @Test
    void fallsBackToHeuristicWhenAssessmentIsMissing() {
        String noAssessment = AI_JSON.replace("\"assessment\":", "\"notAssessment\":");
        when(aiGateway.available()).thenReturn(true);
        when(aiGateway.complete(eq(AiScene.FEEDBACK), anyString(), anyString()))
                .thenReturn(Optional.of(
                        new AiProvider.AiResult(noAssessment, "openai-compatible", "deepseek-chat", 100, 80, 1200)));

        FeedbackService.Prepared prepared = service.prepare(42L, 5L);

        assertThat(prepared.feedback().degraded()).isTrue();
        assertThat(prepared.feedback().provider()).isEqualTo("heuristic");
    }

    @Test
    void offTopicAnswerCapsContentDepthAndFit() {
        InterviewQuestion question = mock(InterviewQuestion.class);
        when(question.text()).thenReturn("Redis 缓存击穿后如何保护数据库？");
        when(question.referencePoints()).thenReturn(List.of("判断依据", "备选方案与取舍", "验证方法"));
        when(questionRepository.findOwned(10L, 7L)).thenReturn(Optional.of(question));
        String offTopic = AI_JSON.replace(
                "\"pointId\":\"p3\",\"status\":\"EXPLAINED\"", "\"pointId\":\"p3\",\"status\":\"MISSING\"");
        when(aiGateway.available()).thenReturn(true);
        when(aiGateway.complete(eq(AiScene.FEEDBACK), anyString(), anyString()))
                .thenReturn(Optional.of(
                        new AiProvider.AiResult(offTopic, "openai-compatible", "deepseek-chat", 100, 80, 1200)));

        FeedbackService.Prepared prepared = service.prepare(42L, 5L);

        assertThat(prepared.feedback().degraded()).isFalse();
        assertThat(prepared.feedback().evidence()).hasSize(2);
        assertThat(prepared.feedback().overallScore()).isLessThanOrEqualTo(BigDecimal.valueOf(4));
        assertThat(prepared.feedback().dimensions().get("content").doubleValue())
                .isLessThanOrEqualTo(2.5);
        assertThat(prepared.feedback().dimensions().get("depth").doubleValue()).isLessThanOrEqualTo(3.0);
        assertThat(prepared.feedback().dimensions().get("fit").doubleValue()).isLessThanOrEqualTo(3.0);
    }

    @Test
    void modelLabelsCannotRaiseTheScoreOfASingleMention() {
        String oneMention = AI_JSON.replace("\"EXPLAINED\"", "\"MISSING\"")
                .replace("\"pointId\":\"p1\",\"status\":\"MISSING\"", "\"pointId\":\"p1\",\"status\":\"MENTIONED\"");
        String inflated = oneMention.replace(":false", ":true").replace("\"PARTIAL\"", "\"CLEAR\"");
        String conservative = oneMention
                .replace(":true", ":false")
                .replace("\"ON_TOPIC\"", "\"OFF_TOPIC\"")
                .replace("\"PARTIAL\"", "\"NONE\"")
                .replace("\"CLEAR\"", "\"POOR\"");
        when(aiGateway.available()).thenReturn(true);
        when(aiGateway.complete(eq(AiScene.FEEDBACK), anyString(), anyString()))
                .thenReturn(
                        Optional.of(new AiProvider.AiResult(inflated, "mock", "fixed", 0, 0, 0)),
                        Optional.of(new AiProvider.AiResult(conservative, "mock", "fixed", 0, 0, 0)));

        var optimistic = service.prepare(42L, 5L).feedback();
        var cautious = service.prepare(42L, 5L).feedback();

        assertThat(optimistic.degraded()).isFalse();
        assertThat(optimistic.evidence()).hasSize(1);
        assertThat(optimistic.dimensions()).isEqualTo(cautious.dimensions());
        assertThat(optimistic.dimensions().values())
                .allSatisfy(score -> assertThat(score).isLessThanOrEqualTo(new BigDecimal("5.0")));
    }

    @Test
    void allMissingPointsCannotGainCreditFromModelLabelsOrNarrative() {
        String allMissing = AI_JSON.replace("\"EXPLAINED\"", "\"MISSING\"");
        when(aiGateway.available()).thenReturn(true);
        when(aiGateway.complete(eq(AiScene.FEEDBACK), anyString(), anyString()))
                .thenReturn(Optional.of(new AiProvider.AiResult(allMissing, "mock", "fixed", 0, 0, 0)));

        var feedback = service.prepare(42L, 5L).feedback();

        assertThat(feedback.degraded()).isFalse();
        assertThat(feedback.evidence()).isEmpty();
        assertThat(feedback.strengths()).isEmpty();
        assertThat(feedback.dimensions().values())
                .allSatisfy(score -> assertThat(score).isLessThanOrEqualTo(new BigDecimal("4.0")));
    }

    @Test
    void repeatedAnswerIsPenalizedOnLanguage() {
        String sentence = "我负责核对医嘱和患者身份，观察输液速度和局部反应，有疑问先停下操作向医生核实并记录。";
        String answer = sentence + sentence + sentence;
        InterviewAnswer repeated =
                new InterviewAnswer(6L, 10L, 7L, 42L, "TEXT", answer, null, "SUBMITTED", null, null, null);
        when(answerRepository.findOwnedByAnswer(42L, 6L)).thenReturn(Optional.of(repeated));
        when(feedbackRepository.findByRequestId("fb:6")).thenReturn(Optional.empty());
        String repeatedJson = AI_JSON.replace("先核对医嘱的完整性、患者身份和药物剂量", "核对医嘱和患者身份")
                .replace("核对医嘱的完整性、患者身份和药物剂量", "核对医嘱和患者身份")
                .replace("与药房核对药品名称、规格和给药途径", "核对医嘱和患者身份")
                .replace("给药后观察输液速度和局部反应", "核对医嘱和患者身份");
        when(aiGateway.available()).thenReturn(true);
        when(aiGateway.complete(eq(AiScene.FEEDBACK), anyString(), anyString()))
                .thenReturn(Optional.of(
                        new AiProvider.AiResult(repeatedJson, "openai-compatible", "deepseek-chat", 100, 80, 1200)));

        FeedbackService.Prepared prepared = service.prepare(42L, 6L);

        assertThat(prepared.feedback().dimensions().get("language").doubleValue())
                .isLessThanOrEqualTo(7.0);
        assertThat(prepared.feedback().degraded()).isFalse();
    }

    @Test
    void shortAnswerCannotScoreHigh() {
        String shortAnswer = "我先核对患者身份和药物剂量。";
        InterviewAnswer shortInput =
                new InterviewAnswer(7L, 10L, 7L, 42L, "TEXT", shortAnswer, null, "SUBMITTED", null, null, null);
        when(answerRepository.findOwnedByAnswer(42L, 7L)).thenReturn(Optional.of(shortInput));
        when(feedbackRepository.findByRequestId("fb:7")).thenReturn(Optional.empty());
        String shortJson = AI_JSON.replace("先核对医嘱的完整性、患者身份和药物剂量", "核对患者身份和药物剂量")
                .replace("核对医嘱的完整性、患者身份和药物剂量", "核对患者身份和药物剂量")
                .replace("与药房核对药品名称、规格和给药途径", "核对患者身份和药物剂量")
                .replace("给药后观察输液速度和局部反应", "核对患者身份和药物剂量");
        when(aiGateway.available()).thenReturn(true);
        when(aiGateway.complete(eq(AiScene.FEEDBACK), anyString(), anyString()))
                .thenReturn(Optional.of(
                        new AiProvider.AiResult(shortJson, "openai-compatible", "deepseek-chat", 100, 80, 1200)));

        FeedbackService.Prepared prepared = service.prepare(42L, 7L);

        assertThat(prepared.feedback().dimensions().get("content").doubleValue())
                .isLessThanOrEqualTo(2.0);
        assertThat(prepared.feedback().dimensions().get("language").doubleValue())
                .isLessThanOrEqualTo(2.5);
        assertThat(prepared.feedback().overallScore().doubleValue()).isLessThan(3.5);
        assertThat(prepared.feedback().degraded()).isFalse();
    }

    @Test
    void invalidCoverageEvidenceFallsBackToHeuristic() {
        String badEvidence = AI_JSON.replace("\"evidence\":\"核对医嘱的完整性、患者身份和药物剂量\"", "\"evidence\":\"模型改写后的核对句子\"")
                .replace("\"evidence\":\"与药房核对药品名称、规格和给药途径\"", "\"evidence\":\"模型改写后的药房核对\"")
                .replace("\"evidence\":\"给药后观察输液速度和局部反应\"", "\"evidence\":\"模型改写后的观察句子\"");
        when(aiGateway.available()).thenReturn(true);
        when(aiGateway.complete(eq(AiScene.FEEDBACK), anyString(), anyString()))
                .thenReturn(Optional.of(
                        new AiProvider.AiResult(badEvidence, "openai-compatible", "deepseek-chat", 100, 80, 1200)));

        FeedbackService.Prepared prepared = service.prepare(42L, 5L);

        assertThat(prepared.feedback().degraded()).isTrue();
        assertThat(prepared.feedback().provider()).isEqualTo("heuristic");
    }

    @Test
    void invalidCoverageFallsBackToHeuristic() {
        String invalid = AI_JSON.replace("\"EXPLAINED\"", "\"UNKNOWN\"");
        when(aiGateway.available()).thenReturn(true);
        when(aiGateway.complete(eq(AiScene.FEEDBACK), anyString(), anyString()))
                .thenReturn(Optional.of(
                        new AiProvider.AiResult(invalid, "openai-compatible", "deepseek-chat", 100, 80, 1200)));

        FeedbackService.Prepared prepared = service.prepare(42L, 5L);

        assertThat(prepared.feedback().degraded()).isTrue();
        assertThat(prepared.feedback().provider()).isEqualTo("heuristic");
    }

    @Test
    void fitDoesNotTrackContentCoverage() {
        when(aiGateway.available()).thenReturn(true);
        when(aiGateway.complete(eq(AiScene.FEEDBACK), anyString(), anyString()))
                .thenReturn(Optional.of(
                        new AiProvider.AiResult(AI_JSON, "openai-compatible", "deepseek-chat", 100, 80, 1200)));
        when(contextBuilder.build(any(), any()))
                .thenReturn(new QuestionContext(
                        "通用", List.of("完全无关关键词甲乙丙"), List.of(), List.of(), "", "注册护士", List.of("完全无关关键词甲乙丙")));

        FeedbackService.Prepared prepared = service.prepare(42L, 5L);

        double fit = prepared.feedback().dimensions().get("fit").doubleValue();
        double content = prepared.feedback().dimensions().get("content").doubleValue();
        assertThat(fit).isLessThan(6.0);
        assertThat(content).isGreaterThanOrEqualTo(8.0);
    }

    @Test
    void fallsBackToHeuristicWhenQuoteIsNotInAnswer() {
        String hallucinated = AI_JSON.replace("先核对医嘱的完整性、患者身份和药物剂量", "我先核对了患者家属的身份证");
        when(aiGateway.available()).thenReturn(true);
        when(aiGateway.complete(eq(AiScene.FEEDBACK), anyString(), anyString()))
                .thenReturn(Optional.of(
                        new AiProvider.AiResult(hallucinated, "openai-compatible", "deepseek-chat", 100, 80, 1200)));

        FeedbackService.Prepared prepared = service.prepare(42L, 5L);

        assertThat(prepared.feedback().degraded()).isTrue();
        assertThat(prepared.feedback().provider()).isEqualTo("heuristic");
        assertThat(String.join(" ", prepared.feedback().strengths())).doesNotContain("核对对象具体");
    }

    @Test
    void fallsBackWhenNonTechnicalTextContainsEngineeringJargon() {
        String jargon = AI_JSON.replace("核对对象具体", "建议补充缓存一致性方案");
        when(aiGateway.available()).thenReturn(true);
        when(aiGateway.complete(eq(AiScene.FEEDBACK), anyString(), anyString()))
                .thenReturn(Optional.of(
                        new AiProvider.AiResult(jargon, "openai-compatible", "deepseek-chat", 100, 80, 1200)));

        FeedbackService.Prepared prepared = service.prepare(42L, 5L);

        assertThat(prepared.feedback().degraded()).isTrue();
        assertThat(String.join(" ", prepared.feedback().strengths())).doesNotContain("缓存");
    }

    @Test
    void fallsBackWhenAiUnavailable() {
        when(aiGateway.available()).thenReturn(false);

        FeedbackService.Prepared prepared = service.prepare(42L, 5L);

        assertThat(prepared.feedback().degraded()).isTrue();
        assertThat(prepared.feedback().provider()).isEqualTo("heuristic");
    }
}
