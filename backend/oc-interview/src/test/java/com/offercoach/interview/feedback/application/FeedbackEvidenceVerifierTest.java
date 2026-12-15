package com.offercoach.interview.feedback.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.offercoach.ai.AiProvider.AiResult;
import com.offercoach.ai.AiScene;
import com.offercoach.interview.ai.AiCallLogger;
import com.offercoach.interview.ai.AiGateway;
import com.offercoach.interview.support.JsonCodec;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class FeedbackEvidenceVerifierTest {

    @Test
    void duplicateAndUnknownVerdictsCannotAwardCoverage() {
        AiGateway gateway = mock(AiGateway.class);
        var verifier =
                new FeedbackEvidenceVerifier(gateway, mock(AiCallLogger.class), new JsonCodec(new ObjectMapper()));
        when(gateway.complete(eq(AiScene.FEEDBACK_EVIDENCE), anyString(), anyString()))
                .thenReturn(Optional.of(new AiResult(
                        """
                        {"checks":[{"pointId":"p1","status":"EXPLAINED"},{"pointId":"p1","status":"QUANTIFIED"},
                          {"pointId":"p2","status":"MISSING"},{"pointId":"unknown","status":"EXPLAINED"}]}
                        """,
                        "mock",
                        "fixed",
                        10,
                        20,
                        3)));

        assertThat(verifier.verify(
                        5L,
                        10L,
                        List.of(
                                new FeedbackEvidenceVerifier.Claim("p1", "核验依据", "先比较基线与上线后的差异", "EXPLAINED"),
                                new FeedbackEvidenceVerifier.Claim("p2", "独立复核步骤", "最后记录结果供其他人使用", "EXPLAINED"))))
                .hasValueSatisfying(
                        result -> assertThat(result).containsOnlyKeys("p2").containsEntry("p2", "MISSING"));
    }
}
