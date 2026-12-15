package com.offercoach.interview.resume.application;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.offercoach.common.error.BizException;
import com.offercoach.common.error.ErrorCode;
import com.offercoach.identity.application.quota.QuotaResult;
import com.offercoach.identity.application.quota.QuotaService;
import com.offercoach.interview.resume.application.port.ResumeRepository;
import com.offercoach.interview.storage.FileStorage;
import com.offercoach.interview.support.JsonCodec;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/**
 * 每日简历解析 Redis 计数：事务回滚/失败路径归还，成功提交不归还。
 */
class ResumeServiceDailyCounterTest {

    private static final long USER_ID = 7L;

    private ResumeRepository resumeRepository;
    private QuotaService quotaService;
    private ResumeService service;

    @BeforeEach
    void setUp() {
        resumeRepository = mock(ResumeRepository.class);
        quotaService = mock(QuotaService.class);
        service = new ResumeService(
                resumeRepository,
                mock(FileStorage.class),
                quotaService,
                mock(ApplicationEventPublisher.class),
                mock(ResumeStructurer.class),
                mock(ResumeSummaryBuilder.class),
                mock(ResumeConfidenceInspector.class),
                new JsonCodec(new ObjectMapper()),
                mock(StringRedisTemplate.class));
        when(resumeRepository.findBySha256(anyLong(), anyString())).thenReturn(Optional.empty());
        when(resumeRepository.insert(any())).thenReturn(42L);
        when(quotaService.charge(anyLong(), any(), anyInt(), anyString(), anyString(), any(Long.class), anyString()))
                .thenReturn(QuotaResult.applied(2));
    }

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void releasesCounterWhenChargeFails() {
        when(quotaService.charge(anyLong(), any(), anyInt(), anyString(), anyString(), any(Long.class), anyString()))
                .thenThrow(new BizException(ErrorCode.QUOTA_EXCEEDED, Map.of("type", "RESUME")));

        assertThatThrownBy(() -> service.createManual(USER_ID, "简历", "a".repeat(30), false))
                .isInstanceOf(BizException.class);

        verify(quotaService).reserveDailyResumeParse(USER_ID);
        verify(quotaService).releaseDailyResumeParse(USER_ID);
    }

    @Test
    void doesNotReleaseCounterAfterCommit() {
        TransactionSynchronizationManager.initSynchronization();

        service.createManual(USER_ID, "简历", "a".repeat(30), false);
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(synchronization ->
                        synchronization.afterCompletion(TransactionSynchronization.STATUS_COMMITTED));

        verify(quotaService).reserveDailyResumeParse(USER_ID);
        verify(quotaService, never()).releaseDailyResumeParse(USER_ID);
    }

    @Test
    void releasesCounterOnceOnFailureThenRollback() {
        TransactionSynchronizationManager.initSynchronization();
        when(quotaService.charge(anyLong(), any(), anyInt(), anyString(), anyString(), any(Long.class), anyString()))
                .thenThrow(new RuntimeException("db down"));

        assertThatThrownBy(() -> service.createManual(USER_ID, "简历", "a".repeat(30), false))
                .isInstanceOf(RuntimeException.class);
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(synchronization ->
                        synchronization.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

        verify(quotaService, times(1)).releaseDailyResumeParse(USER_ID);
    }
}
