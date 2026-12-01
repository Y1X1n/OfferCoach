package com.offercoach.interview.session.application.port;

import java.util.Optional;
import java.util.UUID;

public interface InterviewRequestRepository {

    Optional<Entry> find(Scope scope);

    void start(Scope scope, String hash, UUID token);

    boolean complete(Scope scope, UUID token, long resultId);

    void release(Scope scope, UUID token);

    record Scope(long userId, long sessionId, String operation, String key) {}

    record Entry(String hash, Long resultId, boolean running) {}
}
