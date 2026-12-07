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
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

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

                            // Spring Security 在请求线程上解析 JWT；把身份写入工具上下文，
                            // 供工具级鉴权与目标 API 的租户/用户路由使用。
                            Authentication authentication =
                                    SecurityContextHolder.getContext().getAuthentication();
                            if (authentication instanceof JwtAuthenticationToken jwtAuthentication) {
                                Jwt jwt = jwtAuthentication.getToken();
                                putIfPresent(context, "sub", jwt.getSubject());
                                putIfPresent(context, "tenant_id", jwt.getClaimAsString("tenant_id"));
                                // SAS 对 client_credentials 签发的 scope 是数组，用户 token 是空格分隔字符串，
                                // 原样传递，由 ToolAuthorization 统一归一化。
                                Object scope = jwt.getClaim("scope");
                                if (scope != null) {
                                    context.put("scope", scope);
                                }
                                List<String> roles = jwt.getClaimAsStringList("roles");
                                if (roles != null) {
                                    context.put("roles", roles);
                                }
                            }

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

    private static void putIfPresent(Map<String, Object> context, String key, String value) {
        if (value != null && !value.isBlank()) {
            context.put(key, value);
        }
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
