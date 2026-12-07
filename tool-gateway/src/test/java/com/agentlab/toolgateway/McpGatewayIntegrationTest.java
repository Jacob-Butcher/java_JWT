package com.agentlab.toolgateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class McpGatewayIntegrationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final HttpServer TARGET;
    private static final int TARGET_PORT;
    private static final Path TOOLS_FILE;
    private static final AtomicReference<String> RECEIVED_AUTH = new AtomicReference<>();

    static {
        try {
            TARGET = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            TARGET_PORT = TARGET.getAddress().getPort();
            TARGET.createContext(
                    "/echo",
                    exchange -> {
                        RECEIVED_AUTH.set(
                                exchange.getRequestHeaders().getFirst("Authorization"));
                        String query = exchange.getRequestURI().getQuery();
                        String body =
                                MAPPER.writeValueAsString(
                                        Map.of("ok", true, "query", query == null ? "" : query));
                        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                        exchange.sendResponseHeaders(200, bytes.length);
                        exchange.getResponseBody().write(bytes);
                        exchange.close();
                    });
            TARGET.start();
            TOOLS_FILE = Files.createTempFile("gateway-tools", ".yaml");
            Files.writeString(
                    TOOLS_FILE,
                    """
                    tools:
                      - name: echo
                        description: Echo a message
                        inputSchema:
                          type: object
                          properties:
                            msg: { type: string }
                          required: [msg]
                        request:
                          method: GET
                          url: http://localhost:%d/echo
                          query:
                            msg: "{{msg}}"
                    """
                            .formatted(TARGET_PORT));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @DynamicPropertySource
    static void gatewayProperties(DynamicPropertyRegistry registry) {
        registry.add("gateway.tools-file", TOOLS_FILE::toString);
        registry.add("gateway.allowed-hosts", () -> "localhost:" + TARGET_PORT);
        registry.add("gateway.admin-token", () -> "test-admin");
        registry.add("gateway.passthrough-headers", () -> "Authorization");
        // 本测试只验证 MCP 行为；鉴权由 McpGatewaySecurityTest 覆盖。
        registry.add("gateway.auth.enabled", () -> "false");
    }

    @LocalServerPort int port;

    @AfterAll
    static void tearDown() {
        TARGET.stop(0);
    }

    @Test
    void listsAndCallsToolWithAuthorizationPassthrough() throws Exception {
        HttpClientStreamableHttpTransport transport =
                HttpClientStreamableHttpTransport.builder("http://localhost:" + port)
                        .endpoint("/mcp")
                        .addHttpRequestCustomizer(
                                (builder, method, uri, body, context) ->
                                        builder.header("Authorization", "Bearer caller-token"))
                        .build();
        List<McpSchema.ProgressNotification> progress = new CopyOnWriteArrayList<>();
        McpSyncClient client =
                McpClient.sync(transport)
                        .requestTimeout(Duration.ofSeconds(10))
                        .progressConsumer(progress::add)
                        .build();
        try {
            client.initialize();
            List<McpSchema.Tool> tools = client.listTools().tools();
            assertThat(tools).extracting(McpSchema.Tool::name).contains("echo");

            McpSchema.CallToolResult result =
                    client.callTool(
                            McpSchema.CallToolRequest.builder("echo")
                                    .arguments(Map.of("msg", "hi"))
                                    .progressToken("progress-1")
                                    .build());
            assertThat(result.isError()).isFalse();
            assertThat(text(result)).contains("\"ok\":true").contains("msg=hi");
            assertThat(RECEIVED_AUTH.get()).isEqualTo("Bearer caller-token");

            for (int i = 0; i < 20 && progress.size() < 2; i++) {
                Thread.sleep(50);
            }
            assertThat(progress).isNotEmpty();
            assertThat(progress.getFirst().progressToken()).isEqualTo("progress-1");
            assertThat(progress.getFirst().progress()).isEqualTo(0.0);
            assertThat(progress.getLast().progress()).isEqualTo(1.0);
        } finally {
            client.close();
        }
    }

    @Test
    void adminRequiresToken() throws Exception {
        HttpClient http = HttpClient.newHttpClient();
        HttpResponse<String> unauthorized =
                http.send(
                        HttpRequest.newBuilder(URI.create(url("/admin/tools"))).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
        assertThat(unauthorized.statusCode()).isEqualTo(401);

        HttpResponse<String> authorized =
                http.send(
                        HttpRequest.newBuilder(URI.create(url("/admin/tools")))
                                .header("X-Admin-Token", "test-admin")
                                .GET()
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        assertThat(authorized.statusCode()).isEqualTo(200);
        assertThat(authorized.body()).contains("echo");
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    private static String text(McpSchema.CallToolResult result) {
        return ((McpSchema.TextContent) result.content().getFirst()).text();
    }
}
