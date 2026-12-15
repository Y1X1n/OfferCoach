package com.offercoach.interview.qbank;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * 岗位族推断与归一化：把 JD 标题/正文映射到题库的岗位族，并区分技术岗与非技术岗。
 *
 * <p>非技术岗（销售、护理、财务等）不应召回 IT 题库，出题时改走联网检索；
 * 因此这里的误判会直接表现为「给护士出 Java 题」。歧义短 ASCII 词按「非字母边界」匹配，
 * 避免 {@code email} 命中 {@code ai}、{@code go-to-market} 命中 {@code go} 这类串族，
 * 同时允许数字后缀（{@code Vue3}/{@code Web3}/{@code CSS3}）；其余 ASCII 词用子串匹配，
 * 避免 {@code SpringBoot}、{@code MySQL8}、{@code Java8} 等复合词失配。</p>
 */
public final class JobFamilyClassifier {

    public static final String DEFAULT_FAMILY = "通用";

    /** 技术岗位族；只有这些岗位族才使用题库，其余按非技术岗处理。 */
    private static final Set<String> TECHNICAL_FAMILIES = Set.of("后端", "前端", "AI-Agent", "数据", "算法", "测试", "系统设计");

    /**
     * 明确的非技术岗标题词。优先于正文关键词，避免「AI 产品经理」因为正文出现 AI 被当成算法岗；
     * 标题同时出现技术角色名词（工程师/分析/开发等）时仍按技术岗判断，例如「市场数据分析师」。
     */
    private static final List<String> NON_TECHNICAL_TITLE_HINTS = List.of(
            "产品经理",
            "产品专员",
            "项目经理",
            "运营",
            "销售",
            "市场",
            "人力",
            "招聘",
            "财务",
            "会计",
            "法务",
            "行政",
            "客服",
            "教师",
            "讲师",
            "编辑",
            "护士",
            "医生",
            "药师",
            "采购",
            "供应链",
            "物流",
            "顾问",
            "sales",
            "marketing",
            "recruiter",
            "recruiting",
            "accountant",
            "finance",
            "nurse",
            "teacher",
            "product manager",
            "operations",
            "customer service",
            "legal");

    /** 技术角色名词：用于抵消非技术标题词，避免把「销售工程师」一刀切成非技术岗。 */
    private static final List<String> TECHNICAL_ROLE_NOUNS = List.of(
            "工程师",
            "开发",
            "研发",
            "算法",
            "数据",
            "测试",
            "架构",
            "运维",
            "分析",
            "程序",
            "技术",
            "engineer",
            "developer",
            "analyst",
            "scientist",
            "architect",
            "devops",
            "sre",
            "programmer");

    private static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("backend", "后端"),
            Map.entry("后端开发", "后端"),
            Map.entry("服务端", "后端"),
            Map.entry("服务端开发", "后端"),
            Map.entry("运维", "后端"),
            Map.entry("devops", "后端"),
            Map.entry("sre", "后端"),
            Map.entry("frontend", "前端"),
            Map.entry("front-end", "前端"),
            Map.entry("ai", "AI-Agent"),
            Map.entry("agent", "AI-Agent"),
            Map.entry("ai-agent", "AI-Agent"),
            Map.entry("ai_agent", "AI-Agent"),
            Map.entry("大模型", "AI-Agent"),
            Map.entry("机器学习", "AI-Agent"),
            Map.entry("data", "数据"),
            Map.entry("数据分析", "数据"),
            Map.entry("大数据", "数据"),
            Map.entry("algorithm", "算法"),
            Map.entry("test", "测试"),
            Map.entry("qa", "测试"),
            Map.entry("测试开发", "测试"),
            Map.entry("system-design", "系统设计"),
            Map.entry("system_design", "系统设计"),
            Map.entry("general", DEFAULT_FAMILY));

    private static final List<Rule> RULES = List.of(
            new Rule(
                    "AI-Agent",
                    List.of(
                            "大模型",
                            "llm",
                            "ai",
                            "rag",
                            "mcp",
                            "prompt",
                            "提示词",
                            "向量",
                            "推理",
                            "微调",
                            "模型",
                            "智能体",
                            "langchain",
                            "embedding",
                            "多模态",
                            "ai agent",
                            "aigc")),
            new Rule(
                    "前端",
                    List.of(
                            "前端",
                            "vue",
                            "react",
                            "javascript",
                            "typescript",
                            "css",
                            "html",
                            "浏览器",
                            "小程序",
                            "web",
                            "angular",
                            "flutter",
                            "uni-app")),
            new Rule("测试", List.of("测试", "qa", "自动化测试", "用例", "质量保障", "测试开发", "selenium", "jmeter", "pytest", "性能测试")),
            new Rule(
                    "数据",
                    List.of(
                            "数据分析", "数据开发", "数仓", "数据仓库", "指标体系", "etl", "报表", "数据平台", "大数据", "spark", "hadoop",
                            "flink", "hive", "商业智能")),
            new Rule("算法", List.of("算法", "数据结构", "leetcode", "机器学习", "深度学习", "推荐", "nlp", "计算机视觉", "搜广推")),
            new Rule("系统设计", List.of("系统设计", "架构师", "架构设计", "高可用", "高并发", "分布式", "中间件", "微服务", "ddd")),
            new Rule(
                    "后端",
                    List.of(
                            "后端",
                            "服务端",
                            "java",
                            "spring",
                            "golang",
                            "go语言",
                            "go 语言",
                            "go开发",
                            "go 开发",
                            "go 工程师",
                            "go工程师",
                            "go 后端",
                            "go后端",
                            "go 服务端",
                            "go服务端",
                            "gin",
                            "goroutine",
                            "beego",
                            "python",
                            "mysql",
                            "redis",
                            "kafka",
                            "微服务",
                            "分布式",
                            "c++",
                            "c#",
                            "php",
                            "node",
                            "linux",
                            "docker",
                            "kubernetes",
                            "k8s",
                            "运维",
                            "devops",
                            "sre")));

    /**
     * 歧义 ASCII 词：必须按「非字母边界」匹配，避免 ai 命中 maintain/email、go 命中 good、web 命中 cobweb、
     * java 命中 javascript、react 命中 reactive；同时允许数字后缀（Vue3 / Web3 / CSS3）。
     * 其余 ASCII 词沿用子串匹配，避免 SpringBoot、MySQL8 等失配。
     */
    private static final Set<String> AMBIGUOUS_ASCII = Set.of("ai", "go", "qa", "cv", "rag", "web", "java", "react");

    private static final Map<String, Pattern> ASCII_PATTERNS = new ConcurrentHashMap<>();

    /** 正文至少命中两个不同关键词才认定岗位族，避免一句无关的技术名词把整场面试带偏。 */
    private static final int MIN_BODY_HITS = 2;

    private JobFamilyClassifier() {}

    /**
     * 归一化已有岗位族；未知值回退“通用”，避免与题库中文岗位族对不上。
     */
    public static String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_FAMILY;
        }
        String value = raw.strip();
        String mapped = ALIASES.get(value.toLowerCase(Locale.ROOT));
        if (mapped != null) {
            return mapped;
        }
        for (Rule rule : RULES) {
            if (rule.family().equals(value)) {
                return value;
            }
        }
        return DEFAULT_FAMILY;
    }

    /**
     * 是否为技术岗：只有技术岗位族使用题库，其余岗位族按非技术岗走联网检索出题。
     */
    public static boolean isTechnical(String family) {
        return TECHNICAL_FAMILIES.contains(normalize(family));
    }

    /**
     * 先看标题再看正文，命中第一条规则即返回；无命中时回退“通用”。
     *
     * <p>标题明确是非技术岗且不含技术角色名词时直接返回“通用”，不再看正文——
     * 「AI 产品经理」的正文里出现大模型术语很正常，但这不代表它需要技术题库。</p>
     */
    public static String infer(String title, String text) {
        String titleText = title == null ? "" : title.toLowerCase(Locale.ROOT);
        String bodyText = text == null ? "" : text.toLowerCase(Locale.ROOT);
        if (isNonTechnicalTitleText(titleText)) {
            return DEFAULT_FAMILY;
        }
        for (Rule rule : RULES) {
            if (countHits(titleText, rule.keywords()) > 0) {
                return rule.family();
            }
        }
        Rule best = null;
        // 标题已出现技术角色名词时只要求正文 1 个技术命中；但「销售工程师」这类
        // 同时带非技术标题词的岗位不能放宽，否则一个 Java 关键词就会把销售岗带进 IT 题库。
        boolean nonTechnicalHint = containsAny(titleText, NON_TECHNICAL_TITLE_HINTS);
        boolean technicalRole = containsAny(titleText, TECHNICAL_ROLE_NOUNS);
        int minBodyHits = technicalRole && !nonTechnicalHint ? 1 : MIN_BODY_HITS;
        int bestHits = minBodyHits - 1;
        for (Rule rule : RULES) {
            int hits = countHits(bodyText, rule.keywords());
            if (hits > bestHits) {
                best = rule;
                bestHits = hits;
            }
        }
        return best == null ? DEFAULT_FAMILY : best.family();
    }

    /**
     * 标题是否明确属于非技术岗；供出题上下文纠正模型给出的岗位族，避免「注册护士」被标成数据岗。
     */
    public static boolean isNonTechnicalTitle(String title) {
        return isNonTechnicalTitleText(title == null ? "" : title.toLowerCase(Locale.ROOT));
    }

    private static boolean isNonTechnicalTitleText(String titleText) {
        if (titleText.isBlank()) {
            return false;
        }
        if (!containsAny(titleText, NON_TECHNICAL_TITLE_HINTS)) {
            return false;
        }
        return !containsAny(titleText, TECHNICAL_ROLE_NOUNS);
    }

    private static boolean containsAny(String text, List<String> keywords) {
        for (String keyword : keywords) {
            if (matches(text, keyword)) {
                return true;
            }
        }
        return false;
    }

    private static int countHits(String text, List<String> keywords) {
        int hits = 0;
        for (String keyword : keywords) {
            if (matches(text, keyword)) {
                hits++;
            }
        }
        return hits;
    }

    private static boolean matches(String text, String keyword) {
        if (isAscii(keyword)) {
            if (AMBIGUOUS_ASCII.contains(keyword)) {
                return ASCII_PATTERNS
                        .computeIfAbsent(
                                keyword,
                                value -> Pattern.compile(
                                        "(?<![a-z])" + Pattern.quote(value) + "(?![a-z])", Pattern.CASE_INSENSITIVE))
                        .matcher(text)
                        .find();
            }
            return text.contains(keyword);
        }
        return text.contains(keyword);
    }

    private static boolean isAscii(String value) {
        for (int index = 0; index < value.length(); index++) {
            if (value.charAt(index) > 127) {
                return false;
            }
        }
        return true;
    }

    private record Rule(String family, List<String> keywords) {}
}
