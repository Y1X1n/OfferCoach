package com.offercoach.interview.report.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.offercoach.identity.security.CurrentUser;
import com.offercoach.interview.api.ReportController;
import com.offercoach.interview.feedback.domain.AnswerFeedback;
import com.offercoach.interview.report.domain.InterviewReport;
import com.offercoach.interview.session.domain.InterviewAnswer;
import com.offercoach.interview.session.domain.InterviewQuestion;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 跳过题按 0 分计入报告：维度/总分分母包含跳过题，逐题拆解含 0 分条目且不编造回答/反馈 ID，
 * 完成题量口径由 ScoreStats 统一给出；补答后按实际反馈计分且不重复计分。
 */
class ReportServiceSkippedTest {

    private static final long USER_ID = 7L;
    private static final long SESSION_ID = 100L;
    private static final long REPORT_ID = 9L;

    @Test
    void skippedQuestionCountsAsZeroInRadarBreakdownAndStats() {
        InterviewQuestion answered = question(11L, 1, "ANSWERED");
        InterviewQuestion skipped = question(12L, 2, "SKIPPED");
        InterviewAnswer answer = answer(21L, 11L, "SCORED");
        AnswerFeedback feedback = feedback(31L, 21L, "8.0");

        SessionReportScoring.Snapshot snapshot =
                SessionReportScoring.calculate(List.of(answered, skipped), List.of(answer), List.of(feedback));

        // 1 题 8 分 + 1 题跳过 0 分 → 维度均分 4.0，总分 40.0
        assertThat(snapshot.overallScore()).isEqualByComparingTo("40.0");
        assertThat(snapshot.radar()).allSatisfy(item -> assertThat(item.score()).isEqualTo(4.0));

        assertThat(snapshot.stats().scored()).isEqualTo(1);
        assertThat(snapshot.stats().submitted()).isEqualTo(1);
        assertThat(snapshot.stats().total()).isEqualTo(2);
        assertThat(snapshot.stats().skipped()).isEqualTo(1);
        assertThat(snapshot.stats().unanswered()).isZero();
        assertThat(snapshot.stats().scoredPerformance()).isEqualByComparingTo("80.0");
        assertThat(snapshot.stats().scoringCoverage()).isEqualByComparingTo("1.0000");
        assertThat(snapshot.stats().scoringMode()).isEqualTo("MODEL");

        assertThat(snapshot.breakdown()).hasSize(2);
        InterviewReport.BreakdownItem scored = snapshot.breakdown().get(0);
        assertThat(scored.seq()).isEqualTo(1);
        assertThat(scored.questionId()).isEqualTo(11L);
        assertThat(scored.answerId()).isEqualTo(21L);
        assertThat(scored.feedbackId()).isEqualTo(31L);
        assertThat(scored.score()).isEqualTo(8.0);
        assertThat(scored.status()).isEqualTo("SCORED");

        InterviewReport.BreakdownItem skippedItem = snapshot.breakdown().get(1);
        assertThat(skippedItem.seq()).isEqualTo(2);
        assertThat(skippedItem.questionId()).isEqualTo(12L);
        assertThat(skippedItem.score()).isEqualTo(0.0);
        assertThat(skippedItem.status()).isEqualTo("SKIPPED");
        // 跳过题没有回答与反馈，不输出虚构关联 ID
        assertThat(skippedItem.answerId()).isNull();
        assertThat(skippedItem.feedbackId()).isNull();
    }

    @Test
    void answeredAfterSkipIsScoredOnceWithoutDoubleCounting() {
        // 即便题目状态仍是 SKIPPED，只要已有回答与反馈就按实际评分计入，不再重复计为跳过题。
        InterviewQuestion previouslySkipped = question(12L, 2, "SKIPPED");
        InterviewAnswer answer = answer(22L, 12L, "SCORED");
        AnswerFeedback feedback = feedback(32L, 22L, "6.0");

        SessionReportScoring.Snapshot snapshot =
                SessionReportScoring.calculate(List.of(previouslySkipped), List.of(answer), List.of(feedback));

        assertThat(snapshot.overallScore()).isEqualByComparingTo("60.0");
        assertThat(snapshot.radar()).allSatisfy(item -> assertThat(item.score()).isEqualTo(6.0));
        assertThat(snapshot.stats().scored()).isEqualTo(1);
        assertThat(snapshot.stats().submitted()).isEqualTo(1);
        assertThat(snapshot.stats().total()).isEqualTo(1);
        assertThat(snapshot.stats().skipped()).isZero();
        assertThat(snapshot.stats().unanswered()).isZero();
        assertThat(snapshot.breakdown()).hasSize(1);
        assertThat(snapshot.breakdown().getFirst().status()).isEqualTo("SCORED");
        assertThat(snapshot.breakdown().getFirst().score()).isEqualTo(6.0);
        assertThat(snapshot.breakdown().getFirst().answerId()).isEqualTo(22L);
        assertThat(snapshot.breakdown().getFirst().feedbackId()).isEqualTo(32L);
    }

    @Test
    void reportDetailSerializesSkippedBreakdownWithoutFabricatedIds() throws Exception {
        ReportService reportService = mock(ReportService.class);
        ReportMetaResolver metaResolver = mock(ReportMetaResolver.class);
        ReportBreakdownResolver breakdownResolver = mock(ReportBreakdownResolver.class);
        CurrentUser currentUser = mock(CurrentUser.class);
        when(currentUser.userId()).thenReturn(USER_ID);
        when(metaResolver.resolve(anyLong(), anyLong()))
                .thenReturn(new ReportMetaResolver.Meta("简历标题", "某公司", "后端工程师", 2));
        when(reportService.detail(USER_ID, REPORT_ID)).thenReturn(readyReport());
        when(breakdownResolver.resolveSnapshot(USER_ID, SESSION_ID))
                .thenReturn(new ReportBreakdownResolver.Sources(Map.of(12L, "请介绍一次线上故障排查经历"), Map.of(), Map.of()));

        MockMvc mvc = MockMvcBuilders.standaloneSetup(
                        new ReportController(reportService, metaResolver, breakdownResolver, currentUser))
                .build();

        mvc.perform(get("/api/v1/reports/{id}", REPORT_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.questionBreakdown[0].seq").value(2))
                .andExpect(jsonPath("$.questionBreakdown[0].status").value("SKIPPED"))
                .andExpect(jsonPath("$.questionBreakdown[0].score").value(0.0))
                .andExpect(jsonPath("$.questionBreakdown[0].question").value("请介绍一次线上故障排查经历"))
                .andExpect(jsonPath("$.questionBreakdown[0].answer").value(nullValue()))
                .andExpect(jsonPath("$.questionBreakdown[0].answerId").value(nullValue()))
                .andExpect(jsonPath("$.questionBreakdown[0].feedbackId").value(nullValue()))
                .andExpect(jsonPath("$.questionBreakdown[0].feedback").value(nullValue()));
    }

    private static InterviewReport readyReport() {
        OffsetDateTime now = OffsetDateTime.now();
        return new InterviewReport(
                REPORT_ID,
                SESSION_ID,
                USER_ID,
                "READY",
                new BigDecimal("40.0"),
                List.of(),
                "已评分 1/1 道提交题，整场成绩 40.0（待提升）。",
                List.of(),
                List.of(),
                List.of(),
                List.of(new InterviewReport.BreakdownItem(12L, null, null, 2, 0.0, "DEPTH", null, "SKIPPED")),
                1,
                null,
                now,
                now,
                2,
                0,
                null,
                1);
    }

    private static InterviewQuestion question(long id, int seq, String status) {
        return new InterviewQuestion(
                id, SESSION_ID, seq, "DEPTH", "MEDIUM", "题目" + seq, "BANK", null, List.of(), "", "{}", "{}", status);
    }

    private static InterviewAnswer answer(long id, long questionId, String status) {
        return new InterviewAnswer(
                id, SESSION_ID, questionId, USER_ID, "TEXT", "回答内容", 1000, status, OffsetDateTime.now(), null, null);
    }

    private static AnswerFeedback feedback(long id, long answerId, String score) {
        BigDecimal dimensionScore = new BigDecimal(score);
        Map<String, BigDecimal> dimensions = Map.of(
                "content", dimensionScore,
                "structure", dimensionScore,
                "depth", dimensionScore,
                "fit", dimensionScore,
                "language", dimensionScore);
        return new AnswerFeedback(
                id,
                answerId,
                SESSION_ID,
                USER_ID,
                1,
                "fb:" + answerId,
                dimensionScore,
                dimensions,
                List.of("覆盖要点"),
                List.of("补指标"),
                List.of(),
                null,
                "rules",
                "heuristic",
                false,
                OffsetDateTime.now());
    }
}
