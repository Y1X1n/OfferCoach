package com.offercoach.interview.report.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * 改进计划文案按岗位类型（技术/非技术）切换：非技术岗不能出现「缓存一致性 / 系统设计」这类工程术语，
 * 也不能写死医疗护理措辞；技术岗保留工程化建议。
 */
class ReportServicePlanTest {

    @Test
    void technicalRoleUsesEngineeringWording() {
        assertThat(ReportService.actionOf("depth", true)).contains("缓存一致性");
        assertThat(ReportService.resourceOf("depth", true)).contains("系统设计");
    }

    @Test
    void nonTechnicalRoleUsesRoleNeutralWording() {
        String depthAction = ReportService.actionOf("depth", false);
        assertThat(depthAction).contains("判断依据");
        assertThat(depthAction).doesNotContain("缓存", "一致性", "系统设计");

        String depthResource = ReportService.resourceOf("depth", false);
        assertThat(depthResource).contains("岗位案例库");
        assertThat(depthResource).doesNotContain("系统设计");
    }

    @Test
    void nonTechnicalContentActionIsNotHardcodedToNursing() {
        String contentAction = ReportService.actionOf("content", false);
        assertThat(contentAction).contains("STAR");
        assertThat(contentAction).doesNotContain("护理", "临床");
        assertThat(ReportService.actionOf("content", true)).isEqualTo(contentAction);
    }
}
