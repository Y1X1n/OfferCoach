package com.offercoach.interview.session.application;

import com.offercoach.common.trace.JobTrace;
import com.offercoach.interview.resume.application.ResumeParseFinalizer;
import com.offercoach.interview.resume.application.port.ResumeRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** 简历解析的超时兜底。面试任务由 PostgreSQL 队列重新领取。 */
@Service
public class StaleStateWatchdog {

    private static final Logger log = LoggerFactory.getLogger(StaleStateWatchdog.class);

    private static final int STALE_MINUTES = 10;
    private static final int BATCH_SIZE = 20;
    private static final String RESUME_TIMEOUT_REASON = "解析超时，请重新解析";

    private final ResumeRepository resumeRepository;
    private final ResumeParseFinalizer resumeParseFinalizer;

    public StaleStateWatchdog(ResumeRepository resumeRepository, ResumeParseFinalizer resumeParseFinalizer) {
        this.resumeRepository = resumeRepository;
        this.resumeParseFinalizer = resumeParseFinalizer;
    }

    @Scheduled(fixedDelay = 60_000L)
    public void run() {
        try (JobTrace ignored = JobTrace.open("watchdog")) {
            OffsetDateTime cutoff = OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(STALE_MINUTES);
            recoverResumes(cutoff);
        }
    }

    /**
     * 卡住的简历：置 FAILED 并按幂等键退还本次解析额度。
     *
     * <p>必须走 {@link ResumeParseFinalizer#markFailedAndRefund} 而不是裸 {@code failIfParsing}：
     * 解析任务可能根本没跑起来（重启、线程池拒绝），退款逻辑只存在于异步执行器里，
     * 看门狗若不补退款，用户会永久损失一次额度。单条失败不中断整批，下一轮再试。</p>
     */
    private void recoverResumes(OffsetDateTime cutoff) {
        for (Long resumeId : resumeRepository.findStaleParsingIds(cutoff, BATCH_SIZE)) {
            try {
                if (resumeParseFinalizer.markFailedAndRefund(resumeId, RESUME_TIMEOUT_REASON)) {
                    log.warn("超时简历解析置失败并退款：resumeId={}", resumeId);
                }
            } catch (RuntimeException exception) {
                log.warn(
                        "超时简历处理失败，等待下轮重试：resumeId={} reason={}",
                        resumeId,
                        exception.getClass().getSimpleName());
            }
        }
    }
}
