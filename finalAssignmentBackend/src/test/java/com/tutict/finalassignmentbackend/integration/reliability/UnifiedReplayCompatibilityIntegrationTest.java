package com.tutict.finalassignmentbackend.integration.reliability;

import com.tutict.finalassignmentbackend.appeal.application.AppealRecordApplicationService;
import com.tutict.finalassignmentbackend.entity.appeal.AppealRecord;
import com.tutict.finalassignmentbackend.entity.system.SysRequestHistory;
import com.tutict.finalassignmentbackend.integration.BaseIntegrationTest;
import com.tutict.finalassignmentbackend.mapper.appeal.AppealRecordMapper;
import com.tutict.finalassignmentbackend.mapper.system.SysRequestHistoryMapper;
import com.tutict.finalassignmentbackend.reliability.*;
import com.tutict.finalassignmentbackend.service.business.BusinessRecordViewService;
import com.tutict.finalassignmentbackend.service.business.ConsultationFeedbackService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import java.time.LocalDateTime;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class UnifiedReplayCompatibilityIntegrationTest extends BaseIntegrationTest {
    @Autowired ConsultationFeedbackService feedback;
    @Autowired AppealRecordApplicationService appeals;
    @Autowired AppealRecordMapper appealRows;
    @Autowired SysRequestHistoryMapper histories;
    @Autowired BusinessRecordViewService views;

    @Test void originalFeedbackRequestReplaysAfterItsRecordIsEdited() {
        feedback.ensureTable();
        String key = UUID.randomUUID().toString();
        var original = Map.<String, Object>of("content", "original feedback");
        var saved = feedback.create("testuser", false, original, key);
        long id = ((Number) saved.body().get("feedbackId")).longValue();
        feedback.update("testuser", false, id, Map.of("content", "edited feedback"));
        var replay = feedback.create("testuser", false, original, key);
        assertThat(replay.created()).isFalse();
        assertThat(replay.body().get("feedbackId")).isEqualTo(id);
        assertThat(replay.body().get("content")).isEqualTo("edited feedback");
        assertThatThrownBy(() -> feedback.create("testuser", false, Map.of("content", "edited feedback"), key))
                .isInstanceOf(IdempotencyConflictException.class);
        assertThatThrownBy(() -> feedback.create("other-user", false, original, key))
                .isInstanceOf(IdempotencyConflictException.class);
    }

    @Test void legacyAppealCreateReplaysOnlyForTheSameOwnerAndRequest() {
        AppealRecord request = record("legacy create");
        String key = legacyHistory(request);
        request.setAppealId(null);
        assertThatThrownBy(() -> appeals.createAppeal(request, key)).isInstanceOf(IdempotencyReplayException.class);
        request.setCreatedBy("other-user");
        assertThatThrownBy(() -> appeals.createAppeal(request, key)).isInstanceOf(IdempotencyConflictException.class);
        request.setCreatedBy("testuser");
        request.setAppealReason("changed request");
        assertThatThrownBy(() -> appeals.createAppeal(request, key)).isInstanceOf(IdempotencyConflictException.class);
    }

    @Test void legacyAppealUpdateReplaysWithTheHistoricalOperationScope() {
        AppealRecord request = record("legacy update");
        String key = legacyHistory(request);
        assertThatThrownBy(() -> appeals.updateAppeal(request, key)).isInstanceOf(IdempotencyReplayException.class);
        request.setUpdatedBy("other-user");
        assertThatThrownBy(() -> appeals.updateAppeal(request, key)).isInstanceOf(IdempotencyConflictException.class);
    }

    @Test void equalTimestampAppealsHaveAStableOrderAcrossPages() {
        String reason = "pagination-" + UUID.randomUUID();
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 55; i++) ids.add(record(reason).getAppealId());
        ids.sort(Comparator.reverseOrder());
        var first = views.pageAppeals(1, 50, reason);
        var second = views.pageAppeals(2, 50, reason);
        assertThat(first.getTotal()).isEqualTo(55);
        var actual = new ArrayList<Long>();
        first.getRecords().forEach(row -> actual.add(row.getAppealId()));
        second.getRecords().forEach(row -> actual.add(row.getAppealId()));
        assertThat(actual).containsExactlyElementsOf(ids);
    }

    private AppealRecord record(String reason) {
        var row = new AppealRecord();
        row.setOffenseId(1L); row.setDriverId(1L); row.setAppealType("Objection"); row.setAppealReason(reason);
        row.setCreatedBy("testuser"); row.setUpdatedBy("testuser");
        row.setAppealTime(LocalDateTime.of(2026, 12, 29, 0, 0));
        row.setProcessStatus("Unprocessed");
        appealRows.insert(row);
        return row;
    }

    private String legacyHistory(AppealRecord row) {
        String key = UUID.randomUUID().toString();
        var history = new SysRequestHistory();
        history.setIdempotencyKey(key); history.setBusinessId(row.getAppealId());
        history.setBusinessType("APPEAL"); history.setRequestMethod("POST"); history.setRequestUrl("/api/appeals");
        history.setBusinessStatus("SUCCESS");
        history.setRequestParams(LedgerBodyFingerprint.sha256(row.getOffenseId() + "|" + row.getAppealType() + "|" + row.getAppealReason()));
        history.setCreatedAt(LocalDateTime.now()); history.setUpdatedAt(LocalDateTime.now());
        histories.insert(history);
        return key;
    }
}
