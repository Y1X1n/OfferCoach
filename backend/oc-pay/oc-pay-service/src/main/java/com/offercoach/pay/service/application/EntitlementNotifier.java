package com.offercoach.pay.service.application;

import com.offercoach.pay.api.PayDtos;
import com.offercoach.pay.config.PayProperties;
import com.offercoach.pay.service.application.port.PaymentOrderRepository;
import com.offercoach.pay.service.config.PayOpsProperties;
import com.offercoach.pay.service.domain.OrderStatus;
import com.offercoach.pay.service.domain.PaymentExceptionKind;
import com.offercoach.pay.service.domain.PaymentOrder;
import com.offercoach.pay.service.support.SimpleHttp;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * 支付成功后向 oc-app 下发额度发放通知。
 *
 * <p>通知失败不回滚本侧支付状态（支付事实已成立），改为记录 {@code notify_status=FAILED} 并由扫描任务重试。
 * 重试次数耗尽、或被 oc-app 以 4xx 永久拒绝时置 {@code DEAD} 并写入 {@code payment_exception}：
 * 「已付款但没发额度」必须留下可追查的记录，不允许静默放弃。</p>
 */
@Component
public class EntitlementNotifier {

    private static final Logger log = LoggerFactory.getLogger(EntitlementNotifier.class);
    private static final String STATUS_NOTIFIED = "NOTIFIED";
    private static final String STATUS_FAILED = "FAILED";
    private static final String STATUS_DEAD = "DEAD";

    private final PayOpsProperties ops;
    private final PayProperties payProperties;
    private final PaymentOrderRepository orderRepository;
    private final PaymentExceptionRecorder exceptions;
    private final ObjectMapper objectMapper;
    private final SimpleHttp http;

    /**
     * 两个构造函数时必须显式标注，否则 Spring 找不到唯一候选、退回无参构造并直接启动失败。
     * 注入用这个 5 参版本（内部自建 {@link SimpleHttp}）；6 参版本留给测试注入桩。
     */
    @Autowired
    public EntitlementNotifier(
            PayOpsProperties ops,
            PayProperties payProperties,
            PaymentOrderRepository orderRepository,
            PaymentExceptionRecorder exceptions,
            ObjectMapper objectMapper) {
        this(
                ops,
                payProperties,
                orderRepository,
                exceptions,
                objectMapper,
                new SimpleHttp(payProperties.getConnectTimeout()));
    }

    EntitlementNotifier(
            PayOpsProperties ops,
            PayProperties payProperties,
            PaymentOrderRepository orderRepository,
            PaymentExceptionRecorder exceptions,
            ObjectMapper objectMapper,
            SimpleHttp http) {
        this.ops = ops;
        this.payProperties = payProperties;
        this.orderRepository = orderRepository;
        this.exceptions = exceptions;
        this.objectMapper = objectMapper;
        this.http = http;
    }

    /**
     * 下发额度发放通知；已通知、已死信或非已支付订单直接跳过。
     */
    public void notify(PaymentOrder order) {
        if (order == null
                || order.status() != OrderStatus.PAID
                || STATUS_NOTIFIED.equals(order.notifyStatus())
                || STATUS_DEAD.equals(order.notifyStatus())) {
            return;
        }
        String url = trimTrailingSlash(ops.getAppBaseUrl()) + ops.getEntitlementPath();
        PayDtos.EntitlementNotice notice = new PayDtos.EntitlementNotice(
                order.orderNo(),
                order.userId(),
                order.planCode(),
                order.amountCents(),
                order.currency(),
                order.channel() == null ? null : order.channel().code(),
                order.providerTxnId(),
                order.paidAt());
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put(payProperties.getInternalHeader(), payProperties.getInternalToken());
        headers.put("Content-Type", "application/json");
        try {
            String body = objectMapper.writeValueAsString(notice);
            HttpResponse<String> response = http.send("POST", url, headers, body, ops.getNotifyTimeout());
            int status = response.statusCode();
            if (status / 100 == 2) {
                if (orderRepository.updateNotify(order.orderNo(), STATUS_NOTIFIED, ops.getNotifyMaxAttempts())) {
                    log.info("额度发放通知成功：orderNo={} userId={}", order.orderNo(), order.userId());
                } else {
                    // 已被并发请求或另一副本标记为已通知；不重复记日志为"成功"，也不覆盖状态。
                    log.info("额度发放已由其他调用标记成功，跳过：orderNo={}", order.orderNo());
                }
            } else if (permanentFailure(status)) {
                dead(order, "oc-app 拒绝发放：status=" + status + " body=" + response.body());
            } else {
                retry(order, "status=" + status + " body=" + response.body());
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            retry(order, "通知被中断");
        } catch (Exception exception) {
            retry(order, exception.getClass().getSimpleName() + ": " + exception.getMessage());
        }
    }

    /**
     * 仅 400/422 视为参数/业务永久拒绝直接死信；401/403/404/409 等可能来自令牌轮换、
     * 发布窗口或状态短暂不一致，走有限重试，耗尽后再进入异常队列。
     */
    private static boolean permanentFailure(int status) {
        return status == 400 || status == 422;
    }

    private void retry(PaymentOrder order, String reason) {
        int attemptsAfter = order.notifyAttempts() + 1;
        boolean exhausted = attemptsAfter >= ops.getNotifyMaxAttempts();
        boolean applied = orderRepository.updateNotify(
                order.orderNo(), exhausted ? STATUS_DEAD : STATUS_FAILED, ops.getNotifyMaxAttempts());
        if (!applied) {
            // 订单已被并发置为 NOTIFIED：额度已发放，不能再挂"死信"人工处理项。
            log.info("通知状态已被并发标记为已通知，忽略本次失败：orderNo={} reason={}", order.orderNo(), reason);
            return;
        }
        if (exhausted) {
            exceptions.record(
                    order.orderNo(),
                    order.userId(),
                    PaymentExceptionKind.ENTITLEMENT_DEAD,
                    "额度发放重试耗尽：" + reason,
                    order.amountCents(),
                    order.channel(),
                    order.providerTxnId());
        } else {
            log.warn("额度发放通知失败，等待重试：orderNo={} attempt={} reason={}", order.orderNo(), attemptsAfter, reason);
        }
    }

    private void dead(PaymentOrder order, String reason) {
        if (!orderRepository.updateNotify(order.orderNo(), STATUS_DEAD, ops.getNotifyMaxAttempts())) {
            log.info("通知状态已被并发标记为已通知，忽略本次永久失败：orderNo={} reason={}", order.orderNo(), reason);
            return;
        }
        exceptions.record(
                order.orderNo(),
                order.userId(),
                PaymentExceptionKind.ENTITLEMENT_REJECTED,
                reason,
                order.amountCents(),
                order.channel(),
                order.providerTxnId());
    }

    private static String trimTrailingSlash(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
