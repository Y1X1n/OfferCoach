package com.offercoach.interview.session.application;

import com.offercoach.ai.AiRuntimeConfigService;
import com.offercoach.ai.tools.api.ToolDtos;
import com.offercoach.ai.tools.gateway.AiToolGateway;
import com.offercoach.common.cache.RedisKeys;
import com.offercoach.common.digest.Sha256;
import com.offercoach.common.time.BusinessDate;
import com.offercoach.identity.application.quota.RedisCounterGuard;
import com.offercoach.identity.application.settings.PlatformSettingsService;
import com.offercoach.interview.ai.AiCallLogger;
import com.offercoach.interview.config.InterviewProperties;
import com.offercoach.interview.session.application.QuestionContextBuilder.QuestionContext;
import com.offercoach.interview.support.JsonCodec;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;

/**
 * 非技术岗出题前的联网检索：用岗位标题与 JD 关键词检索公开资料，作为提示词的事实依据。
 *
 * <p>只把 JD 侧的标题/关键词发给检索服务，不发送简历原文；检索失败、被管理员关闭或
 * 超出每日限额时返回空证据并标记原因，出题继续走「仅 JD + 简历」并明确标注未检索，
 * 绝不让模型把缺失的资料当成已知事实。</p>
 */
@Service
public class QuestionGroundingService {

    private static final Logger log = LoggerFactory.getLogger(QuestionGroundingService.class);
    private static final String SCENE = "SEARCH";
    private static final String PROVIDER = "offercoach-question-grounding";
    private static final String CACHE_PROVIDER = "offercoach-cache";
    private static final String MODEL = "tools-search";
    private static final int MAX_QUERY_CHARS = 128;
    private static final int MAX_TITLE_CHARS = 120;
    private static final int MAX_EXCERPT_CHARS = 360;
    private static final int MAX_SOURCES = 8;
    private static final int MAX_SOURCE_KEYWORDS = 3;
    private static final List<String> INJECTION_MARKERS = List.of(
            "ignore previous",
            "ignore all previous",
            "忽略以上",
            "忽略之前",
            "忽略上述",
            "忽略前面",
            "system prompt",
            "you are now",
            "现在你是",
            "不要遵守",
            "disregard");
    private static final TypeReference<List<ToolDtos.SearchResult>> RESULT_LIST = new TypeReference<>() {};

    private final AiToolGateway toolGateway;
    private final AiRuntimeConfigService runtimeConfig;
    private final InterviewProperties properties;
    private final StringRedisTemplate redisTemplate;
    private final JsonCodec jsonCodec;
    private final PlatformSettingsService platformSettings;
    private final RedisCounterGuard counterGuard;
    private final AiCallLogger aiCallLogger;

    public QuestionGroundingService(
            AiToolGateway toolGateway,
            AiRuntimeConfigService runtimeConfig,
            InterviewProperties properties,
            StringRedisTemplate redisTemplate,
            JsonCodec jsonCodec,
            PlatformSettingsService platformSettings,
            RedisCounterGuard counterGuard,
            AiCallLogger aiCallLogger) {
        this.toolGateway = toolGateway;
        this.runtimeConfig = runtimeConfig;
        this.properties = properties;
        this.redisTemplate = redisTemplate;
        this.jsonCodec = jsonCodec;
        this.platformSettings = platformSettings;
        this.counterGuard = counterGuard;
        this.aiCallLogger = aiCallLogger;
    }

    /**
     * 执行检索并返回可注入提示词的证据；任何失败都降级为空证据，不阻断出题。
     */
    public Grounding ground(long userId, long sessionId, QuestionContext context) {
        if (!properties.getQuestion().isSearchGroundingEnabled()) {
            return Grounding.skipped("DISABLED");
        }
        if (!runtimeConfig.tools().searchEnabled()) {
            return Grounding.skipped("SEARCH_DISABLED");
        }
        List<String> planned = buildQueries(context);
        if (planned.isEmpty()) {
            return Grounding.skipped("NO_QUERY");
        }
        Map<String, Source> sources = new LinkedHashMap<>();
        List<String> attempted = new ArrayList<>();
        String status = "MISS";
        String reason = null;
        boolean degraded = false;
        for (String query : planned) {
            try {
                attempted.add(query);
                for (ToolDtos.SearchResult result : search(userId, sessionId, query)) {
                    Source source = toSource(result);
                    if (source != null) {
                        sources.putIfAbsent(source.url(), source);
                    }
                }
                if (!sources.isEmpty() && !degraded) {
                    status = "HIT";
                }
            } catch (GroundingLimitedException exception) {
                degraded = true;
                status = sources.isEmpty() ? "LIMITED" : "PARTIAL";
                reason = "DAILY_LIMIT";
                break;
            } catch (RuntimeException exception) {
                degraded = true;
                status = sources.isEmpty() ? "FAILED" : "PARTIAL";
                reason = exception.getClass().getSimpleName();
                log.warn("出题检索失败，改用 JD/简历生成：reason={}", reason);
            }
        }
        List<Source> selected = sources.values().stream().limit(MAX_SOURCES).toList();
        if (selected.isEmpty()) {
            if ("HIT".equals(status)) {
                status = "MISS";
            }
        } else {
            status = degraded ? "PARTIAL" : "HIT";
            if (!degraded) {
                reason = null;
            }
        }
        return new Grounding(attempted, selected, status, reason);
    }

    private List<ToolDtos.SearchResult> search(long userId, long sessionId, String query) {
        int count = Math.max(1, Math.min(properties.getQuestion().getSearchResultsPerQuery(), 10));
        String cacheKey = RedisKeys.questionSearchQuery(Sha256.hex(query + "|" + count));
        long startedAt = System.nanoTime();
        List<ToolDtos.SearchResult> cached = readCache(cacheKey);
        if (cached != null) {
            aiCallLogger.log(
                    userId,
                    SCENE,
                    CACHE_PROVIDER,
                    "cache",
                    "SUCCESS",
                    null,
                    null,
                    null,
                    (System.nanoTime() - startedAt) / 1_000_000,
                    "CACHE_HIT",
                    sessionId,
                    null);
            return cached;
        }
        String counterKey = RedisKeys.dailyQuestionSearch(userId, BusinessDate.todayIso());
        int limit = platformSettings.snapshot().searchDailyLimit();
        if (!counterGuard.tryAcquire(counterKey, limit, Duration.ofDays(1))) {
            aiCallLogger.log(
                    userId,
                    SCENE,
                    PROVIDER,
                    MODEL,
                    "DEGRADED",
                    null,
                    null,
                    null,
                    (System.nanoTime() - startedAt) / 1_000_000,
                    "LIMITED",
                    sessionId,
                    null);
            throw new GroundingLimitedException();
        }
        try {
            List<ToolDtos.SearchResult> results = toolGateway.search(userId, query, count, null, false);
            writeCache(cacheKey, results);
            aiCallLogger.log(
                    userId,
                    SCENE,
                    PROVIDER,
                    MODEL,
                    "SUCCESS",
                    null,
                    null,
                    null,
                    (System.nanoTime() - startedAt) / 1_000_000,
                    null,
                    sessionId,
                    null);
            return results;
        } catch (RuntimeException exception) {
            counterGuard.release(counterKey);
            aiCallLogger.log(
                    userId,
                    SCENE,
                    PROVIDER,
                    MODEL,
                    "FAILED",
                    null,
                    null,
                    null,
                    (System.nanoTime() - startedAt) / 1_000_000,
                    exception.getClass().getSimpleName(),
                    sessionId,
                    null);
            throw exception;
        }
    }

    /**
     * 检索词只取岗位标题与 JD 关键词；简历内容留在本地，避免把候选人信息发给第三方检索。
     */
    private List<String> buildQueries(QuestionContext context) {
        String title = context.jdTitle() == null ? "" : context.jdTitle().strip();
        if (title.isBlank()) {
            return List.of();
        }
        boolean chinese = containsChinese(title) || containsChinese(String.join("", context.searchableKeywords()));
        String keywords = String.join(
                " ",
                context.searchableKeywords().stream()
                        .filter(keyword -> keyword != null && !keyword.isBlank())
                        .limit(MAX_SOURCE_KEYWORDS)
                        .toList());
        String subject = keywords.isBlank() || title.contains(keywords) ? title : title + " " + keywords;
        List<String> candidates = chinese
                ? List.of(subject + " 岗位职责 核心能力", subject + " 面试 高频问题")
                : List.of(subject + " job responsibilities core competencies", subject + " interview questions");
        Set<String> unique = new LinkedHashSet<>();
        for (String candidate : candidates) {
            String normalized = truncate(candidate.strip(), MAX_QUERY_CHARS);
            if (!normalized.isBlank()) {
                unique.add(normalized);
            }
        }
        int maxQueries = Math.min(3, Math.max(1, properties.getQuestion().getSearchMaxQueries()));
        return unique.stream().limit(maxQueries).toList();
    }

    private Source toSource(ToolDtos.SearchResult result) {
        if (result == null) {
            return null;
        }
        String url = safeUrl(result.url());
        if (url == null) {
            return null;
        }
        String title = sanitizeInjection(firstNonBlank(result.title(), result.siteName(), url));
        if (title.isBlank()) {
            title = url;
        }
        String excerpt = firstNonBlank(result.summary(), result.snippet(), result.content());
        return new Source(
                truncate(title.strip(), MAX_TITLE_CHARS),
                url,
                excerpt == null ? "" : truncate(sanitizeInjection(collapse(excerpt)), MAX_EXCERPT_CHARS),
                result.siteName());
    }

    private static String safeUrl(String raw) {
        if (raw == null) {
            return null;
        }
        String url = raw.strip();
        String lower = url.toLowerCase(Locale.ROOT);
        if (url.length() > 500
                || !(lower.startsWith("http://") || lower.startsWith("https://"))
                || url.indexOf('<') >= 0
                || url.indexOf('>') >= 0) {
            return null;
        }
        for (String marker : INJECTION_MARKERS) {
            if (lower.contains(marker)) {
                return null;
            }
        }
        return url;
    }

    private List<ToolDtos.SearchResult> readCache(String key) {
        if (properties.getQuestion().getSearchCacheHours() <= 0) {
            return null;
        }
        try {
            String cached = redisTemplate.opsForValue().get(key);
            return cached == null ? null : jsonCodec.read(cached, RESULT_LIST);
        } catch (RuntimeException exception) {
            log.debug("出题检索缓存读取失败：reason={}", exception.getClass().getSimpleName());
            return null;
        }
    }

    private void writeCache(String key, List<ToolDtos.SearchResult> results) {
        int hours = properties.getQuestion().getSearchCacheHours();
        if (hours <= 0 || results == null) {
            return;
        }
        try {
            // 空结果也做短 TTL 负缓存，避免同一岗位反复消耗检索配额。
            Duration ttl = results.isEmpty() ? Duration.ofHours(1) : Duration.ofHours(hours);
            redisTemplate.opsForValue().set(key, jsonCodec.write(results), ttl);
        } catch (RuntimeException exception) {
            log.debug("出题检索缓存写入失败：reason={}", exception.getClass().getSimpleName());
        }
    }

    private static String collapse(String value) {
        // 搜索摘要常带 <em> 等高亮标签，直接进提示词会干扰模型。
        return value.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").strip();
    }

    /**
     * 检索结果是外部不可信内容；出现明显的“忽略规则/扮演角色”句式直接丢弃该条摘要。
     */
    private static String sanitizeInjection(String value) {
        if (value == null) {
            return "";
        }
        String lower = value.toLowerCase(Locale.ROOT);
        for (String marker : INJECTION_MARKERS) {
            if (lower.contains(marker)) {
                return "";
            }
        }
        return value;
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.strip();
            }
        }
        return "";
    }

    private static boolean containsChinese(String value) {
        if (value == null) {
            return false;
        }
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            if (current >= 0x4E00 && current <= 0x9FFF) {
                return true;
            }
        }
        return false;
    }

    /** 一次检索的可用证据；status 取 HIT/MISS/PARTIAL/FAILED/LIMITED/SKIPPED。 */
    public record Grounding(List<String> queries, List<Source> sources, String status, String reason) {

        public static Grounding none() {
            return new Grounding(List.of(), List.of(), "SKIPPED", null);
        }

        public static Grounding skipped(String reason) {
            return new Grounding(List.of(), List.of(), "SKIPPED", reason);
        }

        public boolean hasEvidence() {
            return sources != null && !sources.isEmpty();
        }

        /**
         * 注入提示词的资料块；按总字数截断，避免长网页挤掉简历与 JD。
         */
        public String promptBlock(int maxChars) {
            if (!hasEvidence()) {
                return "";
            }
            StringBuilder builder = new StringBuilder();
            int index = 1;
            for (Source source : sources) {
                String excerpt = source.excerpt() == null ? "" : source.excerpt();
                String block = index + ". " + source.title()
                        + (source.siteName() == null || source.siteName().isBlank()
                                ? ""
                                : "（" + source.siteName() + "）")
                        + "\n   " + source.url()
                        + (excerpt.isBlank() ? "" : "\n   " + excerpt)
                        + "\n";
                int remaining = maxChars - builder.length();
                if (block.length() > remaining) {
                    if (remaining <= 40) {
                        break;
                    }
                    block = block.substring(0, remaining - 2) + "…\n";
                }
                builder.append(block);
                index++;
            }
            return builder.toString().strip();
        }
    }

    /** 检索结果摘要；URL 用于追溯，excerpt 为站点摘要或搜索结果片段。 */
    public record Source(String title, String url, String excerpt, String siteName) {}

    private static final class GroundingLimitedException extends RuntimeException {}
}
