package com.offercoach.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 空正文必须按失败处理：推理模型把输出预算花在 reasoning 上时，上游仍返回 200，
 * 但正文为空；若当成功，管理端探活会误报可用、业务会落空反馈。
 */
class OpenAiCompatibleProviderContentTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void lengthTruncatedContentFailsAndTripsBreaker() throws Exception {
        JsonNode root = mapper.readTree(
                """
                {"choices":[{"message":{"content":"","reasoning_content":"想了很久"},
                 "finish_reason":"length"}]}
                """);
        AiCallGuard guard = guardWithThresholdOne();

        try (AiCallGuard.Permit permit = guard.acquire()) {
            AiUnavailableException exception = assertThrows(
                    AiUnavailableException.class, () -> OpenAiCompatibleProvider.requireContent(root, permit));
            assertTrue(exception.getMessage().contains("finish_reason=length"));
            assertTrue(exception.getMessage().contains("max-tokens"));
        }

        assertTrue(guard.isOpen(), "预算不足导致的空正文应计入连续失败并触发熔断");
    }

    @Test
    void contentFilteredEmptyContentFailsWithoutTrippingBreaker() throws Exception {
        JsonNode root = mapper.readTree(
                """
                {"choices":[{"message":{"content":""},"finish_reason":"content_filter"}]}
                """);
        AiCallGuard guard = guardWithThresholdOne();

        try (AiCallGuard.Permit permit = guard.acquire()) {
            AiUnavailableException exception = assertThrows(
                    AiUnavailableException.class, () -> OpenAiCompatibleProvider.requireContent(root, permit));
            assertTrue(exception.getMessage().contains("content_filter"));
            assertFalse(exception.getMessage().contains("max-tokens"));
        }

        assertFalse(guard.isOpen(), "内容过滤是本次请求问题，不该熔断全站 AI");
    }

    @Test
    void nonBlankContentIsReturnedWithoutFailure() throws Exception {
        JsonNode root = mapper.readTree(
                """
                {"choices":[{"message":{"content":"{\\"ok\\":true}"},"finish_reason":"stop"}]}
                """);
        AiCallGuard guard = guardWithThresholdOne();

        try (AiCallGuard.Permit permit = guard.acquire()) {
            assertEquals("{\"ok\":true}", OpenAiCompatibleProvider.requireContent(root, permit));
            permit.success();
        }

        assertFalse(guard.isOpen());
    }

    @Test
    void neutralPermitNeitherTripsNorClearsBreaker() {
        AiCallGuard guard = guardWithThresholdOne();

        try (AiCallGuard.Permit permit = guard.acquire()) {
            permit.failure();
        }
        assertTrue(guard.isOpen());

        // 诊断名额：熔断期间也能申请，失败不累加、成功也不清零。
        try (AiCallGuard.Permit permit = guard.acquireNeutral()) {
            permit.failure();
        }
        assertTrue(guard.isOpen(), "探活失败不能延长或重置生产熔断状态");
    }

    private static AiCallGuard guardWithThresholdOne() {
        AiProperties properties = new AiProperties();
        properties.setBreakerFailureThreshold(1);
        properties.setBreakerOpenDuration(Duration.ofSeconds(30));
        return new AiCallGuard(properties);
    }
}
