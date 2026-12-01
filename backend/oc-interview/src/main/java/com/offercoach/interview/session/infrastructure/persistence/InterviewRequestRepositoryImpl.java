package com.offercoach.interview.session.infrastructure.persistence;

import com.offercoach.interview.session.application.port.InterviewRequestRepository;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class InterviewRequestRepositoryImpl implements InterviewRequestRepository {

    private static final String BY_SCOPE =
            " WHERE session_id = :session AND user_id = :user AND operation = :operation AND idempotency_key = :key";

    private final JdbcClient jdbc;

    public InterviewRequestRepositoryImpl(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Entry> find(Scope scope) {
        return statement("SELECT request_hash, result_id, lease_until > now() FROM interview_request" + BY_SCOPE, scope)
                .query((row, index) -> new Entry(row.getString(1), row.getObject(2, Long.class), row.getBoolean(3)))
                .optional();
    }

    @Override
    public void start(Scope scope, String hash, UUID token) {
        statement(
                        """
                        INSERT INTO interview_request
                            (session_id, user_id, operation, idempotency_key, request_hash, attempt_token, lease_until)
                        VALUES (:session, :user, :operation, :key, :hash, :token, now() + interval '10 minutes')
                        ON CONFLICT (session_id, user_id, operation, idempotency_key)
                        DO UPDATE SET attempt_token = excluded.attempt_token, lease_until = excluded.lease_until
                        """,
                        scope)
                .param("hash", hash)
                .param("token", token)
                .update();
    }

    @Override
    public boolean complete(Scope scope, UUID token, long resultId) {
        return statement(
                                "UPDATE interview_request SET result_id = :result" + BY_SCOPE
                                        + " AND attempt_token = :token AND result_id IS NULL AND lease_until > now()",
                                scope)
                        .param("token", token)
                        .param("result", resultId)
                        .update()
                == 1;
    }

    @Override
    public void release(Scope scope, UUID token) {
        statement(
                        "UPDATE interview_request SET lease_until = now()" + BY_SCOPE
                                + " AND attempt_token = :token AND result_id IS NULL",
                        scope)
                .param("token", token)
                .update();
    }

    private JdbcClient.StatementSpec statement(String sql, Scope scope) {
        return jdbc.sql(sql)
                .param("session", scope.sessionId())
                .param("user", scope.userId())
                .param("operation", scope.operation())
                .param("key", scope.key());
    }
}
