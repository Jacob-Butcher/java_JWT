package com.agentlab.toolgateway.execution;

import static org.assertj.core.api.Assertions.assertThat;

import com.agentlab.toolgateway.config.GatewayProperties;
import com.agentlab.toolgateway.config.HttpClientConfig;
import com.agentlab.toolgateway.registry.ToolDefinition;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Content;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class HttpToolExecutorTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static HttpServer server;
    private static ExecutorService pool;
    private static int port;
    private static HttpToolExecutor executor;

    @BeforeAll
    static void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        port = server.getAddress().getPort();
        server.createContext("/echo", exchange -> respond(exchange, 200, echoJson(exchange)));
        server.createContext("/json", exchange -> respond(exchange, 200, "{\"data\":{\"temp\":20}}"));
        server.createContext("/error", exchange -> respond(exchange, 500, "boom"));
        server.createContext("/large", exchange -> respond(exchange, 200, "a".repeat(200)));
        server.createContext(
                "/slow",
                exchange -> {
                    try {
                        Thread.sleep(2000);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    respond(exchange, 200, "late");
                });
        pool = Executors.newCachedThreadPool();
        server.setExecutor(pool);
        server.start();

        GatewayProperties properties =
                new GatewayProperties(
                        "tools.yaml",
                        "",
                        List.of("localhost:" + port),
                        false,
                        Duration.ofSeconds(2),
                        64,
                        List.of("Authorization"),
                        "/mcp",
                        null);
        HttpClient client = new HttpClientConfig().httpClient(properties);
        executor =
                new HttpToolExecutor(
                        properties,
                        new TemplateRenderer(MAPPER),
                        new TargetUrlValidator(properties),
                        MAPPER,
                        client);
    }

    @AfterAll
    static void tearDown() {
        server.stop(0);
        pool.shutdownNow();
    }

    @Test
    void executesGetWithQueryAndPassthroughAuthorization() {
        ToolDefinition tool =
                tool("echo", "/echo", "GET", Map.of("q", "{{msg}}"), Map.of("Accept", "application/json"), null, null);
        CallToolResult result =
                executor.execute(
                        tool,
                        Map.of("msg", "hello world"),
                        McpTransportContext.create(Map.of("authorization", "Bearer caller")),
                        ProgressReporter.NOOP);

        assertThat(result.isError()).isFalse();
        assertThat(text(result)).contains("q=hello world").contains("Bearer caller");
    }

    @Test
    void executesPostWithJsonBody() {
        ToolDefinition tool =
                tool(
                        "echo",
                        "/echo",
                        "POST",
                        Map.of(),
                        Map.of(),
                        Map.of("message", "{{msg}}"),
                        null);
        CallToolResult result =
                executor.execute(
                        tool, Map.of("msg", "hi"), McpTransportContext.EMPTY, ProgressReporter.NOOP);

        assertThat(result.isError()).isFalse();
        assertThat(text(result)).contains("{\\\"message\\\":\\\"hi\\\"}");
    }

    @Test
    void mapsHttpErrorToToolError() {
        ToolDefinition tool = tool("err", "/error", "GET", Map.of(), Map.of(), null, null);
        CallToolResult result =
                executor.execute(
                        tool, Map.of(), McpTransportContext.EMPTY, ProgressReporter.NOOP);

        assertThat(result.isError()).isTrue();
        assertThat(text(result)).contains("HTTP 500").contains("boom");
    }

    @Test
    void truncatesLargeResponses() {
        ToolDefinition tool = tool("large", "/large", "GET", Map.of(), Map.of(), null, null);
        CallToolResult result =
                executor.execute(
                        tool, Map.of(), McpTransportContext.EMPTY, ProgressReporter.NOOP);

        assertThat(text(result)).endsWith("...[truncated]").hasSize(64 + "\n...[truncated]".length());
    }

    @Test
    void appliesJsonPath() {
        ToolDefinition tool =
                tool("json", "/json", "GET", Map.of(), Map.of(), null, "$.data");
        CallToolResult result =
                executor.execute(
                        tool, Map.of(), McpTransportContext.EMPTY, ProgressReporter.NOOP);

        assertThat(text(result)).isEqualTo("{\"temp\":20}");
    }

    @Test
    void timesOut() {
        ToolDefinition tool =
                tool("slow", "/slow", "GET", Map.of(), Map.of(), null, null, 1);
        CallToolResult result =
                executor.execute(
                        tool, Map.of(), McpTransportContext.EMPTY, ProgressReporter.NOOP);

        assertThat(result.isError()).isTrue();
        assertThat(text(result)).contains("timed out");
    }

    @Test
    void reportsProgressWhenReporterProvided() {
        ToolDefinition tool = tool("echo", "/echo", "GET", Map.of(), Map.of(), null, null);
        List<String> reports = new ArrayList<>();
        executor.execute(
                tool,
                Map.of(),
                McpTransportContext.EMPTY,
                (progress, message) -> reports.add(progress + ":" + message));

        assertThat(reports).isNotEmpty();
        assertThat(reports.getFirst()).startsWith("0.0:");
        assertThat(reports.getLast()).startsWith("1.0:");
    }

    private static ToolDefinition tool(
            String name,
            String path,
            String method,
            Map<String, String> query,
            Map<String, String> headers,
            Object body,
            String jsonPath) {
        return tool(name, path, method, query, headers, body, jsonPath, 2);
    }

    private static ToolDefinition tool(
            String name,
            String path,
            String method,
            Map<String, String> query,
            Map<String, String> headers,
            Object body,
            String jsonPath,
            int timeoutSeconds) {
        return new ToolDefinition(
                name,
                name,
                Map.of("type", "object"),
                List.of(),
                List.of(),
                new ToolDefinition.Request(
                        method,
                        "http://localhost:" + port + path,
                        query,
                        headers,
                        body,
                        timeoutSeconds),
                jsonPath == null ? null : new ToolDefinition.Response(jsonPath));
    }

    private static String text(CallToolResult result) {
        Content content = result.content().getFirst();
        return ((TextContent) content).text();
    }

    private static String echoJson(com.sun.net.httpserver.HttpExchange exchange)
            throws IOException {
        String query = exchange.getRequestURI().getQuery();
        String auth = exchange.getRequestHeaders().getFirst("Authorization");
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        return MAPPER.writeValueAsString(
                Map.of(
                        "query", query == null ? "" : query,
                        "auth", auth == null ? "" : auth,
                        "body", body));
    }

    private static void respond(
            com.sun.net.httpserver.HttpExchange exchange, int status, String body)
            throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
