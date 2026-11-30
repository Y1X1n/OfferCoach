package com.offercoach.interview.session.application;

import com.offercoach.interview.qbank.JobFamilyClassifier;
import com.offercoach.interview.session.domain.InterviewLanguage;
import com.offercoach.interview.session.domain.QuestionPlan;
import com.offercoach.interview.session.domain.SessionConfig;
import java.util.List;
import java.util.Locale;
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
            "请说明你为什么选择这个岗位，以及你的经验如何迁移到该岗位的关键场景。",
            "如果你缺少岗位要求的一项经验，会通过什么练习、合作与验收目标补齐？");

    private static final Map<String, List<String>> TECHNICAL_TEMPLATES = Map.of(
            "DEPTH",
                    List.of(
                            "请结合你简历中的项目，深入说明一次关键技术选型的过程：你比较了哪些方案，最终取舍依据是什么？",
                            "请解释你在高并发或性能优化场景下的排查思路，并给出具体的量化结果。",
                            "请说明你对所用技术栈底层原理的理解，并举一个实际应用或踩坑的例子。",
                            "关键依赖出现间歇性故障时，你会用哪些信号定位故障边界并验证降级效果？",
                            "请设计一次数据正确性检查，说明不变量、异常样本和核对办法。",
                            "请描述一个安全或权限决策，说明威胁、控制点和验证用例。",
                            "请举例说明你如何控制一次系统变更的风险，明确灰度指标、回滚触发点和恢复流程。",
                            "如果成本翻倍但吞吐保持不变，你会如何拆分成本来源并比较改进方案？",
                            "请比较两种保证并发正确性的方式，并说明各自适用的负载与失败模式。",
                            "请说明一个可观测性盲区，你会怎样补齐采样、告警和复盘证据？"),
            "PROJECT",
                    List.of(
                            "请介绍你最近负责的一个项目：目标是什么，你承担了哪些职责，遇到的最大挑战是什么？",
                            "请挑选简历中最有代表性的项目，说明架构设计、关键取舍和最终业务结果。",
                            "请描述一次你主导的项目交付：如何拆解任务、协调资源并保证上线质量？",
                            "请说明一次需求范围调整，你如何选择保留的功能并对齐验收标准？",
                            "请描述一段遗留系统改造，重点说明迁移路径、风险控制与业务连续性。",
                            "你怎样在一个项目中把用户反馈变成可验证的改进假设？",
                            "请复盘一次未达预期的技术交付，说明如何定位差距和调整工程计划。"),
            "BEHAVIOR",
                    List.of(
                            "请描述一次你与同事在技术方案上产生分歧的经历，你如何沟通并推动达成一致？",
                            "请分享一次项目延期或失败的经历：你如何复盘，之后做了哪些改进？",
                            "请举例说明你如何在压力下安排优先级，并保证关键交付按时完成。",
                            "遇到协作方缺少必要信息时，你怎样澄清、记录承诺并跟进？",
                            "请分享一次你主动指出风险并推动团队改变做法的经历。",
                            "你怎样回应一次你不同意的反馈，后来有什么结果？"),
            "FIT", FIT_TEMPLATES);

    private static final Map<String, List<String>> NON_TECHNICAL_TEMPLATES = Map.of(
            "DEPTH",
                    List.of(
                            "请结合你的实际工作，说明这个岗位最核心的专业方法或工作流程，并举例说明你如何判断关键环节。",
                            "请描述一次需要专业判断的场景：你依据哪些信息做决定，结果如何验证？",
                            "请说明这个岗位常见的一个难点，你会如何拆解、处理并复盘？",
                            "遇到两份相互矛盾的业务信息时，你会如何核实信息并给出可追溯的判断？",
                            "请说明你如何在复杂工作中设置质量标准、检查频次和异常升级条件。",
                            "当常规流程无法适用时，你会如何识别风险、调整方案并记录决策？",
                            "请介绍一个衡量成效的指标，解释采集方式、适用范围和可能的误差。",
                            "当资源无法满足全部需求时，你用什么准则分配资源，并怎样解释取舍？",
                            "请描述一次专业交接，哪些信息必须明确，怎样验证后续执行到位？",
                            "请说明你如何判断一项新做法值得采用，并设计小范围验证。"),
            "PROJECT",
                    List.of(
                            "请介绍你负责过的一个代表性项目或案例：目标是什么，你承担了哪些职责，最终结果如何？",
                            "请挑选简历中最相关的一段经历，说明你如何推进、遇到什么阻力、最后如何解决。",
                            "请描述一次你主导完成的交付：如何拆解任务、协调资源并保证质量？",
                            "请分享一次目标中途变化的案例，你如何重新对齐范围和验收？",
                            "请展示一次你把零散需求整理成可执行计划的过程，并说明实际产出。",
                            "选一个有反馈记录的项目，说明你如何根据反馈调整执行方式。",
                            "请复盘一项效果低于预期的交付，说明偏差和下次的验证办法。"),
            "BEHAVIOR",
                    List.of(
                            "请描述一次你与同事在工作方案上产生分歧的经历，你如何沟通并推动达成一致？",
                            "请分享一次项目延期或失败的经历：你如何复盘，之后做了哪些改进？",
                            "请举例说明你如何在压力下安排优先级，并保证关键交付按时完成。",
                            "遇到协作方缺少必要信息时，你怎样澄清、记录承诺并跟进？",
                            "请分享一次你主动指出风险并推动团队改变做法的经历。",
                            "你怎样回应一次你不同意的反馈，后来有什么结果？"),
            "FIT", FIT_TEMPLATES);

    private static final Map<String, List<String>> ENGLISH = Map.of(
            "DEPTH",
                    List.of(
                            "Compare two approaches you considered for a difficult decision and explain the trade-off.",
                            "Describe how you verified a suspected cause before acting on it.",
                            "Explain a method you use in this role and the conditions under which it breaks down.",
                            "How would you detect an important quality problem before it reaches the customer?",
                            "Explain how you would test a risky change before broad rollout.",
                            "Which measure would you use to track success here, and what could make it misleading?",
                            "How would you prioritize if capacity fell but the work stayed the same?",
                            "Describe a critical handoff and how you would verify that nothing was missed.",
                            "What would you check first if the usual workflow produced contradictory results?",
                            "How would you compare a promising new method with the current process?"),
            "PROJECT",
                    List.of(
                            "Walk me through a project goal, your responsibility, and what you delivered.",
                            "Describe how you turned a vague request into an executable plan.",
                            "Tell me about a delivery that depended on another team and how you handled it.",
                            "Describe how you revised the scope when the desired outcome changed.",
                            "How did you collect and apply feedback in a project?",
                            "Describe an outcome that fell short and what you learned from measuring it.",
                            "Explain how you verified the quality and impact of a project handoff.",
                            "Tell me about a project you inherited and the first changes you prioritized."),
            "BEHAVIOR",
                    List.of(
                            "Describe a disagreement you resolved while keeping the work moving.",
                            "Tell me about a setback and how your team changed its approach afterward.",
                            "Explain how you handled competing commitments under pressure.",
                            "Give an example of clarifying an ambiguous request with a collaborator.",
                            "Describe a time you raised a concern early and what happened next.",
                            "Tell me about difficult feedback and how you acted on it."),
            "FIT",
                    List.of(
                            "Which requirements for this role match your experience and where would you need practice?",
                            "What would you aim to deliver in your first ninety days in this role?",
                            "Which experience transfers best to this position and how would you use it?",
                            "What evidence could you gather to show progress on a skill gap in this role?"));

    private static final Map<String, List<String>> JAPANESE = Map.of(
            "DEPTH",
                    List.of(
                            "難しい判断をした場面を一つ挙げ、何を基準に決めたか説明してください。",
                            "原因を推測したあと、対応する前に何を確認しましたか。",
                            "普段使う手法を一つ取り上げ、どのような場面で役に立つか説明してください。",
                            "品質上の問題を早い段階で見つけるには、どの兆候を確認しますか。",
                            "大きな変更を小さな範囲で試すにはどうしますか。",
                            "成功を測る指標を一つ選び、その数値の限界を説明してください。",
                            "作業量が同じまま人手が足りなくなったとき、何を優先しますか。",
                            "重要な引き継ぎで漏れを防ぐために、どのような確認をしますか。",
                            "手順が通常と異なる結果を示した場合、最初に何を調べますか。",
                            "新しい方法を採用する前に、現行の方法とどう比較しますか。"),
            "PROJECT",
                    List.of(
                            "担当した案件の目標と、あなたが実際に届けた成果を教えてください。",
                            "曖昧な依頼を、実行できる計画へどう落とし込みましたか。",
                            "他のチームに依存する作業で、期限や役割をどう調整しましたか。",
                            "途中で目的が変わった案件で、範囲をどのように見直しましたか。",
                            "利用者の意見を集めて進め方を変えた例を教えてください。",
                            "期待を下回った結果を調べ、次に何を変えたか説明してください。",
                            "引き渡しのあと、成果や品質をどのように確かめましたか。",
                            "引き継いだ案件で、最初にどの課題を解決しましたか。"),
            "BEHAVIOR",
                    List.of(
                            "意見が分かれたとき、話し合いをどう前に進めましたか。",
                            "失敗のあと、チームの進め方を変えた例を教えてください。",
                            "複数の約束が重なった場面で、優先順位をどのように伝えましたか。",
                            "関係者の依頼が曖昧なとき、何を質問して認識を合わせましたか。",
                            "早めに危険を伝えたことで、進め方が変わった例を教えてください。",
                            "受け入れにくい指摘を受けたとき、そのあと何を変えましたか。"),
            "FIT",
                    List.of(
                            "この職務に生かせる経験と、入社後に補いたい点を教えてください。",
                            "着任後の三か月で、どのような成果を出したいですか。",
                            "これまでの経験のうち、どれがこの職務に最も応用できますか。",
                            "不足している技能を伸ばすために、どんな確認方法を使いますか。"));

    private static final Map<String, List<String>> JAPANESE_RUBRICS = Map.of(
            "DEPTH", List.of("判断の根拠", "選択肢と比較", "確認方法"),
            "PROJECT", List.of("案件の目標", "本人の貢献", "進捗と成果"),
            "BEHAVIOR", List.of("関係者と意見の違い", "具体的な行動", "学びと改善"),
            "FIT", List.of("職務要件", "応用できる経験", "補う点と計画"));

    private static final Map<String, List<String>> RUBRICS = Map.of(
            "DEPTH", List.of("判断依据", "备选方案与取舍", "验证方法"),
            "PROJECT", List.of("交付目标", "个人贡献", "过程及结果"),
            "BEHAVIOR", List.of("沟通对象与分歧", "具体行动", "反馈与复盘"),
            "FIT", List.of("岗位要求", "可迁移经历", "差距与计划"));

    private static final Map<String, List<String>> ENGLISH_RUBRICS = Map.of(
            "DEPTH", List.of("Decision criteria", "Trade-offs", "Verification"),
            "PROJECT", List.of("Delivery goals", "Personal contribution", "Results"),
            "BEHAVIOR", List.of("Stakeholders", "Specific actions", "Learning"),
            "FIT", List.of("Role requirements", "Transferable experience", "Development plan"));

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
        return create(slot, seq, context, technical, null);
    }

    static int variantCount(QuestionPlan.Slot slot, boolean technical, SessionConfig config) {
        return options(technical, InterviewLanguage.forConfig(config), slot.dimension())
                .size();
    }

    static Draft create(
            QuestionPlan.Slot slot,
            int seq,
            QuestionContextBuilder.QuestionContext context,
            boolean technical,
            SessionConfig config) {
        InterviewLanguage language = InterviewLanguage.forConfig(config);
        List<String> options = options(technical, language, slot.dimension());
        int index = Math.floorMod(seq - 1, options.size());
        String text = options.get(index);
        if (language == InterviewLanguage.CHINESE) {
            text = personalize(text, slot, index, context, technical);
        }
        String anchor = competencyContext(context, language);
        if (anchor != null) {
            text = anchor + text;
        }
        DifficultyCue cue = difficultyCue(slot.difficulty(), language);
        if (!cue.question().isEmpty()) {
            text += cue.question();
        }
        text = style(text, config, language);
        String why =
                switch (language) {
                    case ENGLISH -> "Assesses evidence relevant to the target role.";
                    case JAPANESE -> "職務に必要な考え方と実務経験を確認します。";
                    case CHINESE -> "该题考察" + dimensionLabel(slot.dimension()) + "，用于校准当前岗位要求的"
                            + dimensionFocus(slot.dimension(), technical) + "。";
                };
        Map<String, List<String>> rubrics =
                switch (language) {
                    case CHINESE -> RUBRICS;
                    case ENGLISH -> ENGLISH_RUBRICS;
                    case JAPANESE -> JAPANESE_RUBRICS;
                };
        List<String> points = new java.util.ArrayList<>(rubrics.get(slot.dimension()));
        if (cue.point() != null) {
            points.add(cue.point());
        }
        return new Draft(slot.dimension(), slot.difficulty(), text, List.copyOf(points), why);
    }

    private static String style(String text, SessionConfig config, InterviewLanguage language) {
        String style = config == null ? "STANDARD" : config.interviewerStyle();
        if ("GENTLE".equals(style)) {
            return switch (language) {
                case CHINESE -> "你可以先想一个合适的实际例子。" + text;
                case ENGLISH -> "Take a moment to choose an example. " + text;
                case JAPANESE -> "話しやすい事例を一つ選んでください。" + text;
            };
        }
        if ("PRESSURE".equals(style)) {
            return text
                    + switch (language) {
                        case CHINESE -> "请先给出结论，再用证据说明理由。";
                        case ENGLISH -> " State your conclusion first and justify it with evidence.";
                        case JAPANESE -> "結論から述べ、根拠を示してください。";
                    };
        }
        return text;
    }

    private static DifficultyCue difficultyCue(String difficulty, InterviewLanguage language) {
        return switch (difficulty) {
            case "EASY" -> switch (language) {
                case CHINESE -> new DifficultyCue("选一个实际例子，具体说明你采取的一项行动。", "一个具体行动");
                case ENGLISH -> new DifficultyCue(
                        " Choose one example and describe a single action you took.", "One specific action");
                case JAPANESE -> new DifficultyCue("経験を一つ選び、自分がとった行動を一つ説明してください。", "一つの具体的な行動");
            };
            case "HARD" -> switch (language) {
                case CHINESE -> new DifficultyCue("如果原先的关键条件失效，请比较两种做法，并说明验证或回退标准。", "约束变化下的取舍和回退标准");
                case ENGLISH -> new DifficultyCue(
                        " If the key assumption fails, compare two options and give a measurable fallback threshold.",
                        "Trade-offs and measurable fallback criteria");
                case JAPANESE -> new DifficultyCue("前提が崩れた場合の二つの案を比較し、検証や切り戻しの基準を示してください。", "前提変更時の比較と切り戻し基準");
            };
            default -> new DifficultyCue("", null);
        };
    }

    private static List<String> options(boolean technical, InterviewLanguage language, String dimension) {
        var templates =
                switch (language) {
                    case CHINESE -> technical ? TECHNICAL_TEMPLATES : NON_TECHNICAL_TEMPLATES;
                    case ENGLISH -> ENGLISH;
                    case JAPANESE -> JAPANESE;
                };
        return templates.getOrDefault(dimension, templates.get("FIT"));
    }

    private static String competencyContext(
            QuestionContextBuilder.QuestionContext context, InterviewLanguage language) {
        String title = context.jdTitle() == null ? "" : context.jdTitle().toLowerCase(Locale.ROOT);
        if (title.matches(".*(护士|护理|nurs|看護).*")) {
            return switch (language) {
                case CHINESE -> "以患者照护或病房交接中的经历为例。";
                case ENGLISH -> "Use an example from patient care or shift handover. ";
                case JAPANESE -> "患者対応や病棟の引き継ぎを想定してください。";
            };
        }
        if (title.matches(".*(销售|门店|市场|客户成功|sales|retail|営業).*")) {
            return switch (language) {
                case CHINESE -> "以客户转化、门店经营或日常交付为背景。";
                case ENGLISH -> "Use a customer, store, or service-delivery example. ";
                case JAPANESE -> "顧客対応、店舗運営、またはサービス提供を想定してください。";
            };
        }
        if (title.matches(".*(馆藏|藏品|博物馆|museum|collections registrar|収蔵).*")) {
            return switch (language) {
                case CHINESE -> "以藏品移交、登记核对或保管异常为背景。";
                case ENGLISH -> "Consider object transfers, accession records, or a storage discrepancy. ";
                case JAPANESE -> "収蔵品の移管、登録記録の照合、または保管時の不一致を想定してください。";
            };
        }
        return switch (context.jobFamily()) {
            case "后端", "系统设计" -> switch (language) {
                case CHINESE -> "以服务接口、数据处理或线上运行中的场景为例。";
                case ENGLISH -> "Use an example from service interfaces, data handling, or production operations. ";
                case JAPANESE -> "サービスのインターフェース、データ処理、または本番運用を想定してください。";
            };
            case "前端" -> switch (language) {
                case CHINESE -> "以界面交互、浏览器性能或可访问性中的场景为例。";
                case ENGLISH -> "Consider an interface, browser performance, or accessibility example. ";
                case JAPANESE -> "画面操作、ブラウザーの性能、またはアクセシビリティを想定してください。";
            };
            case "数据", "算法", "AI-Agent" -> switch (language) {
                case CHINESE -> "以数据质量、模型验证或评估指标中的场景为例。";
                case ENGLISH -> "Use an example from data quality, model validation, or evaluation metrics. ";
                case JAPANESE -> "データ品質、モデルの検証、または評価指標を想定してください。";
            };
            default -> null;
        };
    }

    private record DifficultyCue(String question, String point) {}

    private static String personalize(
            String text,
            QuestionPlan.Slot slot,
            int index,
            QuestionContextBuilder.QuestionContext context,
            boolean technical) {
        if ("FIT".equals(slot.dimension())
                && index == 0
                && !context.searchableKeywords().isEmpty()) {
            String skill = context.searchableKeywords().getFirst();
            return "JD 重点要求「" + skill + "」，请说明你的相关实践、掌握程度与差距，并给出补足计划。";
        }
        if ("PROJECT".equals(slot.dimension())
                && index < 3
                && !context.projects().isEmpty()) {
            List<String> focus = technical ? TECHNICAL_PROJECT_FOCUS : NON_TECHNICAL_PROJECT_FOCUS;
            return "请围绕简历项目「"
                    + context.projects().get(index % context.projects().size()) + "」，" + focus.get(index);
        }
        if ("DEPTH".equals(slot.dimension())
                && !technical
                && context.jdTitle() != null
                && !context.jdTitle().isBlank()) {
            return "在「" + context.jdTitle().strip() + "」岗位上，" + text;
        }
        return text;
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
