package com.tutict.finalassignmentcloud.traffic.reliability;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.tutict.finalassignmentcloud.entity.SysRequestHistory;
import com.tutict.finalassignmentcloud.reliability.IdempotencyConflictException;
import com.tutict.finalassignmentcloud.reliability.IdempotencyInProgressException;
import com.tutict.finalassignmentcloud.reliability.IdempotencyReplayException;
import com.tutict.finalassignmentcloud.reliability.LedgerIdempotencyDecider;
import com.tutict.finalassignmentcloud.traffic.mapper.SysRequestHistoryMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class WorkflowEventLedger {

    private static final Logger LOG = Logger.getLogger(WorkflowEventLedger.class.getName());

    interface Store {
        SysRequestHistory find(String key);

        void insert(SysRequestHistory row);

        void update(SysRequestHistory row);

        /**
         * 当前读（加锁读），避免可重复读快照看不到并发事务刚提交的幂等行。
         */
        default SysRequestHistory findForUpdate(String key) {
            return find(key);
        }

        /**
         * 仅当行仍处于观察到的状态与更新时间时才允许重试接管。
         */
        default boolean claimRetry(SysRequestHistory row, String expectedStatus, LocalDateTime expectedUpdatedAt) {
            SysRequestHistory current = find(row.getIdempotencyKey());
            if (current == null
                    || !Objects.equals(current.getBusinessStatus(), expectedStatus)
                    || !Objects.equals(current.getUpdatedAt(), expectedUpdatedAt)) {
                return false;
            }
            update(row);
            return true;
        }

        default boolean markSuccessIfProcessing(SysRequestHistory row) {
            SysRequestHistory current = find(row.getIdempotencyKey());
            if (current == null || !"PROCESSING".equalsIgnoreCase(current.getBusinessStatus())) {
                return false;
            }
            update(row);
            return true;
        }

        default boolean markFailedIfProcessing(SysRequestHistory row) {
            SysRequestHistory current = find(row.getIdempotencyKey());
            if (current == null || !"PROCESSING".equalsIgnoreCase(current.getBusinessStatus())) {
                return false;
            }
            update(row);
            return true;
        }
    }

    private final Store store;

    @Autowired
    public WorkflowEventLedger(SysRequestHistoryMapper mapper) {
        this(new Store() {
            @Override
            public SysRequestHistory find(String key) {
                return mapper.selectByIdempotencyKey(key);
            }

            @Override
            public SysRequestHistory findForUpdate(String key) {
                return mapper.selectByIdempotencyKeyForUpdate(key);
            }

            @Override
            public void insert(SysRequestHistory row) {
                mapper.insert(row);
            }

            @Override
            public void update(SysRequestHistory row) {
                mapper.updateById(row);
            }

            @Override
            public boolean claimRetry(SysRequestHistory row, String expectedStatus, LocalDateTime expectedUpdatedAt) {
                UpdateWrapper<SysRequestHistory> update = new UpdateWrapper<>();
                update.eq("idempotency_key", row.getIdempotencyKey())
                        .eq("business_status", expectedStatus);
                if (expectedUpdatedAt == null) {
                    update.isNull("updated_at");
                } else {
                    update.eq("updated_at", expectedUpdatedAt);
                }
                update.set("request_method", row.getRequestMethod())
                        .set("request_url", row.getRequestUrl())
                        .set("request_params", row.getRequestParams())
                        .set("business_type", row.getBusinessType())
                        .set("business_id", row.getBusinessId())
                        .set("business_status", row.getBusinessStatus())
                        .set("updated_at", row.getUpdatedAt());
                return mapper.update(null, update) > 0;
            }

            @Override
            public boolean markSuccessIfProcessing(SysRequestHistory row) {
                UpdateWrapper<SysRequestHistory> update = new UpdateWrapper<>();
                update.eq("idempotency_key", row.getIdempotencyKey())
                        .eq("business_status", "PROCESSING")
                        .set("business_status", row.getBusinessStatus())
                        .set("business_id", row.getBusinessId())
                        .set("request_params", row.getRequestParams())
                        .set("updated_at", row.getUpdatedAt());
                return mapper.update(null, update) > 0;
            }

            @Override
            public boolean markFailedIfProcessing(SysRequestHistory row) {
                UpdateWrapper<SysRequestHistory> update = new UpdateWrapper<>();
                update.eq("idempotency_key", row.getIdempotencyKey())
                        .eq("business_status", "PROCESSING")
                        .set("business_status", row.getBusinessStatus())
                        .set("request_params", row.getRequestParams())
                        .set("updated_at", row.getUpdatedAt());
                return mapper.update(null, update) > 0;
            }
        });
    }

    WorkflowEventLedger(Store store) {
        this.store = store;
    }

    public static String fingerprint(long businessId, String event) {
        return fingerprint(businessId, event, null);
    }

    private static String fingerprint(long businessId, String event, String reason) {
        String canonical = businessId + "|" + normalize(event);
        if (reason != null && !reason.isBlank()) {
            canonical += "|reason:" + reason.trim();
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return "sha256:" + HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    public void reserve(String idempotencyKey, String businessType, String url, long businessId, String event) {
        reserve(idempotencyKey, businessType, url, businessId, event, null);
    }

    public void reserve(String idempotencyKey, String businessType, String url, long businessId, String event, String reason) {
        String key = idempotencyKey == null ? "" : idempotencyKey.trim();
        if (key.isEmpty()) {
            throw new IllegalArgumentException("Idempotency-Key must not be blank");
        }
        String fingerprint = fingerprint(businessId, event, reason);
        SysRequestHistory existing = store.find(key);
        if (existing == null) {
            SysRequestHistory created = processing(key, businessType, url, fingerprint, businessId);
            try {
                store.insert(created);
                return;
            } catch (RuntimeException ex) {
                // 唯一键冲突后用当前读回读并发请求刚提交的行，而不是事务快照。
                existing = store.findForUpdate(key);
                if (existing == null) {
                    throw ex;
                }
            }
        }
        applyExisting(existing, businessType, url, fingerprint, businessId);
    }

    public void markSuccess(String idempotencyKey, long businessId) {
        SysRequestHistory history = store.find(trim(idempotencyKey));
        if (history == null) {
            throw new IllegalStateException("Cannot complete workflow without a reserved claim");
        }
        if ("SUCCESS".equalsIgnoreCase(history.getBusinessStatus())) {
            return;
        }
        SysRequestHistory updated = copyOf(history);
        updated.setBusinessStatus("SUCCESS");
        updated.setBusinessId(businessId);
        if (updated.getRequestParams() == null || !updated.getRequestParams().startsWith("sha256:")) {
            updated.setRequestParams("DONE");
        }
        updated.setUpdatedAt(LocalDateTime.now());
        if (!store.markSuccessIfProcessing(updated)) {
            throw new IllegalStateException("Workflow claim is no longer PROCESSING");
        }
    }

    public void markFailed(String idempotencyKey, String reason) {
        SysRequestHistory history = store.find(trim(idempotencyKey));
        if (history == null) {
            LOG.log(Level.WARNING, "Cannot mark workflow failure for missing key {0}", idempotencyKey);
            return;
        }
        if (!"PROCESSING".equalsIgnoreCase(history.getBusinessStatus())) {
            return;
        }
        SysRequestHistory updated = copyOf(history);
        updated.setBusinessStatus("FAILED");
        // FAILED 仍须绑定原请求；错误原因只进入日志，不能替代用于冲突判断的指纹。
        LOG.log(Level.WARNING, "Workflow failed for key {0}: {1}",
                new Object[]{idempotencyKey, truncate(reason)});
        updated.setUpdatedAt(LocalDateTime.now());
        store.markFailedIfProcessing(updated);
    }

    private void applyExisting(SysRequestHistory existing, String businessType, String url, String fingerprint, long businessId) {
        if (!Objects.equals(existing.getBusinessType(), businessType)
                || !Objects.equals(existing.getRequestUrl(), url)
                || !Objects.equals(existing.getBusinessId(), businessId)
                || (existing.getRequestParams() != null && existing.getRequestParams().startsWith("sha256:")
                    && !existing.getRequestParams().equals(fingerprint))) {
            throw new IdempotencyConflictException();
        }
        LocalDateTime stamp = existing.getUpdatedAt() != null ? existing.getUpdatedAt() : existing.getCreatedAt();
        Duration age = stamp == null ? Duration.ZERO : Duration.between(stamp, LocalDateTime.now());
        LedgerIdempotencyDecider.Outcome outcome = LedgerIdempotencyDecider.decide(
                true, existing.getBusinessStatus(), existing.getRequestParams(), fingerprint, age);
        switch (outcome) {
            case REPLAY -> throw new IdempotencyReplayException();
            case CONFLICT -> throw new IdempotencyConflictException();
            case IN_PROGRESS -> throw new IdempotencyInProgressException();
            case RETRY -> {
                SysRequestHistory claimed = copyOf(existing);
                claimed.setRequestMethod("POST");
                claimed.setRequestUrl(url);
                claimed.setRequestParams(fingerprint);
                claimed.setBusinessType(businessType);
                claimed.setBusinessId(businessId);
                claimed.setBusinessStatus("PROCESSING");
                claimed.setUpdatedAt(LocalDateTime.now());
                if (!store.claimRetry(claimed, existing.getBusinessStatus(), existing.getUpdatedAt())) {
                    throw new IdempotencyInProgressException();
                }
            }
            default -> throw new IllegalStateException("Unexpected idempotency outcome");
        }
    }

    private static SysRequestHistory copyOf(SysRequestHistory source) {
        SysRequestHistory copy = new SysRequestHistory();
        copy.setId(source.getId());
        copy.setIdempotencyKey(source.getIdempotencyKey());
        copy.setRequestMethod(source.getRequestMethod());
        copy.setRequestUrl(source.getRequestUrl());
        copy.setRequestParams(source.getRequestParams());
        copy.setBusinessType(source.getBusinessType());
        copy.setBusinessId(source.getBusinessId());
        copy.setBusinessStatus(source.getBusinessStatus());
        copy.setUserId(source.getUserId());
        copy.setRequestIp(source.getRequestIp());
        copy.setCreatedAt(source.getCreatedAt());
        copy.setUpdatedAt(source.getUpdatedAt());
        copy.setDeletedAt(source.getDeletedAt());
        return copy;
    }

    private static SysRequestHistory processing(String key, String businessType, String url, String fingerprint, long businessId) {
        SysRequestHistory created = new SysRequestHistory();
        created.setIdempotencyKey(key);
        created.setRequestMethod("POST");
        created.setRequestUrl(url);
        created.setRequestParams(fingerprint);
        created.setBusinessType(businessType);
        created.setBusinessId(businessId);
        created.setBusinessStatus("PROCESSING");
        LocalDateTime now = LocalDateTime.now();
        created.setCreatedAt(now);
        created.setUpdatedAt(now);
        return created;
    }

    private static String normalize(String event) {
        return event == null ? "" : event.trim().toUpperCase();
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    private static String truncate(String value) {
        if (value == null || value.isBlank()) {
            return "FAILED";
        }
        return value.length() <= 500 ? value : value.substring(0, 500);
    }
}
