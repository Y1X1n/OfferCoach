package com.offercoach.pay.service.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.offercoach.pay.service.application.port.PaymentOrderRepository;
import com.offercoach.pay.service.application.port.PaymentRefundRepository;
import com.offercoach.pay.service.channel.ChannelRegistry;
import com.offercoach.pay.service.channel.PaymentChannel;
import com.offercoach.pay.service.config.PayOpsProperties;
import com.offercoach.pay.service.domain.ChannelCode;
import com.offercoach.pay.service.domain.OrderStatus;
import com.offercoach.pay.service.domain.PaymentExceptionKind;
import com.offercoach.pay.service.domain.PaymentOrder;
import com.offercoach.pay.service.domain.PaymentRefund;
import com.offercoach.pay.service.domain.RefundStatus;
import com.offercoach.pay.service.error.PayErrorKind;
import com.offercoach.pay.service.error.PayException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 关单竞态：只有「渠道确认未支付 + 关单成功」才能把订单置为 CLOSED。
 *
 * <p>渠道不可用、查单失败、金额不符、关单未确认时都必须保留待支付，超过宽限期才置 FAILED 并入队。</p>
 */
class PaymentSweeperTest {

    private PaymentOrderRepository orderRepository;
    private PaymentRefundRepository refundRepository;
    private ChannelRegistry registry;
    private EntitlementNotifier notifier;
    private PaymentExceptionRecorder exceptions;
    private PaymentChannel channel;
    private PaymentSweeper sweeper;

    @BeforeEach
    void setUp() {
        orderRepository = mock(PaymentOrderRepository.class);
        refundRepository = mock(PaymentRefundRepository.class);
        registry = mock(ChannelRegistry.class);
        notifier = mock(EntitlementNotifier.class);
        exceptions = mock(PaymentExceptionRecorder.class);
        channel = mock(PaymentChannel.class);
        when(registry.find(ChannelCode.WECHAT)).thenReturn(channel);
        when(channel.available()).thenReturn(true);
        sweeper = new PaymentSweeper(
                orderRepository, refundRepository, registry, notifier, exceptions, new PayOpsProperties());
    }

    @Test
    void closesOnlyWhenChannelConfirmsUnpaidAndCloseSucceeds() {
        PaymentOrder order = order(Instant.now().minus(1, ChronoUnit.MINUTES));
        when(orderRepository.findExpired(100)).thenReturn(List.of(order));
        when(channel.query(order)).thenReturn(new PaymentChannel.ChannelOrderState(false, null, null, "NOTPAY", null));
        when(channel.close(order)).thenReturn(true);

        sweeper.sweep();

        verify(orderRepository).markClosed("OC-TEST");
        verify(orderRepository, never()).markFailed(anyString());
    }

    @Test
    void keepsOrderWhenCloseNotConfirmed() {
        PaymentOrder order = order(Instant.now().minus(1, ChronoUnit.MINUTES));
        when(orderRepository.findExpired(100)).thenReturn(List.of(order));
        when(channel.query(order)).thenReturn(new PaymentChannel.ChannelOrderState(false, null, null, "NOTPAY", null));
        when(channel.close(order)).thenReturn(false);

        sweeper.sweep();

        verify(orderRepository, never()).markClosed(anyString());
        verify(orderRepository, never()).markFailed(anyString());
        verify(exceptions, never()).record(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void keepsOrderWhenChannelQueryFails() {
        PaymentOrder order = order(Instant.now().minus(1, ChronoUnit.MINUTES));
        when(orderRepository.findExpired(100)).thenReturn(List.of(order));
        when(channel.query(order)).thenThrow(new PayException(PayErrorKind.UPSTREAM_FAILED, "超时"));

        sweeper.sweep();

        verify(channel, never()).close(any());
        verify(orderRepository, never()).markClosed(anyString());
    }

    @Test
    void marksFailedOnlyAfterGraceWhenCloseStillUnconfirmed() {
        PaymentOrder order = order(Instant.now().minus(25, ChronoUnit.HOURS));
        when(orderRepository.findExpired(100)).thenReturn(List.of(order));
        when(channel.query(order)).thenReturn(new PaymentChannel.ChannelOrderState(false, null, null, "NOTPAY", null));
        when(channel.close(order)).thenReturn(false);
        when(orderRepository.markFailed("OC-TEST")).thenReturn(true);

        sweeper.sweep();

        verify(orderRepository).markFailed("OC-TEST");
        verify(exceptions)
                .record(
                        eq("OC-TEST"),
                        eq(1L),
                        eq(PaymentExceptionKind.CLOSE_UNCERTAIN),
                        anyString(),
                        eq(3900),
                        eq(ChannelCode.WECHAT),
                        any());
    }

    @Test
    void marksPaidWhenReconcileFindsPaidOrder() {
        PaymentOrder order = order(Instant.now().minus(1, ChronoUnit.MINUTES));
        when(orderRepository.findExpired(100)).thenReturn(List.of(order));
        when(channel.query(order))
                .thenReturn(new PaymentChannel.ChannelOrderState(true, "WX-1", Instant.now(), "SUCCESS", 3900));
        when(orderRepository.markPaid(eq("OC-TEST"), eq("WX-1"), any())).thenReturn(true);
        when(orderRepository.findByOrderNo("OC-TEST")).thenReturn(java.util.Optional.of(order));

        sweeper.sweep();

        verify(notifier).notify(order);
        verify(orderRepository, never()).markClosed(anyString());
    }

    @Test
    void refusesToCloseWhenChannelAmountDiffers() {
        PaymentOrder order = order(Instant.now().minus(1, ChronoUnit.MINUTES));
        when(orderRepository.findExpired(100)).thenReturn(List.of(order));
        when(channel.query(order))
                .thenReturn(new PaymentChannel.ChannelOrderState(true, "WX-1", Instant.now(), "SUCCESS", 1));

        sweeper.sweep();

        verify(orderRepository, never()).markPaid(anyString(), anyString(), any());
        verify(channel, never()).close(any());
        verify(exceptions)
                .record(
                        eq("OC-TEST"),
                        eq(1L),
                        eq(PaymentExceptionKind.AMOUNT_MISMATCH),
                        anyString(),
                        eq(1),
                        eq(ChannelCode.WECHAT),
                        eq("WX-1"));
    }

    /**
     * 渠道说"已支付"但没返回金额：不能默认金额一致，更不能补记已支付并发额度。
     */
    @Test
    void keepsOrderWhenChannelOmitsAmount() {
        PaymentOrder order = order(Instant.now().minus(1, ChronoUnit.MINUTES));
        when(orderRepository.findExpired(100)).thenReturn(List.of(order));
        when(channel.query(order))
                .thenReturn(new PaymentChannel.ChannelOrderState(true, "WX-1", Instant.now(), "SUCCESS", null));

        sweeper.sweep();

        verify(orderRepository, never()).markPaid(anyString(), anyString(), any());
        verify(notifier, never()).notify(any());
        verify(exceptions)
                .record(
                        eq("OC-TEST"),
                        eq(1L),
                        eq(PaymentExceptionKind.PAID_UNVERIFIED),
                        anyString(),
                        isNull(),
                        eq(ChannelCode.WECHAT),
                        eq("WX-1"));
    }

    /**
     * 渠道流水号是资金到账的唯一外部凭据，缺失时不补记。
     */
    @Test
    void keepsOrderWhenChannelOmitsTransactionId() {
        PaymentOrder order = order(Instant.now().minus(1, ChronoUnit.MINUTES));
        when(orderRepository.findExpired(100)).thenReturn(List.of(order));
        when(channel.query(order))
                .thenReturn(new PaymentChannel.ChannelOrderState(true, "  ", Instant.now(), "SUCCESS", 3900));

        sweeper.sweep();

        verify(orderRepository, never()).markPaid(anyString(), anyString(), any());
        verify(notifier, never()).notify(any());
        verify(exceptions)
                .record(
                        eq("OC-TEST"),
                        eq(1L),
                        eq(PaymentExceptionKind.PAID_UNVERIFIED),
                        anyString(),
                        eq(3900),
                        eq(ChannelCode.WECHAT),
                        isNull());
    }

    @Test
    void rotatesUnconfirmedExpiredOrderToQueueTail() {
        PaymentOrder order = order(Instant.now().minus(1, ChronoUnit.MINUTES));
        when(orderRepository.findExpired(100)).thenReturn(List.of(order));
        when(channel.query(order)).thenReturn(new PaymentChannel.ChannelOrderState(false, null, null, "NOTPAY", null));
        when(channel.close(order)).thenReturn(false);

        sweeper.sweep();

        verify(orderRepository).touch("OC-TEST");
    }

    @Test
    void rotatesReconcileCandidateAfterAttempt() {
        PaymentOrder order = order(Instant.now().plus(20, ChronoUnit.MINUTES));
        when(orderRepository.findReconcileCandidates(any(), eq(100))).thenReturn(List.of(order));
        when(channel.query(order)).thenReturn(new PaymentChannel.ChannelOrderState(false, null, null, "NOTPAY", null));

        sweeper.sweep();

        verify(orderRepository).touch("OC-TEST");
    }

    @Test
    void retriesStaleCreatedRefundIdempotentlyAndFinalizesOrder() {
        PaymentOrder paid = paidOrder();
        PaymentRefund refund =
                refund("RF-1", paid.orderNo(), 3900, Instant.now().minus(5, ChronoUnit.MINUTES));
        when(refundRepository.findStaleCreated(any(), eq(100))).thenReturn(List.of(refund));
        when(orderRepository.findByOrderNo(paid.orderNo())).thenReturn(java.util.Optional.of(paid));
        when(channel.refund(paid, refund)).thenReturn(new PaymentChannel.RefundOutcome(true, "WX-RF-1", "SUCCESS", ""));
        when(refundRepository.completeSuccess("RF-1", "WX-RF-1", paid.orderNo()))
                .thenReturn(true);

        sweeper.sweep();

        verify(refundRepository).completeSuccess("RF-1", "WX-RF-1", paid.orderNo());
        verify(refundRepository, never()).failAndRelease(anyString(), any(), anyString(), anyInt());
        verify(refundRepository, never()).touch(anyString());
    }

    @Test
    void releasesReservationWhenStaleRefundRejectedByChannel() {
        PaymentOrder paid = paidOrder();
        PaymentRefund refund =
                refund("RF-2", paid.orderNo(), 3900, Instant.now().minus(5, ChronoUnit.MINUTES));
        when(refundRepository.findStaleCreated(any(), eq(100))).thenReturn(List.of(refund));
        when(orderRepository.findByOrderNo(paid.orderNo())).thenReturn(java.util.Optional.of(paid));
        when(channel.refund(paid, refund)).thenReturn(new PaymentChannel.RefundOutcome(false, null, "FAILED", "余额不足"));
        when(refundRepository.failAndRelease("RF-2", null, paid.orderNo(), 3900))
                .thenReturn(true);

        sweeper.sweep();

        verify(refundRepository).failAndRelease("RF-2", null, paid.orderNo(), 3900);
        verify(refundRepository, never()).completeSuccess(anyString(), any(), anyString());
    }

    @Test
    void touchesStaleRefundWhenReplayThrows() {
        PaymentOrder paid = paidOrder();
        PaymentRefund refund =
                refund("RF-3", paid.orderNo(), 3900, Instant.now().minus(5, ChronoUnit.MINUTES));
        when(refundRepository.findStaleCreated(any(), eq(100))).thenReturn(List.of(refund));
        when(orderRepository.findByOrderNo(paid.orderNo())).thenReturn(java.util.Optional.of(paid));
        when(channel.refund(paid, refund)).thenThrow(new PayException(PayErrorKind.UPSTREAM_FAILED, "超时"));

        sweeper.sweep();

        verify(refundRepository).touch("RF-3");
        verify(refundRepository, never()).completeSuccess(anyString(), any(), anyString());
        verify(refundRepository, never()).failAndRelease(anyString(), any(), anyString(), anyInt());
    }

    @Test
    void releasesReservationWhenChannelDefinitivelyRejectsRefund() {
        PaymentOrder paid = paidOrder();
        PaymentRefund refund =
                refund("RF-4", paid.orderNo(), 3900, Instant.now().minus(5, ChronoUnit.MINUTES));
        when(refundRepository.findStaleCreated(any(), eq(100))).thenReturn(List.of(refund));
        when(orderRepository.findByOrderNo(paid.orderNo())).thenReturn(java.util.Optional.of(paid));
        when(channel.refund(paid, refund)).thenThrow(new PayException(PayErrorKind.CHANNEL_REJECTED, "退款金额超过可退余额"));
        when(refundRepository.failAndRelease("RF-4", null, paid.orderNo(), 3900))
                .thenReturn(true);

        sweeper.sweep();

        verify(refundRepository).failAndRelease("RF-4", null, paid.orderNo(), 3900);
        verify(refundRepository, never()).completeSuccess(anyString(), any(), anyString());
        verify(refundRepository, never()).touch("RF-4");
    }

    @Test
    void doesNotDoubleReleaseWhenAnotherActorAlreadyFinalizedRefund() {
        PaymentOrder paid = paidOrder();
        PaymentRefund refund =
                refund("RF-5", paid.orderNo(), 3900, Instant.now().minus(5, ChronoUnit.MINUTES));
        when(refundRepository.findStaleCreated(any(), eq(100))).thenReturn(List.of(refund));
        when(orderRepository.findByOrderNo(paid.orderNo())).thenReturn(java.util.Optional.of(paid));
        when(channel.refund(paid, refund)).thenReturn(new PaymentChannel.RefundOutcome(false, null, "FAILED", "余额不足"));
        when(refundRepository.failAndRelease("RF-5", null, paid.orderNo(), 3900))
                .thenReturn(false);

        sweeper.sweep();

        verify(refundRepository).failAndRelease("RF-5", null, paid.orderNo(), 3900);
        verify(refundRepository, never()).completeSuccess(anyString(), any(), anyString());
    }

    private static PaymentOrder paidOrder() {
        Instant now = Instant.now();
        return new PaymentOrder(
                1L,
                "OC-TEST",
                1L,
                "PRO",
                "专业版",
                3900,
                "CNY",
                ChannelCode.WECHAT,
                OrderStatus.PAID,
                "WX-1",
                null,
                "weixin://qr",
                "key-1",
                "NOTIFIED",
                1,
                now.plus(30, ChronoUnit.MINUTES),
                now,
                null,
                0,
                now,
                now);
    }

    private static PaymentRefund refund(String refundNo, String orderNo, int amountCents, Instant updatedAt) {
        return new PaymentRefund(
                1L,
                refundNo,
                orderNo,
                1L,
                amountCents,
                RefundStatus.CREATED,
                null,
                "重复购买",
                "r-" + refundNo,
                updatedAt,
                updatedAt);
    }

    private static PaymentOrder order(Instant expiresAt) {
        Instant now = Instant.now();
        return new PaymentOrder(
                1L,
                "OC-TEST",
                1L,
                "PRO",
                "专业版",
                3900,
                "CNY",
                ChannelCode.WECHAT,
                OrderStatus.CREATED,
                null,
                null,
                "weixin://qr",
                "key-1",
                "PENDING",
                0,
                expiresAt,
                null,
                null,
                0,
                now,
                now);
    }
}
