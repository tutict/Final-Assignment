package com.tutict.finalassignmentcloud.traffic.service;

import com.tutict.finalassignmentcloud.entity.AppealRecord;
import com.tutict.finalassignmentcloud.traffic.config.statemachine.states.AppealProcessState;
import com.tutict.finalassignmentcloud.traffic.mapper.AppealRecordMapper;
import com.tutict.finalassignmentcloud.traffic.mapper.SysRequestHistoryMapper;
import com.tutict.finalassignmentcloud.traffic.realtime.BusinessEventPublisher;
import com.tutict.finalassignmentcloud.traffic.repository.AppealRecordSearchRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

@ExtendWith(MockitoExtension.class)
class AppealRecordServiceTest {

    @Mock
    private AppealRecordMapper appealRecordMapper;

    @Mock
    private SysRequestHistoryMapper sysRequestHistoryMapper;

    @Mock
    private AppealRecordSearchRepository appealRecordSearchRepository;

    @Mock
    private BusinessEventPublisher businessEventPublisher;

    @Mock private com.tutict.finalassignmentcloud.traffic.mapper.DriverInformationMapper driverInformationMapper;
    @Mock private com.tutict.finalassignmentcloud.traffic.client.UserClient userClient;

    @InjectMocks
    private AppealRecordService appealRecordService;

    @org.junit.jupiter.api.BeforeEach
    void injectOwnerDependencies() {
        org.springframework.test.util.ReflectionTestUtils.setField(appealRecordService, "driverInformationMapper", driverInformationMapper);
        org.springframework.test.util.ReflectionTestUtils.setField(appealRecordService, "userClient", userClient);
    }

    @Test
    void rejectedWorkflowPersistsTrimmedRejectionReason() {
        AppealRecord existing = appeal(1L, "Under_Review");
        when(appealRecordMapper.selectOne(any())).thenReturn(existing);
        when(appealRecordMapper.update(org.mockito.ArgumentMatchers.isNull(), any())).thenReturn(1);

        AppealRecord updated = appealRecordService.updateProcessStatus(
                1L, AppealProcessState.REJECTED, "  证据不足  ");

        assertEquals("Rejected", updated.getProcessStatus());
        assertEquals("证据不足", updated.getRejectionReason());
        verify(appealRecordMapper).update(org.mockito.ArgumentMatchers.isNull(), any());
    }

    @Test
    void nonRejectedWorkflowKeepsExistingRejectionReason() {
        AppealRecord existing = appeal(2L, "Under_Review");
        existing.setRejectionReason("历史原因");
        when(appealRecordMapper.selectOne(any())).thenReturn(existing);
        when(appealRecordMapper.update(org.mockito.ArgumentMatchers.isNull(), any())).thenReturn(1);

        AppealRecord updated = appealRecordService.updateProcessStatus(
                2L, AppealProcessState.APPROVED, "不应写入");

        assertEquals("Approved", updated.getProcessStatus());
        assertEquals("历史原因", updated.getRejectionReason());
    }

    @Test
    void blankReasonOnRejectKeepsExistingRejectionReason() {
        AppealRecord existing = appeal(3L, "Under_Review");
        existing.setRejectionReason("历史原因");
        when(appealRecordMapper.selectOne(any())).thenReturn(existing);
        when(appealRecordMapper.update(org.mockito.ArgumentMatchers.isNull(), any())).thenReturn(1);

        AppealRecord updated = appealRecordService.updateProcessStatus(
                3L, AppealProcessState.REJECTED, "   ");

        assertEquals("Rejected", updated.getProcessStatus());
        assertEquals("历史原因", updated.getRejectionReason());
    }

    @Test
    void workflowNotificationWaitsForCommit() {
        AppealRecord existing = appeal(4L, "Under_Review");
        existing.setCreatedBy("admin"); existing.setDriverId(10L);
        com.tutict.finalassignmentcloud.entity.DriverInformation driver = new com.tutict.finalassignmentcloud.entity.DriverInformation();
        driver.setAuthUserId(20L);
        org.mockito.Mockito.lenient().when(driverInformationMapper.selectById(10L)).thenReturn(driver);
        com.tutict.finalassignmentcloud.entity.SysUser owner = new com.tutict.finalassignmentcloud.entity.SysUser();
        owner.setUserId(20L); owner.setUsername("alice");
        org.mockito.Mockito.lenient().when(userClient.getById(20L)).thenReturn(
                com.tutict.finalassignmentcloud.dto.internal.InternalUserProfile.fromEntity(owner));
        when(appealRecordMapper.selectOne(any())).thenReturn(existing);
        when(appealRecordMapper.update(org.mockito.ArgumentMatchers.isNull(), any())).thenReturn(1);
        new TransactionTemplate(new TestTransactionManager()).execute(status -> {
            appealRecordService.updateProcessStatus(4L, AppealProcessState.APPROVED, null);
            verifyNoInteractions(businessEventPublisher);
            verify(appealRecordSearchRepository, never()).save(any());
            return null;
        });
        verify(businessEventPublisher).publish(org.mockito.ArgumentMatchers.eq("alice"), any());
        verify(appealRecordSearchRepository).save(any());
    }

    @Test
    void rollbackDoesNotPublishWorkflowNotification() {
        AppealRecord existing = appeal(5L, "Under_Review");
        existing.setCreatedBy("admin"); existing.setDriverId(10L);
        com.tutict.finalassignmentcloud.entity.DriverInformation driver = new com.tutict.finalassignmentcloud.entity.DriverInformation();
        driver.setAuthUserId(20L);
        org.mockito.Mockito.lenient().when(driverInformationMapper.selectById(10L)).thenReturn(driver);
        com.tutict.finalassignmentcloud.entity.SysUser owner = new com.tutict.finalassignmentcloud.entity.SysUser();
        owner.setUserId(20L); owner.setUsername("alice");
        org.mockito.Mockito.lenient().when(userClient.getById(20L)).thenReturn(
                com.tutict.finalassignmentcloud.dto.internal.InternalUserProfile.fromEntity(owner));
        when(appealRecordMapper.selectOne(any())).thenReturn(existing);
        when(appealRecordMapper.update(org.mockito.ArgumentMatchers.isNull(), any())).thenReturn(1);
        new TransactionTemplate(new TestTransactionManager()).execute(status -> {
            appealRecordService.updateProcessStatus(5L, AppealProcessState.APPROVED, null);
            status.setRollbackOnly();
            return null;
        });
        verifyNoInteractions(businessEventPublisher);
        verify(appealRecordSearchRepository, never()).save(any());
    }

    private static final class TestTransactionManager extends AbstractPlatformTransactionManager {
        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object transaction, TransactionDefinition definition) { }
        @Override protected void doCommit(DefaultTransactionStatus status) { }
        @Override protected void doRollback(DefaultTransactionStatus status) { }
    }

    private static AppealRecord appeal(Long appealId, String processStatus) {
        AppealRecord record = new AppealRecord();
        record.setAppealId(appealId);
        record.setProcessStatus(processStatus);
        return record;
    }
}
