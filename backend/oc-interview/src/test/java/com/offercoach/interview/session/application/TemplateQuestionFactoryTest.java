package com.offercoach.interview.session.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.offercoach.interview.session.application.QuestionContextBuilder.QuestionContext;
import com.offercoach.interview.session.domain.InterviewLanguage;
import com.offercoach.interview.session.domain.QuestionPlan;
import com.offercoach.interview.session.domain.SessionConfig;
import java.util.List;
import org.junit.jupiter.api.Test;

class TemplateQuestionFactoryTest {

    private static final QuestionContext NURSE_CONTEXT = new QuestionContext(
            "通用",
            List.of("患者沟通", "临床护理"),
            List.of("静脉穿刺"),
            List.of("护理质量改进项目"),
            "5 年三甲医院临床护理经验",
            "注册护士",
            List.of("患者沟通", "临床护理"));

    private static final QuestionContext BACKEND_CONTEXT = new QuestionContext(
            "后端",
            List.of("Redis", "高并发"),
            List.of("Java"),
            List.of("订单系统"),
            "5 年后端开发经验",
            "后端工程师",
            List.of("Redis", "高并发"));

    @Test
    void nonTechnicalTemplatesAvoidEngineeringJargon() {
        TemplateQuestionFactory.Draft depth =
                TemplateQuestionFactory.create(new QuestionPlan.Slot("DEPTH", "MEDIUM"), 1, NURSE_CONTEXT, false);
        assertThat(depth.text()).contains("注册护士").doesNotContain("技术选型", "高并发", "技术栈");

        TemplateQuestionFactory.Draft project =
                TemplateQuestionFactory.create(new QuestionPlan.Slot("PROJECT", "MEDIUM"), 1, NURSE_CONTEXT, false);
        assertThat(project.text()).contains("护理质量改进项目").doesNotContain("架构设计", "技术取舍");
    }

    @Test
    void technicalTemplatesKeepEngineeringFocus() {
        TemplateQuestionFactory.Draft depth =
                TemplateQuestionFactory.create(new QuestionPlan.Slot("DEPTH", "MEDIUM"), 1, BACKEND_CONTEXT, true);
        assertThat(depth.text()).contains("技术选型");

        TemplateQuestionFactory.Draft project =
                TemplateQuestionFactory.create(new QuestionPlan.Slot("PROJECT", "MEDIUM"), 2, BACKEND_CONTEXT, true);
        assertThat(project.text()).contains("架构设计");
    }

    @Test
    void threeArgOverloadUsesJobFamily() {
        TemplateQuestionFactory.Draft draft =
                TemplateQuestionFactory.create(new QuestionPlan.Slot("DEPTH", "MEDIUM"), 1, NURSE_CONTEXT);
        assertThat(draft.text()).contains("注册护士");
    }

    @Test
    void japaneseTemplatesCarryRoleDifficultyAndScoringCriteria() {
        var config = new SessionConfig(20, "HARD", "PRESSURE", "TEXT", 120, "ja-JP");
        var slot = new QuestionPlan.Slot("DEPTH", "HARD");
        var japanese = TemplateQuestionFactory.create(slot, 1, BACKEND_CONTEXT, true, config);
        assertThat(InterviewLanguage.JAPANESE.matchesQuestion(japanese.text())).isTrue();
        assertThat(japanese.text()).contains("本番運用", "二つの案", "結論から");
        assertThat(japanese.referencePoints()).contains("前提変更時の比較と切り戻し基準");
        var easy = TemplateQuestionFactory.create(
                new QuestionPlan.Slot("DEPTH", "EASY"), 1, BACKEND_CONTEXT, true, config);
        assertThat(easy.referencePoints()).contains("一つの具体的な行動");
        assertThat(easy.text()).doesNotContain("切り戻し");
    }

    @Test
    void rareRoleRetainsRelevantWorkWhenTheModelIsUnavailable() {
        var context = new QuestionContext(
                "通用", List.of(), List.of(), List.of(), null, "Museum Collections Registrar", List.of());
        var config = new SessionConfig(5, "MEDIUM", "STANDARD", "TEXT", 120, "en-US");
        var item = TemplateQuestionFactory.create(new QuestionPlan.Slot("DEPTH", "MEDIUM"), 1, context, false, config);
        assertThat(item.text()).contains("accession records");
        assertThat(InterviewLanguage.ENGLISH.matchesQuestion(item.text())).isTrue();
    }
}
