package finalassignmentbackend.reliability;

import finalassignmentbackend.testutil.*;
import finalassignmentbackend.service.driver.DriverInformationService;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.*;
import jakarta.inject.Inject;
import java.sql.*;
import java.util.Arrays;
import java.net.URI;
import java.net.http.*;
import java.nio.file.Files;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest @TestProfile(CacheUnavailableTestProfile.class)
@QuarkusTestResource(value=HardeningTestResource.class,restrictToAnnotatedClass=true)
@EnabledIfEnvironmentVariable(named="QUARKUS_HARDENING_MYSQL_URL",matches=".+")
class CacheDependencyIntegrationTest {
    @Inject DriverInformationService drivers;
    @Test void cacheUnavailableDoesNotBlockEntityReadsOrNamedBlacklistAuthentication()throws Exception {
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {
            s.execute("INSERT INTO driver_information(driver_id,name) VALUES(999,'authoritative')");
            s.execute("INSERT INTO sys_user(user_id,username,password,status) VALUES(999,'cache-independent','test-password','Active')");
            s.execute("INSERT INTO sys_role(role_id,role_code,role_name,role_type,data_scope) VALUES(1,'USER','USER','Business','Self')");
            s.execute("INSERT INTO sys_user_role(user_id,role_id) VALUES(999,1)");
        }
        long before=selects();long[] timings=new long[200];
        for(int i=0;i<timings.length;i++) {
            long start=System.nanoTime();assertEquals("authoritative",drivers.getDriverById(999L).getName());timings[i]=System.nanoTime()-start;
        }
        long queries=selects()-before;assertTrue(queries>=200,"reads did not reach MySQL: "+queries);
        Arrays.sort(timings);
        String metrics="{\"reads\":200,\"mysqlSelectDelta\":"+queries+",\"p50Ms\":"+timings[100]/1_000_000.0+",\"p95Ms\":"+timings[190]/1_000_000.0+",\"cacheRedisUnavailable\":true}";
        var measurement=HardeningTestResource.repositoryRoot().resolve("artifacts/quarkus-hardening-2026-12-01/authoritative-read-measurement.json");
        Files.createDirectories(measurement.getParent());
        Files.writeString(measurement,metrics);
        HttpRequest login=HttpRequest.newBuilder(URI.create("http://127.0.0.1:18091/api/auth/login")).header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"username\":\"cache-independent\",\"password\":\"test-password\"}")).build();
        HttpResponse<String> result=HttpClient.newHttpClient().send(login,HttpResponse.BodyHandlers.ofString());
        assertEquals(200,result.statusCode(),result.body());
    }
    private long selects()throws SQLException {
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement();ResultSet r=s.executeQuery("SHOW GLOBAL STATUS LIKE 'Com_select'")){assertTrue(r.next());return r.getLong(2);}
    }
}
