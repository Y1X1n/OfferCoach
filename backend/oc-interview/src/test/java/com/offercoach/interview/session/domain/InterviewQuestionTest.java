package com.offercoach.interview.session.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class InterviewQuestionTest {

    @Test
    void bankQuestionIsAnswerableOnlyAtCurrentSeq() {
        InterviewQuestion question = question(5, "BANK");

        assertThat(question.isAnswerableAt(5)).isTrue();
        assertThat(question.isAnswerableAt(6)).isFalse();
        assertThat(question.isAnswerableAt(4)).isFalse();
    }

    @Test
    void followUpAlsoRequiresCurrentSeq() {
        InterviewQuestion followUp = question(9, "FOLLOW_UP");

        assertThat(followUp.isFollowUp()).isTrue();
        assertThat(followUp.isAnswerableAt(4)).isFalse();
        assertThat(followUp.isAnswerableAt(9)).isTrue();
    }

    private static InterviewQuestion question(int seq, String source) {
        return new InterviewQuestion(
                1L, 100L, seq, "DEPTH", "MEDIUM", "题目", source, null, List.of(), "", "{}", "{}", "PENDING");
    }
}
