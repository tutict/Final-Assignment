package com.tutict.finalassignmentcloud.traffic.service;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.jdbc.core.JdbcTemplate;
import java.net.URI;
import java.net.http.*;
import java.util.Date;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class WorkflowHttpBoundaryTest {
    @Value("${local.server.port}") int port;
    @Value("${jwt.secret.key}") String secret;
    @Autowired JdbcTemplate sql;
    long driver, vehicle, offense, appeal;
    String code;
    @BeforeEach void seed() {
        code="HTTP"+UUID.randomUUID().toString().substring(0,8);
        sql.update("INSERT INTO driver_information(name) VALUES(?)",code);driver=id();
        sql.update("INSERT INTO vehicle_information(license_plate,vehicle_type,owner_name,owner_id_card) VALUES(?,'Car','QA','QA0000000000000001')",code);vehicle=id();
        sql.update("INSERT INTO offense_type_dict(offense_code,offense_name,category) VALUES(?,?,'QA')",code,code);
        sql.update("INSERT INTO offense_record(offense_number,offense_code,offense_time,offense_location,driver_id,vehicle_id,process_status) VALUES(?,?,NOW(),'QA',?,?,'Cancelled')",code,code,driver,vehicle);offense=id();
        sql.update("INSERT INTO appeal_record(offense_id,driver_id,appeal_number,appellant_name,appellant_id_card,appeal_type,appeal_reason,appeal_time,process_status) VALUES(?,?,?,'QA','QA0000000000000001','Other','QA',NOW(),'Unprocessed')",offense,driver,code);appeal=id();
    }
    long id() { return sql.queryForObject("SELECT LAST_INSERT_ID()",Long.class); }
    @Test void conflictReturns409AndRollsBackWithoutAnOuterTestTransaction() throws Exception {
        String token=Jwts.builder().subject("qa-admin").claim("roles","ADMIN")
                .issuedAt(new Date()).expiration(new Date(System.currentTimeMillis()+60000))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(secret)),Jwts.SIG.HS256).compact();
        String key="http-"+code;
        HttpRequest request=HttpRequest.newBuilder(URI.create("http://localhost:"+port+"/api/workflow/appeals/"+appeal+"/events/START_REVIEW"))
                .header("Authorization","Bearer "+token).header("Idempotency-Key",key)
                .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString("{}")).build();
        HttpResponse<String> response=HttpClient.newHttpClient().send(request,HttpResponse.BodyHandlers.ofString());
        assertEquals(409,response.statusCode(),response.body());
        assertEquals("Unprocessed",sql.queryForObject("SELECT process_status FROM appeal_record WHERE appeal_id=?",String.class,appeal));
        assertEquals("Cancelled",sql.queryForObject("SELECT process_status FROM offense_record WHERE offense_id=?",String.class,offense));
        assertEquals(0,sql.queryForObject("SELECT COUNT(*) FROM sys_request_history WHERE idempotency_key=?",Integer.class,key));
    }
    @AfterEach void cleanup() {
        if(appeal>0)sql.update("DELETE FROM appeal_record WHERE appeal_id=?",appeal);
        if(offense>0)sql.update("DELETE FROM offense_record WHERE offense_id=?",offense);
        if(vehicle>0)sql.update("DELETE FROM vehicle_information WHERE vehicle_id=?",vehicle);
        if(driver>0)sql.update("DELETE FROM driver_information WHERE driver_id=?",driver);
        if(code!=null)sql.update("DELETE FROM offense_type_dict WHERE offense_code=?",code);
    }
}
