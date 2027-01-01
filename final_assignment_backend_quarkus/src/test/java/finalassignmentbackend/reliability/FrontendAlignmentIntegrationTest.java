package finalassignmentbackend.reliability;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import finalassignmentbackend.config.login.jwt.TokenProvider;
import finalassignmentbackend.entity.PaymentRecord;
import finalassignmentbackend.service.payment.PaymentRecordService;
import finalassignmentbackend.testutil.*;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.*;
import jakarta.inject.Inject;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.*;
import java.sql.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Published Spring/Flutter/React contract, exercised through actual Quarkus HTTP and MySQL. */
@QuarkusTest @TestProfile(HardeningTestProfile.class)
@QuarkusTestResource(value=HardeningTestResource.class, restrictToAnnotatedClass=true)
@EnabledIfEnvironmentVariable(named="QUARKUS_HARDENING_MYSQL_URL", matches=".+")
class FrontendAlignmentIntegrationTest {
    @Inject TokenProvider tokens;
    @Inject ObjectMapper json;
    @Inject PaymentRecordService payments;
    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeAll static void seed() throws Exception {
        try (Connection c=HardeningTestResource.connection(); Statement s=c.createStatement()) {
            s.execute("SET FOREIGN_KEY_CHECKS=0");
            s.execute("INSERT INTO sys_user(user_id,username,password,real_name,status) VALUES(8001,'align-admin','legacy','Admin','Active'),(8002,'align-user','legacy','User','Active'),(8003,'align-other','legacy','Other','Active')");
            s.execute("INSERT INTO driver_information(driver_id,auth_user_id,name,id_card_number,current_points,status,birthdate,issue_date) VALUES(8001,8001,'Admin','000000000000008001',12,'Active','1990-02-03','2020-04-05'),(8002,8002,'User','000000000000008002',12,'Active','1991-02-03','2021-04-05'),(8003,8003,'Other','000000000000008003',12,'Active','1992-02-03','2022-04-05')");
            s.execute("INSERT INTO offense_record(offense_id,offense_code,offense_number,offense_time,offense_location,vehicle_id,driver_id,process_status) VALUES(8001,'TEST','ALIGN-OWN',NOW(),'Test',1,8002,'Unprocessed'),(8002,'TEST','ALIGN-OTHER',NOW(),'Test',1,8003,'Unprocessed')");
            for(int i=1;i<=55;i++) s.execute("INSERT INTO appeal_record(appeal_id,offense_id,driver_id,appeal_number,appellant_name,appellant_id_card,appeal_reason,appeal_time,created_by,process_status) VALUES("+(8100+i)+",8001,8002,'ALIGN-"+i+"','User','000000000000008002','Reason','2027-01-01 09:30:00','align-user','Unprocessed')");
            for(int i=1;i<=4;i++) s.execute("INSERT INTO fine_record(fine_id,offense_id,driver_id,fine_number,fine_amount,total_amount,fine_date,issuing_authority,handler,paid_amount,unpaid_amount) VALUES("+(8200+i)+",8001,8002,'ALIGN-FINE-"+i+"',100,100,'2027-01-01','Test','Test',0,100)");
            s.execute("SET FOREIGN_KEY_CHECKS=1");
        }
    }

    @Test void realAppealPageReportsAll55AndSearchesBeyondFirstPage() throws Exception {
        var first=request("GET","/api/appeals/page?page=1&size=50",null,"align-admin","ADMIN",null);
        assertEquals(200,first.statusCode(),first.body());
        JsonNode page=payload(first.body());
        assertEquals(55,page.path("total").asInt()); assertEquals(50,page.path("content").size());
        var second=request("GET","/api/appeals/page?page=2&size=50",null,"align-admin","ADMIN",null);
        assertEquals(5,payload(second.body()).path("content").size());
        var searched=request("GET","/api/appeals/page?page=1&size=50&search=ALIGN-55",null,"align-admin","ADMIN",null);
        assertEquals(1,payload(searched.body()).path("total").asInt());
        assertEquals(403,request("GET","/api/appeals/page",null,"align-user","USER",null).statusCode());
    }
    @Test void userCreateBindsActorAndInitialStateAndRejectsOtherOffense() throws Exception {
        var body=new LinkedHashMap<String,Object>(Map.of("offenseId",8001,"appellantName","User","appellantIdCard","000000000000008002","appealReason","New reason","createdBy","align-other","driverId",8003,"processStatus","Approved","acceptanceStatus","Accepted"));
        var saved=request("POST","/api/appeals",body,"align-user","USER","align-create");
        assertEquals(201,saved.statusCode(),saved.body());
        var record=payload(saved.body());
        assertEquals("align-user",record.path("createdBy").asText()); assertEquals(8002,record.path("driverId").asInt());
        assertEquals("Unprocessed",record.path("processStatus").asText());
        body.put("offenseId",8002);
        assertEquals(403,request("POST","/api/appeals",body,"align-user","USER","align-create-other").statusCode());
    }
    @Test void partialAppealEditPreservesWorkflowAndAuditFields() throws Exception {
        var response=request("PUT","/api/appeals/8101",Map.of("appealReason","edited reason"),"align-admin","ADMIN","align-edit");
        assertEquals(200,response.statusCode(),response.body());
        assertEquals("Unprocessed",payload(response.body()).path("processStatus").asText());
        assertEquals("align-user",payload(response.body()).path("createdBy").asText());
    }
    @Test void freshPutCannotBypassAppealStateMachine() throws Exception {
        var response=request("PUT","/api/appeals/8102",Map.of("offenseId",8001,"processStatus","Approved"),"align-admin","ADMIN","align-state-bypass");
        assertEquals(409,response.statusCode(),response.body());
    }
    @Test void registrationRejectsShortAndOversizedUtf8Passwords() throws Exception {
        assertEquals(400,request("POST","/api/auth/register",Map.of("username","align-short","password","12345"),null,null,"align-short").statusCode());
        assertEquals(400,request("POST","/api/auth/register",Map.of("username","align-wide","password","中".repeat(25)),null,null,"align-wide").statusCode());
    }
    @Test void registrationLinksDriverAndPreservesRawPassword() throws Exception {
        String password="  align-password  ";
        var registered=request("POST","/api/auth/register",Map.of("username","align-new","password",password),null,null,"align-new");
        assertEquals(201,registered.statusCode(),registered.body());
        var login=request("POST","/api/auth/login",Map.of("username","align-new","password",password),null,null,null);
        assertEquals(200,login.statusCode(),login.body()); assertTrue(payload(login.body()).path("driverId").asLong()>0,login.body());
    }
    @Test void newPasswordUsesTheSameUtf16LengthAsBothFrontends() throws Exception {
        assertEquals(201,request("POST","/api/auth/register",Map.of("username","align-emoji","password","😀😀😀😀"),null,null,"align-emoji").statusCode());
    }
    @Test void paymentCanMoveToADifferentFineOwner() throws Exception {
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {
            s.execute("INSERT INTO fine_record(fine_id,offense_id,driver_id,fine_number,fine_amount,total_amount,fine_date,issuing_authority,handler,paid_amount,unpaid_amount) VALUES(8205,8002,8003,'ALIGN-OTHER-OWNER',100,100,'2027-01-01','Test','Test',0,100)");
        }
        PaymentRecord record=new PaymentRecord();record.setFineId(8204L);record.setPaymentNumber("ALIGN-MOVE-OWNER");record.setPaymentAmount(BigDecimal.TEN);record.setPaymentMethod("Cash");record.setPayerName("Test");record.setPaymentStatus("Success");
        payments.createPaymentRecord(record);
        PaymentRecord patch=new PaymentRecord();patch.setPaymentId(record.getPaymentId());patch.setFineId(8205L);patch.setDriverId(8003L);
        var moved=payments.updatePaymentRecord(patch);assertEquals(8003L,moved.getDriverId());
        assertEquals("0.00",scalar("SELECT paid_amount FROM fine_record WHERE fine_id=8204"));assertEquals("10.00",scalar("SELECT paid_amount FROM fine_record WHERE fine_id=8205"));
    }
    @Test void administratorEditWithoutPasswordPreservesCredentials() throws Exception {
        var edit=request("PUT","/api/users/8003",Map.of("username","align-other","realName","Other edited"),"align-admin","ADMIN","align-user-edit");
        assertEquals(200,edit.statusCode(),edit.body()); assertEquals("legacy",scalar("SELECT password FROM sys_user WHERE user_id=8003"));
    }
    @Test void passwordChangeKeepsQuotesAndWhitespaceAndEnforcesByteLimit() throws Exception {
        String password="  \"align-password\"  ";
        var change=request("PUT","/api/users/me/password",password,"align-user","USER",null);
        assertEquals(204,change.statusCode(),change.body());
        String encoded=scalar("SELECT password FROM sys_user WHERE user_id=8002");
        assertTrue(org.mindrot.jbcrypt.BCrypt.checkpw(password,encoded));
        assertEquals(400,request("PUT","/api/users/me/password","中".repeat(25),"align-user","USER",null).statusCode());
    }
    @Test void ownerDriverEditPreservesPrivilegedFieldsAndSynchronizesAccount() throws Exception {
        var edited=request("PUT","/api/drivers/8002",Map.of("name","User edited","idCardNumber","000000000000008002","authUserId",8003,"currentPoints",99,"status","Revoked"),"align-user","USER","align-driver-edit");
        assertEquals(200,edited.statusCode(),edited.body());
        assertEquals("8002",scalar("SELECT auth_user_id FROM driver_information WHERE driver_id=8002"));
        assertEquals("12",scalar("SELECT current_points FROM driver_information WHERE driver_id=8002"));
        assertEquals("Active",scalar("SELECT status FROM driver_information WHERE driver_id=8002"));
        assertEquals("User edited",scalar("SELECT real_name FROM sys_user WHERE user_id=8002"));
        assertEquals("1991-02-03",payload(edited.body()).path("birthdate").asText());
    }
    @Test void paymentPartialRefundReassignmentAndDeletionRecomputeBothFines() throws Exception {
        PaymentRecord record=new PaymentRecord(); record.setFineId(8201L); record.setPaymentNumber("ALIGN-PAY"); record.setPaymentAmount(new BigDecimal("100.00")); record.setRefundAmount(new BigDecimal("30.00")); record.setPaymentMethod("Cash"); record.setPayerName("Test"); record.setPaymentStatus("Success");
        payments.createPaymentRecord(record);
        assertEquals("70.00",scalar("SELECT paid_amount FROM fine_record WHERE fine_id=8201"));
        assertEquals("30.00",scalar("SELECT unpaid_amount FROM fine_record WHERE fine_id=8201"));
        PaymentRecord patch=new PaymentRecord(); patch.setPaymentId(record.getPaymentId()); patch.setFineId(8202L); patch.setRefundAmount(new BigDecimal("40.00"));
        payments.updatePaymentRecord(patch);
        assertEquals("0.00",scalar("SELECT paid_amount FROM fine_record WHERE fine_id=8201"));
        assertEquals("60.00",scalar("SELECT paid_amount FROM fine_record WHERE fine_id=8202"));
        payments.deletePaymentRecord(record.getPaymentId());
        assertEquals("0.00",scalar("SELECT paid_amount FROM fine_record WHERE fine_id=8202"));
    }
    @Test void invalidRefundFailsWithoutWriting() {
        PaymentRecord record=new PaymentRecord();record.setFineId(8203L);record.setPaymentNumber("ALIGN-INVALID");record.setPaymentAmount(BigDecimal.TEN);record.setRefundAmount(new BigDecimal("11"));record.setPaymentMethod("Cash");record.setPayerName("Test");
        assertThrows(IllegalArgumentException.class,()->payments.createPaymentRecord(record));
    }
    @Test void reviewSynchronizesOffenseAndPreserves500ChineseCharacters() throws Exception {
        String reason="理".repeat(500);
        assertEquals(200,request("POST","/api/workflow/appeals/8103/events/START_REVIEW",null,"align-admin","ADMIN","align-start").statusCode());
        var rejected=request("POST","/api/workflow/appeals/8103/events/REJECT",Map.of("reason",reason),"align-admin","ADMIN","align-reject");
        assertEquals(200,rejected.statusCode(),rejected.body());assertEquals(reason,payload(rejected.body()).path("rejectionReason").asText());
        assertEquals("Appeal_Rejected",scalar("SELECT process_status FROM offense_record WHERE offense_id=8001"));
        assertEquals(400,request("POST","/api/workflow/appeals/8104/events/REJECT",Map.of("reason","理".repeat(501)),"align-admin","ADMIN","align-too-long").statusCode());
        var page=request("GET","/api/appeals/page?search=Rejected",null,"align-admin","ADMIN",null);
        assertTrue(payload(page.body()).path("total").asInt()>0,page.body());
        assertEquals("ALIGN-OWN",payload(rejected.body()).path("offenseNumber").asText());
    }
    @Test void simultaneousPaymentsSerializeTheFineNetTotal() throws Exception {
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {
            s.execute("INSERT INTO fine_record(fine_id,offense_id,driver_id,fine_number,fine_amount,total_amount,fine_date,issuing_authority,handler) VALUES(8206,8001,8002,'ALIGN-CONCURRENT',100,100,'2027-01-01','Test','Test')");
        }
        var start=new java.util.concurrent.CountDownLatch(1);
        try(var executor=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var futures=new ArrayList<java.util.concurrent.Future<?>>();
            for(int i=1;i<=2;i++) {final int number=i;futures.add(executor.submit(()->{
                try {assertTrue(start.await(5,java.util.concurrent.TimeUnit.SECONDS));PaymentRecord r=new PaymentRecord();r.setFineId(8206L);r.setPaymentNumber("ALIGN-CONCURRENT-"+number);r.setPaymentAmount(new BigDecimal(number*10));r.setPaymentMethod("Cash");r.setPaymentStatus("Success");r.setPayerName("Test");payments.createPaymentRecord(r);}
                catch(InterruptedException ex){Thread.currentThread().interrupt();throw new IllegalStateException(ex);}
            }));}
            start.countDown();for(var future:futures)future.get(15,java.util.concurrent.TimeUnit.SECONDS);
        }
        assertEquals("30.00",scalar("SELECT paid_amount FROM fine_record WHERE fine_id=8206"));
    }
    @Test void longFeedbackKeyUsesTheSharedLedgerWithoutTruncation() throws Exception {
        String key="L".repeat(128);
        var body=Map.of("content","long key feedback");
        assertEquals(201,request("POST","/api/feedback",body,"align-user","USER",key).statusCode());
        assertEquals(200,request("POST","/api/feedback",body,"align-user","USER",key).statusCode());
        assertEquals(409,request("POST","/api/feedback",body,"align-other","USER",key).statusCode());
    }
    @Test void invalidWorkflowJsonIsRejectedBeforeAnyLedgerClaim() throws Exception {
        var response=http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:18091/api/workflow/appeals/8105/events/START_REVIEW"))
                .header("Authorization","Bearer "+tokens.createToken("align-admin","ADMIN")).header("Content-Type","application/json")
                .header("Idempotency-Key","align-invalid-json").POST(HttpRequest.BodyPublishers.ofString("{} garbage")).build(),HttpResponse.BodyHandlers.ofString());
        assertEquals(400,response.statusCode(),response.body());
        assertEquals("0",scalar("SELECT COUNT(*) FROM sys_request_history WHERE idempotency_key='align-invalid-json'"));
    }
    @Test void feedbackChangedRequestConflictsAndOriginalReplaysAfterEdit() throws Exception {
        var body=Map.of("content","original feedback","contact","123","feedbackType","咨询");
        var saved=request("POST","/api/feedback",body,"align-user","USER","align-feedback");
        assertEquals(201,saved.statusCode(),saved.body());long id=payload(saved.body()).path("feedbackId").asLong();
        assertEquals(409,request("POST","/api/feedback",Map.of("content","changed feedback"),"align-user","USER","align-feedback").statusCode());
        assertEquals(200,request("PUT","/api/feedback/"+id,Map.of("content","edited feedback"),"align-user","USER",null).statusCode());
        int replay=request("POST","/api/feedback",body,"align-user","USER","align-feedback").statusCode();
        assertTrue(replay==200||replay==208,"original command must replay after a later edit");
    }

    private HttpResponse<String> request(String method,String path,Object body,String username,String role,String key) throws Exception {
        var b=HttpRequest.newBuilder(URI.create("http://127.0.0.1:18091"+path));
        if(username!=null)b.header("Authorization","Bearer "+tokens.createToken(username,role));
        if(key!=null)b.header("Idempotency-Key",key);
        if(body!=null)b.header("Content-Type",body instanceof String?"text/plain":"application/json");
        return http.send(b.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(body instanceof String s?s:json.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
    }
    private JsonNode payload(String body) throws Exception {JsonNode n=json.readTree(body);return n.has("data")?n.get("data"):n;}
    private static String scalar(String sql) throws Exception {try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement();ResultSet r=s.executeQuery(sql)){assertTrue(r.next());return r.getString(1);}}
}
