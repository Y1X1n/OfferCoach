package com.offercoach.interview.job;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** PostgreSQL 队列。业务用例在同一事务中登记任务，或验证租约并提交结果。 */
@Component
public class InterviewJobs {

    private static final String ACTIVE_LEASE =
            " WHERE id = :id AND status = 'RUNNING' AND lease_token = :token AND lease_until > clock_timestamp()";

    private final JdbcClient jdbc;

    public InterviewJobs(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void enqueue(Kind kind, long businessId, int revision, long sessionId, long userId) {
        jdbc.sql(
                        """
                        INSERT INTO interview_job (kind, business_id, revision, session_id, user_id)
                        VALUES (:kind, :business, :revision, :session, :user)
                        ON CONFLICT (kind, business_id, revision) DO NOTHING
                        """)
                .param("kind", kind.name())
                .param("business", businessId)
                .param("revision", revision)
                .param("session", sessionId)
                .param("user", userId)
                .update();
    }

    public void retryFailedFeedback(long answerId, long sessionId, long userId) {
        jdbc.sql(
                        """
                        INSERT INTO interview_job (kind, business_id, revision, session_id, user_id)
                        VALUES ('FEEDBACK', :answer, 1, :session, :user)
                        ON CONFLICT (kind, business_id, revision)
                        DO UPDATE SET status = 'PENDING', attempts = 0, lease_token = NULL,
                            lease_until = NULL, last_error = NULL, finished_at = NULL, next_attempt_at = now()
                        WHERE interview_job.status IN ('FAILED', 'DONE')
                        """)
                .param("answer", answerId)
                .param("session", sessionId)
                .param("user", userId)
                .update();
    }

    public Optional<Job> claim() {
        return claim(Set.of(Kind.values()));
    }

    public Optional<Job> claim(Set<Kind> kinds) {
        if (kinds.isEmpty()) {
            return Optional.empty();
        }
        UUID token = UUID.randomUUID();
        return jdbc.sql(
                        """
                        WITH candidate AS (
                            SELECT id, status FROM interview_job
                            WHERE kind IN (:kinds)
                              AND ((status = 'PENDING' AND next_attempt_at <= now())
                                OR (status = 'RUNNING' AND lease_until <= now()))
                            ORDER BY next_attempt_at, id
                            LIMIT 1 FOR UPDATE SKIP LOCKED
                        )
                        UPDATE interview_job j
                        SET status = 'RUNNING', lease_token = :token,
                            lease_until = clock_timestamp() + interval '2 minutes',
                            attempts = attempts + 1, started_at = clock_timestamp()
                        FROM candidate WHERE j.id = candidate.id
                        RETURNING j.id, j.kind, j.business_id, j.revision, j.session_id, j.user_id,
                            j.attempts, j.next_attempt_at, j.started_at, candidate.status = 'RUNNING' AS reclaimed
                        """)
                .param("token", token)
                .param("kinds", kinds.stream().map(Kind::name).toList())
                .query((row, index) -> new Job(
                        row.getLong("id"),
                        Kind.valueOf(row.getString("kind")),
                        row.getLong("business_id"),
                        row.getInt("revision"),
                        row.getLong("session_id"),
                        row.getLong("user_id"),
                        token,
                        row.getInt("attempts"),
                        row.getObject("next_attempt_at", OffsetDateTime.class),
                        row.getObject("started_at", OffsetDateTime.class),
                        row.getBoolean("reclaimed")))
                .optional();
    }

    public boolean renew(Job job) {
        return leaseStatement("UPDATE interview_job SET lease_until = clock_timestamp() + interval '2 minutes'", job)
                        .update()
                == 1;
    }

    public void complete(Job job) {
        finish(job, "DONE", null);
    }

    public void fail(Job job, String reason) {
        finish(job, "FAILED", reason);
    }

    private void finish(Job job, String status, String reason) {
        int updated = leaseStatement(
                        """
                        UPDATE interview_job SET status = :status, last_error = :reason, lease_token = NULL,
                            lease_until = NULL, finished_at = clock_timestamp()
                        """,
                        job)
                .param("status", status)
                .param("reason", reason)
                .update();
        if (updated != 1) {
            throw new LeaseLostException();
        }
    }

    public void reschedule(Job job, String reason, int delaySeconds, boolean countsAsAttempt) {
        leaseStatement(
                        """
                        UPDATE interview_job SET status = 'PENDING', last_error = :reason, lease_token = NULL,
                            lease_until = NULL, next_attempt_at = clock_timestamp() + :delay * interval '1 second',
                            attempts = attempts - CASE WHEN :counts THEN 0 ELSE 1 END
                        """,
                        job)
                .param("reason", reason)
                .param("delay", delaySeconds)
                .param("counts", countsAsAttempt)
                .update();
    }

    private JdbcClient.StatementSpec leaseStatement(String update, Job job) {
        return jdbc.sql(update + ACTIVE_LEASE).param("id", job.id()).param("token", job.token());
    }

    public enum Kind {
        QUESTIONS,
        FEEDBACK,
        REPORT
    }

    public record Job(
            long id,
            Kind kind,
            long businessId,
            int revision,
            long sessionId,
            long userId,
            UUID token,
            int attempts,
            OffsetDateTime readyAt,
            OffsetDateTime startedAt,
            boolean reclaimed) {}

    public static class LeaseLostException extends RuntimeException {}

    public static class ObsoleteInputException extends RuntimeException {}
}
