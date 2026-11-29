package com.offercoach.interview.api.dto.interview;

/**
 * 评分状态：SCORING 生成中、READY 可查询、FAILED 评分失败、REJECTED 回答被拒绝。
 */
public record FeedbackStatusResponse(String status) {}
