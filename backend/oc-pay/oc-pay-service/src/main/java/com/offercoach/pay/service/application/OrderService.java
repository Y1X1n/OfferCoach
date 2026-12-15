package com.offercoach.pay.service.application;

import com.offercoach.pay.api.PayDtos;
import com.offercoach.pay.service.application.port.PaymentOrderRepository;
import com.offercoach.pay.service.application.port.PaymentRefundRepository;
import com.offercoach.pay.service.channel.ChannelRegistry;
import com.offercoach.pay.service.channel.PaymentChannel;
import com.offercoach.pay.service.config.PayOpsProperties;
import com.offercoach.pay.service.domain.ChannelCode;
import com.offercoach.pay.service.domain.OrderStatus;
import com.offercoach.pay.service.domain.PaymentOrder;
import com.offercoach.pay.service.domain.PaymentRefund;
import com.offercoach.pay.service.domain.RefundStatus;
import com.offercoach.pay.service.error.PayErrorKind;
import com.offercoach.pay.service.error.PayException;
import com.offercoach.pay.service.support.OrderNumbers;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * 订单用例：创建、查询、关闭、退款与本地模拟确认。
 *
 * <p>渠道调用（下单 / 关单 / 退款）不放在事务内；幂等键保证重复创建与重复退款安全。</p>
 */
@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);
    private static final String NOTIFY_PENDING = "PENDING";
    private static final int MAX_IDEMPOTENCY_KEY = 128;

    private final PaymentOrderRepository orderRepository;
    private final PaymentRefundRepository refundRepository;
    private final ChannelRegistry registry;
    private final PaymentReservationService reservationService;
    private final EntitlementNotifier notifier;
    private final PayOpsProperties ops;

    public OrderService(
            PaymentOrderRepository orderRepository,
            PaymentRefundRepository refundRepository,
            ChannelRegistry registry,
            PaymentReservationService reservationService,
            EntitlementNotifier notifier,
            PayOpsProperties ops) {
        this.orderRepository = orderRepository;
        this.refundRepository = refundRepository;
        this.registry = registry;
        this.reservationService = reservationService;
        this.notifier = notifier;
        this.ops = ops;
    }

    /**
     * 创建订单并完成渠道下单；同一幂等键重复调用返回首次订单。
     */
    public PayDtos.OrderView createOrder(PayDtos.CreateOrderRequest request) {
        validateCreate(request);
        ChannelCode channelCode = ChannelCode.fromCode(request.channel());
        if (channelCode == null) {
            throw new PayException(PayErrorKind.VALIDATION_FAILED, "不支持的支付渠道");
        }
        PaymentOrder existing = orderRepository
                .findByUserIdempotency(
                        request.userId(), request.idempotencyKey().strip())
                .orElse(null);
        if (existing != null) {
            return OrderViews.of(existing);
        }
        PaymentChannel channel = registry.require(channelCode);
        if (!channel.available()) {
            throw new PayException(PayErrorKind.NOT_CONFIGURED, "支付渠道未启用：" + channelCode.code());
        }
        Instant now = Instant.now();
        PaymentOrder order = new PaymentOrder(
                0L,
                OrderNumbers.orderNo(),
                request.userId(),
                request.planCode().strip(),
                subject(request),
                request.amountCents(),
                currency(request),
                channelCode,
                OrderStatus.CREATED,
                null,
                null,
                null,
                request.idempotencyKey().strip(),
                NOTIFY_PENDING,
                0,
                now.plus(ops.getOrderExpireMinutes(), ChronoUnit.MINUTES),
                null,
                null,
                0,
                now,
                now);
        try {
            orderRepository.insert(order);
        } catch (DuplicateKeyException exception) {
            PaymentOrder concurrent = orderRepository
                    .findByUserIdempotency(request.userId(), order.idempotencyKey())
                    .orElseThrow(() -> new PayException(PayErrorKind.STATE_CONFLICT, "下单冲突，请重试"));
            return OrderViews.of(concurrent);
        }
        try {
            PaymentChannel.Prepay prepay = channel.prepay(order, request.clientIp());
            orderRepository.attachPrepay(order.orderNo(), prepay.codeUrl(), prepay.prepayId());
        } catch (PayException exception) {
            orderRepository.markFailed(order.orderNo());
            throw exception;
        } catch (RuntimeException exception) {
            orderRepository.markFailed(order.orderNo());
            throw new PayException(PayErrorKind.UPSTREAM_FAILED, "渠道下单失败", exception);
        }
        return OrderViews.of(orderRepository.findByOrderNo(order.orderNo()).orElse(order));
    }

    /**
     * 查询订单；非本人订单按不存在处理，纯读不改状态（过期关闭与支付对账由扫描任务完成）。
     */
    public PayDtos.OrderView getOrder(long userId, String orderNo) {
        return OrderViews.of(loadOwned(userId, orderNo));
    }

    /**
     * 关闭待支付订单；渠道关单未确认时保持待支付并报错，避免本地已关单但渠道仍可支付。
     */
    public PayDtos.OrderView closeOrder(long userId, String orderNo) {
        PaymentOrder order = loadOwned(userId, orderNo);
        if (order.status() == OrderStatus.CREATED) {
            PaymentChannel channel = registry.find(order.channel());
            if (channel != null && !channel.close(order)) {
                throw new PayException(PayErrorKind.STATE_CONFLICT, "渠道关单未确认，订单仍可支付，请稍后重试");
            }
            orderRepository.markClosed(orderNo);
            order = orderRepository.findByOrderNo(orderNo).orElse(order);
        }
        return OrderViews.of(order);
    }

    /**
     * 退款；预占在事务内完成，渠道调用在事务外。
     *
     * <p>已预占但未完成的退款（如进程中断）在重试时以同一 {@code out_refund_no} 幂等重发；
     * 渠道失败归还预占金额。</p>
     */
    public PayDtos.RefundView refund(long userId, String orderNo, PayDtos.RefundRequest request) {
        PaymentReservationService.Reservation reservation = reservationService.reserveRefund(userId, orderNo, request);
        PaymentRefund refund = reservation.refund();
        if (refund.status() == RefundStatus.CREATED) {
            PaymentChannel channel = registry.require(reservation.order().channel());
            PaymentChannel.RefundOutcome outcome;
            try {
                outcome = channel.refund(reservation.order(), refund);
            } catch (PayException exception) {
                // 保持 CREATED 与预占金额：同一 refundNo 幂等重发由扫描任务收敛，避免重复退款。
                log.warn("退款渠道调用失败，保留待重试：refundNo={} reason={}", refund.refundNo(), exception.getMessage());
                throw exception;
            } catch (RuntimeException exception) {
                log.warn(
                        "退款渠道调用异常，保留待重试：refundNo={} reason={}",
                        refund.refundNo(),
                        exception.getClass().getSimpleName());
                throw new PayException(PayErrorKind.UPSTREAM_FAILED, "退款渠道调用失败", exception);
            }
            if (outcome.success()) {
                boolean completed =
                        refundRepository.completeSuccess(refund.refundNo(), outcome.channelRefundId(), orderNo);
                if (!completed) {
                    // 未抢占到 SUCCESS 终态：重读确认结果（可能已被并发路径置 FAILED）。
                    PaymentRefund latest = refundRepository
                            .findByOrderIdempotency(orderNo, request.idempotencyKey())
                            .orElse(refund);
                    if (latest.status() != RefundStatus.SUCCESS) {
                        throw new PayException(PayErrorKind.UPSTREAM_FAILED, "退款状态并发冲突，请重试");
                    }
                }
            } else {
                boolean released = refundRepository.failAndRelease(
                        refund.refundNo(), outcome.channelRefundId(), orderNo, refund.amountCents());
                if (released) {
                    throw new PayException(PayErrorKind.UPSTREAM_FAILED, "退款失败：" + outcome.message());
                }
                // 未抢占到 FAILED 终态：可能已被并发路径置 SUCCESS，重读后退回真实状态。
                PaymentRefund latest = refundRepository
                        .findByOrderIdempotency(orderNo, request.idempotencyKey())
                        .orElse(refund);
                if (latest.status() != RefundStatus.SUCCESS) {
                    throw new PayException(PayErrorKind.UPSTREAM_FAILED, "退款失败：" + outcome.message());
                }
            }
            refund = refundRepository
                    .findByOrderIdempotency(orderNo, request.idempotencyKey())
                    .orElse(refund);
        }
        return new PayDtos.RefundView(
                refund.refundNo(),
                orderNo,
                refund.amountCents(),
                refund.status().name(),
                refund.channelRefundId(),
                refund.createdAt());
    }

    /**
     * 本地模拟渠道确认支付；仅模拟订单可确认，真实订单不受影响。
     */
    public PayDtos.OrderView confirmMockPayment(String orderNo) {
        PaymentOrder order = orderRepository
                .findByOrderNo(orderNo)
                .orElseThrow(() -> new PayException(PayErrorKind.NOT_FOUND, "订单不存在"));
        if (order.channel() != ChannelCode.MOCK) {
            throw new PayException(PayErrorKind.STATE_CONFLICT, "非模拟订单不可本地确认");
        }
        if (order.status() == OrderStatus.CREATED) {
            boolean transitioned = orderRepository.markPaid(orderNo, "MOCK-" + orderNo, Instant.now());
            if (transitioned) {
                orderRepository.findByOrderNo(orderNo).ifPresent(notifier::notify);
            }
        }
        return OrderViews.of(orderRepository.findByOrderNo(orderNo).orElse(order));
    }

    private PaymentOrder loadOwned(long userId, String orderNo) {
        PaymentOrder order = orderRepository
                .findByOrderNo(orderNo)
                .orElseThrow(() -> new PayException(PayErrorKind.NOT_FOUND, "订单不存在"));
        if (userId > 0 && order.userId() != userId) {
            throw new PayException(PayErrorKind.NOT_FOUND, "订单不存在");
        }
        return order;
    }

    private static void validateCreate(PayDtos.CreateOrderRequest request) {
        if (request.userId() <= 0) {
            throw new PayException(PayErrorKind.VALIDATION_FAILED, "缺少用户标识");
        }
        if (request.planCode() == null || request.planCode().isBlank()) {
            throw new PayException(PayErrorKind.VALIDATION_FAILED, "缺少套餐编码");
        }
        if (request.amountCents() <= 0) {
            throw new PayException(PayErrorKind.VALIDATION_FAILED, "订单金额必须大于 0");
        }
        if (request.idempotencyKey() == null || request.idempotencyKey().isBlank()) {
            throw new PayException(PayErrorKind.VALIDATION_FAILED, "缺少幂等键");
        }
        if (request.idempotencyKey().strip().length() > MAX_IDEMPOTENCY_KEY) {
            throw new PayException(PayErrorKind.VALIDATION_FAILED, "幂等键过长");
        }
    }

    private static String subject(PayDtos.CreateOrderRequest request) {
        return request.subject() == null || request.subject().isBlank() ? "OfferCoach 套餐" : request.subject();
    }

    private static String currency(PayDtos.CreateOrderRequest request) {
        return request.currency() == null || request.currency().isBlank()
                ? "CNY"
                : request.currency().strip().toUpperCase();
    }
}
