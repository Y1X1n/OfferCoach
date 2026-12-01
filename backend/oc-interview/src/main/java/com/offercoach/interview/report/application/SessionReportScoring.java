package com.offercoach.interview.report.application;

import com.offercoach.interview.feedback.domain.AnswerFeedback;
import com.offercoach.interview.report.domain.InterviewReport;
import com.offercoach.interview.session.domain.InterviewAnswer;
import com.offercoach.interview.session.domain.InterviewQuestion;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

final class SessionReportScoring {

    private static final List<Dimension> DIMENSIONS = List.of(
            new Dimension("content", "内容相关性", "0.25"),
            new Dimension("structure", "结构化表达", "0.20"),
            new Dimension("depth", "专业深度", "0.25"),
            new Dimension("fit", "岗位匹配", "0.15"),
            new Dimension("language", "语言表达", "0.15"));

    private SessionReportScoring() {}

    static Snapshot calculate(
            List<InterviewQuestion> questions, List<InterviewAnswer> answers, List<AnswerFeedback> feedbacks) {
        Map<Long, InterviewAnswer> byQuestion =
                answers.stream().collect(Collectors.toMap(InterviewAnswer::questionId, Function.identity()));
        Map<Long, AnswerFeedback> byAnswer =
                feedbacks.stream().collect(Collectors.toMap(AnswerFeedback::answerId, Function.identity()));
        List<AnswerFeedback> usable = new ArrayList<>();
        List<InterviewReport.BreakdownItem> items = new ArrayList<>();
        int submitted = 0;
        int skipped = 0;
        int unanswered = 0;
        for (InterviewQuestion question : questions) {
            InterviewAnswer answer = byQuestion.get(question.id());
            if (answer == null) {
                boolean wasSkipped = "SKIPPED".equals(question.status());
                if (wasSkipped) {
                    skipped++;
                } else {
                    unanswered++;
                }
                items.add(item(question, null, null, 0.0, wasSkipped ? "SKIPPED" : "UNANSWERED", null));
                continue;
            }
            submitted++;
            if ("REJECTED".equals(answer.status())) {
                items.add(item(question, answer.id(), null, null, "REJECTED", null));
                continue;
            }
            AnswerFeedback feedback = byAnswer.get(answer.id());
            if (feedback == null) {
                if ("SCORING".equals(answer.status()) || "PENDING".equals(answer.status())) {
                    throw new ReportService.ScoringPendingException("评分尚未完成");
                }
                items.add(item(question, answer.id(), null, null, "SCORING_FAILED", null));
                continue;
            }
            usable.add(feedback);
            String summary =
                    feedback.strengths().isEmpty() ? null : feedback.strengths().getFirst();
            items.add(item(
                    question,
                    answer.id(),
                    feedback.id(),
                    feedback.overallScore().doubleValue(),
                    "SCORED",
                    summary));
        }
        if (usable.isEmpty()) {
            throw new ReportService.EmptyFeedbackException("没有可聚合的评分");
        }

        Map<String, BigDecimal> totals = new LinkedHashMap<>();
        for (Dimension dimension : DIMENSIONS) {
            totals.put(
                    dimension.key(),
                    usable.stream()
                            .map(feedback -> feedback.dimensions().getOrDefault(dimension.key(), BigDecimal.ZERO))
                            .reduce(BigDecimal.ZERO, BigDecimal::add));
        }
        int denominator = usable.size() + skipped + unanswered;
        BigDecimal weighted = BigDecimal.ZERO;
        List<InterviewReport.RadarItem> radar = new ArrayList<>();
        for (Dimension dimension : DIMENSIONS) {
            BigDecimal sum = totals.get(dimension.key());
            weighted = weighted.add(sum.multiply(new BigDecimal(dimension.weight())));
            radar.add(new InterviewReport.RadarItem(
                    dimension.key(),
                    dimension.label(),
                    sum.divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP)
                            .doubleValue()));
        }
        BigDecimal points = weighted.multiply(BigDecimal.TEN);
        BigDecimal overall = points.divide(BigDecimal.valueOf(denominator), 1, RoundingMode.HALF_UP);
        long ruleCount = usable.stream().filter(AnswerFeedback::degraded).count();
        String scoringMode = ruleCount == 0 ? "MODEL" : ruleCount == usable.size() ? "RULES" : "MIXED";
        var stats = new InterviewReport.ScoreStats(
                points.divide(BigDecimal.valueOf(usable.size()), 1, RoundingMode.HALF_UP),
                BigDecimal.valueOf(usable.size()).divide(BigDecimal.valueOf(submitted), 4, RoundingMode.HALF_UP),
                usable.size(),
                submitted,
                questions.size(),
                skipped,
                unanswered,
                scoringMode);
        return new Snapshot(overall, radar, stats, items, usable);
    }

    private static InterviewReport.BreakdownItem item(
            InterviewQuestion question, Long answerId, Long feedbackId, Double score, String status, String summary) {
        return new InterviewReport.BreakdownItem(
                question.id(), answerId, feedbackId, question.seq(), score, question.dimension(), summary, status);
    }

    private record Dimension(String key, String label, String weight) {}

    record Snapshot(
            BigDecimal overallScore,
            List<InterviewReport.RadarItem> radar,
            InterviewReport.ScoreStats stats,
            List<InterviewReport.BreakdownItem> breakdown,
            List<AnswerFeedback> feedbacks) {}
}
