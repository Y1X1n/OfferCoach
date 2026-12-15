package com.offercoach.pay.service.application.port;

import com.offercoach.pay.service.domain.PaymentRefund;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 退款仓储端口。
 */
public interface PaymentRefundRepository {

    Optional<PaymentRefund> findByOrderIdempotency(String orderNo, String idempotencyKey);

    /**
     * 幂等插入退款单；返回 true 表示本次新建，false 表示幂等键已存在（不抛异常）。
     */
    boolean insertIfAbsent(PaymentRefund refund);

    /**
     * 在同一事务内把 CREATED 退款收敛为 SUCCESS 并结算订单；仅成功抢占 CREATED→SUCCESS 的调用方返回 true。
     */
    boolean completeSuccess(String refundNo, String channelRefundId, String orderNo);

    /**
     * 在同一事务内把 CREATED 退款收敛为 FAILED 并归还预占金额；仅成功抢占 CREATED→FAILED 的调用方返回 true。
     */
    boolean failAndRelease(String refundNo, String channelRefundId, String orderNo, int amountCents);

    /**
     * 扫描任务：长时间停留在 CREATED 的退款单（渠道中断/异常后待幂等重发）。
     */
    List<PaymentRefund> findStaleCreated(Instant updatedBefore, int limit);

    /**
     * 本轮未能收敛时刷新 updated_at，让扫描队列轮转、避免队首阻塞。
     */
    void touch(String refundNo);
}
