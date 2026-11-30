package com.offercoach.interview.job;

import com.offercoach.common.trace.JobTrace;
import com.offercoach.interview.ai.InterviewMetrics;
import com.offercoach.interview.config.InterviewProperties;
import com.offercoach.interview.feedback.application.FeedbackService;
import com.offercoach.interview.report.application.ReportService;
import com.offercoach.interview.session.application.QuestionGenerationWorker;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "oc.interview.jobs.dispatch-enabled", havingValue = "true", matchIfMissing = true)
public class InterviewJobDispatcher {

    public static final int CAPACITY = 6;
    private static final int DEFAULT_MAX_ATTEMPTS = 4;
    private static final Logger log = LoggerFactory.getLogger(InterviewJobDispatcher.class);

    private final InterviewJobs jobs;
    private final InterviewJobFailures failures;
    private final QuestionGenerationWorker questions;
    private final FeedbackService feedback;
    private final ReportService reports;
    private final InterviewProperties properties;
    private final Executor workers;
    private final InterviewMetrics metrics;
    private final Set<InterviewJobs.Kind> kinds;
    private final Semaphore slots = new Semaphore(CAPACITY);
    private final Map<Long, InterviewJobs.Job> active = new ConcurrentHashMap<>();

    public InterviewJobDispatcher(
            InterviewJobs jobs,
            InterviewJobFailures failures,
            QuestionGenerationWorker questions,
            FeedbackService feedback,
            ReportService reports,
            InterviewProperties properties,
            @Qualifier("interviewJobExecutor") Executor workers,
            InterviewMetrics metrics,
            @Value("${oc.interview.jobs.kinds:QUESTIONS,FEEDBACK,REPORT}") String kinds) {
        this.jobs = jobs;
        this.failures = failures;
        this.questions = questions;
        this.feedback = feedback;
        this.reports = reports;
        this.properties = properties;
        this.workers = workers;
        this.metrics = metrics;
        this.kinds = Arrays.stream(kinds.split(","))
                .map(String::strip)
                .filter(value -> !value.isEmpty())
                .map(InterviewJobs.Kind::valueOf)
                .collect(Collectors.toUnmodifiableSet());
    }

    @Scheduled(fixedDelay = 1000L)
    public void poll() {
        int available = slots.availablePermits();
        for (int index = 0; index < available && slots.tryAcquire(); index++) {
            try {
                workers.execute(this::runOne);
            } catch (RejectedExecutionException exception) {
                slots.release();
                return;
            }
        }
    }

    @Scheduled(fixedDelay = 20_000L)
    public void renew() {
        for (InterviewJobs.Job job : active.values()) {
            try {
                jobs.renew(job);
            } catch (RuntimeException exception) {
                log.warn("面试任务续租失败：jobId={} kind={}", job.id(), job.kind(), exception);
            }
        }
    }

    private void runOne() {
        try (JobTrace ignored = JobTrace.open("interview-job")) {
            jobs.claim(kinds).ifPresent(this::run);
        } catch (RuntimeException exception) {
            log.warn("面试任务领取或收尾失败，等待租约到期：", exception);
        } finally {
            slots.release();
        }
    }

    public void run(InterviewJobs.Job job) {
        active.put(job.id(), job);
        long started = System.nanoTime();
        int maxAttempts =
                job.kind() == InterviewJobs.Kind.REPORT ? properties.getReportMaxAttempts() : DEFAULT_MAX_ATTEMPTS;
        String result = "DONE";
        try {
            if (job.attempts() > maxAttempts) {
                failures.fail(job, "LEASE_ATTEMPTS_EXHAUSTED");
                result = "FAILED";
                return;
            }
            switch (job.kind()) {
                case QUESTIONS -> questions.generateForJob(job);
                case FEEDBACK -> feedback.prepareForJob(job);
                case REPORT -> reports.generateForJob(job);
                default -> throw new IllegalStateException("未知面试任务类型");
            }
        } catch (InterviewJobs.LeaseLostException exception) {
            result = "LEASE_LOST";
        } catch (ReportService.EmptyFeedbackException exception) {
            result = "NO_SCORABLE_FEEDBACK";
        } catch (ReportService.ScoringPendingException exception) {
            jobs.reschedule(job, "WAITING_FOR_FEEDBACK", 4, false);
            result = "WAITING_FOR_FEEDBACK";
        } catch (RuntimeException exception) {
            String reason = exception.getClass().getSimpleName();
            reason = reason.substring(0, Math.min(reason.length(), 64));
            if (job.attempts() >= maxAttempts || exception instanceof InterviewJobs.ObsoleteInputException) {
                failures.fail(job, reason);
                result = "FAILED";
            } else {
                int delay = Math.min(120, 1 << Math.min(job.attempts(), 7));
                jobs.reschedule(job, reason, delay, true);
                result = "RETRY";
            }
        } finally {
            active.remove(job.id(), job);
            long durationMs = (System.nanoTime() - started) / 1_000_000;
            if (job.kind() == InterviewJobs.Kind.REPORT) {
                String metricStatus =
                        switch (result) {
                            case "DONE" -> "success";
                            case "WAITING_FOR_FEEDBACK" -> "pending";
                            case "NO_SCORABLE_FEEDBACK" -> "empty";
                            default -> "failed";
                        };
                metrics.reportGeneration(metricStatus, durationMs);
            }
            log.info(
                    "面试任务：kind={} businessId={} attempt={} reclaimed={} queueMs={} processingMs={} result={}",
                    job.kind(),
                    job.businessId(),
                    job.attempts(),
                    job.reclaimed(),
                    Duration.between(job.readyAt(), job.startedAt()).toMillis(),
                    durationMs,
                    result);
        }
    }
}
