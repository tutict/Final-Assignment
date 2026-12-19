package finalassignmentbackend.reliability;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

@ApplicationScoped
public class LedgerFingerprint {
    private final ObjectMapper mapper;
    private final byte[] secret;
    @Inject public LedgerFingerprint(ObjectMapper mapper,@ConfigProperty(name="ledger.fingerprint-secret") Optional<String> key,
                                     @ConfigProperty(name="jwt.secret.key") String jwtKey) {
        this(mapper,key.orElse(jwtKey));
    }
    public LedgerFingerprint(String key) {this(new ObjectMapper().findAndRegisterModules(),key);}
    private LedgerFingerprint(ObjectMapper mapper,String key) {this.mapper=mapper;this.secret=key.getBytes(StandardCharsets.UTF_8);}

    public String of(LedgerScope scope,Object payload) {
        try {
            JsonNode node=requestTree(payload);
            if(node instanceof ObjectNode object) object.remove(List.of("createdAt","updatedAt","deletedAt","quarkusGeneration","quarkusOwner","quarkusError","quarkusFingerprint","recordKind"));
            Map<String,Object> value=new TreeMap<>();
            value.put("businessType",scope.businessType());value.put("method",scope.method());value.put("target",scope.target());value.put("payload",canonical(node));
            byte[] digest=MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(value));
            return "sha256:"+HexFormat.of().formatHex(digest);
        } catch(Exception e) {throw new IllegalArgumentException("Cannot fingerprint request",e);}
    }
    /** Request properties include WRITE_ONLY credentials; response serialization cannot define input identity. */
    private JsonNode requestTree(Object value) throws Exception {
        if(value==null)return mapper.nullNode();
        if(value instanceof jakarta.json.JsonValue json)return mapper.readTree(json.toString());
        if(value instanceof JsonNode json)return json.deepCopy();
        if(value instanceof Map<?,?> map) {
            ObjectNode result=mapper.createObjectNode();
            for(var entry:map.entrySet())result.set(String.valueOf(entry.getKey()),requestTree(entry.getValue()));
            return result;
        }
        if(value instanceof Iterable<?> values) {
            var result=mapper.createArrayNode();for(Object item:values)result.add(requestTree(item));return result;
        }
        if(value.getClass().isArray()) {
            var result=mapper.createArrayNode();
            for(int i=0;i<java.lang.reflect.Array.getLength(value);i++)result.add(requestTree(java.lang.reflect.Array.get(value,i)));
            return result;
        }
        if(value.getClass().isEnum()||value.getClass().getPackageName().startsWith("java."))return mapper.valueToTree(value);
        var properties=mapper.getDeserializationConfig().introspect(mapper.constructType(value.getClass())).findProperties();
        ObjectNode result=mapper.createObjectNode();boolean input=false;
        for(var property:properties) {
            if(!property.couldDeserialize())continue;
            var accessor=property.getAccessor();
            if(accessor==null)throw new IllegalArgumentException("Cannot read request property: "+property.getName());
            accessor.fixAccess(true);
            result.set(property.getName(),requestTree(accessor.getValue(value)));input=true;
        }
        return input?result:mapper.valueToTree(value);
    }
    private Object canonical(JsonNode node) throws Exception {
        if(node==null||node.isNull()) return null;
        if(node.isObject()) {
            SortedMap<String,Object> values=new TreeMap<>();
            for(Iterator<Map.Entry<String,JsonNode>> it=node.fields();it.hasNext();) {
                Map.Entry<String,JsonNode> field=it.next();String key=field.getKey();
                String normalized=key.replace("_","").toLowerCase(Locale.ROOT);
                Object value=canonical(field.getValue());
                if(Set.of("password","newpassword","oldpassword","token","accesstoken","refreshtoken").contains(normalized)) {
                    Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(secret,"HmacSHA256"));
                    value="hmac:"+HexFormat.of().formatHex(mac.doFinal(mapper.writeValueAsBytes(value)));
                }
                values.put(key,value);
            }
            return values;
        }
        if(node.isArray()) {List<Object> values=new ArrayList<>();for(JsonNode value:node) values.add(canonical(value));return values;}
        if(node.isNumber()) return node.decimalValue().stripTrailingZeros();
        if(node.isBoolean()) return node.booleanValue();
        return node.textValue();
    }
}
