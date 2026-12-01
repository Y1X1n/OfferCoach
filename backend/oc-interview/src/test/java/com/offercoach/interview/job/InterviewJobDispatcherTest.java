package com.offercoach.interview.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.offercoach.interview.ai.InterviewMetrics;
import com.offercoach.interview.config.InterviewProperties;
import com.offercoach.interview.feedback.application.FeedbackService;
import com.offercoach.interview.report.application.ReportService;
import com.offercoach.interview.session.application.QuestionGenerationWorker;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class InterviewJobDispatcherTest {

    @Test
    void neverClaimsWhileExecutorHasNoCapacity() {
        InterviewJobs jobs = mock(InterviewJobs.class);
        List<Runnable> accepted = new ArrayList<>();
        InterviewJobDispatcher dispatcher = new InterviewJobDispatcher(
                jobs,
                mock(InterviewJobFailures.class),
                mock(QuestionGenerationWorker.class),
                mock(FeedbackService.class),
                mock(ReportService.class),
                new InterviewProperties(),
                accepted::add,
                mock(InterviewMetrics.class),
                "QUESTIONS,FEEDBACK,REPORT");

        dispatcher.poll();
        dispatcher.poll();
        assertThat(accepted).hasSize(InterviewJobDispatcher.CAPACITY);
        verifyNoInteractions(jobs);

        accepted.removeFirst().run();
        verify(jobs).claim(anySet());
        dispatcher.poll();
        assertThat(accepted).hasSize(InterviewJobDispatcher.CAPACITY);
    }
}
