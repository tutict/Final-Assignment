package finalassignmentbackend.reliability;

import finalassignmentbackend.testutil.*;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest @TestProfile(ForwardedLoginQuotaIntegrationTest.Profile.class)
@QuarkusTestResource(value=HardeningTestResource.class,restrictToAnnotatedClass=true)
@EnabledIfEnvironmentVariable(named="QUARKUS_HARDENING_MYSQL_URL",matches=".+")
class ForwardedLoginQuotaIntegrationTest {
    @jakarta.inject.Inject finalassignmentbackend.config.login.jwt.TokenProvider tokens;
    public static class Profile extends HardeningTestProfile { }

    @jakarta.ws.rs.Path("/api/test/forwarded-peer")
    @jakarta.enterprise.context.ApplicationScoped
    public static class PeerEcho {
        @jakarta.inject.Inject io.vertx.core.http.HttpServerRequest request;
        @jakarta.inject.Inject io.vertx.ext.web.RoutingContext context;
        @jakarta.ws.rs.GET @jakarta.annotation.security.PermitAll
        public java.util.Map<String,String> peer() {
            return java.util.Map.of("requestIp",request.remoteAddress().host(),"routingIp",context.request().remoteAddress().host(),
                "forwarded",request.getHeader("X-Forwarded-For"),"scheme",request.scheme(),
                "forwardingEnabled",org.eclipse.microprofile.config.ConfigProvider.getConfig().getValue("quarkus.http.proxy.proxy-address-forwarding",Boolean.class).toString());
        }
    }

    @Test void externalPeersHaveSeparateQuotasAndCannotForgeTheForwardedAddress()throws Exception {
        for(int i=0;i<40;i++)assertEquals(401,login("127.0.0.2",18092,"proxy-a-"+i,"198.51.100.9"));
        assertEquals(401,login("127.0.0.3",18092,"proxy-b","127.0.0.2"));
        assertEquals(429,login("127.0.0.2",18092,"proxy-a-over-limit","198.51.100.10"));
    }

    @Test void forwardedMetadataComesFromTheServerRatherThanClientHeaders()throws Exception {
        String response=peer("127.0.0.5","198.51.100.9");
        assertTrue(response.contains("\"requestIp\":\"127.0.0.5\""),response);
        assertTrue(response.contains("\"scheme\":\"http\""),response);
    }

    private String peer(String localAddress,String forwarded)throws Exception {
        try(Socket socket=new Socket()) {
            socket.bind(new InetSocketAddress(localAddress,0));socket.connect(new InetSocketAddress("127.0.0.1",18092),3000);socket.setSoTimeout(10000);
            socket.getOutputStream().write(("GET /api/test/forwarded-peer HTTP/1.1\r\nHost: 127.0.0.1:18092\r\nAuthorization: Bearer "+tokens.createToken("quota-probe","ADMIN")+"\r\nX-Forwarded-For: "+forwarded+"\r\nX-Forwarded-Proto: https\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();return new String(socket.getInputStream().readAllBytes(),StandardCharsets.UTF_8);
        }
    }

    @Test void untrustedDirectPeersCannotRotateForwardedHeadersToBypassTheirQuota()throws Exception {
        for(int i=0;i<40;i++)assertEquals(401,login("127.0.0.4",18091,"direct-"+i,"198.51.100."+(i+1)));
        assertEquals(429,login("127.0.0.4",18091,"direct-over-limit","203.0.113.99"));
    }

    private int login(String localAddress,int port,String username,String forwarded)throws Exception {
        String body="{\"username\":\""+username+"\",\"password\":\"invalid\"}";
        byte[] payload=body.getBytes(StandardCharsets.UTF_8);
        try(Socket socket=new Socket()) {
            socket.bind(new InetSocketAddress(localAddress,0));
            socket.connect(new InetSocketAddress("127.0.0.1",port),3000);socket.setSoTimeout((int)Duration.ofSeconds(10).toMillis());
            String headers="POST /api/auth/login HTTP/1.1\r\nHost: 127.0.0.1:"+port+"\r\nContent-Type: application/json\r\nX-Forwarded-For: "+forwarded+"\r\nConnection: close\r\nContent-Length: "+payload.length+"\r\n\r\n";
            socket.getOutputStream().write(headers.getBytes(StandardCharsets.US_ASCII));socket.getOutputStream().write(payload);socket.getOutputStream().flush();
            String status=new BufferedReader(new InputStreamReader(socket.getInputStream(),StandardCharsets.US_ASCII)).readLine();
            assertNotNull(status,"No HTTP response");return Integer.parseInt(status.split(" ")[1]);
        }
    }
}
