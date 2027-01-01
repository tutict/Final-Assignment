package finalassignmentbackend.reliability;

import com.fasterxml.jackson.databind.ObjectMapper;
import finalassignmentbackend.config.login.jwt.TokenProvider;
import finalassignmentbackend.testutil.*;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.*;
import jakarta.inject.Inject;
import java.net.URI;
import java.net.http.*;
import java.sql.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest @TestProfile(HardeningTestProfile.class)
@QuarkusTestResource(value=HardeningTestResource.class,restrictToAnnotatedClass=true)
@EnabledIfEnvironmentVariable(named="QUARKUS_HARDENING_MYSQL_URL",matches=".+")
class LedgerControllersIntegrationTest {
    @Test void nullRegistrationIsRejectedBeforeAnyLedgerOrAccountWrite()throws Exception {
        long usersBefore,historyBefore;
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {
            try(ResultSet r=s.executeQuery("SELECT COUNT(*) FROM sys_user")){r.next();usersBefore=r.getLong(1);}
            try(ResultSet r=s.executeQuery("SELECT COUNT(*) FROM sys_request_history")){r.next();historyBefore=r.getLong(1);}
        }
        assertEquals(400,request("POST","/api/auth/register",null,null).statusCode());
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {
            try(ResultSet r=s.executeQuery("SELECT COUNT(*) FROM sys_user")){r.next();assertEquals(usersBefore,r.getLong(1));}
            try(ResultSet r=s.executeQuery("SELECT COUNT(*) FROM sys_request_history")){r.next();assertEquals(historyBefore,r.getLong(1));}
        }
    }
    @Test void changingAWriteOnlyUserPasswordCannotReplayTheOriginalCreation()throws Exception {
        Map<String,Object> body=Map.of("username","fingerprint-created-user","password","first-password","status","Active");
        assertEquals(201,request("POST","/api/users","write-only-user",body).statusCode());
        assertEquals(208,request("POST","/api/users","write-only-user",body).statusCode());
        Map<String,Object> changed=new HashMap<>(body);changed.put("password","different-password");
        assertEquals(409,request("POST","/api/users","write-only-user",changed).statusCode());
    }
    @Test void businessSqlDependencyFailureReturns503AndRetainsAFailedClaim()throws Exception {
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {
            s.execute("RENAME TABLE sys_role TO sys_role_fault");
            try {assertEquals(503,request("POST","/api/roles","business-dependency-failure",Map.of("roleName","Dependency Role","roleCode","DEPENDENCY_TEST","roleType","Business","dataScope","Self")).statusCode());}
            finally {s.execute("RENAME TABLE sys_role_fault TO sys_role");}
        }
        assertEquals("FAILED",status("business-dependency-failure"));
    }
    @Inject ReliabilityMetrics metrics;
    @Test void paymentUpdateReplayRetainsItsSuccessAndConflictIsObservable()throws Exception {
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {
            s.execute("SET FOREIGN_KEY_CHECKS=0");
            s.execute("INSERT INTO fine_record(fine_id,offense_id,fine_number,fine_amount,total_amount,fine_date,issuing_authority,handler) VALUES(1,1,'PUT-REPLAY-FINE',100,100,CURRENT_DATE,'Test','Test')");
            s.execute("INSERT INTO payment_record(payment_id,fine_id,payment_number,payment_amount,payment_method,payment_time,payer_name,payment_status,version) VALUES(951,1,'PUT-REPLAY',10,'Cash',NOW(),'Test','Pending',0)");
            s.execute("SET FOREIGN_KEY_CHECKS=1");
        }
        Map<String,Object> payload=Map.of("fineId",1,"paymentAmount",20,"paymentMethod","Cash","payerName","Test");
        assertEquals(200,request("PUT","/api/payments/951","payment-put-replay",payload).statusCode());
        assertEquals(208,request("PUT","/api/payments/951","payment-put-replay",payload).statusCode());
        assertEquals("SUCCESS",status("payment-put-replay"));
        long before=conflicts();
        Map<String,Object> changed=new HashMap<>(payload);changed.put("paymentAmount",21);
        assertEquals(409,request("PUT","/api/payments/951","payment-put-replay",changed).statusCode());
        assertEquals(before+1,conflicts());
    }
    private long conflicts() {
        return metrics.prometheus(0,0,0).lines().filter(line->line.startsWith("idempotency_conflict_total ")).mapToLong(line->Long.parseLong(line.substring(line.indexOf(' ')+1))).findFirst().orElseThrow();
    }
    @Inject TokenProvider tokens;
    @Inject ObjectMapper json;
    private final HttpClient http=HttpClient.newHttpClient();

    @Test void administrativeReplayChecksEveryFieldAndRetainsSuccess() throws Exception {
        Map<String,Object> role=Map.of("roleName","Ledger Role","roleCode","LEDGER_TEST","roleType","Business","dataScope","Self");
        String key="role-replay";
        HttpResponse<String> created=request("POST","/api/roles",key,role);
        assertEquals(201,created.statusCode(),created.body());
        assertEquals(208,request("POST","/api/roles",key,role).statusCode());
        Map<String,Object> changed=new HashMap<>(role);changed.put("roleName","Different role");
        assertEquals(409,request("POST","/api/roles",key,changed).statusCode());
        assertEquals("SUCCESS",status(key));
    }

    @Test void administrativeCompletionFailureRollsBackBusiness() throws Exception {
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {
            s.execute("CREATE TRIGGER fail_controller_success BEFORE UPDATE ON sys_request_history FOR EACH ROW BEGIN IF NEW.business_status='SUCCESS' THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='injected completion failure'; END IF; END");
            try {
                HttpResponse<String> result=request("POST","/api/roles","role-failure",Map.of("roleName","Rollback Role","roleCode","ROLLBACK_TEST","roleType","Business","dataScope","Self"));
                assertTrue(result.statusCode()>=400,result.body());
            } finally {s.execute("DROP TRIGGER fail_controller_success");}
            try(ResultSet r=s.executeQuery("SELECT COUNT(*) FROM sys_role WHERE role_code='ROLLBACK_TEST'")) {r.next();assertEquals(0,r.getInt(1));}
        }
        assertEquals("FAILED",status("role-failure"));
    }

    @Test void registrationRoleFailureCannotLeaveAnAccount() throws Exception {
        Map<String,Object> body=Map.of("username","rollback-register","password","test-password","idempotencyKey","register-failure");
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {
            long rolesBefore;
            try(ResultSet r=s.executeQuery("SELECT COUNT(*) FROM sys_user_role")){r.next();rolesBefore=r.getLong(1);}
            s.execute("CREATE TRIGGER fail_registration_role BEFORE INSERT ON sys_user_role FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='injected role failure'");
            try {
                HttpResponse<String> result=request("POST","/api/auth/register",null,body);
                assertEquals(503,result.statusCode(),result.body());
            } finally {s.execute("DROP TRIGGER fail_registration_role");}
            try(ResultSet r=s.executeQuery("SELECT COUNT(*) FROM sys_user WHERE username='rollback-register'")) {r.next();assertEquals(0,r.getInt(1));}
            try(ResultSet r=s.executeQuery("SELECT COUNT(*) FROM sys_user_role")){r.next();assertEquals(rolesBefore,r.getLong(1));}
        }
        assertEquals("FAILED",status("register-failure"));
        assertEquals(201,request("POST","/api/auth/register",null,body).statusCode());
        assertEquals("SUCCESS",status("register-failure"));
        assertEquals(208,request("POST","/api/auth/register",null,body).statusCode());
    }

    @Test void duplicateRegistrationRemainsAConflict()throws Exception {
        Map<String,Object> body=Map.of("username","duplicate-register","password","test-password","idempotencyKey","register-original");
        assertEquals(201,request("POST","/api/auth/register",null,body).statusCode());
        Map<String,Object> duplicate=new HashMap<>(body);duplicate.put("idempotencyKey","register-duplicate");
        assertEquals(409,request("POST","/api/auth/register",null,duplicate).statusCode());
        assertEquals("FAILED",status("register-duplicate"));
        Map<String,Object> changed=new HashMap<>(body);changed.put("password","different-password");
        assertEquals(409,request("POST","/api/auth/register",null,changed).statusCode());
        assertEquals("SUCCESS",status("register-original"));
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement();ResultSet r=s.executeQuery("SELECT COUNT(*) FROM sys_user u JOIN sys_user_role ur ON u.user_id=ur.user_id WHERE u.username='duplicate-register'")){r.next();assertEquals(1,r.getInt(1));}
    }

    private String status(String key)throws SQLException {
        try(Connection c=HardeningTestResource.connection();PreparedStatement s=c.prepareStatement("SELECT business_status FROM sys_request_history WHERE idempotency_key=?")) {s.setString(1,key);try(ResultSet r=s.executeQuery()){assertTrue(r.next(),"missing claim "+key);return r.getString(1);}}
    }
    private HttpResponse<String> request(String method,String path,String key,Object body)throws Exception {
        HttpRequest.Builder request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:18091"+path)).header("Authorization","Bearer "+tokens.createToken("ledger-admin","ADMIN")).header("Content-Type","application/json");
        if(key!=null)request.header("Idempotency-Key",key);
        return http.send(request.method(method,HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
    }
}
