package com.offercoach.interview.config;

import java.time.Duration;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 面试与文件存储配置，前缀 oc.interview / oc.storage。
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "oc.interview")
public class InterviewProperties {

    private int minAnswerLength = 10;

    private int maxAnswerLength = 4000;

    private Duration sessionIdleAbandon = Duration.ofHours(24);

    private int reportMaxAttempts = 3;

    /** 语音作答音频保留天数（定时清理，0 表示不自动删除）。 */
    private int voiceRetentionDays = 7;

    /** JD 场景配置。 */
    private final Jd jd = new Jd();

    /** 出题配置。 */
    private final Question question = new Question();

    @Getter
    @Setter
    public static class Jd {

        /** 每用户每日 AI 调用上限（结构化与匹配共用，0 表示不限）。 */
        private int aiDailyLimit = 20;
    }

    @Getter
    @Setter
    public static class Question {

        /**
         * 非技术岗出题是否联网检索。关闭后只依据 JD 与简历生成，并明确标记未检索，
         * 便于在不允许外发的部署里快速停用。
         */
        private boolean searchGroundingEnabled = true;

        /** 每场面试最多发起的检索词数量。 */
        private int searchMaxQueries = 2;

        /** 每个检索词取回的结果数。 */
        private int searchResultsPerQuery = 6;

        /** 注入提示词的检索资料总字数上限。 */
        private int searchMaxEvidenceChars = 3600;

        /** 检索结果缓存小时数，0 表示不缓存。 */
        private int searchCacheHours = 24;
    }
}
