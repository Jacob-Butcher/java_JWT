package com.agentlab.toolgateway.config;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 网关配置。 */
@ConfigurationProperties(prefix = "gateway")
public record GatewayProperties(
        String toolsFile,
        String adminToken,
        List<String> allowedHosts,
        Boolean allowPrivateHosts,
        Duration defaultTimeout,
        Integer maxResponseBytes,
        List<String> passthroughHeaders,
        String mcpEndpoint) {

    public GatewayProperties {
        if (toolsFile == null || toolsFile.isBlank()) {
            toolsFile = "tools.yaml";
        }
        if (allowedHosts == null) {
            allowedHosts = List.of();
        }
        if (allowPrivateHosts == null) {
            allowPrivateHosts = false;
        }
        if (defaultTimeout == null) {
            defaultTimeout = Duration.ofSeconds(10);
        }
        if (maxResponseBytes == null || maxResponseBytes <= 0) {
            maxResponseBytes = 256 * 1024;
        }
        if (passthroughHeaders == null || passthroughHeaders.isEmpty()) {
            passthroughHeaders = List.of("Authorization");
        }
        if (mcpEndpoint == null || mcpEndpoint.isBlank()) {
            mcpEndpoint = "/mcp";
        }
    }
}
