package com.offercoach.pay.service.infrastructure.persistence;

import com.offercoach.pay.service.application.port.PaymentRefundRepository;
import com.offercoach.pay.service.domain.PaymentRefund;
import com.offercoach.pay.service.domain.RefundStatus;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * 退款仓储实现。
 */
@Repository
@RequiredArgsConstructor
public class PaymentRefundRepositoryImpl implements PaymentRefundRepository {

    private final PaymentRefundMapper mapper;
    private final PaymentOrderMapper orderMapper;

    @Override
    public Optional<PaymentRefund> findByOrderIdempotency(String orderNo, String idempotencyKey) {
        return Optional.ofNullable(toDomain(mapper.findByOrderIdem(orderNo, idempotencyKey)));
    }

    @Override
    public boolean insertIfAbsent(PaymentRefund refund) {
        return mapper.insertIfAbsent(
                        refund.refundNo(),
                        refund.orderNo(),
                        refund.userId(),
                        refund.amountCents(),
                        refund.status().name(),
                        refund.reason(),
                        refund.idempotencyKey())
                > 0;
    }

    @Override
    @Transactional
    public boolean completeSuccess(String refundNo, String channelRefundId, String orderNo) {
        if (mapper.updateResult(refundNo, RefundStatus.SUCCESS.name(), channelRefundId) == 0) {
            return false;
        }
        orderMapper.finalizeRefund(orderNo);
        return true;
    }

    @Override
    @Transactional
    public boolean failAndRelease(String refundNo, String channelRefundId, String orderNo, int amountCents) {
        if (mapper.updateResult(refundNo, RefundStatus.FAILED.name(), channelRefundId) == 0) {
            return false;
        }
        orderMapper.releaseRefundAmount(orderNo, amountCents);
        return true;
    }

    @Override
    public List<PaymentRefund> findStaleCreated(Instant updatedBefore, int limit) {
        OffsetDateTime cutoff = OffsetDateTime.ofInstant(updatedBefore, ZoneOffset.UTC);
        return mapper.findStaleCreated(cutoff, limit).stream()
                .map(PaymentRefundRepositoryImpl::toDomain)
                .toList();
    }

    @Override
    public void touch(String refundNo) {
        mapper.touchCreated(refundNo);
    }

    private static PaymentRefund toDomain(PaymentRefundDO row) {
        if (row == null) {
            return null;
        }
        return new PaymentRefund(
                row.getId() == null ? 0L : row.getId(),
                row.getRefundNo(),
                row.getOrderNo(),
                row.getUserId() == null ? 0L : row.getUserId(),
                row.getAmountCents() == null ? 0 : row.getAmountCents(),
                RefundStatus.valueOf(row.getStatus()),
                row.getChannelRefundId(),
                row.getReason(),
                row.getIdempotencyKey(),
                toInstant(row.getCreatedAt()),
                toInstant(row.getUpdatedAt()));
    }

    private static java.time.Instant toInstant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }
}
