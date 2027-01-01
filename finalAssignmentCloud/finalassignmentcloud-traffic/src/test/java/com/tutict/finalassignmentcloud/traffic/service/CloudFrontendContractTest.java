package com.tutict.finalassignmentcloud.traffic.service;

import com.tutict.finalassignmentcloud.entity.*;
import com.tutict.finalassignmentcloud.traffic.client.UserClient;
import com.tutict.finalassignmentcloud.traffic.repository.*;
import com.tutict.finalassignmentcloud.traffic.config.statemachine.events.AppealProcessEvent;
import com.tutict.finalassignmentcloud.traffic.reliability.PaymentOptimisticLockException;
import com.tutict.finalassignmentcloud.reliability.IdempotencyConflictException;
import com.tutict.finalassignmentcloud.reliability.IdempotencyReplayException;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class CloudFrontendContractTest {
    @Autowired JdbcTemplate sql;
    @Autowired AppealRecordService appeals;
    @Autowired PaymentRecordService payments;
    @Autowired DriverInformationService drivers;
    @Autowired ConsultationFeedbackService feedback;
    @Autowired WorkflowCommandService workflow;
    @Autowired org.mybatis.spring.SqlSessionTemplate sqlSession;
    @MockitoBean UserClient userClient;
    @MockitoBean AppealRecordSearchRepository appealIndex;
    @MockitoBean PaymentRecordSearchRepository paymentIndex;
    @MockitoBean FineRecordSearchRepository fineIndex;
    long driver, other, offense, fine;
    String suffix;

    @BeforeEach void seed() {
        suffix=UUID.randomUUID().toString().substring(0,8);
        sql.update("INSERT INTO driver_information(name,auth_user_id,current_points,total_deducted_points,status) VALUES(?,901,12,0,'Active')","cloud-"+suffix);
        driver=id();
        sql.update("INSERT INTO driver_information(name,current_points,status) VALUES(?,12,'Active')","other-"+suffix);
        other=id();
        sql.update("INSERT INTO vehicle_information(license_plate,vehicle_type,owner_name,owner_id_card) VALUES(?,'Car','QA','QA0000000000000001')","C"+suffix);
        long vehicle=id();
        sql.update("INSERT INTO offense_type_dict(offense_code,offense_name,category) VALUES(?,?,'QA')",suffix,"QA-"+suffix);
        sql.update("INSERT INTO offense_record(offense_number,offense_code,offense_time,offense_location,driver_id,vehicle_id) VALUES(?,?,NOW(),'QA',?,?)",suffix,suffix,driver,vehicle);
        offense=id();
        sql.update("INSERT INTO fine_record(offense_id,driver_id,fine_number,fine_amount,total_amount,unpaid_amount,fine_date,issuing_authority,handler) VALUES(?,?,?,100,100,100,CURDATE(),'QA','QA')",offense,driver,suffix);
        fine=id();
    }
    long id() { return sql.queryForObject("SELECT LAST_INSERT_ID()",Long.class); }
    AppealRecord appeal() {
        AppealRecord a=new AppealRecord();a.setOffenseId(offense);a.setDriverId(driver);
        a.setAppellantName("QA");a.setAppellantIdCard("QA0000000000000001");a.setAppealReason("测试申诉");
        a.setCreatedBy("qa-owner");return a;
    }
    PaymentRecord payment() {
        PaymentRecord p=new PaymentRecord();p.setFineId(fine);p.setDriverId(driver);p.setPaymentNumber(suffix);
        p.setPayerName("QA");p.setPaymentMethod("现金");p.setPaymentAmount(new BigDecimal("100.00"));
        p.setPaymentStatus("Success");p.setCreatedBy("admin");return p;
    }
    BigDecimal paid() { return sql.queryForObject("SELECT paid_amount FROM fine_record WHERE fine_id=?",BigDecimal.class,fine); }

    @Test void ownerCannotAppealAnotherDriversOffense() {
        AppealRecord a=appeal();a.setDriverId(other);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->appeals.createAppeal(a,"owner-"+suffix));
        assertEquals(0,sql.queryForObject("SELECT COUNT(*) FROM appeal_record WHERE offense_id=?",Integer.class,offense));
    }
    @Test void sqlPageReturnsAll55AndRealTotals() {
        for(int i=0;i<55;i++) appeals.createAppeal(appeal());
        var first=appeals.pageAppeals(1,50,offense,null,null);
        var second=appeals.pageAppeals(2,50,offense,null,null);
        assertEquals(55,first.getTotal());assertEquals(50,first.getRecords().size());assertEquals(5,second.getRecords().size());
        assertEquals(55,appeals.findByDriverId(driver,1,100).size());
    }
    @Test void workflowReadsSqlAndStores500ChineseCharacters() {
        AppealRecord a=appeals.createAppeal(appeal(),"appeal-"+suffix);
        assertEquals(WorkflowCommandService.Outcome.APPLIED,workflow.triggerAppealEvent(a.getAppealId(),AppealProcessEvent.START_REVIEW,"start-"+suffix,null).outcome());
        var body=new com.tutict.finalassignmentcloud.traffic.dto.WorkflowAppealEventRequest();
        body.setReason("证".repeat(500));
        assertEquals(WorkflowCommandService.Outcome.APPLIED,workflow.triggerAppealEvent(a.getAppealId(),AppealProcessEvent.REJECT,"reject-"+suffix,body).outcome());
        assertEquals("证".repeat(500),sql.queryForObject("SELECT rejection_reason FROM appeal_record WHERE appeal_id=?",String.class,a.getAppealId()));
        assertEquals("Appeal_Rejected",sql.queryForObject("SELECT process_status FROM offense_record WHERE offense_id=?",String.class,offense));
        assertEquals(WorkflowCommandService.Outcome.CONFLICT,workflow.triggerAppealEvent(a.getAppealId(),AppealProcessEvent.START_REVIEW,"again-"+suffix,null).outcome());
    }
    @Test void ordinaryAppealUpdatePreservesWorkflowAndOwnership() {
        AppealRecord a=appeals.createAppeal(appeal());
        AppealRecord patch=new AppealRecord();patch.setAppealId(a.getAppealId());patch.setAppealReason("修改原因");
        AppealRecord updated=appeals.updateAppeal(patch);
        assertEquals(driver,updated.getDriverId());assertEquals("Unprocessed",updated.getProcessStatus());
        patch.setProcessStatus("Approved");
        assertThrows(IdempotencyConflictException.class,()->appeals.updateAppeal(patch));
    }
    @Test void createReplayBindsCompleteBody() {
        appeals.createAppeal(appeal(),"key-"+suffix);
        assertThrows(IdempotencyReplayException.class,()->appeals.createAppeal(appeal(),"key-"+suffix));
        AppealRecord changed=appeal();changed.setAppealReason("内容改变");
        assertThrows(IdempotencyConflictException.class,()->appeals.createAppeal(changed,"key-"+suffix));
    }
    @Test void userDriverPatchCannotChangeLinkPointsOrStatus() {
        DriverInformation patch=new DriverInformation();patch.setDriverId(driver);patch.setAuthUserId(902L);
        patch.setCurrentPoints(99);patch.setStatus("Revoked");patch.setName("本人改名");
        DriverInformation updated=drivers.updateDriverCommand(patch,true,901L,"driver-"+suffix);
        assertEquals(901L,updated.getAuthUserId());assertEquals(12,updated.getCurrentPoints());assertEquals("Active",updated.getStatus());
        assertEquals("本人改名",updated.getName());
    }
    @Test void selfReportedContactDoesNotClaimLegacyDriver() {
        sql.update("UPDATE driver_information SET email='claim@example.test' WHERE driver_id=?",other);
        SysUser user=new SysUser();user.setUserId(902L);user.setUsername("claim");user.setEmail("claim@example.test");
        assertNull(drivers.findLinkedDriver(user));
        assertNull(sql.queryForObject("SELECT auth_user_id FROM driver_information WHERE driver_id=?",Long.class,other));
    }
    @Test void refundMaintainsFineNetAndDeleteRestoresBalance() {
        PaymentRecord p=payments.createPaymentRecord(payment(),"payment-"+suffix);
        assertEquals(0,new BigDecimal("100").compareTo(paid()));
        PaymentRecord patch=new PaymentRecord();patch.setPaymentId(p.getPaymentId());patch.setRefundAmount(new BigDecimal("30"));
        PaymentRecord updated=payments.updatePaymentRecord(patch,"refund-"+suffix);
        assertEquals(0,new BigDecimal("70").compareTo(paid()));
        assertEquals("Partial",sql.queryForObject("SELECT payment_status FROM fine_record WHERE fine_id=?",String.class,fine));
        assertEquals(0,new BigDecimal("30").compareTo(sql.queryForObject("SELECT unpaid_amount FROM fine_record WHERE fine_id=?",BigDecimal.class,fine)));
        assertEquals("Cash",updated.getPaymentMethod());
        payments.deletePaymentRecord(p.getPaymentId());assertEquals(0,BigDecimal.ZERO.compareTo(paid()));
    }
    @Test void paymentWrongOwnerAndExcessRefundAreRejected() {
        PaymentRecord wrong=payment();wrong.setDriverId(other);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->payments.createPaymentRecord(wrong));
        PaymentRecord excessive=payment();excessive.setRefundAmount(new BigDecimal("101"));
        assertThrows(IllegalArgumentException.class,()->payments.createPaymentRecord(excessive));
    }
    @Test void stalePaymentVersionCannotOverwriteRefund() {
        PaymentRecord p=payments.createPaymentRecord(payment());
        PaymentRecord patch=new PaymentRecord();patch.setPaymentId(p.getPaymentId());patch.setVersion(-1);patch.setRefundAmount(BigDecimal.TEN);
        assertThrows(PaymentOptimisticLockException.class,()->payments.updatePaymentRecord(patch));
        assertEquals(0,new BigDecimal("100").compareTo(paid()));
    }
    @Test void feedbackKeepsFirstFingerprintAfterEdit() {
        String key="feedback-"+suffix;
        var original=Map.<String,Object>of("content","原始内容","feedbackType","咨询");
        var saved=feedback.create("qa",false,original,key);
        long id=((Number)saved.body().get("feedbackId")).longValue();
        feedback.update("qa",false,id,Map.of("content","编辑内容"));
        assertFalse(feedback.create("qa",false,original,key).created());
        assertThrows(IdempotencyConflictException.class,()->feedback.create("qa",false,Map.of("content","编辑内容"),key));
    }
    @Test void successfulVersionedUpdateCanReplayOriginalCommand() {
        PaymentRecord created=payments.createPaymentRecord(payment());
        PaymentRecord patch=new PaymentRecord();patch.setPaymentId(created.getPaymentId());patch.setVersion(0);
        patch.setRefundAmount(new BigDecimal("30"));payments.updatePaymentRecord(patch,"versioned-"+suffix);
        PaymentRecord retry=new PaymentRecord();retry.setPaymentId(created.getPaymentId());retry.setVersion(0);
        retry.setRefundAmount(new BigDecimal("30"));
        assertThrows(IdempotencyReplayException.class,()->payments.updatePaymentRecord(retry,"versioned-"+suffix));
    }
    @Test void explicitAttemptTimeBelongsToRequestIdentity() {
        PaymentRecord first=payment();first.setPaymentTime(java.time.LocalDateTime.of(2027,1,1,1,0));
        payments.createPaymentRecord(first,"timed-"+suffix);
        PaymentRecord changed=payment();changed.setPaymentTime(java.time.LocalDateTime.of(2027,1,1,2,0));
        assertThrows(IdempotencyConflictException.class,()->payments.createPaymentRecord(changed,"timed-"+suffix));
    }
    @Test void cancelledOffenseCannotBeReopenedByAppealSubmission() {
        sql.update("UPDATE offense_record SET process_status='Cancelled' WHERE offense_id=?",offense);
        assertThrows(IdempotencyConflictException.class,()->appeals.createAppeal(appeal()));
        assertEquals("Cancelled",sql.queryForObject("SELECT process_status FROM offense_record WHERE offense_id=?",String.class,offense));
    }
    @Test void cancelledOffenseCannotBeReopenedByExistingAppealWorkflow() {
        AppealRecord created=appeals.createAppeal(appeal());
        sql.update("UPDATE offense_record SET process_status='Cancelled' WHERE offense_id=?",offense);
        sqlSession.clearCache();
        assertEquals(WorkflowCommandService.Outcome.CONFLICT,workflow.triggerAppealEvent(created.getAppealId(),
                AppealProcessEvent.START_REVIEW,"closed-"+suffix,null).outcome());
        assertEquals("Cancelled",sql.queryForObject("SELECT process_status FROM offense_record WHERE offense_id=?",String.class,offense));
    }
    @Test void successfulAppealCreateReplaysAfterOffenseIsClosed() {
        appeals.createAppeal(appeal(),"replay-"+suffix);
        sql.update("UPDATE offense_record SET process_status='Cancelled' WHERE offense_id=?",offense);
        sqlSession.clearCache();
        assertThrows(IdempotencyReplayException.class,()->appeals.createAppeal(appeal(),"replay-"+suffix));
    }
}
