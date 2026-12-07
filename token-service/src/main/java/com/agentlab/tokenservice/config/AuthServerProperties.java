package com.agentlab.tokenservice.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 授权服务器配置。 */
@ConfigurationProperties(prefix = "auth")
public record AuthServerProperties(
        String user,
        String password,
        String tenantId,
        String audience,
        String keyId,
        String keyFile,
        String mcpClientId,
        List<String> mcpRedirectUris,
        String serviceClientId,
        String serviceClientSecret,
        String logoutRedirectUri) {

    public AuthServerProperties {
        if (user == null || user.isBlank()) {
            user = "demo";
        }
        if (password == null || password.isBlank()) {
            password = "demo";
        }
        if (tenantId == null || tenantId.isBlank()) {
            tenantId = "t1";
        }
        if (audience == null || audience.isBlank()) {
            audience = "agentlab-mcp";
        }
        if (keyId == null || keyId.isBlank()) {
            keyId = "auth-server-1";
        }
        if (mcpClientId == null || mcpClientId.isBlank()) {
            mcpClientId = "mcp-client";
        }
        if (mcpRedirectUris == null || mcpRedirectUris.isEmpty()) {
            mcpRedirectUris =
                    List.of(
                            "http://127.0.0.1:8080/callback",
                            "http://localhost:8080/callback",
                            // Docker 部署的 Python agent-lab：宿主机 8081 映射容器 8080
                            "http://127.0.0.1:8081/callback",
                            "http://localhost:8081/callback");
        }
        if (serviceClientId == null || serviceClientId.isBlank()) {
            serviceClientId = "service-client";
        }
        if (serviceClientSecret == null || serviceClientSecret.isBlank()) {
            serviceClientSecret = "service-secret";
        }
        if (logoutRedirectUri == null || logoutRedirectUri.isBlank()) {
            logoutRedirectUri = "/login?logout";
        }
    }
}
