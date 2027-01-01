package finalassignmentbackend.service.business;

import java.util.Map;

/** Personal notification; a missing recipient is never a broadcast. */
public record BusinessNotification(String username, Map<String,Object> payload) {
    public BusinessNotification {payload=Map.copyOf(payload);}
}
