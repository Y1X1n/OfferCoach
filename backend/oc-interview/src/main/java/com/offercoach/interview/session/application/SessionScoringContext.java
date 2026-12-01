package com.offercoach.interview.session.application;

import com.offercoach.interview.session.application.QuestionContextBuilder.QuestionContext;
import com.offercoach.interview.session.application.port.InterviewSessionRepository;
import com.offercoach.interview.support.JsonCodec;
import java.util.Optional;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;

@Service
public class SessionScoringContext {

    public static final String RULE_VERSION = "rules-v4";
    public static final String RUBRIC_VERSION = "rubric-v3";
    private static final TypeReference<Snapshot> SNAPSHOT = new TypeReference<>() {};

    private final InterviewSessionRepository sessions;
    private final JsonCodec json;

    public SessionScoringContext(InterviewSessionRepository sessions, JsonCodec json) {
        this.sessions = sessions;
        this.json = json;
    }

    public Optional<Snapshot> read(long sessionId) {
        return sessions.findScoringContext(sessionId).map(text -> json.read(text, SNAPSHOT));
    }

    public record Snapshot(
            QuestionContext context,
            String resumeVersion,
            String jdVersion,
            String rulesVersion,
            String rubricVersion) {}
}
