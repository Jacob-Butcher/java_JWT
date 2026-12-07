package com.agentlab.toolgateway.registry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agentlab.toolgateway.config.GatewayProperties;
import com.agentlab.toolgateway.execution.TargetUrlValidator;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ToolConfigLoaderTest {

    @TempDir Path tempDir;

    private ToolConfigLoader loader(String yaml, List<String> allowedHosts) throws IOException {
        Path file = tempDir.resolve("tools.yaml");
        Files.writeString(file, yaml);
        GatewayProperties properties =
                new GatewayProperties(
                        file.toString(),
                        "",
                        allowedHosts,
                        true,
                        Duration.ofSeconds(10),
                        1024,
                        List.of("Authorization"),
                        "/mcp",
                        null);
        return new ToolConfigLoader(properties, new TargetUrlValidator(properties));
    }

    @Test
    void loadsToolDefinition() throws Exception {
        String yaml =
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
                      method: get
                      url: http://localhost:8080/echo
                      query:
                        q: "{{msg}}"
                      headers:
                        Accept: application/json
                      timeoutSeconds: 3
                """;
        List<ToolDefinition> tools = loader(yaml, List.of("localhost")).load();

        assertThat(tools).hasSize(1);
        ToolDefinition tool = tools.getFirst();
        assertThat(tool.name()).isEqualTo("echo");
        assertThat(tool.description()).isEqualTo("Echo a message");
        assertThat(tool.request().method()).isEqualTo("GET");
        assertThat(tool.request().query()).containsEntry("q", "{{msg}}");
        assertThat(tool.request().timeoutSeconds()).isEqualTo(3);
        assertThat(tool.inputSchema()).containsKey("properties");
    }

    @Test
    void loadsRequiredScopesAndRoles() throws Exception {
        String yaml =
                """
                tools:
                  - name: update_ticket
                    requiredScopes: [tickets:write]
                    requiredRoles: [SUPPORT]
                    request: { method: POST, url: http://localhost:8080/tickets }
                """;
        List<ToolDefinition> tools = loader(yaml, List.of("localhost")).load();

        assertThat(tools.getFirst().requiredScopes()).containsExactly("tickets:write");
        assertThat(tools.getFirst().requiredRoles()).containsExactly("SUPPORT");
    }

    @Test
    void rejectsBlankRequiredScope() throws Exception {
        String yaml =
                """
                tools:
                  - name: echo
                    requiredScopes: [" "]
                    request: { method: GET, url: http://localhost:8080/a }
                """;
        assertThatThrownBy(() -> loader(yaml, List.of("localhost")).load())
                .isInstanceOf(ToolConfigException.class)
                .hasMessageContaining("requiredScopes");
    }

    @Test
    void rejectsDuplicateNames() throws Exception {
        String yaml =
                """
                tools:
                  - name: echo
                    request: { method: GET, url: http://localhost:8080/a }
                  - name: echo
                    request: { method: GET, url: http://localhost:8080/b }
                """;
        assertThatThrownBy(() -> loader(yaml, List.of("localhost")).load())
                .isInstanceOf(ToolConfigException.class)
                .hasMessageContaining("duplicate");
    }

    @Test
    void rejectsUnknownMethod() throws Exception {
        String yaml =
                """
                tools:
                  - name: echo
                    request: { method: TRACE, url: http://localhost:8080/a }
                """;
        assertThatThrownBy(() -> loader(yaml, List.of("localhost")).load())
                .isInstanceOf(ToolConfigException.class)
                .hasMessageContaining("method");
    }

    @Test
    void rejectsDisallowedHost() throws Exception {
        String yaml =
                """
                tools:
                  - name: echo
                    request: { method: GET, url: http://evil.example.net/a }
                """;
        assertThatThrownBy(() -> loader(yaml, List.of("localhost")).load())
                .isInstanceOf(ToolConfigException.class)
                .hasMessageContaining("not allowed");
    }

    @Test
    void rejectsMissingEnvironmentVariable() throws Exception {
        String yaml =
                """
                tools:
                  - name: echo
                    request:
                      method: GET
                      url: http://localhost:8080/a
                      headers:
                        X-Token: ${GATEWAY_TEST_MISSING_VAR}
                """;
        assertThatThrownBy(() -> loader(yaml, List.of("localhost")).load())
                .isInstanceOf(ToolConfigException.class)
                .hasMessageContaining("GATEWAY_TEST_MISSING_VAR");
    }

    @Test
    void resolvesSystemPropertyPlaceholders() throws Exception {
        System.setProperty("GATEWAY_TEST_TOKEN", "secret");
        try {
            String yaml =
                    """
                    tools:
                      - name: echo
                        request:
                          method: GET
                          url: http://localhost:8080/a
                          headers:
                            X-Token: ${GATEWAY_TEST_TOKEN}
                    """;
            List<ToolDefinition> tools = loader(yaml, List.of("localhost")).load();
            assertThat(tools.getFirst().request().headers()).containsEntry("X-Token", "secret");
        } finally {
            System.clearProperty("GATEWAY_TEST_TOKEN");
        }
    }
}
