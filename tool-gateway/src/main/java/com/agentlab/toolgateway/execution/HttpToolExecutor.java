package com.agentlab.toolgateway.execution;

import com.agentlab.toolgateway.config.GatewayProperties;
import com.agentlab.toolgateway.registry.ToolDefinition;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriUtils;

/** 执行配置中的 HTTP 请求并转换为 MCP tool result。 */
@Component
public class HttpToolExecutor {

    private static final Logger log = LoggerFactory.getLogger(HttpToolExecutor.class);
    private static final Set<String> RESTRICTED_HEADERS =
            Set.of("host", "content-length", "connection", "transfer-encoding");

    private final GatewayProperties properties;
    private final TemplateRenderer renderer;
    private final TargetUrlValidator urlValidator;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public HttpToolExecutor(
            GatewayProperties properties,
            TemplateRenderer renderer,
            TargetUrlValidator urlValidator,
            ObjectMapper objectMapper,
            HttpClient httpClient) {
        this.properties = properties;
        this.renderer = renderer;
        this.urlValidator = urlValidator;
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
    }

    public CallToolResult execute(
            ToolDefinition tool,
            Map<String, Object> arguments,
            McpTransportContext transportContext,
            ProgressReporter progress) {
        long started = System.nanoTime();
        boolean success = false;
        try {
            safeReport(progress, 0.0, "calling target API");
            URI uri = buildUri(tool, arguments);
            urlValidator.validate(uri);
            HttpRequest httpRequest = buildRequest(tool, arguments, uri, transportContext);
            HttpResponse<InputStream> response =
                    httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofInputStream());
            safeReport(progress, 0.5, "reading response");
            int status = response.statusCode();
            String body = readBounded(response.body());
            boolean error = status < 200 || status >= 300;
            if (error) {
                body = "HTTP " + status + "\n" + body;
            } else if (tool.response() != null && tool.response().jsonPath() != null) {
                body = applyJsonPath(body, tool.response().jsonPath());
            }
            log.info(
                    "tool={} method={} host={} status={} elapsedMs={}",
                    tool.name(),
                    tool.request().method(),
                    uri.getHost(),
                    status,
                    elapsedMs(started));
            success = !error;
            return result(body, error);
        } catch (ToolExecutionException e) {
            log.warn("tool={} rejected: {}", tool.name(), e.getMessage());
            return result(e.getMessage(), true);
        } catch (HttpTimeoutException e) {
            log.warn("tool={} timed out after {}ms", tool.name(), elapsedMs(started));
            return result("request timed out", true);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return result("request interrupted", true);
        } catch (IOException e) {
            log.warn("tool={} failed after {}ms: {}", tool.name(), elapsedMs(started), e.toString());
            return result("request failed", true);
        } catch (Exception e) {
            log.warn("tool={} failed after {}ms", tool.name(), elapsedMs(started), e);
            return result("tool execution failed", true);
        } finally {
            safeReport(progress, 1.0, success ? "done" : "failed");
        }
    }

    private void safeReport(ProgressReporter progress, double value, String message) {
        try {
            progress.report(value, message);
        } catch (Exception e) {
            // 进度通知失败不能影响工具结果。
            log.debug("progress notification failed: {}", e.toString());
        }
    }

    private URI buildUri(ToolDefinition tool, Map<String, Object> arguments) {
        StringBuilder url = new StringBuilder(renderer.renderPath(tool.request().url(), arguments));
        boolean first = !url.toString().contains("?");
        for (Map.Entry<String, String> entry : tool.request().query().entrySet()) {
            String value = renderer.renderRaw(entry.getValue(), arguments);
            url.append(first ? '?' : '&');
            url.append(UriUtils.encodeQueryParam(entry.getKey(), StandardCharsets.UTF_8))
                    .append('=')
                    .append(UriUtils.encodeQueryParam(value, StandardCharsets.UTF_8));
            first = false;
        }
        try {
            return URI.create(url.toString());
        } catch (IllegalArgumentException e) {
            throw new ToolExecutionException("invalid request URL", e);
        }
    }

    private HttpRequest buildRequest(
            ToolDefinition tool,
            Map<String, Object> arguments,
            URI uri,
            McpTransportContext transportContext) {
        int timeoutSeconds =
                tool.request().timeoutSeconds() == null
                        ? (int) Math.max(1, properties.defaultTimeout().toSeconds())
                        : tool.request().timeoutSeconds();
        HttpRequest.Builder builder =
                HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(timeoutSeconds));

        boolean contentTypeSet = false;
        for (Map.Entry<String, String> header : tool.request().headers().entrySet()) {
            if (!RESTRICTED_HEADERS.contains(header.getKey().toLowerCase(Locale.ROOT))) {
                builder.header(header.getKey(), renderer.renderRaw(header.getValue(), arguments));
                if ("content-type".equalsIgnoreCase(header.getKey())) {
                    contentTypeSet = true;
                }
            }
        }
        for (String name : properties.passthroughHeaders()) {
            if (name == null || name.isBlank()) {
                continue;
            }
            Object value = transportContext.get(name.toLowerCase(Locale.ROOT));
            if (value != null
                    && !String.valueOf(value).isBlank()
                    && !RESTRICTED_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                // 透传头覆盖同名静态头，避免发送多个 Authorization。
                builder.setHeader(name, String.valueOf(value));
            }
        }

        Object body = tool.request().body();
        if (body == null) {
            builder.method(tool.request().method(), HttpRequest.BodyPublishers.noBody());
        } else {
            Object rendered = renderer.renderBody(body, arguments);
            String json = renderer.toJson(rendered);
            if (!contentTypeSet) {
                builder.setHeader("Content-Type", "application/json");
            }
            builder.method(
                    tool.request().method(),
                    HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
        }
        try {
            return builder.build();
        } catch (IllegalArgumentException e) {
            throw new ToolExecutionException("invalid HTTP request: " + e.getMessage(), e);
        }
    }

    private String readBounded(InputStream input) throws IOException {
        try (InputStream body = input) {
            int max = properties.maxResponseBytes();
            byte[] bytes = body.readNBytes(max + 1);
            boolean truncated = bytes.length > max;
            if (truncated) {
                bytes = Arrays.copyOf(bytes, max);
            }
            String text = new String(bytes, StandardCharsets.UTF_8);
            return truncated ? text + "\n...[truncated]" : text;
        }
    }

    private String applyJsonPath(String body, String jsonPath) {
        try {
            Object value = JsonPath.read(body, jsonPath);
            return value instanceof String text ? text : objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new ToolExecutionException("response does not match jsonPath: " + jsonPath, e);
        }
    }

    private CallToolResult result(String text, boolean error) {
        String content = text == null || text.isBlank() ? (error ? "tool execution failed" : "") : text;
        return CallToolResult.builder()
                .content(List.of(new TextContent(content)))
                .isError(error)
                .build();
    }

    private long elapsedMs(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }
}
