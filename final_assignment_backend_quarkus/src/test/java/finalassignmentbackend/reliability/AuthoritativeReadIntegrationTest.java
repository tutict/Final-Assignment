package finalassignmentbackend.reliability;

import finalassignmentbackend.testutil.*;
import finalassignmentbackend.service.driver.DriverInformationService;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.*;
import jakarta.inject.Inject;
import java.sql.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest @TestProfile(HardeningTestProfile.class)
@QuarkusTestResource(value=HardeningTestResource.class,restrictToAnnotatedClass=true)
@EnabledIfEnvironmentVariable(named="QUARKUS_HARDENING_MYSQL_URL",matches=".+")
class AuthoritativeReadIntegrationTest {
    @Inject DriverInformationService drivers;
    @Test void warmedIdReadSeesCommittedExternalChangesAndDeletion()throws Exception {
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {
            s.execute("INSERT INTO driver_information(driver_id,name) VALUES(991,'before')");
            assertEquals("before",drivers.getDriverById(991L).getName());
            s.execute("UPDATE driver_information SET name='after' WHERE driver_id=991");
            assertEquals("after",drivers.getDriverById(991L).getName());
            s.execute("UPDATE driver_information SET deleted_at=NOW() WHERE driver_id=991");
            assertNull(drivers.getDriverById(991L));
        }
    }
}
