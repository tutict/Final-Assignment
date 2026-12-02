package finalassignmentbackend.service.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import finalassignmentbackend.entity.PaymentRecord;
import finalassignmentbackend.reliability.ReliabilityMetrics;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;

@ApplicationScoped
public class PaymentEventPublisher {
    @Inject finalassignmentbackend.offense.governance.AfterCommitBoundary afterCommitBoundary;

    @Inject
    @Channel("payment-create-out")
    Emitter<String> emitter;

    @Inject
    ObjectMapper objectMapper;

    @Inject
    ReliabilityMetrics metrics;

    public void sendCreate(String key, PaymentRecord record) {
        afterCommitBoundary.afterCommit(() -> PaymentEventPublish.send(emitter, objectMapper, metrics, key, record));
    }
}
