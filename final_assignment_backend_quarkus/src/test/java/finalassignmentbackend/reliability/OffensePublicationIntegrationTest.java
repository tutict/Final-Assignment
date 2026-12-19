package finalassignmentbackend.reliability;

import com.fasterxml.jackson.databind.ObjectMapper;
import finalassignmentbackend.config.login.jwt.TokenProvider;
import finalassignmentbackend.entity.OffenseRecord;
import finalassignmentbackend.service.offense.OffenseKafkaProducer;
import finalassignmentbackend.testutil.*;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.*;
import jakarta.inject.Inject;
import java.net.URI;
import java.net.http.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest @TestProfile(HardeningTestProfile.class)
@QuarkusTestResource(value=HardeningTestResource.class,restrictToAnnotatedClass=true)
@EnabledIfEnvironmentVariable(named="QUARKUS_HARDENING_MYSQL_URL",matches=".+")
class OffensePublicationIntegrationTest {
    @Inject TokenProvider tokens;
    @Inject ObjectMapper json;
    private RecordingProducer producer;

    @BeforeEach void seed()throws Exception {
        producer=new RecordingProducer();
        QuarkusMock.installMockForType(producer,OffenseKafkaProducer.class);
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {
            s.execute("SET FOREIGN_KEY_CHECKS=0");s.execute("DELETE FROM offense_record WHERE offense_id=980");
            s.execute("INSERT INTO offense_record(offense_id,offense_code,offense_number,offense_time,offense_location,vehicle_id) VALUES(980,'TEST','PUBLICATION-TEST',NOW(),'original',1)");
            s.execute("SET FOREIGN_KEY_CHECKS=1");
        }
    }

    @Test void keyedUpdatePublishesOnceAfterCommitButNotOnReplayOrRollback()throws Exception {
        String key="offense-publication-success";
        assertEquals(200,update(key,"committed").statusCode());
        assertEquals(List.of(new Publication(key,"SUCCESS","committed")),producer.publications);
        assertEquals(208,update(key,"committed").statusCode());
        assertEquals(1,producer.publications.size());
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {
            s.execute("CREATE TRIGGER fail_offense_publication_success BEFORE UPDATE ON sys_request_history FOR EACH ROW BEGIN IF NEW.idempotency_key='offense-publication-rollback' AND NEW.business_status='SUCCESS' THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='injected completion failure'; END IF; END");
            try {assertTrue(update("offense-publication-rollback","rolled-back").statusCode()>=400);}
            finally {s.execute("DROP TRIGGER fail_offense_publication_success");}
            try(ResultSet r=s.executeQuery("SELECT offense_location FROM offense_record WHERE offense_id=980")){r.next();assertEquals("committed",r.getString(1));}
        }
        assertEquals(1,producer.publications.size());
    }

    @Test void outboundFailureCannotChangeACommittedSuccessIntoFailed()throws Exception {
        producer.fail=true;String key="offense-publication-outage";
        assertEquals(200,update(key,"committed-before-outage").statusCode());
        assertEquals(List.of(new Publication(key,"SUCCESS","committed-before-outage")),producer.publications);
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement();ResultSet r=s.executeQuery("SELECT business_status FROM sys_request_history WHERE idempotency_key='offense-publication-outage'")){r.next();assertEquals("SUCCESS",r.getString(1));}
    }

    private HttpResponse<String> update(String key,String location)throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:18091/api/offenses/980"))
            .header("Authorization","Bearer "+tokens.createToken("publication-admin","ADMIN"))
            .header("Content-Type","application/json").header("Idempotency-Key",key)
            .PUT(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("offenseLocation",location)))).build(),HttpResponse.BodyHandlers.ofString());
    }
    private record Publication(String key,String ledgerStatus,String location) { }
    private static class RecordingProducer extends OffenseKafkaProducer {
        final List<Publication> publications=new CopyOnWriteArrayList<>();boolean fail;
        @Override public void sendUpdate(String key,OffenseRecord record) {
            try(Connection c=HardeningTestResource.connection();PreparedStatement s=c.prepareStatement("SELECT h.business_status,o.offense_location FROM sys_request_history h JOIN offense_record o ON o.offense_id=? WHERE h.idempotency_key=?")) {
                s.setLong(1,record.getOffenseId());s.setString(2,key);
                try(ResultSet r=s.executeQuery()){if(!r.next())throw new IllegalStateException("Published before ledger commit");publications.add(new Publication(key,r.getString(1),r.getString(2)));}
            }catch(SQLException failure){throw new IllegalStateException(failure);}
            if(fail)throw new IllegalStateException("injected outbound outage");
        }
    }
}
