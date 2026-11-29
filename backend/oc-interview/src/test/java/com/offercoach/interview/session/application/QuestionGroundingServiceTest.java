package com.offercoach.interview.session.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.offercoach.ai.AiRuntimeConfigService;
import com.offercoach.ai.AiRuntimeConfigService.ToolSettings;
import com.offercoach.ai.tools.api.ToolDtos;
import com.offercoach.ai.tools.error.ToolErrorKind;
import com.offercoach.ai.tools.error.ToolException;
import com.offercoach.ai.tools.gateway.AiToolGateway;
import com.offercoach.identity.application.quota.RedisCounterGuard;
import com.offercoach.identity.application.settings.PlatformSettingsService;
import com.offercoach.interview.ai.AiCallLogger;
import com.offercoach.interview.config.InterviewProperties;
import com.offercoach.interview.session.application.QuestionContextBuilder.QuestionContext;
import com.offercoach.interview.session.application.QuestionGroundingService.Grounding;
import com.offercoach.interview.support.JsonCodec;
import com.offercoach.interview.support.PlatformSettingsFixtures;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class QuestionGroundingServiceTest {

    private static final QuestionContext CONTEXT = new QuestionContext(
            "通用",
            List.of("患者沟通", "临床护理"),
            List.of("静脉穿刺"),
            List.of("护理质量改进项目"),
            "5 年临床护理经验",
            "注册护士",
            List.of("患者沟通", "临床护理"));

    @Mock
    private AiToolGateway toolGateway;

    @Mock
    private AiRuntimeConfigService runtimeConfig;

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Mock
    private PlatformSettingsService platformSettings;

    @Mock
    private RedisCounterGuard counterGuard;

    @Mock
    private AiCallLogger aiCallLogger;

    private InterviewProperties properties;
    private QuestionGroundingService service;

    @BeforeEach
    void setUp() {
        properties = new InterviewProperties();
        service = new QuestionGroundingService(
                toolGateway,
                runtimeConfig,
                properties,
                redisTemplate,
                new JsonCodec(new ObjectMapper()),
                platformSettings,
                counterGuard,
                aiCallLogger);
    }

    @Test
    void skipsWhenGroundingDisabled() {
        properties.getQuestion().setSearchGroundingEnabled(false);

        Grounding grounding = service.ground(1L, 7L, CONTEXT);

        assertThat(grounding.status()).isEqualTo("SKIPPED");
        assertThat(grounding.reason()).isEqualTo("DISABLED");
        assertThat(grounding.hasEvidence()).isFalse();
        verifyNoInteractions(toolGateway);
    }

    @Test
    void skipsWhenAdminDisabledSearch() {
        when(runtimeConfig.tools()).thenReturn(new ToolSettings(true, true, true, false, true, "stella"));

        Grounding grounding = service.ground(1L, 7L, CONTEXT);

        assertThat(grounding.status()).isEqualTo("SKIPPED");
        assertThat(grounding.reason()).isEqualTo("SEARCH_DISABLED");
        verifyNoInteractions(toolGateway);
    }

    @Test
    void returnsDedupedEvidenceAndQueries() {
        when(runtimeConfig.tools()).thenReturn(new ToolSettings(true, true, true, true, true, "stella"));
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(anyString())).thenReturn(null);
        when(platformSettings.snapshot()).thenReturn(PlatformSettingsFixtures.snapshot(5, 5, 20, 5));
        when(counterGuard.tryAcquire(anyString(), anyInt(), any(Duration.class)))
                .thenReturn(true);
        when(toolGateway.search(eq(1L), anyString(), eq(6), isNull(), eq(false)))
                .thenReturn(List.of(
                        result("护士面试常见问题", "https://example.com/nurse", "临床评估与沟通是重点", "示例站"),
                        result("重复链接", "https://example.com/nurse", "重复内容", "示例站")));

        Grounding grounding = service.ground(1L, 7L, CONTEXT);

        assertThat(grounding.status()).isEqualTo("HIT");
        assertThat(grounding.queries()).hasSize(2);
        assertThat(grounding.queries()).allMatch(query -> !query.contains("静脉穿刺"));
        assertThat(grounding.sources()).hasSize(1);
        assertThat(grounding.sources().getFirst().url()).isEqualTo("https://example.com/nurse");
        assertThat(grounding.promptBlock(1000)).contains("https://example.com/nurse", "临床评估与沟通是重点");
        verify(counterGuard, times(2)).tryAcquire(anyString(), anyInt(), any(Duration.class));
    }

    @Test
    void degradesToEmptyEvidenceWhenSearchFails() {
        when(runtimeConfig.tools()).thenReturn(new ToolSettings(true, true, true, true, true, "stella"));
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(anyString())).thenReturn(null);
        when(platformSettings.snapshot()).thenReturn(PlatformSettingsFixtures.snapshot(5, 5, 20, 5));
        when(counterGuard.tryAcquire(anyString(), anyInt(), any(Duration.class)))
                .thenReturn(true);
        when(toolGateway.search(eq(1L), anyString(), eq(6), isNull(), eq(false)))
                .thenThrow(new ToolException(ToolErrorKind.UPSTREAM_FAILED, "检索失败"));

        Grounding grounding = service.ground(1L, 7L, CONTEXT);
        assertThat(grounding.status()).isEqualTo("FAILED");
        assertThat(grounding.hasEvidence()).isFalse();
    }

    @Test
    void stopsAtDailyLimit() {
        when(runtimeConfig.tools()).thenReturn(new ToolSettings(true, true, true, true, true, "stella"));
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(anyString())).thenReturn(null);
        when(platformSettings.snapshot()).thenReturn(PlatformSettingsFixtures.snapshot(5, 5, 20, 5));
        when(counterGuard.tryAcquire(anyString(), anyInt(), any(Duration.class)))
                .thenReturn(false);

        Grounding grounding = service.ground(1L, 7L, CONTEXT);

        assertThat(grounding.status()).isEqualTo("LIMITED");
        assertThat(grounding.reason()).isEqualTo("DAILY_LIMIT");
        verify(toolGateway, never()).search(anyLong(), anyString(), anyInt(), isNull(), anyBoolean());
    }

    private static ToolDtos.SearchResult result(String title, String url, String summary, String siteName) {
        return new ToolDtos.SearchResult(0.9, title, url, "", summary, "", siteName, null, "2026-11-01", 80);
    }
}
