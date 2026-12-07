package com.agentlab.toolgateway.config;

import com.agentlab.toolgateway.execution.HttpToolExecutor;
import com.agentlab.toolgateway.mcp.ToolSpecFactory;
import com.agentlab.toolgateway.registry.ToolRegistry;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.HttpServletStreamableServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** MCP Streamable HTTP 与工具注册。 */
@Configuration
public class McpConfig {

    @Bean
    public HttpServletStreamableServerTransportProvider transportProvider(
            GatewayProperties properties) {
        return HttpServletStreamableServerTransportProvider.builder()
                .mcpEndpoint(properties.mcpEndpoint())
                .contextExtractor(
                        request -> {
                            Map<String, Object> context = new LinkedHashMap<>();
                            for (String name : properties.passthroughHeaders()) {
                                if (name == null || name.isBlank()) {
                                    continue;
                                }
                                String value = request.getHeader(name);
                                if (value != null) {
                                    context.put(name.toLowerCase(Locale.ROOT), value);
                                }
                            }
                            return McpTransportContext.create(context);
                        })
                .build();
    }

    @Bean
    public ServletRegistrationBean<HttpServletStreamableServerTransportProvider> mcpServlet(
            HttpServletStreamableServerTransportProvider transportProvider,
            GatewayProperties properties) {
        ServletRegistrationBean<HttpServletStreamableServerTransportProvider> registration =
                new ServletRegistrationBean<>(transportProvider, properties.mcpEndpoint());
        registration.setName("mcpServlet");
        registration.setAsyncSupported(true);
        return registration;
    }

    @Bean(destroyMethod = "close")
    public McpSyncServer mcpServer(
            HttpServletStreamableServerTransportProvider transportProvider,
            ToolRegistry registry,
            HttpToolExecutor executor) {
        List<McpServerFeatures.SyncToolSpecification> tools =
                registry.definitions().stream()
                        .map(definition -> ToolSpecFactory.create(definition, executor))
                        .toList();
        return McpServer.sync(transportProvider)
                .serverInfo("agentlab-tool-gateway", "0.1.0")
                .instructions(
                        "Generic HTTP tool gateway. Tools are defined in tools.yaml and proxy to configured HTTP APIs.")
                .capabilities(McpSchema.ServerCapabilities.builder().tools(true).build())
                .tools(tools)
                .build();
    }
}
