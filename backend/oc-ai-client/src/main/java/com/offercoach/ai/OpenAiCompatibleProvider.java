package com.offercoach.ai;

import com.offercoach.ai.AiRuntimeConfigService.AiRuntimeSettings;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * OpenAI 兼容 /chat/completions 客户端；每次调用读取运行时配置，不记录密钥与完整提示词。
 */
@Component
public class OpenAiCompatibleProvider implements AiProvider {

    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleProvider.class);
    private static final String PROVIDER = "openai-compatible";
    /** 探活至少要这么多预算，才能穿过推理模型的 reasoning 拿到正文。 */
    private static final int PROBE_MIN_TOKENS = 2048;
    /** 探活预算上限：跟随配置但不让 32k 预算把一次诊断拖到几分钟。 */
    private static final int PROBE_MAX_TOKENS_CAP = 8192;

    private static final double PROBE_TEMPERATURE = 0.0;

    private final AiRuntimeConfigService runtimeConfig;
    private final ObjectMapper objectMapper;
    private final AiCallGuard guard;
    private final HttpClient httpClient;

    public OpenAiCompatibleProvider(
            AiRuntimeConfigService runtimeConfig, ObjectMapper objectMapper, AiCallGuard guard) {
        this.runtimeConfig = runtimeConfig;
        this.objectMapper = objectMapper;
        this.guard = guard;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Override
    public boolean available() {
        return usable(runtimeConfig.current());
    }

    private void requireSafeGateway(AiRuntimeSettings settings) {
        if (!runtimeConfig.isSafeRuntimeUrl(settings.baseUrl())) {
            throw new AiUnavailableException("AI 网关地址不安全");
        }
    }

    @Override
    public AiResult complete(AiScene scene, String systemPrompt, String userPrompt) {
        AiRuntimeSettings settings = runtimeConfig.current();
        if (!usable(settings)) {
            throw new AiUnavailableException("AI 未启用或未配置");
        }
        requireSafeGateway(settings);
        try (AiCallGuard.Permit permit = guard.acquire()) {
            AiResult result =
                    execute(settings, modelOf(settings, scene), systemPrompt, userPrompt, settings.timeout(), permit);
            permit.success();
            return result;
        }
    }

    @Override
    public void stream(AiScene scene, String systemPrompt, String userPrompt, Consumer<String> onDelta) {
        AiRuntimeSettings settings = runtimeConfig.current();
        if (!usable(settings)) {
            throw new AiUnavailableException("AI 未启用或未配置");
        }
        requireSafeGateway(settings);
        try (AiCallGuard.Permit permit = guard.acquire()) {
            streamOnce(settings, scene, systemPrompt, userPrompt, onDelta, permit);
            permit.success();
        }
    }

    private void streamOnce(
            AiRuntimeSettings settings,
            AiScene scene,
            String systemPrompt,
            String userPrompt,
            Consumer<String> onDelta,
            AiCallGuard.Permit permit) {
        AtomicBoolean received = new AtomicBoolean(false);
        try {
            HttpResponse<InputStream> response = httpClient.send(
                    request(
                            settings,
                            modelOf(settings, scene),
                            systemPrompt,
                            userPrompt,
                            true,
                            settings.maxTokens(),
                            settings.temperature(),
                            settings.timeout()),
                    HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                readAndDiscard(response.body());
                permit.failure();
                throw new AiUnavailableException("AI 流式请求失败：" + response.statusCode());
            }
            try (BufferedReader reader =
                    new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (!line.startsWith("data:")) {
                        continue;
                    }
                    String payload = line.substring("data:".length()).trim();
                    if (payload.isEmpty()) {
                        continue;
                    }
                    if ("[DONE]".equals(payload)) {
                        break;
                    }
                    JsonNode root = objectMapper.readTree(payload);
                    JsonNode delta = root.path("choices").path(0).path("delta").path("content");
                    if (delta.isTextual() && !delta.asText().isEmpty()) {
                        received.set(true);
                        onDelta.accept(delta.asText());
                    }
                }
            }
        } catch (JacksonException ex) {
            // Jackson 3 的解析异常不再继承 IOException；调用方只认 AiUnavailableException 做降级。
            // 解析失败说明上游有响应但格式不对，不计入熔断（否则一条坏流能熔断全站）。
            throw new AiUnavailableException("AI 流式响应解析失败", ex);
        } catch (IOException ex) {
            permit.failure();
            throw new AiUnavailableException("AI 流式请求失败", ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AiUnavailableException("AI 流式请求被中断", ex);
        }
        if (!received.get()) {
            permit.failure();
            throw new AiUnavailableException("AI 流式响应为空");
        }
    }

    /**
     * 管理端连通性探测：用当前运行时配置发一次完整小请求。
     *
     * <p>使用不参与熔断的诊断名额：探活失败不能让生产 AI 被熔断；输出预算跟随
     * 配置的 max-tokens（推理模型只给 2048 测不出真实可用性），并留一个上限防止
     * 运维把 32k 预算填进来后每次探活都跑很久。</p>
     */
    public AiResult probe(String systemPrompt, String userPrompt, Duration timeout) {
        AiRuntimeSettings settings = runtimeConfig.current();
        if (!usable(settings)) {
            throw new AiUnavailableException("AI 未启用或未配置");
        }
        requireSafeGateway(settings);
        int maxTokens = Math.min(Math.max(settings.maxTokens(), PROBE_MIN_TOKENS), PROBE_MAX_TOKENS_CAP);
        try (AiCallGuard.Permit permit = guard.acquireNeutral()) {
            AiResult result = probeOnce(settings, systemPrompt, userPrompt, timeout, maxTokens, permit);
            permit.success();
            return result;
        }
    }

    private AiResult probeOnce(
            AiRuntimeSettings settings,
            String systemPrompt,
            String userPrompt,
            Duration timeout,
            int maxTokens,
            AiCallGuard.Permit permit) {
        String model = settings.model();
        long startedAt = System.nanoTime();
        try {
            HttpResponse<String> response = httpClient.send(
                    request(settings, model, systemPrompt, userPrompt, false, maxTokens, PROBE_TEMPERATURE, timeout),
                    HttpResponse.BodyHandlers.ofString());
            requireSuccess(response.statusCode(), permit);
            JsonNode root = objectMapper.readTree(response.body());
            String text = requireContent(root, permit);
            int tokensIn = root.path("usage").path("prompt_tokens").asInt(estimateTokens(systemPrompt + userPrompt));
            int tokensOut = root.path("usage").path("completion_tokens").asInt(estimateTokens(text));
            long latencyMs = (System.nanoTime() - startedAt) / 1_000_000;
            return new AiResult(text, PROVIDER, root.path("model").asText(model), tokensIn, tokensOut, latencyMs);
        } catch (JacksonException ex) {
            // Jackson 3 的解析异常不再继承 IOException；调用方只认 AiUnavailableException 做降级。
            throw new AiUnavailableException("AI 响应解析失败", ex);
        } catch (IOException ex) {
            permit.failure();
            throw new AiUnavailableException("AI 请求失败", ex, true);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AiUnavailableException("AI 请求被中断", ex, true);
        }
    }

    private AiResult execute(
            AiRuntimeSettings settings,
            String model,
            String systemPrompt,
            String userPrompt,
            Duration timeout,
            AiCallGuard.Permit permit) {
        long startedAt = System.nanoTime();
        try {
            HttpResponse<String> response = httpClient.send(
                    request(
                            settings,
                            model,
                            systemPrompt,
                            userPrompt,
                            false,
                            settings.maxTokens(),
                            settings.temperature(),
                            timeout),
                    HttpResponse.BodyHandlers.ofString());
            requireSuccess(response.statusCode(), permit);
            JsonNode root = objectMapper.readTree(response.body());
            String text = requireContent(root, permit);
            int tokensIn = root.path("usage").path("prompt_tokens").asInt(estimateTokens(systemPrompt + userPrompt));
            int tokensOut = root.path("usage").path("completion_tokens").asInt(estimateTokens(text));
            long latencyMs = (System.nanoTime() - startedAt) / 1_000_000;
            return new AiResult(text, PROVIDER, root.path("model").asText(model), tokensIn, tokensOut, latencyMs);
        } catch (JacksonException ex) {
            // Jackson 3 的解析异常不再继承 IOException；调用方只认 AiUnavailableException 做降级。
            throw new AiUnavailableException("AI 响应解析失败", ex);
        } catch (IOException ex) {
            permit.failure();
            throw new AiUnavailableException("AI 请求失败", ex, true);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AiUnavailableException("AI 请求被中断", ex, true);
        }
    }

    /**
     * 取正文并拒绝空内容。
     *
     * <p>推理模型会把输出预算先花在 reasoning 上：预算偏小时 {@code content} 为空、
     * {@code finish_reason=length}。此时上游是 200，但业务拿不到任何可用结果。
     * 探测端点若把这种情况当成功，运维会以为配置可用，实际评分全在降级；
     * 业务调用若当成功，就会落一条空反馈。</p>
     *
     * <p>只有“预算不足”或原因不明才计入熔断：{@code content_filter} / 拒答属于本次请求
     * 内容问题，连续提交敏感内容不该把全站 AI 熔断 30 秒。</p>
     */
    static String requireContent(JsonNode root, AiCallGuard.Permit permit) {
        String text =
                root.path("choices").path(0).path("message").path("content").asText("");
        if (!text.isBlank()) {
            return text;
        }
        String finishReason = root.path("choices").path(0).path("finish_reason").asText("");
        boolean upstreamFault = finishReason.isBlank() || "length".equals(finishReason) || "error".equals(finishReason);
        if (upstreamFault) {
            permit.failure();
        }
        int reasoningChars = root.path("choices")
                .path(0)
                .path("message")
                .path("reasoning_content")
                .asText("")
                .length();
        String hint = reasoningChars > 0 ? "，推理过程已占用输出预算" : "";
        String advice = upstreamFault ? "，请调大 max-tokens 后重试" : "，本次内容未通过模型过滤";
        throw new AiUnavailableException(
                "模型返回正文为空（finish_reason=" + (finishReason.isBlank() ? "unknown" : finishReason) + hint + advice);
    }

    private HttpRequest request(
            AiRuntimeSettings settings,
            String model,
            String systemPrompt,
            String userPrompt,
            boolean stream,
            int maxTokens,
            double temperature,
            Duration timeout)
            throws IOException {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", model);
        body.put("temperature", temperature);
        body.put("max_tokens", maxTokens);
        body.put("stream", stream);
        ArrayNode messages = body.putArray("messages");
        messages.addObject().put("role", "system").put("content", systemPrompt);
        messages.addObject().put("role", "user").put("content", userPrompt);
        URI uri;
        try {
            uri = URI.create(trimTrailingSlash(settings.baseUrl()) + "/chat/completions");
        } catch (IllegalArgumentException exception) {
            throw new AiUnavailableException("AI baseUrl 不合法", exception);
        }
        if ("api.deepseek.com".equalsIgnoreCase(uri.getHost()) && "deepseek-flash".equals(model)) {
            body.putObject("thinking").put("type", "disabled");
        }
        return HttpRequest.newBuilder()
                .uri(uri)
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + settings.apiKey())
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
    }

    private static boolean usable(AiRuntimeSettings settings) {
        return settings != null
                && settings.enabled()
                && settings.apiKey() != null
                && !settings.apiKey().isBlank()
                && settings.baseUrl() != null
                && !settings.baseUrl().isBlank();
    }

    private static String modelOf(AiRuntimeSettings settings, AiScene scene) {
        return switch (scene) {
            case RESUME_PARSE, JD_ANALYZE, JD_MATCH -> settings.smallModel();
            case QUESTION_GEN, QUESTION_FOLLOW_UP -> settings.model();
            default -> settings.model();
        };
    }

    /**
     * 非 2xx 一律抛 {@link AiUnavailableException}。只有 5xx / 429 计入熔断：
     * 4xx 通常是请求本身有问题（Prompt 过长、参数不合法），重试或熔断都无济于事。
     */
    private void requireSuccess(int status, AiCallGuard.Permit permit) {
        if (status >= 200 && status < 300) {
            return;
        }
        log.warn("AI 供应商返回非 2xx：status={}", status);
        if (status >= 500 || status == 429) {
            permit.failure();
        }
        throw new AiUnavailableException("AI 供应商返回 " + status, null, status >= 500 || status == 429);
    }

    private static void readAndDiscard(InputStream input) {
        try (InputStream stream = input) {
            stream.transferTo(java.io.OutputStream.nullOutputStream());
        } catch (IOException ignored) {
            // 已在读取失败路径，无需再次抛出。
        }
    }

    private static int estimateTokens(String text) {
        return text == null ? 0 : Math.max(1, text.length() / 2);
    }

    private static String trimTrailingSlash(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
