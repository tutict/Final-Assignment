package finalassignmentbackend.reliability;

import finalassignmentbackend.testutil.*;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.*;
import jakarta.inject.Inject;
import java.sql.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest @TestProfile(HardeningTestProfile.class)
@QuarkusTestResource(value=HardeningTestResource.class,restrictToAnnotatedClass=true)
@EnabledIfEnvironmentVariable(named="QUARKUS_HARDENING_MYSQL_URL",matches=".+")
class LedgerTransactionIntegrationTest {
    @Test void twoFailedRetriesAcquireOnlyOneReplacement()throws Exception {
        LedgerClaim failed=store.acquire("concurrent-retry",scope,"sha256:concurrent");
        store.fail(failed,new IllegalStateException("first attempt"));
        java.util.concurrent.CountDownLatch start=new java.util.concurrent.CountDownLatch(1);
        java.util.List<java.util.concurrent.CompletableFuture<Boolean>> attempts=new java.util.ArrayList<>();
        for(int i=0;i<2;i++)attempts.add(java.util.concurrent.CompletableFuture.supplyAsync(()->{
            try {assertTrue(start.await(5,java.util.concurrent.TimeUnit.SECONDS));store.acquire("concurrent-retry",scope,"sha256:concurrent");return true;}
            catch(IdempotencyInProgressException busy){return false;}
            catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IllegalStateException(interrupted);}
        }));
        start.countDown();int owners=0;
        for(var attempt:attempts)if(attempt.get(10,java.util.concurrent.TimeUnit.SECONDS))owners++;
        assertEquals(1,owners);
    }
    @Inject LedgerExecutor ledger;
    @Inject LedgerStore store;
    @Inject LedgerHttp responses;
    @Inject TransactionProbeMapper business;
    private final LedgerScope scope=new LedgerScope("TEST_CREATE","POST","test/business");

    @Test void businessAndSuccessCommitAndTheSameRequestDoesNotWriteAgain() throws Exception {
        assertEquals(100,assertDoesNotThrow(()->ledger.execute("commit",scope,Map.of("id",100),()->{business.insert(100);return 100;},value->value)));
        assertThrows(IdempotencyReplayException.class,()->ledger.execute("commit",scope,Map.of("id",100),()->{business.insert(101);return 101;},value->value));
        assertEquals("SUCCESS",status("commit")); assertEquals(1,count(100));assertEquals(0,count(101));
    }
    @Test void failureRollsBackBusinessAndRetainsRequestFingerprint() throws Exception {
        assertThrows(IllegalStateException.class,()->ledger.execute("rollback",scope,Map.of("id",200),()->{business.insert(200);throw new IllegalStateException("injected business failure");},value->0));
        assertEquals(0,count(200));assertEquals("FAILED",status("rollback"));
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement();ResultSet r=s.executeQuery("SELECT quarkus_fingerprint,quarkus_error FROM sys_request_history WHERE idempotency_key='rollback'")) {
            assertTrue(r.next());assertTrue(r.getString(1).startsWith("sha256:"));assertTrue(r.getString(2).contains("injected"));
        }
    }
    @Test void completionFailureRollsBackAlreadyWrittenBusiness() throws Exception {
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {
            s.execute("CREATE TRIGGER fail_hardening_success BEFORE UPDATE ON sys_request_history FOR EACH ROW BEGIN IF NEW.business_status='SUCCESS' THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='injected completion failure'; END IF; END");
            try { assertThrows(RuntimeException.class,()->ledger.execute("completion-failure",scope,Map.of("id",300),()->{business.insert(300);return 300;},value->value)); }
            finally {s.execute("DROP TRIGGER fail_hardening_success");}
        }
        assertEquals(0,count(300)); assertEquals("FAILED",status("completion-failure"));
    }
    @Test void expiredOwnerCannotCommitOrFailItsReplacement() throws Exception {
        LedgerClaim old=assertDoesNotThrow(()->store.acquire("owner",scope,"sha256:owner"));
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {s.executeUpdate("UPDATE sys_request_history SET updated_at=DATE_SUB(CURRENT_TIMESTAMP,INTERVAL 3 MINUTE) WHERE idempotency_key='owner'");}
        LedgerClaim current=store.acquire("owner",scope,"sha256:owner");
        assertTrue(current.generation()>old.generation());
        assertThrows(LedgerOwnershipLostException.class,()->store.business(old,()->{business.insert(400);return 400;},value->value));
        store.fail(old,new IllegalStateException("old failure"));
        store.business(current,()->{business.insert(401);return 401;},value->value);
        store.fail(old,new IllegalStateException("late old failure"));
        assertEquals(0,count(400));assertEquals(1,count(401));assertEquals("SUCCESS",status("owner"));
    }
    @Test void ordinaryGeneralRowCannotBeUsedAsAnOperationLedger() throws Exception {
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {s.executeUpdate("INSERT INTO sys_request_history(idempotency_key,business_status,record_kind,request_params) VALUES('general','SUCCESS','GENERAL','DONE')");}
        assertThrows(IdempotencyConflictException.class,()->store.acquire("general",scope,"sha256:general"));
    }
    @Test void errorResponseCannotCommitAnEarlierBusinessWrite() throws Exception {
        jakarta.ws.rs.core.Response response=assertDoesNotThrow(()->responses.write("http-error",scope,Map.of("id",500),()->{
            business.insert(500);return jakarta.ws.rs.core.Response.serverError().build();
        }));
        assertEquals(500,response.getStatus());assertEquals(0,count(500));assertEquals("FAILED",status("http-error"));
    }
    private String status(String key)throws SQLException {
        try(Connection c=HardeningTestResource.connection();PreparedStatement s=c.prepareStatement("SELECT business_status FROM sys_request_history WHERE idempotency_key=?")){s.setString(1,key);try(ResultSet r=s.executeQuery()){assertTrue(r.next());return r.getString(1);}}
    }
    private int count(int id)throws SQLException {
        try(Connection c=HardeningTestResource.connection();PreparedStatement s=c.prepareStatement("SELECT COUNT(*) FROM quarkus_tx_probe WHERE id=?")){s.setInt(1,id);try(ResultSet r=s.executeQuery()){r.next();return r.getInt(1);}}
    }
}
