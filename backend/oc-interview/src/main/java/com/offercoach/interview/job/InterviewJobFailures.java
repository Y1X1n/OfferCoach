package com.offercoach.interview.job;

import com.offercoach.interview.report.application.ReportService;
import com.offercoach.interview.session.application.InterviewSessionService;
import com.offercoach.interview.session.application.port.InterviewAnswerRepository;
import com.offercoach.interview.session.application.port.InterviewSessionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InterviewJobFailures {

    private final InterviewJobs jobs;
    private final InterviewSessionRepository sessions;
    private final InterviewSessionService sessionService;
    private final InterviewAnswerRepository answers;
    private final ReportService reports;

    public InterviewJobFailures(
            InterviewJobs jobs,
            InterviewSessionRepository sessions,
            InterviewSessionService sessionService,
            InterviewAnswerRepository answers,
            ReportService reports) {
        this.jobs = jobs;
        this.sessions = sessions;
        this.sessionService = sessionService;
        this.answers = answers;
        this.reports = reports;
    }

    @Transactional
    public void fail(InterviewJobs.Job job, String reason) {
        if (sessions.findOwnedForUpdate(job.userId(), job.sessionId()).isEmpty()) {
            return;
        }
        jobs.fail(job, reason);
        switch (job.kind()) {
            case QUESTIONS -> sessionService.markGenerationFailed(job.userId(), job.sessionId(), "QUESTION_GEN_FAILED");
            case FEEDBACK -> answers.markScoringFailed(job.businessId());
            case REPORT -> reports.markJobFailed(job, reason);
            default -> throw new IllegalStateException("未知面试任务类型");
        }
    }
}
