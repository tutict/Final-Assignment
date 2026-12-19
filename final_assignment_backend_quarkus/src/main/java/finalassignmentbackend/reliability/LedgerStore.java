package finalassignmentbackend.reliability;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import io.agroal.api.AgroalDataSource;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.function.*;

@ApplicationScoped
public class LedgerStore {
    @Inject AgroalDataSource dataSource;

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public LedgerClaim acquire(String rawKey,LedgerScope scope,String fingerprint) {
        String key=rawKey==null?"":rawKey.trim();
        if(key.isBlank()||key.length()>100) throw new IllegalArgumentException("Idempotency-Key must contain 1–100 characters");
        String owner="quarkus:"+UUID.randomUUID();
        try(Connection c=dataSource.getConnection()) {
            String insert="INSERT INTO sys_request_history(idempotency_key,request_method,request_url,request_params,business_type,business_status,quarkus_generation,quarkus_owner,quarkus_error,quarkus_fingerprint,record_kind,created_at,updated_at) VALUES(?,?,?,?,?,'PROCESSING',1,?,'',?,'LEDGER',CURRENT_TIMESTAMP(3),CURRENT_TIMESTAMP(3)) ON DUPLICATE KEY UPDATE id=id";
            try(PreparedStatement s=c.prepareStatement(insert)) {s.setQueryTimeout(3);s.setString(1,key);s.setString(2,scope.method());s.setString(3,scope.target());s.setString(4,fingerprint);s.setString(5,scope.businessType());s.setString(6,owner);s.setString(7,fingerprint);s.executeUpdate();}
            Row row=read(c,"idempotency_key",key);
            if(row==null) throw new LedgerOwnershipLostException();
            if(!"LEDGER".equals(row.kind)||row.generation<=0||row.deleted||!matches(row,scope)||!row.fingerprint.equals(fingerprint)) throw new IdempotencyConflictException();
            if(row.owner.equals(owner)) return claim(row,key,scope,fingerprint);
            Duration age=row.updated==null?Duration.ZERO:Duration.between(row.updated,row.now);
            switch(LedgerIdempotencyDecider.decide(true,row.status,row.fingerprint,fingerprint,age)) {
                case REPLAY -> throw new IdempotencyReplayException();
                case IN_PROGRESS -> throw new IdempotencyInProgressException();
                case RETRY -> {
                    long generation=Math.addExact(row.generation,1);
                    try(PreparedStatement s=c.prepareStatement("UPDATE sys_request_history SET business_status='PROCESSING',quarkus_generation=?,quarkus_owner=?,quarkus_error='',updated_at=CURRENT_TIMESTAMP(3) WHERE id=? AND record_kind='LEDGER' AND quarkus_generation=? AND quarkus_owner=? AND business_status=?")) {
                        s.setQueryTimeout(3);s.setLong(1,generation);s.setString(2,owner);s.setLong(3,row.id);s.setLong(4,row.generation);s.setString(5,row.owner);s.setString(6,row.status);
                        if(s.executeUpdate()!=1) throw new LedgerOwnershipLostException();
                    }
                    return new LedgerClaim(row.id,key,generation,owner,fingerprint,scope);
                }
                default -> throw new IdempotencyConflictException();
            }
        } catch(SQLException e) {throw new LedgerDependencyException(e);}
    }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public <T> T business(LedgerClaim claim,Supplier<T> write,Function<T,? extends Number> id) {
        try(Connection c=dataSource.getConnection()) {
            Row row=read(c,"id",claim.id());
            if(row==null||!row.key.equals(claim.key())||row.generation!=claim.generation()||!row.owner.equals(claim.owner())||!row.fingerprint.equals(claim.fingerprint())||!matches(row,claim.scope())||!"LEDGER".equals(row.kind)||!row.status.equals("PROCESSING")||row.deleted) throw new LedgerOwnershipLostException();
            T result=write.get(); Number businessId=id.apply(result);
            try(PreparedStatement s=c.prepareStatement("UPDATE sys_request_history SET business_status='SUCCESS',business_id=?,quarkus_owner='',quarkus_error='',updated_at=CURRENT_TIMESTAMP(3) WHERE id=? AND idempotency_key=? AND quarkus_generation=? AND quarkus_owner=? AND quarkus_fingerprint=? AND record_kind='LEDGER' AND business_status='PROCESSING'")) {
                s.setQueryTimeout(3);if(businessId==null)s.setNull(1,Types.BIGINT);else s.setLong(1,businessId.longValue());
                s.setLong(2,claim.id());s.setString(3,claim.key());s.setLong(4,claim.generation());s.setString(5,claim.owner());s.setString(6,claim.fingerprint());
                if(s.executeUpdate()!=1) throw new LedgerOwnershipLostException();
            }
            return result;
        } catch(SQLException e) {throw new LedgerDependencyException(e);}
    }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public <T> T unkeyed(Supplier<T> write) {return write.get();}

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public void fail(LedgerClaim claim,Throwable error) {
        String message=error.getMessage()==null?error.getClass().getSimpleName():error.getMessage();
        if(message.codePointCount(0,message.length())>500) message=message.substring(0,message.offsetByCodePoints(0,500));
        try(Connection c=dataSource.getConnection();PreparedStatement s=c.prepareStatement("UPDATE sys_request_history SET business_status='FAILED',quarkus_owner='',quarkus_error=?,updated_at=CURRENT_TIMESTAMP(3) WHERE id=? AND idempotency_key=? AND quarkus_generation=? AND quarkus_owner=? AND quarkus_fingerprint=? AND record_kind='LEDGER' AND business_status='PROCESSING'")) {
            s.setQueryTimeout(3);s.setString(1,message);s.setLong(2,claim.id());s.setString(3,claim.key());s.setLong(4,claim.generation());s.setString(5,claim.owner());s.setString(6,claim.fingerprint());s.executeUpdate();
        } catch(SQLException e) {throw new LedgerDependencyException(e);}
    }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public int reconcile() {
        try(Connection c=dataSource.getConnection();PreparedStatement s=c.prepareStatement("UPDATE sys_request_history SET business_status='FAILED',quarkus_owner='',quarkus_error='Processing claim expired',updated_at=CURRENT_TIMESTAMP(3) WHERE record_kind='LEDGER' AND quarkus_generation>0 AND quarkus_owner<>'' AND business_status='PROCESSING' AND updated_at<DATE_SUB(CURRENT_TIMESTAMP(3),INTERVAL 2 MINUTE)")) {s.setQueryTimeout(3);return s.executeUpdate();}
        catch(SQLException e) {throw new LedgerDependencyException(e);}
    }

    private LedgerClaim claim(Row row,String key,LedgerScope scope,String fp) {return new LedgerClaim(row.id,key,row.generation,row.owner,fp,scope);}
    private Row read(Connection c,String column,Object value)throws SQLException {
        try(PreparedStatement s=c.prepareStatement("SELECT h.*,CURRENT_TIMESTAMP(3) AS ledger_now FROM sys_request_history h WHERE "+column+"=? FOR UPDATE")) {
            s.setQueryTimeout(3);s.setObject(1,value);
            try(ResultSet r=s.executeQuery()) {
                if(!r.next()) return null;
                Timestamp updated=r.getTimestamp("updated_at"),now=r.getTimestamp("ledger_now");
                return new Row(r.getLong("id"),r.getString("idempotency_key"),r.getLong("quarkus_generation"),r.getString("quarkus_owner"),r.getString("quarkus_fingerprint"),r.getString("business_type"),r.getString("request_method"),r.getString("request_url"),r.getString("business_status"),r.getString("record_kind"),updated==null?null:updated.toLocalDateTime(),now.toLocalDateTime(),r.getTimestamp("deleted_at")!=null);
            }
        }
    }
    private boolean matches(Row row,LedgerScope scope) {return Objects.equals(row.businessType,scope.businessType())&&Objects.equals(row.method,scope.method())&&Objects.equals(row.target,scope.target());}
    private record Row(long id,String key,long generation,String owner,String fingerprint,String businessType,String method,String target,String status,String kind,LocalDateTime updated,LocalDateTime now,boolean deleted) { }
}
