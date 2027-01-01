package finalassignmentbackend.reliability;

import finalassignmentbackend.testutil.*;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.net.URI;
import java.net.http.*;
import java.sql.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest @TestProfile(HardeningTestProfile.class)
@QuarkusTestResource(value=HardeningTestResource.class,restrictToAnnotatedClass=true)
@EnabledIfEnvironmentVariable(named="QUARKUS_HARDENING_MYSQL_URL",matches=".+")
class RegistrationConcurrencyIntegrationTest {
    @Test void simultaneousFirstRegistrationsShareOneUserRole() throws Exception {
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {
            s.execute("CREATE TRIGGER delay_first_role BEFORE INSERT ON sys_role FOR EACH ROW BEGIN IF NEW.role_code='USER' THEN DO SLEEP(0.5); END IF; END");
        }
        try(var executor=Executors.newFixedThreadPool(2)) {
            CountDownLatch start=new CountDownLatch(1);
            var first=executor.submit(()->register("race-first",start));var second=executor.submit(()->register("race-second",start));
            start.countDown();assertEquals(201,first.get(20,TimeUnit.SECONDS));assertEquals(201,second.get(20,TimeUnit.SECONDS));
            try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement();ResultSet r=s.executeQuery("SELECT COUNT(*) FROM sys_user u JOIN sys_user_role ur ON ur.user_id=u.user_id JOIN sys_role role ON role.role_id=ur.role_id JOIN driver_information d ON d.auth_user_id=u.user_id WHERE u.username IN ('race-first','race-second') AND role.role_code='USER'")) {
                assertTrue(r.next());assertEquals(2,r.getInt(1));
            }
        } finally {try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()){s.execute("DROP TRIGGER delay_first_role");}}
    }
    private int register(String username,CountDownLatch start) throws Exception {
        assertTrue(start.await(5,TimeUnit.SECONDS));
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:18091/api/auth/register"))
                .header("Content-Type","application/json").header("Idempotency-Key",username)
                .POST(HttpRequest.BodyPublishers.ofString("{\"username\":\""+username+"\",\"password\":\"race-password\"}")).build(),HttpResponse.BodyHandlers.ofString()).statusCode();
    }
}
