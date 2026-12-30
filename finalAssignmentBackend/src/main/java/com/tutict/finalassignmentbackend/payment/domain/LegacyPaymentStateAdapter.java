package com.tutict.finalassignmentbackend.payment.domain;

import com.tutict.finalassignmentbackend.config.statemachine.states.PaymentState;

/** Compatibility boundary for the published settlement-based workflow routes. */
public final class LegacyPaymentStateAdapter {
    private LegacyPaymentStateAdapter() {}
    public static PaymentState workflowState(String code) {
        PaymentState legacy = PaymentState.fromCode(code);
        if (legacy != null) return legacy;
        return switch (PaymentAttemptStatus.fromCode(code)) {
            case SUCCESS -> PaymentState.PAID;
            case PENDING, FAILED, REFUNDED, CANCELLED -> PaymentState.UNPAID;
        };
    }
    public static PaymentAttemptStatus attemptStatus(PaymentState state) {
        if (state == null) throw new IllegalArgumentException("Payment state is required");
        return switch (state) {
            case PAID, PARTIAL -> PaymentAttemptStatus.SUCCESS;
            case UNPAID, OVERDUE -> PaymentAttemptStatus.PENDING;
            case WAIVED -> throw new IllegalArgumentException("Fine waiver is a settlement operation");
        };
    }
    public static String normalizeAttempt(String code) {
        if (code == null || code.isBlank()) return PaymentAttemptStatus.PENDING.getCode();
        PaymentState legacy = PaymentState.fromCode(code);
        return (legacy == null ? PaymentAttemptStatus.fromCode(code) : attemptStatus(legacy)).getCode();
    }
}
