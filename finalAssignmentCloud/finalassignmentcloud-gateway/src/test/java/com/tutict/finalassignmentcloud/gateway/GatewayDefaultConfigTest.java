package com.tutict.finalassignmentcloud.gateway;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class GatewayDefaultConfigTest {

    @Test
    @SuppressWarnings("unchecked")
    void defaultConfigDisablesDiscoveryLocatorAutoRoutes() throws Exception {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("application.yml")) {
            assertNotNull(in, "gateway default application.yml must be on the classpath");
            Map<String, Object> root = (Map<String, Object>) new Yaml().load(in);
            Map<String, Object> spring = (Map<String, Object>) root.get("spring");
            Map<String, Object> cloud = (Map<String, Object>) spring.get("cloud");
            Map<String, Object> gateway = (Map<String, Object>) cloud.get("gateway");

            Map<String, Object> discovery = (Map<String, Object>) gateway.get("discovery");
            Map<String, Object> locator = (Map<String, Object>) discovery.get("locator");
            assertEquals(Boolean.FALSE, locator.get("enabled"),
                    "spring.cloud.gateway.discovery.locator.enabled must be false");

            Map<String, Object> server = (Map<String, Object>) gateway.get("server");
            Map<String, Object> webflux = (Map<String, Object>) server.get("webflux");
            Map<String, Object> serverDiscovery = (Map<String, Object>) webflux.get("discovery");
            Map<String, Object> serverLocator = (Map<String, Object>) serverDiscovery.get("locator");
            assertEquals(Boolean.FALSE, serverLocator.get("enabled"),
                    "spring.cloud.gateway.server.webflux.discovery.locator.enabled must be false");
        }
    }
}
