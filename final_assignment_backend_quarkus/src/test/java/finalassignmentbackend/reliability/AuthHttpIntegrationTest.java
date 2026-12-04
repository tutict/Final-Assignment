package finalassignmentbackend.reliability;

import com.fasterxml.jackson.databind.*;
import finalassignmentbackend.config.login.jwt.TokenProvider;
import finalassignmentbackend.testutil.*;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.*;
import jakarta.inject.Inject;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
@TestProfile(HardeningTestProfile.class)
@QuarkusTestResource(value=HardeningTestResource.class, restrictToAnnotatedClass=true)
@EnabledIfEnvironmentVariable(named="QUARKUS_HARDENING_MYSQL_URL", matches=".+")
class AuthHttpIntegrationTest {
    @Inject TokenProvider tokens;
    @Inject ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    @BeforeAll static void seed() throws Exception {
        try(Connection c=HardeningTestResource.connection(); Statement s=c.createStatement()) {
            s.executeUpdate("INSERT INTO sys_user(user_id,username,password,status) VALUES(101,'http-user','test-password','Active'),(102,'other-user','test-password','Active'),(103,'limiter-user','test-password','Active'),(104,'db-failure-user','test-password','Active'),(105,'disabled-user','test-password','Inactive')");
            s.executeUpdate("INSERT INTO sys_role(role_id,role_code,role_name,role_type,data_scope) VALUES(1,'USER','USER','Business','Self')");
            s.executeUpdate("INSERT INTO sys_user_role(user_id,role_id) VALUES(101,1),(102,1),(103,1),(104,1),(105,1)");
            s.executeUpdate("INSERT INTO driver_information(driver_id,name,auth_user_id) VALUES(101,'Self driver',101),(202,'Other driver',102)");
            s.executeUpdate("INSERT INTO vehicle_information(vehicle_id,license_plate,vehicle_type,owner_name,owner_id_card) VALUES(1,'TEST123','Car','Self driver','000000000000000001')");
            s.executeUpdate("INSERT INTO offense_type_dict(offense_code,offense_name,category) VALUES('TEST','Test violation','Test')");
            s.executeUpdate("INSERT INTO offense_record(offense_id,offense_code,offense_number,offense_time,offense_location,vehicle_id,driver_id) VALUES(1,'TEST','TEST-1',NOW(),'Test',1,101),(2,'TEST','TEST-2',NOW(),'Test',1,202)");
            s.executeUpdate("INSERT INTO fine_record(fine_id,offense_id,fine_number,fine_date,issuing_authority,handler,driver_id,fine_amount,total_amount) VALUES(1,1,'FINE-1',CURRENT_DATE(),'Test','Test',101,100,100),(2,2,'FINE-2',CURRENT_DATE(),'Test','Test',202,100,100)");
        }
    }

    @Test void userSelfPaymentPassesCdiButGenericPaymentIsDenied() throws Exception {
        String token=tokens.createToken("http-user", "USER");
        Map<String,Object> payment=Map.of("fineId",1,"paymentNumber","SELF-"+UUID.randomUUID(),"paymentAmount",10,"paymentMethod","Cash","payerName","Self");
        assertEquals(403, request("POST","/api/payments",token,payment).statusCode());
        HttpResponse<String> self=request("POST","/api/payments/driver/101",token,payment);
        assertEquals(201,self.statusCode(),self.body());
        assertEquals(403,request("GET","/api/payments/driver/202",token,null).statusCode());
        assertEquals(200,request("GET","/api/payments/driver/101",token,null).statusCode());
        Map<String,Object> wrongFine=new HashMap<>(payment); wrongFine.put("fineId",2); wrongFine.put("paymentNumber","WRONG-"+UUID.randomUUID());
        assertEquals(400,request("POST","/api/payments/driver/101",token,wrongFine).statusCode());
    }

    @Test void disabledAccountCannotLoginOrRefreshAfterTheStatusChanges() throws Exception {
        assertEquals(401,request("POST","/api/auth/login",null,Map.of("username","disabled-user","password","test-password")).statusCode());
        HttpResponse<String> login=request("POST","/api/auth/login",null,Map.of("username","http-user","password","test-password"));
        assertEquals(200,login.statusCode(),login.body());
        String refresh=json.readTree(login.body()).path("refreshToken").asText();
        HttpResponse<String> rotated=request("POST","/api/auth/refresh",null,Map.of("refreshToken",refresh));
        assertEquals(200,rotated.statusCode(),rotated.body());
        String current=json.readTree(rotated.body()).path("refreshToken").asText();
        try(Connection c=HardeningTestResource.connection(); Statement s=c.createStatement()) {
            s.executeUpdate("UPDATE sys_user SET status='Inactive' WHERE user_id=101");
            try { assertEquals(401,request("POST","/api/auth/refresh",null,Map.of("refreshToken",current)).statusCode()); }
            finally { s.executeUpdate("UPDATE sys_user SET status='Active' WHERE user_id=101"); }
        }
    }

    @Test void roleSqlFailureIs503ThroughRealHttp() throws Exception {
        try(Connection c=HardeningTestResource.connection(); Statement s=c.createStatement()) {
            s.execute("RENAME TABLE sys_role TO sys_role_fault");
            try { assertEquals(503,request("POST","/api/auth/login",null,Map.of("username","db-failure-user","password","test-password")).statusCode()); }
            finally { s.execute("RENAME TABLE sys_role_fault TO sys_role"); }
        }
    }

    @Test void blankLoginCredentialsAreAnInputErrorRatherThanAnOutage()throws Exception {
        for(Map<String,String> body:List.of(Map.of("username"," ","password","test-password"),Map.of("username","http-user","password"," "))) {
            HttpResponse<String> result=request("POST","/api/auth/login",null,body);
            assertEquals(400,result.statusCode(),result.body());
            assertFalse(result.body().contains("AUTH_DEPENDENCY_UNAVAILABLE"));
            assertFalse(result.body().contains("accessToken"));
        }
    }

    @Test void invalidCredentialsReturn401AndPersistTheRequiredAuditPeer()throws Exception {
        assertEquals(401,request("POST","/api/auth/login",null,Map.of("username","missing-account-audit","password","wrong-password")).statusCode());
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement();ResultSet r=s.executeQuery("SELECT login_ip FROM audit_login_log WHERE username='missing-account-audit' AND login_result='FAILED'")) {
            assertTrue(r.next());assertEquals("127.0.0.1",r.getString(1));
        }
    }

    @Test void websocketAndHttpUseTheSameAccountQuota() throws Exception {
        HttpResponse<String> login=request("POST","/api/auth/login",null,Map.of("username","limiter-user","password","test-password"));
        assertEquals(200,login.statusCode(),login.body());
        String token=json.readTree(login.body()).path("accessToken").asText();
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
        while(true) {
            try { if(http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:18092/readyz")).GET().build(),HttpResponse.BodyHandlers.ofString()).statusCode()==200) break; }
            catch(Exception ignored) { }
            if(System.nanoTime()>deadline) fail("Isolated network server did not start");
            Thread.sleep(100);
        }
        Frames frames=new Frames();
        WebSocket ws=http.newWebSocketBuilder().header("Authorization","Bearer "+token).buildAsync(URI.create("ws://127.0.0.1:18092/eventbus/rpc"),frames).join();
        try {
            for(int i=0;i<8;i++) {
                String id="quota-"+i;
                ws.sendText(json.writeValueAsString(Map.of("requestId",id,"service","AuthWsService","action","login","args",List.of(Map.of("username","limiter-user","password","test-password")))),true).join();
                String frame=frames.messages.poll(10,TimeUnit.SECONDS);
                assertNotNull(frame,"No WS result");
                if(i<7) assertTrue(frame.contains("accessToken"),frame);
                else assertTrue(frame.contains("LOGIN_RATE_LIMITED"),frame);
            }
        } finally { ws.sendClose(WebSocket.NORMAL_CLOSURE,"done").join(); }
    }

    private HttpResponse<String> request(String method,String path,String token,Object body) throws Exception {
        HttpRequest.Builder request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:18091"+path)).timeout(Duration.ofSeconds(10));
        if(token!=null) request.header("Authorization","Bearer "+token);
        if(body!=null) request.header("Content-Type","application/json").header("Idempotency-Key",UUID.randomUUID().toString());
        request.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        return http.send(request.build(),HttpResponse.BodyHandlers.ofString());
    }
    private static class Frames implements WebSocket.Listener {
        final BlockingQueue<String> messages=new LinkedBlockingQueue<>(); final StringBuilder pending=new StringBuilder();
        @Override public void onOpen(WebSocket ws) { ws.request(1); }
        @Override public CompletionStage<?> onText(WebSocket ws,CharSequence data,boolean last) {
            pending.append(data); if(last) {messages.add(pending.toString());pending.setLength(0);} ws.request(1); return CompletableFuture.completedFuture(null);
        }
    }
}
