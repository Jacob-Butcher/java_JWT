package com.agentlab.toolgateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** /mcp 的 JWT 校验、claims 注入与工具级 scope/role 校验。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class McpGatewaySecurityTest {

    private static final String ISSUER = "http://issuer.test";
    private static final String KID = "test-key";
    private static final String TOOLS_FILE;
    private static final HttpServer TARGET;
    private static final HttpServer JWKS;
    private static final RSAPrivateKey PRIVATE_KEY;
    private static final AtomicReference<String> RECEIVED_AUTH = new AtomicReference<>();

    static {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair pair = generator.generateKeyPair();
            PRIVATE_KEY = (RSAPrivateKey) pair.getPrivate();
            RSAKey publicJwk =
                    new RSAKey.Builder((RSAPublicKey) pair.getPublic()).keyID(KID).build();

            JWKS = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            JWKS.createContext(
                    "/oauth2/jwks",
                    exchange ->
                            respond(
                                    exchange,
                                    "{\"keys\":[" + publicJwk.toPublicJWK().toJSONString() + "]}"));
            JWKS.start();

            TARGET = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            TARGET.createContext(
                    "/echo",
                    exchange -> {
                        RECEIVED_AUTH.set(
                                exchange.getRequestHeaders().getFirst("Authorization"));
                        respond(exchange, "{\"ok\":true}");
                    });
            TARGET.start();

            Path file = Files.createTempFile("gateway-secure-tools", ".yaml");
            Files.writeString(
                    file,
                    """
                    tools:
                      - name: echo
                        description: Echo a message
                        requiredScopes: [tools:read]
                        requiredRoles: [SUPPORT]
                        inputSchema:
                          type: object
                          properties:
                            msg: { type: string }
                        request:
                          method: GET
                          url: http://localhost:%d/echo
                          query:
                            msg: "{{msg}}"
                    """
                            .formatted(TARGET.getAddress().getPort()));
            TOOLS_FILE = file.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void gatewayProperties(DynamicPropertyRegistry registry) {
        registry.add("gateway.tools-file", () -> TOOLS_FILE);
        registry.add("gateway.allowed-hosts", () -> "localhost:" + TARGET.getAddress().getPort());
        registry.add("gateway.admin-token", () -> "test-admin");
        registry.add("gateway.auth.enabled", () -> "true");
        registry.add("gateway.auth.issuer-uri", () -> ISSUER);
        registry.add(
                "gateway.auth.jwk-set-uri",
                () -> "http://127.0.0.1:" + JWKS.getAddress().getPort() + "/oauth2/jwks");
        registry.add("gateway.auth.audience", () -> "agentlab-mcp");
    }

    @LocalServerPort int port;

    @AfterAll
    static void tearDown() {
        TARGET.stop(0);
        JWKS.stop(0);
    }

    @Test
    void rejectsRequestWithoutToken() throws Exception {
        HttpResponse<String> response = initialize(null);
        assertThat(response.statusCode()).isEqualTo(401);
    }

    @Test
    void rejectsTokenForAnotherAudience() throws Exception {
        String token = token("tools:read", List.of("SUPPORT"), "other-audience");
        assertThat(initialize(token).statusCode()).isEqualTo(401);
    }

    @Test
    void acceptsValidTokenAndPassesAuthorizationThrough() throws Exception {
        try (McpSyncClient client = client(token("tools:read", List.of("SUPPORT"), "agentlab-mcp"))) {
            assertThat(client.listTools().tools())
                    .extracting(McpSchema.Tool::name)
                    .contains("echo");

            McpSchema.CallToolResult result =
                    client.callTool(
                            McpSchema.CallToolRequest.builder("echo")
                                    .arguments(Map.of("msg", "hi"))
                                    .build());
            assertThat(result.isError()).isFalse();
            assertThat(RECEIVED_AUTH.get()).startsWith("Bearer ey");
        }
    }

    @Test
    void forbidsToolWhenRoleIsMissing() throws Exception {
        try (McpSyncClient client =
                client(token("tools:read", List.of(), "agentlab-mcp"))) {
            McpSchema.CallToolResult result =
                    client.callTool(
                            McpSchema.CallToolRequest.builder("echo")
                                    .arguments(Map.of("msg", "hi"))
                                    .build());
            assertThat(result.isError()).isTrue();
            assertThat(text(result)).contains("forbidden");
        }
    }

    @Test
    void forbidsToolWhenScopeIsMissing() throws Exception {
        try (McpSyncClient client =
                client(token("", List.of("SUPPORT"), "agentlab-mcp"))) {
            McpSchema.CallToolResult result =
                    client.callTool(
                            McpSchema.CallToolRequest.builder("echo")
                                    .arguments(Map.of("msg", "hi"))
                                    .build());
            assertThat(result.isError()).isTrue();
            assertThat(text(result)).contains("forbidden");
        }
    }

    private McpSyncClient client(String token) {
        HttpClientStreamableHttpTransport transport =
                HttpClientStreamableHttpTransport.builder("http://localhost:" + port)
                        .endpoint("/mcp")
                        .addHttpRequestCustomizer(
                                (builder, method, uri, body, context) ->
                                        builder.header("Authorization", "Bearer " + token))
                        .build();
        return McpClient.sync(transport).requestTimeout(Duration.ofSeconds(10)).build();
    }

    private HttpResponse<String> initialize(String token) throws Exception {
        HttpRequest.Builder request =
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                        .header("Content-Type", "application/json")
                        .header("Accept", "application/json, text/event-stream")
                        .POST(
                                HttpRequest.BodyPublishers.ofString(
                                        """
                                        {"jsonrpc":"2.0","id":1,"method":"initialize",
                                         "params":{"protocolVersion":"2025-11-25","capabilities":{},
                                         "clientInfo":{"name":"test","version":"1"}}}
                                        """,
                                        StandardCharsets.UTF_8));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return HttpClient.newHttpClient()
                .send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String token(String scope, List<String> roles, String audience)
            throws Exception {
        Instant now = Instant.now();
        JWTClaimsSet claims =
                new JWTClaimsSet.Builder()
                        .issuer(ISSUER)
                        .subject("service-client")
                        .audience(audience)
                        .issueTime(Date.from(now))
                        .expirationTime(Date.from(now.plusSeconds(300)))
                        // Spring Authorization Server 对 client_credentials 把 scope 签成数组。
                        .claim("scope", scope.isBlank() ? List.of() : List.of(scope))
                        .claim("roles", roles)
                        .build();
        SignedJWT jwt =
                new SignedJWT(
                        new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KID).build(), claims);
        jwt.sign(new RSASSASigner(PRIVATE_KEY));
        return jwt.serialize();
    }

    private static String text(McpSchema.CallToolResult result) {
        return ((McpSchema.TextContent) result.content().getFirst()).text();
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, String body) {
        try {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
