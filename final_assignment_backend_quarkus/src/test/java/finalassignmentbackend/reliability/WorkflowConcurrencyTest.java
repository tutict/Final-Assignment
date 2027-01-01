package finalassignmentbackend.reliability;

import finalassignmentbackend.testutil.*;
import finalassignmentbackend.service.payment.PaymentRecordService;
import finalassignmentbackend.service.appeal.AppealManagementService;
import finalassignmentbackend.config.statemachine.states.AppealProcessState;
import finalassignmentbackend.entity.*;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.*;
import jakarta.inject.Inject;
import java.sql.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest @TestProfile(HardeningTestProfile.class)
@QuarkusTestResource(value=HardeningTestResource.class,restrictToAnnotatedClass=true)
@EnabledIfEnvironmentVariable(named="QUARKUS_HARDENING_MYSQL_URL",matches=".+")
class WorkflowConcurrencyTest {
    @Inject finalassignmentbackend.service.offense.OffenseRecordService offenses;
    @Test void olderOffenseSnapshotCannotOverrideCancellation()throws Exception {
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {
            s.execute("SET FOREIGN_KEY_CHECKS=0");
            s.execute("INSERT INTO offense_record(offense_id,offense_code,offense_number,offense_time,offense_location,vehicle_id,driver_id,process_status) VALUES(908,'TEST','SNAPSHOT-OFFENSE',NOW(),'Test',1,1,'Unprocessed')");
            s.execute("SET FOREIGN_KEY_CHECKS=1");
        }
        var old=offenses.findById(908L);
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()){s.execute("UPDATE offense_record SET process_status='Cancelled' WHERE offense_id=908");}
        var conflict=assertThrows(finalassignmentbackend.exception.BusinessException.class,()->offenses.updateProcessStatusFrom(old,finalassignmentbackend.config.statemachine.states.OffenseProcessState.PROCESSING));
        assertEquals("CONFLICT",conflict.getCode());
    }
    @Test void staleOrdinaryAppealPutReturns409ThroughHttp()throws Exception {
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {
            s.execute("SET FOREIGN_KEY_CHECKS=0");
            s.execute("INSERT INTO appeal_record(appeal_id,offense_id,appeal_number,appellant_name,appellant_id_card,appeal_reason,appeal_time,process_status) VALUES(907,1,'HTTP-EDIT','Test','000000000000000001','Test',NOW(),'Under_Review')");
            s.execute("SET FOREIGN_KEY_CHECKS=1");
        }
        String token=tokens.createToken("workflow-admin","ADMIN");
        var client=java.net.http.HttpClient.newHttpClient();
        var url=java.net.URI.create("http://127.0.0.1:18091/api/appeals/907");
        var loaded=client.send(java.net.http.HttpRequest.newBuilder(url).header("Authorization","Bearer "+token).GET().build(),java.net.http.HttpResponse.BodyHandlers.ofString());
        assertEquals(200,loaded.statusCode());
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()){s.execute("UPDATE appeal_record SET process_status='Approved',quarkus_edit_version=quarkus_edit_version+1 WHERE appeal_id=907");}
        var result=client.send(java.net.http.HttpRequest.newBuilder(url).header("Authorization","Bearer "+token).header("Content-Type","application/json")
                .header("Idempotency-Key","stale-edit-http").PUT(java.net.http.HttpRequest.BodyPublishers.ofString(loaded.body())).build(),java.net.http.HttpResponse.BodyHandlers.ofString());
        assertEquals(409,result.statusCode(),result.body());
    }
    // ADR-008 follows Spring's state policy; administrative edit permission does not bypass transitions.
    @Test void freshAdministrativeAppealStateEditStillChecksTheStateMachine()throws Exception {
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()){s.execute("UPDATE appeal_record SET process_status='Approved' WHERE appeal_id=904");}
        AppealRecord fresh=appeals.getAppealById(904L);fresh.setProcessStatus("Under_Review");
        assertThrows(PaymentOptimisticLockException.class,()->appeals.updateAppeal(fresh));
        assertEquals("Approved",appeals.getAppealById(904L).getProcessStatus());
    }
    @Inject PaymentRecordService payments;
    @Inject AppealManagementService appeals;
    @Inject org.apache.ibatis.session.SqlSessionFactory sessions;
    @Inject finalassignmentbackend.config.login.jwt.TokenProvider tokens;
    @Inject com.fasterxml.jackson.databind.ObjectMapper json;
    @Test void optimisticInterceptorIsInstalledInTheActualSqlSession() {
        assertTrue(sessions.getConfiguration().getInterceptors().stream()
                .filter(com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor.class::isInstance)
                .map(com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor.class::cast)
                .flatMap(plugin -> plugin.getInterceptors().stream())
                .anyMatch(com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor.class::isInstance));
    }
    @BeforeAll static void seed()throws Exception {
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {
            s.execute("SET FOREIGN_KEY_CHECKS=0");
            s.execute("INSERT INTO offense_record(offense_id,offense_code,offense_number,offense_time,offense_location,vehicle_id,driver_id,process_status) VALUES(1,'TEST','WORKFLOW-OFFENSE',NOW(),'Test',1,1,'Unprocessed')");
            s.execute("INSERT INTO fine_record(fine_id,offense_id,fine_number,fine_amount,total_amount,fine_date,issuing_authority,handler) VALUES(1,1,'WORKFLOW-FINE',100,100,CURRENT_DATE,'Test','Test')");
            s.execute("INSERT INTO payment_record(payment_id,fine_id,payment_number,payment_amount,payment_method,payment_time,payer_name,payment_status,version) VALUES(901,1,'VERSION-TEST',10,'Cash',NOW(),'Test','Pending',0),(902,1,'SNAPSHOT-TEST',10,'Cash',NOW(),'Test','Pending',0)");
            s.execute("INSERT INTO appeal_record(appeal_id,offense_id,appeal_number,appellant_name,appellant_id_card,appeal_reason,appeal_time,process_status) VALUES(903,1,'SNAPSHOT-APPEAL','Test','000000000000000001','Test',NOW(),'Under_Review'),(904,1,'EDIT-APPEAL','Test','000000000000000001','Test',NOW(),'Under_Review')");
            s.execute("SET FOREIGN_KEY_CHECKS=1");
        }
    }
    @Test void actualHttpWorkflowCommitsStatusAndLedgerAndComparesRejectionReason()throws Exception {
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {
            s.execute("SET FOREIGN_KEY_CHECKS=0");
            s.execute("INSERT INTO payment_record(payment_id,fine_id,payment_number,payment_amount,payment_method,payment_time,payer_name,payment_status,version) VALUES(905,1,'HTTP-WAIVE',10,'Cash',NOW(),'Test','Pending',0)");
            s.execute("INSERT INTO appeal_record(appeal_id,offense_id,appeal_number,appellant_name,appellant_id_card,appeal_reason,appeal_time,process_status) VALUES(906,1,'HTTP-REASON','Test','000000000000000001','Test',NOW(),'Under_Review')");
            s.execute("SET FOREIGN_KEY_CHECKS=1");
        }
        // Legacy Quarkus 000002 allowed a Waived attempt. Spring now keeps waiver in fine settlement.
        assertEquals(400,event("/api/workflow/payments/905/events/WAIVE_FINE","http-waive",null));
        assertEquals(400,event("/api/workflow/payments/905/events/WAIVE_FINE","http-waive",null));
        assertEquals(200,event("/api/workflow/appeals/906/events/REJECT","http-reason",java.util.Map.of("reason","original reason")));
        assertEquals(409,event("/api/workflow/appeals/906/events/REJECT","http-reason",java.util.Map.of("reason","changed reason")));
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement();ResultSet r=s.executeQuery("SELECT p.payment_status,p.version,h.business_status FROM payment_record p JOIN sys_request_history h ON h.idempotency_key='http-waive' WHERE p.payment_id=905")){r.next();assertEquals("Pending",r.getString(1));assertEquals(0,r.getInt(2));assertEquals("FAILED",r.getString(3));}
    }
    private int event(String path,String key,Object payload)throws Exception {
        java.net.http.HttpRequest.Builder request=java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:18091"+path)).header("Authorization","Bearer "+tokens.createToken("workflow-admin","ADMIN")).header("Idempotency-Key",key);
        if(payload!=null)request.header("Content-Type","application/json");
        return java.net.http.HttpClient.newHttpClient().send(request.POST(payload==null?java.net.http.HttpRequest.BodyPublishers.noBody():java.net.http.HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload))).build(),java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode();
    }
    @Test void actualOptimisticInterceptorIncrementsExactlyOnce()throws Exception {
        PaymentRecord original=payments.findById(901L);
        assertDoesNotThrow(()->payments.updatePaymentRecord(original));
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement();ResultSet r=s.executeQuery("SELECT version FROM payment_record WHERE payment_id=901")) {r.next();assertEquals(1,r.getInt(1));}
    }
    @Test void olderPaymentSnapshotCannotOverwriteAnOvertakingMutation()throws Exception {
        PaymentRecord old=payments.findById(902L);
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {s.execute("UPDATE payment_record SET payment_status='Cancelled',version=1 WHERE payment_id=902");}
        assertThrows(PaymentOptimisticLockException.class,()->payments.updatePaymentStatusFrom(old,"Success"));
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement();ResultSet r=s.executeQuery("SELECT payment_status,version FROM payment_record WHERE payment_id=902")){r.next();assertEquals("Cancelled",r.getString(1));assertEquals(1,r.getInt(2));}
    }
    @Test void olderAppealSnapshotCannotOverwriteApproval()throws Exception {
        AppealRecord old=appeals.getAppealById(903L);
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {s.execute("UPDATE appeal_record SET process_status='Approved' WHERE appeal_id=903");}
        assertThrows(PaymentOptimisticLockException.class,()->appeals.updateProcessStatusFrom(old,AppealProcessState.REJECTED,"older reason"));
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement();ResultSet r=s.executeQuery("SELECT process_status FROM appeal_record WHERE appeal_id=903")){r.next();assertEquals("Approved",r.getString(1));}
    }
    @Test void ordinaryAppealPutCannotReopenAnApprovedRecord()throws Exception {
        AppealRecord old=appeals.getAppealById(904L);
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {s.execute("UPDATE appeal_record SET process_status='Approved',quarkus_edit_version=quarkus_edit_version+1 WHERE appeal_id=904");}
        assertThrows(PaymentOptimisticLockException.class,()->appeals.updateAppeal(old));
    }
}
