package finalassignmentbackend.reliability;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.WebApplicationException;
import java.util.Map;
import java.util.function.Supplier;

@ApplicationScoped
public class LedgerHttp {
    @Inject LedgerExecutor executor;
    @Inject ReliabilityMetrics metrics;

    public Response write(String key, LedgerScope scope, Object payload, Supplier<Response> callback) {
        try {
            return executor.execute(key, scope, payload, () -> {
                Response response = callback.get();
                if (response.getStatus() >= 400) throw new RejectedResponse(response);
                return response;
            }, response -> businessId(response.getEntity()));
        } catch (RejectedResponse rejected) {
            return rejected.response;
        } catch (IdempotencyReplayException replay) {
            return Response.status(208).build();
        } catch (IdempotencyInProgressException | LedgerOwnershipLostException conflict) {
            return Response.status(409).header("Retry-After", "1").build();
        } catch (IdempotencyConflictException conflict) {
            metrics.idempotencyConflict();
            return Response.status(409).build();
        } catch (PaymentOptimisticLockException conflict) {
            return Response.status(409).build();
        } catch (LedgerDependencyException dependency) {
            return Response.status(503).build();
        } catch (finalassignmentbackend.exception.BusinessException business) {
            return Response.status("CONFLICT".equals(business.getCode()) ? 409 : 400).build();
        } catch (WebApplicationException failure) {
            return failure.getResponse();
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            return Response.status(400).entity(Map.of("error", invalid.getMessage() == null ? "Invalid request" : invalid.getMessage())).build();
        } catch (RuntimeException failure) {
            if (DuplicateKeySignals.duplicateKey(failure)) return Response.status(409).build();
            return Response.status(failure instanceof org.apache.ibatis.exceptions.PersistenceException ? 503 : 500).build();
        }
    }

    private Number businessId(Object value) {
        if (value == null) return null;
        for (java.lang.reflect.Field field : value.getClass().getDeclaredFields()) {
            if (field.isAnnotationPresent(com.baomidou.mybatisplus.annotation.TableId.class)) {
                try {
                    Object id = value.getClass().getMethod("get" + Character.toUpperCase(field.getName().charAt(0)) + field.getName().substring(1)).invoke(value);
                    return id instanceof Number number ? number : null;
                } catch (ReflectiveOperationException failure) {
                    throw new IllegalStateException("Cannot read business ID", failure);
                }
            }
        }
        return null;
    }

    private static final class RejectedResponse extends RuntimeException {
        final Response response;
        RejectedResponse(Response response) {
            super("Business response rejected: HTTP " + response.getStatus());
            this.response = response;
        }
    }
}
