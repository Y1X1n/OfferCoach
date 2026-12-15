package com.offercoach.interview.session.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.offercoach.interview.resume.application.ResumeParseFinalizer;
import com.offercoach.interview.resume.application.port.ResumeRepository;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 看门狗超时简历必须走 {@link ResumeParseFinalizer#markFailedAndRefund} 同事务置失败并幂等退款，
 * 单条异常不中断整批。
 */
class StaleStateWatchdogTest {

    private static final String TIMEOUT_REASON = "解析超时，请重新解析";

    private ResumeRepository resumeRepository;
    private ResumeParseFinalizer finalizer;
    private StaleStateWatchdog watchdog;

    @BeforeEach
    void setUp() {
        resumeRepository = mock(ResumeRepository.class);
        finalizer = mock(ResumeParseFinalizer.class);
        watchdog = new StaleStateWatchdog(resumeRepository, finalizer);
    }

    @Test
    void delegatesStaleResumeToFinalizerForFailureAndRefund() {
        when(resumeRepository.findStaleParsingIds(any(), anyInt())).thenReturn(List.of(5L));
        when(finalizer.markFailedAndRefund(5L, TIMEOUT_REASON)).thenReturn(true);

        watchdog.run();

        verify(finalizer).markFailedAndRefund(5L, TIMEOUT_REASON);
    }

    @Test
    void doesNotRefundWhenResumeWasConcurrentlyCompleted() {
        when(resumeRepository.findStaleParsingIds(any(), anyInt())).thenReturn(List.of(6L));
        when(finalizer.markFailedAndRefund(6L, TIMEOUT_REASON)).thenReturn(false);

        watchdog.run();

        verify(finalizer).markFailedAndRefund(6L, TIMEOUT_REASON);
        verify(resumeRepository, never()).failIfParsing(anyLong(), anyString());
    }

    @Test
    void continuesWithNextResumeWhenOneFails() {
        when(resumeRepository.findStaleParsingIds(any(), anyInt())).thenReturn(List.of(7L, 8L));
        doThrow(new IllegalStateException("db down")).when(finalizer).markFailedAndRefund(eq(7L), eq(TIMEOUT_REASON));
        when(finalizer.markFailedAndRefund(8L, TIMEOUT_REASON)).thenReturn(true);

        watchdog.run();

        verify(finalizer).markFailedAndRefund(8L, TIMEOUT_REASON);
    }
}
