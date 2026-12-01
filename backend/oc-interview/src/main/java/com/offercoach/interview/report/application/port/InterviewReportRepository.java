package com.offercoach.interview.report.application.port;

import com.offercoach.interview.report.domain.InterviewReport;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/**
 * 报告仓储端口；生成抢占依赖 status/updated_at 行级条件更新。
 */
public interface InterviewReportRepository {

    long insertIfAbsent(long sessionId, long userId);

    Optional<InterviewReport> findOwned(long userId, long id);

    Optional<InterviewReport> findById(long id);

    Optional<InterviewReport> findBySession(long sessionId);

    List<InterviewReport> list(long userId, int offset, int limit);

    long count(long userId);

    int markReady(
            long id,
            BigDecimal overallScore,
            String radarJson,
            String summary,
            String highlightsJson,
            String risksJson,
            String improvementPlanJson,
            String questionBreakdownJson,
            String statsJson,
            int jobRevision);

    boolean requestRecalculation(long sessionId);

    int markFailed(long id, String lastError, int jobRevision);

    boolean resetForRetry(long userId, long id);
}
