package com.agentlab.toolgateway.mcp;

import com.agentlab.toolgateway.registry.ToolDefinition;
import io.modelcontextprotocol.common.McpTransportContext;
import java.util.Arrays;
import java.util.Collection;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/** 按 JWT 注入的 scope / role 校验工具调用权限。 */
public final class ToolAuthorization {

    private ToolAuthorization() {}

    public static boolean authorized(ToolDefinition definition, McpTransportContext context) {
        if (definition.requiredScopes().isEmpty() && definition.requiredRoles().isEmpty()) {
            return true;
        }
        if (context == null) {
            return false;
        }
        Set<String> grantedScopes = scopes(context.get("scope"));
        if (!grantedScopes.containsAll(definition.requiredScopes())) {
            return false;
        }
        Set<String> grantedRoles = roles(context.get("roles"));
        return grantedRoles.containsAll(
                definition.requiredRoles().stream()
                        .map(role -> role.toUpperCase(Locale.ROOT))
                        .collect(Collectors.toSet()));
    }

    private static Set<String> scopes(Object value) {
        if (value instanceof Collection<?> items) {
            return items.stream()
                    .map(String::valueOf)
                    .filter(scope -> !scope.isBlank())
                    .collect(Collectors.toSet());
        }
        if (value == null) {
            return Set.of();
        }
        // OAuth scope 既可能是空格分隔字符串，也可能是数组；两种都要接受。
        return Arrays.stream(String.valueOf(value).trim().split("\\s+"))
                .filter(scope -> !scope.isBlank())
                .collect(Collectors.toSet());
    }

    private static Set<String> roles(Object value) {
        if (value instanceof Collection<?> items) {
            return items.stream()
                    .map(String::valueOf)
                    .map(role -> role.toUpperCase(Locale.ROOT))
                    .collect(Collectors.toSet());
        }
        return Set.of();
    }
}
