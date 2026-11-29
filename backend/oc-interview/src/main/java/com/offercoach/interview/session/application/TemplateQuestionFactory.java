package com.offercoach.interview.session.application;

import com.offercoach.interview.qbank.JobFamilyClassifier;
import com.offercoach.interview.session.domain.QuestionPlan;
import java.util.List;
import java.util.Map;

/**
 * 模板兜底题目：AI 与题库都不可用时仍能生成结构合规、可评分的题目。
 *
 * <p>技术岗与非技术岗使用不同题库：非技术岗不能出现「技术选型」「高并发」这类题，
 * 否则护理、销售等岗位的兜底题会完全跑偏。</p>
 */
public final class TemplateQuestionFactory {

    private static final List<String> FIT_TEMPLATES = List.of(
            "请结合 JD 中的核心要求，说明你匹配的优势，以及入职后需要补足的差距和计划。",
            "如果让你负责 JD 中描述的核心业务，你会如何在前三个月创造价值？",
            "请说明你为什么选择这个岗位，以及你的经验如何迁移到该岗位的关键场景。");

    private static final Map<String, List<String>> TECHNICAL_TEMPLATES = Map.of(
            "DEPTH",
                    List.of(
                            "请结合你简历中的项目，深入说明一次关键技术选型的过程：你比较了哪些方案，最终取舍依据是什么？",
                            "请解释你在高并发或性能优化场景下的排查思路，并给出具体的量化结果。",
                            "请说明你对所用技术栈底层原理的理解，并举一个实际应用或踩坑的例子。"),
            "PROJECT",
                    List.of(
                            "请介绍你最近负责的一个项目：目标是什么，你承担了哪些职责，遇到的最大挑战是什么？",
                            "请挑选简历中最有代表性的项目，说明架构设计、关键取舍和最终业务结果。",
                            "请描述一次你主导的项目交付：如何拆解任务、协调资源并保证上线质量？"),
            "BEHAVIOR",
                    List.of(
                            "请描述一次你与同事在技术方案上产生分歧的经历，你如何沟通并推动达成一致？",
                            "请分享一次项目延期或失败的经历：你如何复盘，之后做了哪些改进？",
                            "请举例说明你如何在压力下安排优先级，并保证关键交付按时完成。"),
            "FIT", FIT_TEMPLATES);

    private static final Map<String, List<String>> NON_TECHNICAL_TEMPLATES = Map.of(
            "DEPTH",
                    List.of(
                            "请结合你的实际工作，说明这个岗位最核心的专业方法或工作流程，并举例说明你如何判断关键环节。",
                            "请描述一次需要专业判断的场景：你依据哪些信息做决定，结果如何验证？",
                            "请说明这个岗位常见的一个难点，你会如何拆解、处理并复盘？"),
            "PROJECT",
                    List.of(
                            "请介绍你负责过的一个代表性项目或案例：目标是什么，你承担了哪些职责，最终结果如何？",
                            "请挑选简历中最相关的一段经历，说明你如何推进、遇到什么阻力、最后如何解决。",
                            "请描述一次你主导完成的交付：如何拆解任务、协调资源并保证质量？"),
            "BEHAVIOR",
                    List.of(
                            "请描述一次你与同事在工作方案上产生分歧的经历，你如何沟通并推动达成一致？",
                            "请分享一次项目延期或失败的经历：你如何复盘，之后做了哪些改进？",
                            "请举例说明你如何在压力下安排优先级，并保证关键交付按时完成。"),
            "FIT", FIT_TEMPLATES);

    private static final List<String> DEFAULT_REFERENCE_POINTS = List.of("背景与目标", "个人职责", "关键取舍", "量化结果");
    private static final List<String> TECHNICAL_PROJECT_FOCUS =
            List.of("说明目标、你的职责、技术取舍与量化结果。", "重点讲清架构设计、关键取舍和最终业务结果。", "说明你在其中的协作与推进过程，以及上线后的复盘。");
    private static final List<String> NON_TECHNICAL_PROJECT_FOCUS =
            List.of("说明目标、你的职责、关键动作与最终结果。", "重点讲清推进过程、遇到的阻力和你的解决办法。", "说明你如何协作、如何保证质量，以及事后的复盘。");

    private TemplateQuestionFactory() {}

    public static Draft create(QuestionPlan.Slot slot, int seq, QuestionContextBuilder.QuestionContext context) {
        return create(slot, seq, context, JobFamilyClassifier.isTechnical(context.jobFamily()));
    }

    public static Draft create(
            QuestionPlan.Slot slot, int seq, QuestionContextBuilder.QuestionContext context, boolean technical) {
        Map<String, List<String>> templates = technical ? TECHNICAL_TEMPLATES : NON_TECHNICAL_TEMPLATES;
        List<String> options = templates.getOrDefault(slot.dimension(), List.of("请介绍一段与岗位相关的经历。"));
        String text = options.get(Math.floorMod(seq - 1, options.size()));
        List<String> jdKeywords = context.searchableKeywords();
        String skill = jdKeywords.isEmpty() ? null : jdKeywords.get(Math.floorMod(seq - 1, jdKeywords.size()));
        String project = context.projects().isEmpty()
                ? null
                : context.projects()
                        .get(Math.floorMod(seq - 1, context.projects().size()));
        if ("FIT".equals(slot.dimension()) && skill != null) {
            text = "JD 重点要求「" + skill + "」，请说明你的相关实践、掌握程度与差距，并给出补足计划。";
        } else if ("PROJECT".equals(slot.dimension()) && project != null) {
            List<String> focus = technical ? TECHNICAL_PROJECT_FOCUS : NON_TECHNICAL_PROJECT_FOCUS;
            text = "请围绕简历项目「" + project + "」，" + focus.get(Math.floorMod(seq - 1, focus.size()));
        } else if ("DEPTH".equals(slot.dimension())
                && !technical
                && context.jdTitle() != null
                && !context.jdTitle().isBlank()) {
            text = "在「" + context.jdTitle().strip() + "」岗位上，" + text;
        }
        String why = "该题考察" + dimensionLabel(slot.dimension()) + "，用于校准当前岗位要求的"
                + dimensionFocus(slot.dimension(), technical) + "。";
        return new Draft(slot.dimension(), slot.difficulty(), text, DEFAULT_REFERENCE_POINTS, why);
    }

    private static String dimensionLabel(String dimension) {
        return switch (dimension) {
            case "DEPTH" -> "专业深度";
            case "PROJECT" -> "项目经验";
            case "BEHAVIOR" -> "行为协作";
            case "FIT" -> "岗位匹配";
            default -> "综合能力";
        };
    }

    private static String dimensionFocus(String dimension, boolean technical) {
        return switch (dimension) {
            case "DEPTH" -> technical ? "技术原理与取舍" : "专业方法与判断";
            case "PROJECT" -> "端到端交付与结果";
            case "BEHAVIOR" -> "协作与复盘";
            case "FIT" -> "岗位要求覆盖";
            default -> "综合能力";
        };
    }

    /** 模板题目草稿。 */
    public record Draft(
            String dimension, String difficulty, String text, List<String> referencePoints, String whyThisQuestion) {}
}
