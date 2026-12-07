package com.agentlab.toolgateway.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.agentlab.toolgateway.registry.ToolDefinition;
import io.modelcontextprotocol.common.McpTransportContext;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ToolAuthorizationTest {

    private static ToolDefinition tool(List<String> scopes, List<String> roles) {
        return new ToolDefinition(
                "tool",
                "tool",
                Map.of("type", "object"),
                scopes,
                roles,
                new ToolDefinition.Request(
                        "GET", "http://localhost/x", Map.of(), Map.of(), null, 1),
                null);
    }

    @Test
    void acceptsSpaceDelimitedScopeClaim() {
        ToolDefinition definition = tool(List.of("tools:read"), List.of());
        var context = McpTransportContext.create(Map.of("scope", "openid tools:read"));

        assertThat(ToolAuthorization.authorized(definition, context)).isTrue();
    }

    @Test
    void acceptsScopeArrayClaim() {
        ToolDefinition definition = tool(List.of("tools:read"), List.of());
        var context = McpTransportContext.create(Map.of("scope", List.of("tools:read")));

        assertThat(ToolAuthorization.authorized(definition, context)).isTrue();
    }

    @Test
    void rejectsMissingScope() {
        ToolDefinition definition = tool(List.of("tickets:write"), List.of());
        var context = McpTransportContext.create(Map.of("scope", List.of("tools:read")));

        assertThat(ToolAuthorization.authorized(definition, context)).isFalse();
    }

    @Test
    void roleMatchingIsCaseInsensitive() {
        ToolDefinition definition = tool(List.of(), List.of("support"));
        var context = McpTransportContext.create(Map.of("roles", List.of("SUPPORT")));

        assertThat(ToolAuthorization.authorized(definition, context)).isTrue();
    }

    @Test
    void rejectsMissingRole() {
        ToolDefinition definition = tool(List.of(), List.of("SUPPORT"));
        var context = McpTransportContext.create(Map.of("roles", List.of()));

        assertThat(ToolAuthorization.authorized(definition, context)).isFalse();
    }

    @Test
    void allowsToolWithoutRequirements() {
        ToolDefinition definition = tool(List.of(), List.of());

        assertThat(ToolAuthorization.authorized(definition, null)).isTrue();
    }
}
