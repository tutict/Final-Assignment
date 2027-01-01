package finalassignmentbackend.reliability;

import finalassignmentbackend.exception.BusinessException;
import jakarta.ws.rs.core.Response;
import java.sql.SQLException;

/** Classification shared by legacy controller catch blocks and transaction adapters. */
public final class WriteFailureStatus {
    private WriteFailureStatus() { }
    public static Response.Status of(Exception error) {
        if(error instanceof jakarta.ws.rs.WebApplicationException http) {
            Response.Status status=Response.Status.fromStatusCode(http.getResponse().getStatus());
            return status==null?Response.Status.INTERNAL_SERVER_ERROR:status;
        }
        if(error instanceof PaymentOptimisticLockException || error instanceof IdempotencyConflictException
                || error instanceof IdempotencyInProgressException || error instanceof LedgerOwnershipLostException
                || error instanceof BusinessException business && "CONFLICT".equals(business.getCode()))
            return Response.Status.CONFLICT;
        if(DuplicateKeySignals.duplicateKey(error))return Response.Status.CONFLICT;
        for(Throwable cause=error;cause!=null;cause=cause.getCause()) {
            if(cause instanceof SQLException sql) {
                String state=sql.getSQLState();
                return state!=null&&(state.startsWith("22")||state.startsWith("23"))
                        ? Response.Status.BAD_REQUEST : Response.Status.SERVICE_UNAVAILABLE;
            }
        }
        if(error instanceof LedgerDependencyException)return Response.Status.SERVICE_UNAVAILABLE;
        return error instanceof IllegalArgumentException || error instanceof IllegalStateException
                ? Response.Status.BAD_REQUEST : Response.Status.INTERNAL_SERVER_ERROR;
    }
}
