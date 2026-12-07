# Gateway JWT 校验补丁说明

> 状态:**已合入** `tool-gateway`。本文保留为设计与实现说明;实际代码见
> `tool-gateway/src/main/java/com/agentlab/toolgateway/config/SecurityConfig.java`、
> `McpConfig.java`、`mcp/ToolAuthorization.java`。在此基础上额外增加了 audience 校验。

目标:让 `localhost:8082/mcp` 只接受 Auth Server(Spring Authorization Server)签发的 JWT,并把用户/租户/scope 注入工具调用上下文。

## 1. 增加依赖

`tool-gateway/pom.xml`:

```xml
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-oauth2-resource-server</artifactId>
</dependency>
```

## 2. 配置 Resource Server

`tool-gateway/src/main/resources/application.yml`:

```yaml
spring:
  security:
    oauth2:
      resourceserver:
        jwt:
          issuer-uri: ${TOKEN_ISSUER:http://localhost:9000}
          jwk-set-uri: ${TOKEN_JWKS_URI:http://localhost:9000/oauth2/jwks}
```

> 本地开发两者都写;生产可只写 `issuer-uri`,由 discovery 找 JWKS。

## 3. 增加 SecurityConfig

`tool-gateway/src/main/java/com/agentlab/toolgateway/config/SecurityConfig.java`:

```java
package com.agentlab.toolgateway.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(
                        auth ->
                                auth.requestMatchers("/health", "/oauth2/jwks")
                                        .permitAll()
                                        // /admin 由 AdminTokenFilter 单独校验
                                        .requestMatchers("/admin/**")
                                        .permitAll()
                                        .requestMatchers("/mcp")
                                        .authenticated()
                                        .anyRequest()
                                        .authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()));
        return http.build();
    }
}
```

> `/mcp` 是 Servlet;Security filter 同样生效。MCP 客户端必须在 HTTP 请求头带 `Authorization: Bearer <JWT>`。

## 4. 把 claims 注入 McpTransportContext

修改 `tool-gateway/src/main/java/com/agentlab/toolgateway/config/McpConfig.java` 的 `contextExtractor`:

```java
.contextExtractor(
        request -> {
            Map<String, Object> context = new LinkedHashMap<>();

            // 已认证用户的 claims(Spring Security 在请求线程上设置)
            Authentication authentication =
                    SecurityContextHolder.getContext().getAuthentication();
            if (authentication instanceof JwtAuthenticationToken jwtAuth) {
                Jwt jwt = jwtAuth.getToken();
                context.put("sub", jwt.getSubject());
                context.put("tenant_id", jwt.getClaimAsString("tenant_id"));
                context.put("scope", jwt.getClaimAsString("scope"));
                context.put("roles", jwt.getClaimAsStringList("roles"));
            }

            // 原有透传头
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
```

需要的 import:

```java
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
```

## 5. 工具级 scope/role 校验

### 5.1 扩展 tools.yaml

```yaml
  - name: update_ticket
    description: 更新工单
    requiredScopes: [tickets:write]
    requiredRoles: [support]
    inputSchema: ...
```

### 5.2 扩展 ToolDefinition

`registry/ToolDefinition.java` 增加:

```java
public record ToolDefinition(
        String name,
        String description,
        Map<String, Object> inputSchema,
        List<String> requiredScopes,
        List<String> requiredRoles,
        Request request,
        Response response) {}
```

`ToolConfigLoader` 读取并校验这两个字段(缺省为空列表)。

### 5.3 在 ToolSpecFactory 中鉴权

```java
.callHandler(
        (exchange, request) -> {
            McpTransportContext context = exchange.transportContext();
            if (!authorized(definition, context)) {
                return McpSchema.CallToolResult.builder()
                        .content(List.of(new McpSchema.TextContent("forbidden: insufficient scope/role")))
                        .isError(true)
                        .build();
            }
            // 原有 progress + executor 逻辑
        })
```

`authorized` 示例:

```java
private static boolean authorized(
        ToolDefinition definition, McpTransportContext context) {
    String scope = String.valueOf(context.get("scope") == null ? "" : context.get("scope"));
    Set<String> grantedScopes = Arrays.stream(scope.split("\\s+"))
            .filter(s -> !s.isBlank())
            .collect(Collectors.toSet());
    if (!grantedScopes.containsAll(definition.requiredScopes())) {
        return false;
    }
    Object rolesValue = context.get("roles");
    Set<String> grantedRoles =
            rolesValue instanceof Collection<?> c
                    ? c.stream().map(String::valueOf).collect(Collectors.toSet())
                    : Set.of();
    return grantedRoles.containsAll(definition.requiredRoles());
}
```

> `tools/list` 过滤只能隐藏工具,不能替代这里的 handler 鉴权。

## 6. 可选:绑定 session 与用户

Streamable HTTP 用 `Mcp-Session-Id` 定位会话。建议在认证后的 Filter 中记录:

```text
sessionId -> sub
```

后续请求若 `sub` 不一致,返回 404(与未知 session 一致,避免泄露存在性)。

## 7. 验证

1. 启动 Auth Server:

```bash
cd token-service
mvn spring-boot:run
```

2. 取一个服务 token(最快验证 Gateway 鉴权):

```bash
TOKEN=$(curl -s -X POST http://localhost:9000/oauth2/token \
  -u 'service-client:service-secret' \
  -H 'Content-Type: application/x-www-form-urlencoded' \
  -d 'grant_type=client_credentials&scope=tools%3Aread' \
  | jq -r .access_token)
```

用户 token 走 Authorization Code + PKCE,浏览器访问:

```text
http://localhost:9000/oauth2/authorize?response_type=code&client_id=mcp-client
&redirect_uri=http://127.0.0.1:8080/callback
&scope=openid%20profile%20tools:read%20tickets:write
&code_challenge=<S256>&code_challenge_method=S256&state=<random>
```

3. 调用 MCP:

```bash
curl -s http://localhost:8082/mcp \
  -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -H 'Accept: application/json, text/event-stream' \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"curl","version":"1"}}}'
```

4. 无 token 应返回 401;缺 scope 的 tool 调用应返回 `isError=true`。
