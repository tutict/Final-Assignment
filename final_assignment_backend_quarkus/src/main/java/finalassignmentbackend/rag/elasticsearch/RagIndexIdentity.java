package finalassignmentbackend.rag.elasticsearch;

import jakarta.json.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.TreeSet;

final class RagIndexIdentity {
    private RagIndexIdentity() { }
    static JsonObject identify(JsonObject source) {
        JsonObjectBuilder payload=Json.createObjectBuilder();
        source.forEach((key,value)->{if(!"operation_hash".equals(key))payload.add(key,value);});
        JsonObject body=payload.build();
        try {
            String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical(body).toString().getBytes(StandardCharsets.UTF_8)));
            return Json.createObjectBuilder(body).add("operation_hash",hash).build();
        } catch(java.security.NoSuchAlgorithmException impossible) {throw new IllegalStateException(impossible);}
    }
    private static JsonValue canonical(JsonValue value) {
        if(value instanceof JsonObject object) {
            JsonObjectBuilder sorted=Json.createObjectBuilder();
            for(String key:new TreeSet<>(object.keySet()))sorted.add(key,canonical(object.get(key)));
            return sorted.build();
        }
        if(value instanceof JsonArray array) {
            JsonArrayBuilder ordered=Json.createArrayBuilder();
            for(JsonValue item:array)ordered.add(canonical(item));
            return ordered.build();
        }
        if(value instanceof JsonNumber number)return Json.createValue(number.bigDecimalValue().stripTrailingZeros());
        return value;
    }
}
