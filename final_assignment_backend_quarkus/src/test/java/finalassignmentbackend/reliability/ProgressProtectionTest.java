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
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest @TestProfile(HardeningTestProfile.class)
@QuarkusTestResource(value=HardeningTestResource.class,restrictToAnnotatedClass=true)
@EnabledIfEnvironmentVariable(named="QUARKUS_HARDENING_MYSQL_URL",matches=".+")
class ProgressProtectionTest {
    @Test void protectedMetadataIsRejectedByTheActualHttpJsonBinding()throws Exception {
        for(String field:List.of("recordKind","record_kind","quarkusOwner","quarkus_owner","quarkusGeneration","quarkusFingerprint")) {
            Map<String,Object> body=new HashMap<>();body.put("businessType","GENERAL");body.put(field,field.contains("Generation")?1:"LEDGER");
            assertEquals(400,request("POST","/api/progress","progress-user","USER","metadata-"+field,body).statusCode(),field);
        }
    }
    @Test void existingFlutterProgressPayloadAndReturnedObjectCanStillBeEdited()throws Exception {
        Map<String,Object> payload=new HashMap<>();
        payload.put("id",null);payload.put("businessType","Review my appeal");payload.put("title","Review my appeal");
        payload.put("businessStatus","Pending");payload.put("status","Pending");
        payload.put("requestParams","ordinary details");payload.put("details","ordinary details");
        payload.put("username","progress-other");payload.put("createdAt","2000-01-01T00:00:00");payload.put("submitTime","2000-01-01T00:00:00");
        for(String field:List.of("appealId","deductionId","driverId","fineId","vehicleId","offenseId"))payload.put(field,null);
        var created=request("POST","/api/progress","progress-user","USER","flutter-progress",payload);
        assertEquals(201,created.statusCode(),created.body());
        var record=json.readTree(created.body());assertEquals("Review my appeal",record.path("businessType").asText());assertEquals(701,record.path("userId").asInt());
        assertFalse(record.path("createdAt").asText().startsWith("2000"));
        Map<String,Object> returned=json.readValue(created.body(),Map.class);returned.put("businessStatus","Completed");returned.put("status","Completed");
        assertEquals(200,request("PUT","/api/progress/"+record.path("id").asLong(),"progress-admin","ADMIN",null,returned).statusCode());
        assertEquals(208,request("POST","/api/progress","progress-user","USER","flutter-progress",payload).statusCode());
    }
    @Inject TokenProvider tokens;
    @Inject ObjectMapper json;
    private final HttpClient http=HttpClient.newHttpClient();
    @BeforeAll static void seed()throws Exception {
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {
            s.execute("INSERT INTO sys_user(user_id,username,password,status) VALUES(701,'progress-user','test','Active'),(702,'progress-other','test','Active')");
            s.execute("INSERT INTO sys_request_history(id,idempotency_key,business_type,business_status,record_kind) VALUES(801,'protected-ledger','PAYMENT_STATUS','SUCCESS','LEDGER'),(802,'protected-legacy','GENERAL','PENDING','LEGACY')");
        }
    }
    @Test void userCannotForgePaymentSuccess()throws Exception {
        assertEquals(400,request("POST","/api/progress","progress-user","USER","forged",Map.of("businessType","PAYMENT_STATUS","businessStatus","SUCCESS")).statusCode());
    }
    @Test void adminCannotEditOrDeleteManagedAndUnclassifiedRows()throws Exception {
        for(int id:List.of(801,802)) {
            assertEquals(409,request("PUT","/api/progress/"+id,"progress-admin","ADMIN",null,Map.of("businessStatus","FAILED")).statusCode());
            assertEquals(409,request("DELETE","/api/progress/"+id,"progress-admin","ADMIN",null,null).statusCode());
        }
    }
    @Test void generalReplayChecksCreatorAndOriginalPayloadAfterAnEdit()throws Exception {
        Map<String,Object> payload=Map.of("requestParams","original","businessStatus","PENDING");
        HttpResponse<String> created=request("POST","/api/progress","progress-user","USER","general-replay",payload);
        assertEquals(201,created.statusCode(),created.body());
        long id=json.readTree(created.body()).get("id").asLong();
        assertEquals(200,request("PUT","/api/progress/"+id,"progress-admin","ADMIN",null,Map.of("requestParams","edited","businessStatus","SUCCESS")).statusCode());
        assertEquals(208,request("POST","/api/progress","progress-user","USER","general-replay",payload).statusCode());
        assertEquals(409,request("POST","/api/progress","progress-other","USER","general-replay",payload).statusCode());
        assertEquals(409,request("POST","/api/progress","progress-user","USER","general-replay",Map.of("requestParams","changed")).statusCode());
        assertEquals(204,request("DELETE","/api/progress/"+id,"progress-admin","ADMIN",null,null).statusCode());
    }
    private HttpResponse<String> request(String method,String path,String user,String role,String key,Object payload)throws Exception {
        HttpRequest.Builder r=HttpRequest.newBuilder(URI.create("http://127.0.0.1:18091"+path)).header("Authorization","Bearer "+tokens.createToken(user,role));
        if(key!=null)r.header("Idempotency-Key",key);
        if(payload!=null)r.header("Content-Type","application/json");
        return http.send(r.method(method,payload==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload))).build(),HttpResponse.BodyHandlers.ofString());
    }
}
