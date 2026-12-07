# Auth Server (Spring Authorization Server)

标准 **OAuth 2.1 / OIDC 授权服务器**,为 MCP Gateway 签发 JWT。

- 端口:`9000`
- 用户登录:Spring Security 表单登录(`/login`)
- MCP 客户端:Authorization Code + PKCE(public client)
- 服务间:client_credentials
- 签名:RSA 2048 / RS256,通过 `/oauth2/jwks` 暴露公钥

## 快速开始

```bash
cd token-service
mvn spring-boot:run
```

打开登录页:http://localhost:9000/login(默认 `demo` / `demo`)

发现端点:

```bash
curl -s http://localhost:9000/.well-known/oauth-authorization-server | jq
```

JWKS:

```bash
curl -s http://localhost:9000/oauth2/jwks | jq
```

## 端点

| 端点 | 说明 |
|---|---|
| `GET /.well-known/oauth-authorization-server` | OAuth 2.1 元数据 |
| `GET /.well-known/openid-configuration` | OIDC 元数据 |
| `GET /oauth2/authorize` | Authorization Code + PKCE |
| `POST /oauth2/token` | code / refresh_token / client_credentials |
| `GET /oauth2/jwks` | RSA 公钥 |
| `GET /userinfo` | OIDC userinfo(需要 `openid` scope) |
| `GET /login` | 表单登录 |
| `GET /logout` | 退出登录，清 `JSESSIONID` 并跳转 `AUTH_LOGOUT_REDIRECT_URI` |
| `GET /health` | 探活 |

## 客户端

| client_id | 类型 | grant | 用途 |
|---|---|---|---|
| `mcp-client` | public + PKCE | authorization_code, refresh_token | 用户登录后给 MCP 客户端签发 token |
| `service-client` | confidential | client_credentials | 服务间调用 |

默认 secret:`service-secret`(演示用,生产必须修改)。

注册 scope:`openid profile tools:read tickets:write`。

## 获取 token

### 用户 token(Authorization Code + PKCE)

1. 浏览器访问 `/oauth2/authorize`,登录后重定向到配置的 `redirect_uri`
2. 用返回的 `code` + `code_verifier` 调 `/oauth2/token`
3. 得到 access_token / refresh_token

示例授权 URL(需自己生成 `code_challenge`):

```text
http://localhost:9000/oauth2/authorize
  ?response_type=code
  &client_id=mcp-client
  &redirect_uri=http://127.0.0.1:8080/callback
  &scope=openid%20profile%20tools:read%20tickets:write
  &code_challenge=<S256>
  &code_challenge_method=S256
  &state=<random>
```

换取 token:

```bash
curl -s -X POST http://localhost:9000/oauth2/token \
  -H 'Content-Type: application/x-www-form-urlencoded' \
  -d 'grant_type=authorization_code' \
  -d 'client_id=mcp-client' \
  -d 'code=<code>' \
  -d 'redirect_uri=http://127.0.0.1:8080/callback' \
  -d 'code_verifier=<verifier>'
```

### 服务 token(client_credentials)

```bash
curl -s -X POST http://localhost:9000/oauth2/token \
  -u 'service-client:service-secret' \
  -H 'Content-Type: application/x-www-form-urlencoded' \
  -d 'grant_type=client_credentials&scope=tools%3Aread'
```

响应:

```json
{
  "access_token": "eyJ...",
  "token_type": "Bearer",
  "expires_in": 899,
  "scope": "tools:read"
}
```

### Token claims

用户 access token 示例:

```json
{
  "iss": "http://localhost:9000",
  "sub": "demo",
  "aud": "agentlab-mcp",
  "roles": ["SUPPORT"],
  "tenant_id": "t1",
  "scope": "openid profile tools:read tickets:write",
  "exp": ...
}
```

## Gateway 集成(已实现)

`tool-gateway` 已作为 Resource Server 接入:

1. `/mcp` 要求 `Authorization: Bearer <access_token>`
2. 校验签名、`iss`、`aud`、过期时间
3. `sub/tenant_id/scope/roles` 注入 MCP 工具上下文
4. 工具按 `requiredScopes` / `requiredRoles` 鉴权

`java-agent` 用 `service-client` 走 `client_credentials` 自动取 token 并刷新；
配置项见 [`java-agent/README.md`](../java-agent/README.md)。

## MCP 客户端配置

如果客户端支持 MCP OAuth 发现,直接指向 Gateway:

```json
{
  "mcpServers": {
    "tool-gateway": {
      "type": "http",
      "url": "http://localhost:8082/mcp"
    }
  }
}
```

如果客户端只支持静态 header,需要先用上面的授权码流程拿到 token:

```json
{
  "mcpServers": {
    "tool-gateway": {
      "type": "http",
      "url": "http://localhost:8082/mcp",
      "headers": { "Authorization": "Bearer <access_token>" }
    }
  }
}
```

> 静态 token 15 分钟过期;生产建议使用支持 OAuth 的客户端,或加一个 BFF/代理负责刷新。

## 配置

| 环境变量 | 默认值 | 说明 |
|---|---|---|
| `AUTH_ISSUER` | `http://localhost:9000` | 必须与 Gateway 校验的 issuer 一致 |
| `AUTH_USER` / `AUTH_PASSWORD` | `demo` / `demo` | 演示用户;生产替换 UserDetailsService |
| `AUTH_TENANT_ID` | `t1` | 用户 token 的 tenant claim |
| `AUTH_AUDIENCE` | `agentlab-mcp` | access token audience |
| `AUTH_KEY_ID` | `auth-server-1` | JWKS kid |
| `AUTH_KEY_FILE` | 空 | RSA private JWK JSON;为空则临时 key |
| `AUTH_MCP_CLIENT_ID` | `mcp-client` | MCP public client |
| `AUTH_MCP_REDIRECT_URIS` | `http://127.0.0.1:8080/callback,http://localhost:8080/callback,http://127.0.0.1:8081/callback,http://localhost:8081/callback` | 逗号分隔；8081 对应 Docker 部署的 Python agent-lab |
| `AUTH_SERVICE_CLIENT_ID` | `service-client` | 服务间 client |
| `AUTH_SERVICE_CLIENT_SECRET` | `service-secret` | 服务间 secret |
| `AUTH_LOGOUT_REDIRECT_URI` | `/login?logout` | 退出登录后的跳转地址；建议设为 Python 应用首页 |

## 迁移说明(从轻量 JWT 服务)

- `/internal/token` 已移除
- 现有应用不要再直接代签 token;改为:
  - 作为 OAuth client 走 Authorization Code,或
  - 服务间使用 `client_credentials`
- 如果必须保留“现有应用后端代签”,可以再加一个受 service key 保护的内部端点,但推荐标准 OAuth 流程

## 测试

```bash
cd token-service
mvn test
```

覆盖:discovery、JWKS、client_credentials、错误 secret、authorize 跳转登录、login/health。
