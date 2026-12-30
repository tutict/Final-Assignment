package com.tutict.finalassignmentbackend.reliability;

import com.tutict.finalassignmentbackend.entity.system.SysRequestHistory;
import com.tutict.finalassignmentbackend.mapper.system.SysRequestHistoryMapper;
import java.time.Duration;
import java.time.LocalDateTime;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

@Service
public class LedgerHistoryReserve {

    /** A historical request verified against the domain record by its caller. */
    public record LegacyRequest(String businessType, String method, String url, String fingerprint) {}

    private final SysRequestHistoryMapper historyMapper;
    private final ReliabilityMetrics metrics;

    public LedgerHistoryReserve(SysRequestHistoryMapper historyMapper, ReliabilityMetrics metrics) {
        this.historyMapper = historyMapper;
        this.metrics = metrics;
    }

    public void reserve(String idempotencyKey, String businessType, String method, String url, String fingerprint) {
        reserve(idempotencyKey, businessType, method, url, fingerprint, null);
    }

    public void reserve(String idempotencyKey, String businessType, String method, String url, String fingerprint, Long businessId) {
        reserve(idempotencyKey,businessType,method,url,fingerprint,businessId,null);
    }

    public void reserve(String idempotencyKey, String businessType, String method, String url, String fingerprint, Long businessId, String legacyFingerprint) {
        reserve(idempotencyKey, businessType, method, url, fingerprint, businessId, legacyFingerprint, null);
    }

    public void reserve(String idempotencyKey, String businessType, String method, String url, String fingerprint,
                        Long businessId, String legacyFingerprint, LegacyRequest legacyRequest) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("Idempotency-Key must not be blank");
        }
        if (idempotencyKey.codePointCount(0, idempotencyKey.length()) > 64) {
            throw new IllegalArgumentException("Idempotency-Key must not exceed 64 characters");
        }
        String storedFingerprint = fingerprint == null || fingerprint.isBlank()
                ? LedgerBodyFingerprint.sha256("")
                : fingerprint;
        SysRequestHistory existing = historyMapper.selectByIdempotencyKey(idempotencyKey);
        if (existing != null) {
            apply(existing, storedFingerprint, businessType, method, url, businessId, legacyFingerprint, legacyRequest);
            return;
        }
        SysRequestHistory history = newHistory(idempotencyKey, businessType, method, url, storedFingerprint, businessId);
        try {
            historyMapper.insert(history);
        } catch (DataIntegrityViolationException ex) {
            SysRequestHistory winner = historyMapper.selectCurrentByIdempotencyKey(idempotencyKey);
            if (winner == null) {
                throw new IdempotencyInProgressException("Competing ledger request is not yet visible");
            }
            apply(winner, storedFingerprint, businessType, method, url, businessId, legacyFingerprint, legacyRequest);
        }
    }

    public void markSuccess(String idempotencyKey, Long businessId) {
        SysRequestHistory history = historyMapper.selectByIdempotencyKey(idempotencyKey);
        if (history == null) {
            throw new IllegalStateException("Reserved ledger history is missing");
        }
        history.setBusinessStatus("SUCCESS");
        if (businessId != null) {
            history.setBusinessId(businessId);
        }
        if (history.getRequestParams() == null || !history.getRequestParams().startsWith("sha256:")) {
            history.setRequestParams("DONE");
        }
        history.setUpdatedAt(java.time.LocalDateTime.now());
        if (historyMapper.updateById(history) != 1) {
            throw new IllegalStateException("Ledger success could not be recorded");
        }
    }

    public void markFailed(String idempotencyKey, String reason) {
        SysRequestHistory history = historyMapper.selectByIdempotencyKey(idempotencyKey);
        if (history == null) {
            return;
        }
        String value = reason == null || reason.isBlank() ? "FAILED" : reason;
        String stored = value.length() <= 500 ? value : value.substring(0, 500);
        historyMapper.markFailedIfNotSuccess(history.getId(), stored, java.time.LocalDateTime.now());
    }

    private void apply(SysRequestHistory existing, String fingerprint, String businessType, String method, String url,
                       Long businessId, String legacyFingerprint, LegacyRequest legacyRequest) {
        boolean legacyScope = legacyRequest != null
                && java.util.Objects.equals(existing.getBusinessType(), legacyRequest.businessType())
                && java.util.Objects.equals(existing.getRequestMethod(), legacyRequest.method())
                && java.util.Objects.equals(existing.getRequestUrl(), legacyRequest.url())
                && java.util.Objects.equals(existing.getRequestParams(), legacyRequest.fingerprint());
        // Legacy rows may omit scope metadata; new reservations always populate it.
        if (!legacyScope && (hasScope(existing.getBusinessType(), "GENERAL") && !java.util.Objects.equals(existing.getBusinessType(), businessType)
                || hasScope(existing.getRequestMethod(), "UNKNOWN") && !java.util.Objects.equals(existing.getRequestMethod(), method)
                || hasScope(existing.getRequestUrl(), "") && !java.util.Objects.equals(existing.getRequestUrl(), url))) {
            throw new IdempotencyConflictException("Idempotency-Key belongs to another operation");
        }
        LocalDateTime stamp = existing.getUpdatedAt() != null ? existing.getUpdatedAt() : existing.getCreatedAt();
        Duration age = stamp == null ? Duration.ZERO : Duration.between(stamp, LocalDateTime.now());
        LedgerIdempotencyDecider.Outcome outcome = LedgerIdempotencyDecider.decide(
                true, existing.getBusinessStatus(), existing.getRequestParams(),
                legacyScope ? legacyRequest.fingerprint()
                        : legacyFingerprint!=null&&legacyFingerprint.equals(existing.getRequestParams())?legacyFingerprint:fingerprint, age);
        switch (outcome) {
            case REPLAY -> throw new IdempotencyReplayException("Duplicate ledger request detected");
            case CONFLICT -> {
                metrics.idempotencyConflict();
                throw new IdempotencyConflictException("Idempotency-Key was reused with a different payload");
            }
            case IN_PROGRESS -> throw new IdempotencyInProgressException("Idempotency-Key is already in progress");
            case INSERT, RETRY -> {
                LocalDateTime now = LocalDateTime.now();
                int claimed = historyMapper.claimProcessing(
                        existing.getId(),
                        businessType,
                        method,
                        url,
                        fingerprint,
                        businessId != null ? businessId : existing.getBusinessId(),
                        now,
                        existing.getBusinessStatus(),
                        existing.getUpdatedAt());
                if (claimed == 0) {
                    throw new IdempotencyInProgressException("Idempotency-Key is already in progress");
                }
                existing.setBusinessType(businessType);
                existing.setRequestMethod(method);
                existing.setRequestUrl(url);
                existing.setRequestParams(fingerprint);
                if (businessId != null) {
                    existing.setBusinessId(businessId);
                }
                existing.setBusinessStatus("PROCESSING");
                existing.setUpdatedAt(now);
            }
        }
    }

    private static boolean hasScope(String value, String schemaDefault) {
        return value != null && !value.equals(schemaDefault);
    }

    private static SysRequestHistory newHistory(String key, String businessType, String method, String url, String fingerprint, Long businessId) {
        SysRequestHistory history = new SysRequestHistory();
        history.setIdempotencyKey(key);
        history.setBusinessType(businessType);
        history.setBusinessId(businessId);
        history.setRequestMethod(method);
        history.setRequestUrl(url);
        history.setRequestParams(fingerprint);
        history.setBusinessStatus("PROCESSING");
        history.setCreatedAt(LocalDateTime.now());
        history.setUpdatedAt(LocalDateTime.now());
        return history;
    }
}
