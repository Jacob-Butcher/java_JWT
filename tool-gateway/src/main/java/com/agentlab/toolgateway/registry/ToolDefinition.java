package com.agentlab.toolgateway.registry;

import java.util.List;
import java.util.Map;

/** 一个配置驱动的 MCP 工具定义。 */
public record ToolDefinition(
        String name,
        String description,
        Map<String, Object> inputSchema,
        List<String> requiredScopes,
        List<String> requiredRoles,
        Request request,
        Response response) {

    public ToolDefinition {
        requiredScopes = requiredScopes == null ? List.of() : List.copyOf(requiredScopes);
        requiredRoles = requiredRoles == null ? List.of() : List.copyOf(requiredRoles);
    }

    public boolean readOnly() {
        return request != null && request.readOnly();
    }

    /** HTTP 请求模板。 */
    public record Request(
            String method,
            String url,
            Map<String, String> query,
            Map<String, String> headers,
            Object body,
            Integer timeoutSeconds) {

        public boolean readOnly() {
            return "GET".equals(method) || "HEAD".equals(method) || "OPTIONS".equals(method);
        }
    }

    /** 响应处理配置。 */
    public record Response(String jsonPath) {}
}
