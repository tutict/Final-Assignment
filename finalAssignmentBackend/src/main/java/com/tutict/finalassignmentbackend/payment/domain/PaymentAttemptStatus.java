package com.tutict.finalassignmentbackend.payment.domain;

/** Lifecycle of one payment attempt; fine settlement is derived from net amounts. */
public enum PaymentAttemptStatus {
    PENDING("Pending"), SUCCESS("Success"), FAILED("Failed"), REFUNDED("Refunded"), CANCELLED("Cancelled");
    private final String code;
    PaymentAttemptStatus(String code) { this.code = code; }
    public String getCode() { return code; }
    public static PaymentAttemptStatus fromCode(String code) {
        for (var status : values()) if (status.code.equalsIgnoreCase(code)) return status;
        throw new IllegalArgumentException("Unsupported payment attempt status: " + code);
    }
}
