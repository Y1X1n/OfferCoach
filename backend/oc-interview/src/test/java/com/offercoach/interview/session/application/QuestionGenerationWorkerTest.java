package com.offercoach.interview.session.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.offercoach.ai.AiProvider;
import com.offercoach.ai.AiScene;
import com.offercoach.interview.ai.AiCallLogger;
import com.offercoach.interview.ai.AiGateway;
import com.offercoach.interview.config.InterviewProperties;
import com.offercoach.interview.jd.application.port.JobDescriptionRepository;
import com.offercoach.interview.jd.domain.JobDescription;
import com.offercoach.interview.job.InterviewJobs;
import com.offercoach.interview.qbank.QuestionRetriever;
import com.offercoach.interview.resume.application.port.ResumeRepository;
import com.offercoach.interview.resume.domain.Resume;
import com.offercoach.interview.session.application.QuestionContextBuilder.QuestionContext;
import com.offercoach.interview.session.application.QuestionGroundingService.Grounding;
import com.offercoach.interview.session.application.QuestionGroundingService.Source;
import com.offercoach.interview.session.application.port.InterviewSessionRepository;
import com.offercoach.interview.session.domain.InterviewQuestion;
import com.offercoach.interview.session.domain.InterviewSession;
import com.offercoach.interview.session.domain.SessionConfig;
import com.offercoach.interview.session.domain.SessionStatus;
import com.offercoach.interview.support.JsonCodec;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class QuestionGenerationWorkerTest {

    private static final String AI_JSON =
            """
            {"questions":[
              {"slotId":"slot-1","dimension":"DEPTH","difficulty":"EASY","text":"请说明你实际采取的核验步骤","referencePoints":["a","b"]},
              {"slotId":"slot-2","dimension":"DEPTH","difficulty":"EASY","text":"Q2","referencePoints":["a","b"]},
              {"slotId":"slot-2","dimension":"DEPTH","difficulty":"EASY","text":"重复题位","referencePoints":[]},
              {"slotId":"slot-3","dimension":"PROJECT","difficulty":"HARD","text":"错误难度","referencePoints":["a"]},
              {"slotId":"slot-4","dimension":"DEPTH","difficulty":"MEDIUM","text":"错误维度","referencePoints":["a"]},
              {"slotId":"slot-5","dimension":"BEHAVIOR","difficulty":"HARD","text":"请说明你实际采取的核验步骤","referencePoints":["a"]},
              {"slotId":"slot-99","dimension":"BEHAVIOR","difficulty":"HARD","text":"未知题位","referencePoints":["a"]}
            ]}
            """;

    @Mock
    private InterviewSessionRepository sessionRepository;

    @Mock
    private ResumeRepository resumeRepository;

    @Mock
    private JobDescriptionRepository jdRepository;

    @Mock
    private QuestionRetriever questionRetriever;

    @Mock
    private QuestionContextBuilder contextBuilder;

    @Mock
    private InterviewSessionService sessionService;

    @Mock
    private AiGateway aiGateway;

    @Mock
    private AiCallLogger aiCallLogger;

    @Mock
    private QuestionGroundingService groundingService;

    @Captor
    private ArgumentCaptor<List<InterviewQuestion>> published;

    private JsonCodec jsonCodec;
    private QuestionGenerationWorker worker;

    @BeforeEach
    void setUp() {
        jsonCodec = new JsonCodec(new ObjectMapper());
        worker = new QuestionGenerationWorker(
                sessionRepository,
                resumeRepository,
                jdRepository,
                questionRetriever,
                contextBuilder,
                sessionService,
                aiGateway,
                aiCallLogger,
                jsonCodec,
                groundingService,
                new InterviewProperties(),
                mock(InterviewJobs.class));
        InterviewSession session = new InterviewSession(
                7L, 42L, 11L, 12L, SessionStatus.PREPARING, "{}", 5, 0, 0, null, null, null, null, null, null, null);
        when(sessionRepository.findAny(7L)).thenReturn(Optional.of(session));
        when(resumeRepository.findOwned(42L, 11L))
                .thenReturn(Optional.of(
                        Resume.uploaded(42L, "简历", "key", "resume.pdf", "application/pdf", 1024L, "sha", true)));
        when(jdRepository.findOwned(42L, 12L))
                .thenReturn(Optional.of(new JobDescription(
                        12L, 42L, "注册护士", null, "JD 原文", null, null, null, "hash", null, "MANUAL", null)));
        when(sessionService.configOf(session))
                .thenReturn(new SessionConfig(5, "MIXED", "STANDARD", "TEXT", 120, "zh-CN"));
        when(sessionService.publishQuestions(eq(42L), eq(7L), anyList(), anyString(), isNull()))
                .thenReturn(true);
    }

    @Test
    void nonTechnicalRoleSkipsBankAndUsesGroundedQuestions() {
        QuestionContext context = new QuestionContext(
                "通用",
                List.of("患者沟通", "临床护理"),
                List.of("静脉穿刺"),
                List.of("护理质量改进项目"),
                "5 年临床护理经验",
                "注册护士",
                List.of("患者沟通", "临床护理"));
        when(contextBuilder.build(any(), any())).thenReturn(context);
        when(aiGateway.available()).thenReturn(true);
        when(aiGateway.systemPrompt(any(), anyString())).thenReturn("system");
        when(aiGateway.complete(eq(AiScene.QUESTION_GEN), anyString(), anyString()))
                .thenReturn(Optional.of(new AiProvider.AiResult(AI_JSON, "provider", "model", 10, 20, 5)));
        when(groundingService.ground(42L, 7L, context))
                .thenReturn(new Grounding(
                        List.of("注册护士 岗位职责 核心能力"),
                        List.of(new Source("护士面试常见问题", "https://example.com/nurse", "临床评估与沟通", "示例站")),
                        "HIT",
                        null));

        worker.generate(7L);

        verify(questionRetriever, never()).retrieve(any());
        verify(groundingService).ground(42L, 7L, context);
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(aiGateway).complete(eq(AiScene.QUESTION_GEN), anyString(), prompt.capture());
        assertThat(prompt.getValue()).contains("非技术岗", "https://example.com/nurse", "slot-1", "zh-CN", "STANDARD");
        verify(sessionService).publishQuestions(eq(42L), eq(7L), published.capture(), anyString(), isNull());
        assertThat(published.getValue()).extracting(InterviewQuestion::seq).containsExactly(1, 2, 3, 4, 5);
        Map<String, Object> retrieval =
                jsonCodec.readMap(published.getValue().getFirst().retrievalJson());
        assertThat(retrieval).containsEntry("source", "GENERATED").containsEntry("groundingStatus", "HIT");
        assertThat(published.getValue())
                .extracting(
                        question -> jsonCodec.readMap(question.retrievalJson()).get("actualSource"))
                .containsExactly("MODEL", "TEMPLATE", "TEMPLATE", "TEMPLATE", "TEMPLATE");
        assertThat(published.getValue())
                .extracting(InterviewQuestion::text)
                .doesNotHaveDuplicates()
                .doesNotContain("错误维度", "错误难度", "未知题位", "Q2");
        assertThat(retrieval.get("searchSources"))
                .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.LIST)
                .hasSize(1);
    }

    @Test
    void technicalRoleKeepsBankFirstAndDoesNotSearch() {
        QuestionContext context = new QuestionContext(
                "后端", List.of("Redis"), List.of("Java"), List.of("订单系统"), "5 年后端经验", "后端工程师", List.of("Redis"));
        when(contextBuilder.build(any(), any())).thenReturn(context);
        when(questionRetriever.retrieve(any())).thenReturn(List.of());
        when(aiGateway.available()).thenReturn(true);
        when(aiGateway.systemPrompt(any(), anyString())).thenReturn("system");
        when(aiGateway.complete(eq(AiScene.QUESTION_GEN), anyString(), anyString()))
                .thenReturn(Optional.of(new AiProvider.AiResult(AI_JSON, "provider", "model", 10, 20, 5)));

        worker.generate(7L);

        verify(questionRetriever).retrieve(any());
        verifyNoInteractions(groundingService);
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(aiGateway).complete(eq(AiScene.QUESTION_GEN), anyString(), prompt.capture());
        assertThat(prompt.getValue()).contains("技术岗").doesNotContain("联网检索资料");
        verify(sessionService).publishQuestions(eq(42L), eq(7L), published.capture(), anyString(), isNull());
        Map<String, Object> retrieval =
                jsonCodec.readMap(published.getValue().getFirst().retrievalJson());
        assertThat(retrieval).containsEntry("source", "GENERATED").doesNotContainKey("groundingStatus");
    }
}
