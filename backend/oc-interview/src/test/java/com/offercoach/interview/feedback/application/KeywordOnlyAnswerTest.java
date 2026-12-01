package com.offercoach.interview.feedback.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class KeywordOnlyAnswerTest {

    @Test
    void recognizesTermsWithoutConfusingThemWithShortEvidence() {
        assertThat(KeywordOnlyAnswer.matches("缓存一致性、主从切换、故障恢复、这些词都很重要。")).isTrue();
        assertThat(KeywordOnlyAnswer.matches("Provenance, transfer records, escalation, secure and identify"))
                .isTrue();
        assertThat(KeywordOnlyAnswer.matches("まず棚に隔離し、記録を照合して、担当者へ連絡しました。")).isFalse();
        assertThat(KeywordOnlyAnswer.matches(
                        "Store the item, compare the log with the register, flag the discrepancy."))
                .isFalse();
        assertThat(KeywordOnlyAnswer.matches("Lock the record, log the conflict, notify the owner."))
                .isFalse();
        assertThat(KeywordOnlyAnswer.matches("核对身份、记录异常、汇报主管。")).isFalse();
        assertThat(KeywordOnlyAnswer.matches("先分时比较客流和处理时间，挑两家店增开扫码台，对照等待分钟数和离队比例。"))
                .isFalse();
        assertThat(KeywordOnlyAnswer.matches("先核对患者身份和药物剂量，再记录异常，必要时暂停给药。")).isFalse();
    }
}
