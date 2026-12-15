package com.offercoach.interview.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.offercoach.ai.AiProperties;
import com.offercoach.common.time.BusinessDate;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 日 token 预算按业务时区（Asia/Shanghai）零点切日，与额度/每日上限口径一致。
 */
class AiBudgetGuardTest {

    @Test
    void budgetWindowStartsAtBusinessDayMidnight() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        AiProperties properties = new AiProperties();
        properties.setDailyTokenBudget(1000);
        when(jdbcTemplate.queryForObject(
                        anyString(), eq(Long.class), org.mockito.ArgumentMatchers.any(OffsetDateTime.class)))
                .thenReturn(10L);
        AiBudgetGuard guard = new AiBudgetGuard(jdbcTemplate, properties);

        assertThat(guard.exhausted()).isFalse();

        ArgumentCaptor<OffsetDateTime> cutoffCaptor = ArgumentCaptor.forClass(OffsetDateTime.class);
        verify(jdbcTemplate).queryForObject(anyString(), eq(Long.class), cutoffCaptor.capture());
        OffsetDateTime cutoff = cutoffCaptor.getValue();
        assertThat(cutoff.atZoneSameInstant(BusinessDate.ZONE).toLocalDate()).isEqualTo(BusinessDate.today());
        assertThat(cutoff.atZoneSameInstant(BusinessDate.ZONE).toLocalTime().toSecondOfDay())
                .isZero();
    }
}
