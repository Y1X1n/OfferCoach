package com.offercoach.interview.session.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.offercoach.interview.jd.domain.JobDescription;
import com.offercoach.interview.resume.domain.Resume;
import com.offercoach.interview.session.application.QuestionContextBuilder.QuestionContext;
import com.offercoach.interview.support.JsonCodec;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class QuestionContextBuilderTest {

    private final QuestionContextBuilder builder = new QuestionContextBuilder(new JsonCodec(new ObjectMapper()));

    @Test
    void forcesNonTechnicalFamilyWhenModelMislabelsTitle() {
        Resume resume = resume("{\"skills\":[{\"name\":\"静脉穿刺\"}]}", "5 年三甲医院临床护理经验");
        JobDescription jd = jd("注册护士", "{\"jobFamily\":\"数据\",\"mustHave\":[\"护理评估\"]}");

        QuestionContext context = builder.build(resume, jd);

        assertThat(context.jobFamily()).isEqualTo("通用");
        assertThat(context.technical()).isFalse();
    }

    @Test
    void keepsTechnicalFamilyFromStructuredJd() {
        Resume resume = resume("{\"skills\":[{\"name\":\"Java\"}]}", "5 年后端开发经验");
        JobDescription jd = jd("后端工程师", "{\"jobFamily\":\"系统设计\",\"mustHave\":[\"Java\",\"Redis\"]}");

        QuestionContext context = builder.build(resume, jd);

        assertThat(context.jobFamily()).isEqualTo("系统设计");
        assertThat(context.technical()).isTrue();
        assertThat(context.searchableKeywords()).containsExactly("Java", "Redis");
        assertThat(context.keywords()).contains("Java", "Redis");
    }

    private static Resume resume(String structuredJson, String summary) {
        return new Resume(
                11L,
                42L,
                "简历",
                "FILE",
                "key",
                "resume.pdf",
                "application/pdf",
                1024L,
                "sha",
                null,
                "PARSED",
                null,
                "raw text",
                structuredJson,
                summary,
                null,
                true,
                null);
    }

    private static JobDescription jd(String title, String structuredJson) {
        return new JobDescription(
                12L, 42L, title, null, "JD 原文", structuredJson, null, null, "hash", null, "MANUAL", null);
    }
}
