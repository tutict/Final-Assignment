package finalassignmentbackend.testutil;

import java.util.Map;
import java.util.LinkedHashMap;

public class CacheUnavailableTestProfile extends HardeningTestProfile {
    @Override public Map<String,String> getConfigOverrides() {
        Map<String,String> config=new LinkedHashMap<>(super.getConfigOverrides());
        config.put("quarkus.redis.hosts","redis://127.0.0.1:16380");
        return config;
    }
}
