package com.offercoach.pay.service.application;

import com.offercoach.pay.service.application.port.PaymentOrderRepository;
import com.offercoach.pay.service.application.port.PaymentRefundRepository;
import com.offercoach.pay.service.channel.ChannelRegistry;
import com.offercoach.pay.service.channel.PaymentChannel;
import com.offercoach.pay.service.config.PayOpsProperties;
import com.offercoach.pay.service.domain.OrderStatus;
import com.offercoach.pay.service.domain.PaymentExceptionKind;
import com.offercoach.pay.service.domain.PaymentOrder;
import com.offercoach.pay.service.domain.PaymentRefund;
import com.offercoach.pay.service.error.PayErrorKind;
import com.offercoach.pay.service.error.PayException;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 支付兜底扫描：关闭过期订单、对账遗漏回调、重试额度发放通知、收敛超时未完成的退款。
 *
 * <p>回调是主路径；本任务是安全网，保证「渠道已支付但本地未置位」「已支付但额度未发放」「退款预占后渠道中断」最终一致。</p>
 *
 * <p>关单是保守的：只有渠道明确返回未支付、且关单被渠道确认后才把本地订单置为 CLOSED。
 * 渠道不可用或关单未确认时保留待支付状态继续重试，超过宽限期仍无法确认则置 FAILED 并进入人工队列，
 * 避免「用户事后支付成功但本地已关单」造成资金损失。</p>
 */
@Component
public class PaymentSweeper {

    private static final Logger log = LoggerFactory.getLogger(PaymentSweeper.class);
    private static final int BATCH = 100;
    private static final Duration RECONCILE_COOLDOWN = Duration.ofSeconds(30);
    /** 退款单超过该时长仍为 CREATED 视为渠道中断/异常，按原 refundNo 幂等重发。 */
    private static final Duration REFUND_RETRY_AFTER = Duration.ofMinutes(2);

    private final PaymentOrderRepository orderRepository;
    private final PaymentRefundRepository refundRepository;
    private final ChannelRegistry registry;
    private final EntitlementNotifier notifier;
    private final PaymentExceptionRecorder exceptions;
    private final PayOpsProperties ops;

    @Autowired
    public PaymentSweeper(
            PaymentOrderRepository orderRepository,
            PaymentRefundRepository refundRepository,
            ChannelRegistry registry,
            EntitlementNotifier notifier,
            PaymentExceptionRecorder exceptions,
            PayOpsProperties ops) {
        this.orderRepository = orderRepository;
        this.refundRepository = refundRepository;
        this.registry = registry;
        this.notifier = notifier;
        this.exceptions = exceptions;
        this.ops = ops;
    }

    @Scheduled(cron = "${oc.pay.ops.sweep-cron:0 */3 * * * *}")
    public void sweep() {
        closeExpiredOrders();
        reconcileMissedPayments();
        retryPendingNotify();
        retryStaleRefunds();
    }

    /**
     * 过期订单：先查渠道，确已支付则补记；确认未支付且关单成功才关闭，其余一律保留等待重试。
     * 未能收敛的订单 touch updated_at 排到队尾，避免长期占据 LIMIT 队首阻塞其它订单。
     */
    private void closeExpiredOrders() {
        for (PaymentOrder order : orderRepository.findExpired(BATCH)) {
            try {
                CloseDecision decision = reconcile(order);
                if (decision == CloseDecision.PAID) {
                    continue;
                }
                if (decision == CloseDecision.UNKNOWN) {
                    handleUncertainClose(order);
                    touchQuietly(order.orderNo());
                    continue;
                }
                PaymentChannel channel = registry.find(order.channel());
                if (channel == null) {
                    handleUncertainClose(order);
                    touchQuietly(order.orderNo());
                    continue;
                }
                if (channel.close(order)) {
                    if (!orderRepository.markClosed(order.orderNo())) {
                        touchQuietly(order.orderNo());
                    }
                } else {
                    handleUncertainClose(order);
                    touchQuietly(order.orderNo());
                }
            } catch (RuntimeException exception) {
                log.warn("过期订单处理失败：orderNo={} reason={}", order.orderNo(), exception.getMessage());
                touchQuietly(order.orderNo());
            }
        }
    }

    /**
     * 回调遗漏对账：仍待支付但已过冷却期的订单主动查询渠道；每轮尝试后刷新 updated_at 实现轮转。
     */
    private void reconcileMissedPayments() {
        Instant createdBefore = Instant.now().minus(RECONCILE_COOLDOWN);
        for (PaymentOrder order : orderRepository.findReconcileCandidates(createdBefore, BATCH)) {
            try {
                CloseDecision decision = reconcile(order);
                if (decision != CloseDecision.PAID) {
                    touchQuietly(order.orderNo());
                }
            } catch (RuntimeException exception) {
                log.warn("订单对账失败：orderNo={} reason={}", order.orderNo(), exception.getMessage());
                touchQuietly(order.orderNo());
            }
        }
    }

    /**
     * 已支付但额度未发放的订单重试下发。
     */
    private void retryPendingNotify() {
        for (PaymentOrder order : orderRepository.findPendingNotify(ops.getNotifyMaxAttempts(), BATCH)) {
            try {
                notifier.notify(order);
            } catch (RuntimeException exception) {
                log.warn("额度发放重试失败：orderNo={} reason={}", order.orderNo(), exception.getMessage());
            }
        }
    }

    /**
     * 超时 CREATED 退款收敛：渠道中断/异常后按原 refundNo 幂等重发（渠道侧幂等键即 out_refund_no），
     * 成功则置 SUCCESS 并结算订单，明确失败/确定性拒绝则置 FAILED 并归还预占；
     * 只有可重试的上游/网络异常才刷新 updated_at 等待下轮。
     */
    private void retryStaleRefunds() {
        Instant updatedBefore = Instant.now().minus(REFUND_RETRY_AFTER);
        for (PaymentRefund refund : refundRepository.findStaleCreated(updatedBefore, BATCH)) {
            try {
                PaymentOrder order =
                        orderRepository.findByOrderNo(refund.orderNo()).orElse(null);
                if (order == null || (order.status() != OrderStatus.PAID && order.status() != OrderStatus.REFUNDED)) {
                    log.warn("退款对应订单不存在或状态异常，跳过：refundNo={} orderNo={}", refund.refundNo(), refund.orderNo());
                    refundRepository.touch(refund.refundNo());
                    continue;
                }
                PaymentChannel channel = registry.find(order.channel());
                if (channel == null || !channel.available()) {
                    refundRepository.touch(refund.refundNo());
                    continue;
                }
                PaymentChannel.RefundOutcome outcome = channel.refund(order, refund);
                if (outcome.success()) {
                    if (refundRepository.completeSuccess(
                            refund.refundNo(), outcome.channelRefundId(), order.orderNo())) {
                        log.info("超时退款重发成功：refundNo={} orderNo={}", refund.refundNo(), order.orderNo());
                    }
                } else if (refundRepository.failAndRelease(
                        refund.refundNo(), outcome.channelRefundId(), order.orderNo(), refund.amountCents())) {
                    log.warn("超时退款重发被渠道拒绝，已置失败并归还预占：refundNo={} message={}", refund.refundNo(), outcome.message());
                }
            } catch (PayException exception) {
                if (exception.kind() == PayErrorKind.CHANNEL_REJECTED) {
                    failStaleRefund(refund, exception.getMessage());
                } else {
                    log.warn("超时退款重发失败，等待下轮：refundNo={} reason={}", refund.refundNo(), exception.getMessage());
                    touchRefundQuietly(refund.refundNo());
                }
            } catch (RuntimeException exception) {
                log.warn("超时退款重发失败，等待下轮：refundNo={} reason={}", refund.refundNo(), exception.getMessage());
                touchRefundQuietly(refund.refundNo());
            }
        }
    }

    /**
     * 渠道确定性拒绝（参数/业务码错误）：退款不可能成功，落 FAILED 并在同一事务内归还预占；
     * 若另一路已先完成收敛（failAndRelease 返回 false）则静默跳过，避免重复归还。
     */
    private void failStaleRefund(PaymentRefund refund, String reason) {
        try {
            if (refundRepository.failAndRelease(refund.refundNo(), null, refund.orderNo(), refund.amountCents())) {
                log.warn("超时退款被渠道明确拒绝，已置失败并归还预占：refundNo={} reason={}", refund.refundNo(), reason);
            }
        } catch (RuntimeException exception) {
            log.warn("超时退款置失败异常，等待下轮：refundNo={} reason={}", refund.refundNo(), exception.getMessage());
            touchRefundQuietly(refund.refundNo());
        }
    }

    private void touchQuietly(String orderNo) {
        try {
            orderRepository.touch(orderNo);
        } catch (RuntimeException exception) {
            log.warn("订单队列轮转刷新失败：orderNo={} reason={}", orderNo, exception.getMessage());
        }
    }

    private void touchRefundQuietly(String refundNo) {
        try {
            refundRepository.touch(refundNo);
        } catch (RuntimeException exception) {
            log.warn("退款队列轮转刷新失败：refundNo={} reason={}", refundNo, exception.getMessage());
        }
    }

    /**
     * 查询渠道并对已支付订单就地补记；返回调用方是否可以安全关闭本地订单。
     *
     * <p>不限制订单是否过期：过期订单在关闭前先对账，避免误关已支付订单。</p>
     */
    private CloseDecision reconcile(PaymentOrder order) {
        if (order.status() != OrderStatus.CREATED) {
            return CloseDecision.PAID;
        }
        PaymentChannel channel = registry.find(order.channel());
        if (channel == null || !channel.available()) {
            return CloseDecision.UNKNOWN;
        }
        PaymentChannel.ChannelOrderState state;
        try {
            state = channel.query(order);
        } catch (RuntimeException exception) {
            log.warn("渠道查单失败，保留待支付等待下轮：orderNo={} reason={}", order.orderNo(), exception.getMessage());
            return CloseDecision.UNKNOWN;
        }
        if (!state.paid()) {
            return CloseDecision.UNPAID;
        }
        // 金额必须可与订单比对：渠道没返回金额时不能默认"一致"。
        // 否则一条只带 trade_state=SUCCESS 的残缺响应（或伪造响应）就能把订单置为已支付并发额度。
        // 回调路径（NotifyService）是同样的要求，两条路径不能一个严一个松。
        if (state.amountCents() == null) {
            exceptions.record(
                    order.orderNo(),
                    order.userId(),
                    PaymentExceptionKind.PAID_UNVERIFIED,
                    "渠道已支付但未返回金额，无法核对",
                    null,
                    order.channel(),
                    state.providerTxnId());
            return CloseDecision.UNKNOWN;
        }
        if (state.amountCents() != order.amountCents()) {
            exceptions.record(
                    order.orderNo(),
                    order.userId(),
                    PaymentExceptionKind.AMOUNT_MISMATCH,
                    "渠道已支付但金额不符：渠道=" + state.amountCents() + " 订单=" + order.amountCents(),
                    state.amountCents(),
                    order.channel(),
                    state.providerTxnId());
            return CloseDecision.UNKNOWN;
        }
        // 渠道流水号是"这笔钱确实到账"的唯一外部凭据，缺失时同样不补记。
        if (state.providerTxnId() == null || state.providerTxnId().isBlank()) {
            exceptions.record(
                    order.orderNo(),
                    order.userId(),
                    PaymentExceptionKind.PAID_UNVERIFIED,
                    "渠道已支付但未返回流水号，无法核对",
                    state.amountCents(),
                    order.channel(),
                    null);
            return CloseDecision.UNKNOWN;
        }
        Instant paidAt = state.paidAt() == null ? Instant.now() : state.paidAt();
        boolean transitioned = orderRepository.markPaid(order.orderNo(), state.providerTxnId(), paidAt);
        if (transitioned) {
            log.info("订单对账补记已支付：orderNo={}", order.orderNo());
            orderRepository.findByOrderNo(order.orderNo()).ifPresent(notifier::notify);
        }
        return CloseDecision.PAID;
    }

    /**
     * 无法确认关单：宽限期内保留待支付继续重试，超过宽限期置 FAILED 并进入人工队列。
     */
    private void handleUncertainClose(PaymentOrder order) {
        Instant graceEnd =
                order.expiresAt() == null ? Instant.now() : order.expiresAt().plus(ops.getCloseGrace());
        if (Instant.now().isBefore(graceEnd)) {
            log.warn("渠道不可用或关单未确认，订单保留待支付等待下轮：orderNo={} channel={}", order.orderNo(), order.channel());
            return;
        }
        if (orderRepository.markFailed(order.orderNo())) {
            exceptions.record(
                    order.orderNo(),
                    order.userId(),
                    PaymentExceptionKind.CLOSE_UNCERTAIN,
                    "订单过期且超过宽限期仍无法确认渠道关单，已置 FAILED",
                    order.amountCents(),
                    order.channel(),
                    order.providerTxnId());
        }
    }

    /**
     * 对账结论：只有在 CONFIRM_UNPAID 时调用方才可以关闭本地订单。
     */
    private enum CloseDecision {
        /** 已支付（含本次补记），无需关闭。 */
        PAID,
        /** 渠道明确返回未支付，可以关单。 */
        UNPAID,
        /** 渠道不可用、查单失败或金额不符，禁止关闭。 */
        UNKNOWN
    }
}
