package com.tutict.finalassignmentbackend.appeal.domain.idempotency;

import com.tutict.finalassignmentbackend.appeal.domain.policy.AppealBusinessPolicy;
import com.tutict.finalassignmentbackend.mapper.system.SysRequestHistoryMapper;
import com.tutict.finalassignmentbackend.reliability.LedgerBodyFingerprint;
import com.tutict.finalassignmentbackend.reliability.LedgerHistoryReserve;
import org.springframework.stereotype.Service;

/** Retains the legacy appeal facade while sharing claim, CAS and terminal protection. */
@Service
public class AppealIdempotencyService {
    private final SysRequestHistoryMapper histories;
    private final AppealBusinessPolicy policy;
    private final LedgerHistoryReserve ledger;
    public AppealIdempotencyService(SysRequestHistoryMapper histories, AppealBusinessPolicy policy, LedgerHistoryReserve ledger) {
        this.histories = histories; this.policy = policy; this.ledger = ledger;
    }
    public void checkAndInsert(String key) { checkAndInsert(key, LedgerBodyFingerprint.sha256("")); }
    public void checkAndInsert(String key, String fingerprint) {
        ledger.reserve(key, "APPEAL", "POST", "/api/appeals", fingerprint);
    }
    public boolean shouldSkipProcessing(String key) {
        return policy.shouldSkipProcessedRequest(histories.selectByIdempotencyKey(key));
    }
    public void markPendingSuccess(String key, Long appealId) { ledger.markSuccess(key, appealId); }
    public void markHistorySuccess(String key, Long appealId) { ledger.markSuccess(key, appealId); }
    public void markHistoryFailure(String key, String reason) { ledger.markFailed(key, reason); }
    public com.tutict.finalassignmentbackend.entity.system.SysRequestHistory findHistory(String key) {
        return histories.selectByIdempotencyKey(key);
    }
}
