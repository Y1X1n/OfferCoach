package com.offercoach.interview.feedback.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class FeedbackScorerTest {

    @Test
    void clipsFallbackEvidenceWithoutAddingCharacters() {
        String answer =
                "Provenance, transfer records, escalation, secure and identify, discrepancy, escalation and accession registry.";
        FeedbackScorer.Result result = FeedbackScorer.score(new FeedbackScorer.Input(
                answer,
                "How would you resolve a mismatch in a museum collection's transfer records?",
                List.of("Secure and identify", "Compare provenance and transfer records", "Escalate the discrepancy"),
                List.of(),
                false,
                "DEPTH",
                false));

        assertThat(result.evidence()).isNotEmpty().allSatisfy(item -> {
            assertThat(item.quote()).hasSize(90);
            assertThat(answer).contains(item.quote());
        });
    }

    @Test
    void projectQuestionGivesOwnershipAndResultFeedback() {
        FeedbackScorer.Result result = FeedbackScorer.score(new FeedbackScorer.Input(
                "我在电商项目中负责订单模块，主导了缓存改造，把下单耗时从 800ms 降到 200ms，QPS 提升 3 倍。" + "团队一共 6 个人，我负责核心链路和压测。",
                "介绍一个你最有成就感的项目。",
                List.of("个人职责", "量化结果", "方案取舍"),
                List.of("Java", "Redis"),
                true,
                "PROJECT",
                true));

        assertThat(String.join(" ", result.strengths())).contains("个人职责");
        assertThat(String.join(" ", result.improvements())).contains("取舍");
        assertThat(result.evidence()).isNotEmpty();
        assertThat(result.evidence().getFirst().reason()).contains("职责");
        assertThat(result.rewrittenAnswer()).contains("STAR");
    }

    @Test
    void technicalQuestionGivesMechanismAndBoundaryFeedback() {
        FeedbackScorer.Result result = FeedbackScorer.score(new FeedbackScorer.Input(
                "缓存一致性我们用延迟双删，因为主从复制存在延迟。对比先删缓存再更新数据库的方案后，我们选择延迟双删，" + "并在超时和并发场景加了重试与降级。",
                "Redis 缓存和数据库如何保证一致性？",
                List.of("延迟双删", "主从延迟", "异常场景"),
                List.of("Redis", "MySQL"),
                false,
                "DEPTH",
                true));

        assertThat(String.join(" ", result.strengths())).contains("机制");
        assertThat(String.join(" ", result.improvements())).doesNotContain("背景-任务");
        assertThat(result.evidence()).isNotEmpty();
        assertThat(String.join(
                        " ",
                        result.evidence().stream().map(item -> item.reason()).toList()))
                .contains("机制");
        assertThat(result.narrative()).contains("技术深度题");
    }

    @Test
    void nonTechnicalQuestionUsesProfessionalRubric() {
        String answer = "先核对医嘱的完整性、患者身份和药物剂量，评估患者体重与用药禁忌，"
                + "依据查对制度与药房双人核对药品名称、规格、有效期和给药途径；"
                + "给药前再次核对腕带并让患者自述姓名，观察输液速度和局部反应，"
                + "记录给药时间与不良反应，有疑问先停下操作向医生核实并交接。";
        FeedbackScorer.Result result = FeedbackScorer.score(new FeedbackScorer.Input(
                answer,
                "作为注册护士，你如何完成一次完整的用药核对？",
                List.of("核对患者身份", "核对药物", "观察不良反应"),
                List.of(),
                false,
                "DEPTH",
                false));

        assertThat(result.narrative()).contains("专业深度题");
        assertThat(result.dimensions().get("depth").doubleValue()).isGreaterThanOrEqualTo(4.0);
        assertThat(String.join(" ", result.improvements())).doesNotContain("并发", "缓存", "降级", "系统设计");
        assertThat(result.evidence().getFirst().reason()).contains("专业题");
    }

    @Test
    void professionalFallbackTextIsRoleNeutral() {
        FeedbackScorer.Result result = FeedbackScorer.score(new FeedbackScorer.Input(
                "我先按客户价值和流失风险做分层，和团队对齐续约方案，逐户跟进并把异议记录进 CRM；季度续约率提升了 15%。",
                "你如何推进区域客户续约？", List.of("客户分层", "续约动作", "结果"), List.of("客户关系"), false, "DEPTH", false));

        String text = String.join(" ", result.strengths()) + " " + String.join(" ", result.improvements());
        assertThat(text).doesNotContain("患者", "医生", "护理", "医嘱", "抢救");
    }

    @Test
    void behaviorQuestionGivesConflictAndReflectionFeedback() {
        FeedbackScorer.Result result = FeedbackScorer.score(new FeedbackScorer.Input(
                "当时和产品在排期上有冲突，我组织了对齐会，列出风险和取舍，说服大家先上线核心流程。" + "最终按时交付，复盘后我们把需求评审提前了一周。",
                "讲一次你和同事意见不一致的经历。",
                List.of("冲突处理", "推动", "复盘"),
                List.of(),
                true,
                "BEHAVIOR",
                true));

        assertThat(String.join(" ", result.strengths())).contains("冲突");
        assertThat(String.join(" ", result.improvements())).doesNotContain("技术取舍");
        assertThat(String.join(
                        " ",
                        result.evidence().stream().map(item -> item.reason()).toList()))
                .containsAnyOf("冲突", "复盘");
        assertThat(result.narrative()).contains("行为面试题");
    }

    @Test
    void fitQuestionGivesMotivationAndPlanFeedback() {
        FeedbackScorer.Result result = FeedbackScorer.score(new FeedbackScorer.Input(
                "我选择这个岗位是因为看重团队的技术方向。我做过三年 Java 后端，主导过支付系统重构，QPS 提升 2 倍。" + "入职后计划 30 天熟悉链路，60 天独立承接需求。",
                "为什么选择我们公司的这个岗位？",
                List.of("动机", "匹配经历", "落地计划"),
                List.of("Java", "支付", "高并发"),
                true,
                "FIT",
                true));

        assertThat(String.join(" ", result.strengths())).containsAnyOf("岗位要求", "选择这个岗位");
        assertThat(String.join(" ", result.improvements())).doesNotContain("补一段入职后的落地计划");
        assertThat(String.join(
                        " ",
                        result.evidence().stream().map(item -> item.reason()).toList()))
                .containsAnyOf("岗位要求", "选择岗位");
        assertThat(result.narrative()).contains("岗位匹配题");
    }

    @Test
    void emptyAnswerScoresNearZero() {
        FeedbackScorer.Result result =
                raw("", "Redis 缓存和数据库如何保证一致性？", List.of("延迟双删", "主从延迟"), List.of("Redis", "MySQL"), "DEPTH");

        assertThat(result.overallScore().doubleValue()).isLessThan(2.0);
        assertThat(result.dimensions().values())
                .allSatisfy(score -> assertThat(score.doubleValue()).isLessThanOrEqualTo(3.0));
    }

    @Test
    void offTopicLongAnswerIsPenalized() {
        String answer = "今天天气不错，我沿着河边走了很久。中午和同事吃了牛肉面，味道比上周那家更好。"
                + "下午把房间收拾了一遍，扔掉不少旧纸箱。晚上打算看一部纪录片，十一点前睡觉。"
                + "周末准备去郊区爬山，顺便拍些照片，再买点水果带回来。";
        FeedbackScorer.Result result = raw(
                answer, "Redis 缓存和数据库如何保证一致性？", List.of("延迟双删", "主从延迟", "异常场景"), List.of("Redis", "MySQL"), "DEPTH");

        assertThat(result.dimensions().get("content").doubleValue()).isLessThanOrEqualTo(3.0);
        assertThat(result.overallScore().doubleValue()).isLessThanOrEqualTo(4.0);
        assertThat(String.join(" ", result.strengths())).doesNotContain("没有明显跑题");
    }

    @Test
    void veryShortAnswerIsCappedBelowThree() {
        FeedbackScorer.Result result =
                raw("Redis 缓存加延迟双删。", "Redis 缓存和数据库如何保证一致性？", List.of("延迟双删"), List.of("Redis"), "DEPTH");

        assertThat(result.dimensions().values())
                .allSatisfy(score -> assertThat(score.doubleValue()).isLessThanOrEqualTo(3.0));
        assertThat(result.overallScore().doubleValue()).isLessThan(3.0);
    }

    @Test
    void shortAnswerCapsEveryDimensionAtFive() {
        FeedbackScorer.Result result = raw(
                "我们用 Redis 做缓存，先更新再删缓存，遇到并发会短暂不一致。",
                "Redis 缓存和数据库如何保证一致性？",
                List.of("延迟双删"),
                List.of("Redis"),
                "DEPTH");

        assertThat(result.dimensions().values())
                .allSatisfy(score -> assertThat(score.doubleValue()).isLessThanOrEqualTo(5.0));
        assertThat(result.overallScore().doubleValue()).isLessThanOrEqualTo(5.0);
    }

    @Test
    void typicalOnTopicAnswerScoresInMidRange() {
        FeedbackScorer.Result result = raw(
                "我们用 Redis 做缓存，先更新数据库再删除缓存，主要考虑一致性。遇到并发时会有短暂不一致，所以加了延迟双删。",
                "Redis 缓存和数据库如何保证一致性？",
                List.of("延迟双删", "并发一致性"),
                List.of("Redis", "MySQL"),
                "DEPTH");

        assertThat(result.overallScore().doubleValue()).isBetween(4.0, 7.0);
        assertThat(result.dimensions().get("content").doubleValue()).isGreaterThanOrEqualTo(5.0);
    }

    @Test
    void strongStructuredAnswerOutranksKeywordStuffing() {
        String strong = "首先交代背景：大促期间订单链路 QPS 从 800 升到 2400，我负责缓存改造。"
                + "其次对比本地缓存与 Redis 集群后选择 Redis 集群，并说明主从延迟带来的取舍。"
                + "然后补充降级、超时与重试边界，避免缓存雪崩。"
                + "最后结果：P99 从 800ms 降到 180ms，故障率下降 40%，复盘补了容量评估。";
        String stuffing = "Redis Kafka MySQL Spring 分布式 缓存 消息 队列 高并发 性能优化 一致性 事务 索引 锁 限流 熔断。".repeat(6);

        FeedbackScorer.Result strongResult = raw(
                strong,
                "Redis 缓存和数据库如何保证一致性？",
                List.of("个人职责", "方案取舍", "量化结果", "边界与降级"),
                List.of("Redis", "MySQL", "Kafka"),
                "DEPTH");
        FeedbackScorer.Result stuffedResult = raw(
                stuffing,
                "Redis 缓存和数据库如何保证一致性？",
                List.of("个人职责", "方案取舍", "量化结果", "边界与降级"),
                List.of("Redis", "MySQL", "Kafka"),
                "DEPTH");

        assertThat(strongResult.overallScore().doubleValue())
                .isGreaterThan(stuffedResult.overallScore().doubleValue());
        assertThat(stuffedResult.dimensions().get("structure").doubleValue()).isLessThan(6.0);
        assertThat(stuffedResult.dimensions().get("content").doubleValue()).isLessThan(6.0);
        assertThat(stuffedResult.dimensions().get("fit").doubleValue()).isLessThan(6.0);
    }

    @Test
    void coveringReferencePointsRaisesContentScore() {
        String answer = "因为主从复制有延迟，所以采用延迟双删，并对比了替代方案。";
        FeedbackScorer.Result covered =
                raw(answer, "Redis 缓存和数据库如何保证一致性？", List.of("延迟双删"), List.of("Redis", "MySQL"), "DEPTH");
        FeedbackScorer.Result missing =
                raw(answer, "Redis 缓存和数据库如何保证一致性？", List.of("缓存雪崩的预热方案"), List.of("Redis", "MySQL"), "DEPTH");

        assertThat(covered.dimensions().get("content").doubleValue())
                .isGreaterThan(missing.dimensions().get("content").doubleValue());
    }

    @Test
    void fillersAndRepeatedSentencesLowerLanguageScore() {
        String clean = "我先说明背景与目标，再给出具体方案和取舍，最后补充量化结果与复盘。";
        String messy = "呃，那个，就是说，然后就是我先说明背景与目标，再给出具体方案和取舍，最后补充量化结果与复盘。" + "我先说明背景与目标，再给出具体方案和取舍，最后补充量化结果与复盘。";

        FeedbackScorer.Result cleanResult = raw(clean, "介绍一个项目。", List.of(), List.of(), "PROJECT");
        FeedbackScorer.Result messyResult = raw(messy, "介绍一个项目。", List.of(), List.of(), "PROJECT");

        assertThat(messyResult.dimensions().get("language").doubleValue())
                .isLessThan(cleanResult.dimensions().get("language").doubleValue());
    }

    @Test
    void fourScenariosDoNotShareTheSameTemplate() {
        List<FeedbackScorer.Result> results = List.of(
                score("PROJECT", "我负责订单模块，把耗时从 800ms 降到 200ms。"),
                score("DEPTH", "因为主从复制有延迟，所以采用延迟双删，并对比了替代方案。"),
                score("BEHAVIOR", "我和产品有冲突，组织对齐会推动上线，复盘后调整了流程。"),
                score("FIT", "我看重团队方向，做过支付系统，入职后计划 30 天熟悉链路。"));

        Set<String> firstStrengths =
                results.stream().map(result -> result.strengths().getFirst()).collect(Collectors.toSet());
        Set<String> firstImprovements =
                results.stream().map(result -> result.improvements().getFirst()).collect(Collectors.toSet());

        assertThat(firstStrengths).hasSizeGreaterThanOrEqualTo(3);
        assertThat(firstImprovements).hasSizeGreaterThanOrEqualTo(3);
    }

    @Test
    void pureChineseQuestionDoesNotGetOffTopicPenalty() {
        // 题干没有拉丁术语，旧实现 relevance 恒为 0，会把切题回答误判为跑题并封顶 4.0。
        String answer = "Spring Bean 的生命周期包括创建实例、注入依赖、初始化及后处理、使用和销毁回调。"
                + "创建阶段通过构造方法或工厂方法实例化，注入阶段处理字段与 Setter 依赖。"
                + "初始化阶段先执行 Aware 回调，再运行前置处理链，然后执行 @PostConstruct 与 afterPropertiesSet，"
                + "最后运行后置处理链。使用阶段暴露代理对象，单例会被缓存复用，容器关闭时执行销毁回调。";

        FeedbackScorer.Result result = raw(
                answer,
                "Spring Bean 的生命周期是什么？",
                List.of("创建实例", "注入依赖", "初始化及后处理", "销毁回调"),
                List.of("Spring"),
                "DEPTH");

        assertThat(result.overallScore().doubleValue()).isGreaterThan(4.0);
        assertThat(result.dimensions().get("content").doubleValue()).isGreaterThan(3.0);
    }

    @Test
    void pureChineseQuestionStillPenalizesUnrelatedAnswer() {
        String offTopic = "今天天气不错，我沿着河边走了很久。中午和同事吃了牛肉面，味道比上周那家更好。"
                + "下午把房间收拾了一遍，扔掉不少旧纸箱。晚上打算看一部纪录片，十一点前睡觉。"
                + "周末准备去郊区爬山，顺便拍些照片，再买点水果带回来。";

        FeedbackScorer.Result result =
                raw(offTopic, "Spring Bean 的生命周期是什么？", List.of("创建实例", "销毁回调"), List.of("Spring"), "DEPTH");

        assertThat(result.overallScore().doubleValue()).isLessThanOrEqualTo(4.0);
    }

    @Test
    void hospitalItQuestionUsesSoftwareTemplatesInsteadOfNursing() {
        FeedbackScorer.Result result = raw(
                "我会先梳理 RBAC 权限模型，按医院科室树做数据隔离，接口层统一鉴权，数据库按租户拆索引，并用压测验证并发下的性能。",
                "如何设计医院信息系统的权限与架构？",
                List.of("角色权限", "数据隔离", "架构权衡"),
                List.of("Java", "MySQL"),
                "DEPTH");

        String feedback = feedbackText(result);
        assertThat(feedback).contains("技术深度题").doesNotContain("临床依据").doesNotContain("护理");
    }

    @Test
    void chaDuiSubstringInTroubleshootQuestionDoesNotTriggerHealthcare() {
        FeedbackScorer.Result result = raw(
                "我会先看堆内存快照和对象引用链，定位排查对象与线程持有关系，再结合接口日志和缓存键对比确认根因，最后压测验证。",
                "线上如何排查对象内存泄漏？",
                List.of("排查步骤", "根因", "验证"),
                List.of("Java", "Redis"),
                "DEPTH");

        String feedback = feedbackText(result);
        assertThat(feedback).contains("技术深度题").doesNotContain("临床依据").doesNotContain("患者");
    }

    private static String feedbackText(FeedbackScorer.Result result) {
        return String.join(" ", result.strengths())
                + " " + String.join(" ", result.improvements())
                + " " + result.narrative()
                + " " + result.evidence().stream().map(item -> item.reason()).collect(Collectors.joining(" "));
    }

    private static FeedbackScorer.Result raw(
            String answer, String question, List<String> references, List<String> jdKeywords, String dimension) {
        return FeedbackScorer.score(
                new FeedbackScorer.Input(answer, question, references, jdKeywords, true, dimension, true));
    }

    private static FeedbackScorer.Result score(String dimension, String answer) {
        return FeedbackScorer.score(new FeedbackScorer.Input(
                answer + "补充一些细节，让回答超过一百六十个字符，便于稳定触发长度加分与完整分析。" + answer,
                "题目",
                List.of(),
                List.of(),
                true,
                dimension,
                true));
    }
}
