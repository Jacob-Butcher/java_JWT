# Java Tool Gateway

配置驱动的 **MCP Tool Gateway**:把 `tools.yaml` 里的 HTTP API 封装成 MCP tools,供 Claude Code / Cursor / 其他 agent 调用。

- MCP Streamable HTTP:`POST /mcp`
- JWT 鉴权:校验 `token-service` 签发的 Bearer token(issuer/audience);claims 注入工具上下文
- 工具级权限:`tools.yaml` 中的 `requiredScopes` / `requiredRoles`
- 配置驱动:启动时加载 `tools.yaml`;`POST /admin/reload` 热重载
- 凭据透传:调用方 `Authorization` 等请求头转发给目标 API,网关不保存
- 长任务进度:客户端在 `_meta.progressToken` 中传 token 时,网关发送 `notifications/progress`(0 → 0.5 → 1.0)
- 安全:HTTP/HTTPS、Host 白名单、禁止自动重定向、超时、响应大小上限
- 健康检查:`GET /health`

> 本模块位于多模块项目 `java-tool-gateway/tool-gateway/`;也可在项目根执行 `mvn -pl tool-gateway -am test`。

## 快速开始

```bash
cd tool-gateway
mvn test
GATEWAY_TOOLS_FILE=tools.example.yaml \
GATEWAY_ALLOWED_HOSTS=api.example.com \
GATEWAY_ADMIN_TOKEN=dev-token \
mvn spring-boot:run
```

服务默认监听 `8082`:

```bash
curl -s localhost:8082/health
curl -s -H 'X-Admin-Token: dev-token' localhost:8082/admin/tools
```

MCP 客户端配置(Claude Code / Cursor):

```json
{
  "mcpServers": {
    "tool-gateway": {
      "type": "http",
      "url": "http://localhost:8082/mcp",
      "headers": { "Authorization": "Bearer <token-service 签发的 access_token>" }
    }
  }
}
```

> `/mcp` 默认要求 JWT。取 token 见下方「鉴权」；只做本地联调可设
> `GATEWAY_AUTH_ENABLED=false` 临时关闭校验。同一个 `Authorization` 会按
> `passthrough-headers` 透传给目标 API。

## 配置

| 环境变量 | 默认值 | 说明 |
|---|---|---|
| `GATEWAY_TOOLS_FILE` | `tools.yaml` | 工具配置文件路径 |
| `GATEWAY_ADMIN_TOKEN`（或 `ADMIN_TOKEN`） | 空 | `/admin/*` 令牌;为空时管理接口返回 503 |
| `GATEWAY_ALLOWED_HOSTS` | 空 | 目标 Host 白名单,逗号分隔;空列表拒绝所有调用 |
| `GATEWAY_ALLOW_PRIVATE_HOSTS` | `false` | 是否允许通配 Host 解析到内网/回环地址 |
| `GATEWAY_DEFAULT_TIMEOUT` | `10s` | 默认请求超时 |
| `GATEWAY_MAX_RESPONSE_BYTES` | `262144` | 单次响应最大字节数,超出截断 |
| `GATEWAY_PASSTHROUGH_HEADERS` | `Authorization` | 透传给目标 API 的入站请求头 |
| `GATEWAY_MCP_ENDPOINT` | `/mcp` | MCP 端点路径 |
| `GATEWAY_AUTH_ENABLED` | `true` | 是否校验 `/mcp` 的 JWT;`false` 仅用于本地调试 |
| `GATEWAY_TOKEN_ISSUER` | `http://localhost:9000` | 允许的 JWT issuer |
| `GATEWAY_TOKEN_JWKS_URI` | `http://localhost:9000/oauth2/jwks` | JWKS 地址 |
| `GATEWAY_TOKEN_AUDIENCE` | `agentlab-mcp` | 必须包含的 audience |

## tools.yaml

```yaml
tools:
  - name: get_weather
    description: 查询城市天气
    requiredScopes: [tools:read]  # 调用方 JWT 必须含这些 scope
    requiredRoles: [SUPPORT]      # 可选；与 token 的 roles claim 比较(忽略大小写)
    inputSchema:
      type: object
      properties:
        city: { type: string }
      required: [city]
    request:
      method: GET                 # GET/POST/PUT/PATCH/DELETE/HEAD/OPTIONS
      url: https://api.example.com/weather
      query:
        city: "{{city}}"          # 参数模板,自动 URL 编码
      headers:
        Accept: application/json
        X-Token: ${WEATHER_TOKEN} # 加载时从环境变量解析
      timeoutSeconds: 10
    response:
      jsonPath: "$.data"          # 可选:裁剪响应
```

- `{{arg}}` 支持 URL/query/header/body,支持 `{{user.name}}` 嵌套参数。
- `${ENV}` 在加载时解析;缺失会启动失败。
- body 为 YAML 对象/列表,会序列化为 JSON。
- GET/HEAD 不允许 body。
- 同名工具、非法 method、非白名单 Host 都会启动失败。

## 安全

- 只允许 `http/https`;禁止 URL userinfo。
- Host 必须在 `GATEWAY_ALLOWED_HOSTS`;通配 Host 解析到私网地址时默认拒绝。
- 出站 HttpClient 不跟随重定向。
- 非 2xx 返回 `isError=true`;错误信息不包含堆栈或凭据。
- 透传头不会写入日志。
- `/mcp` 校验 JWT 的签名、issuer、audience、过期时间;未认证返回 401。
- 工具级 `requiredScopes` / `requiredRoles` 在 handler 内校验,缺权限返回 `isError=true`。
- `/admin/**` 仍由独立的 `X-Admin-Token` 保护。

## 进度通知

MCP 客户端在 `tools/call` 的 `_meta.progressToken` 中传一个 token 后,网关会在工具执行期间发送:

| 进度 | 消息 |
|---|---|
| `0.0` | `calling target API` |
| `0.5` | `reading response` |
| `1.0` | `done` / `failed` |

没有 progressToken 时不发送任何通知;通知发送失败不会影响工具结果。注意:进度只表示阶段,不表示目标 API 的字节级进度。

## 管理接口

```bash
curl -H 'X-Admin-Token: dev-token' localhost:8082/admin/tools
curl -X POST -H 'X-Admin-Token: dev-token' localhost:8082/admin/reload
```

`/admin/reload` 会重新读取 `tools.yaml`;新增/变更工具生效,删除的工具从 `tools/list` 移除。配置非法时保留旧配置并返回 400。

## 测试

```bash
cd tool-gateway
mvn test
```

- 单元测试:配置加载、模板渲染、Host 校验、HTTP 执行(JDK HttpServer)。
- 集成测试:Spring Boot + MCP Java client,验证 `tools/list`、`tools/call` 与 Authorization 透传。

## 鉴权（Auth Server）

`token-service/` 是 **Spring Authorization Server**（OAuth 2.1 / OIDC，端口 9000）：

- 用户：Authorization Code + PKCE（`mcp-client`，表单登录）
- 服务间：`client_credentials`（`service-client`）
- Gateway 通过 `http://localhost:9000/oauth2/jwks` 校验 JWT

```bash
cd token-service
mvn spring-boot:run
```

Gateway 作为 Resource Server 校验 JWT:

- 取服务 token:

  ```bash
  TOKEN=$(curl -s -X POST http://localhost:9000/oauth2/token \
    -u 'service-client:service-secret' \
    -H 'Content-Type: application/x-www-form-urlencoded' \
    -d 'grant_type=client_credentials&scope=tools%3Aread' | jq -r .access_token)
  ```

- 调用 MCP 时必须带 `Authorization: Bearer $TOKEN`。
- token 中的 `sub` / `tenant_id` / `scope` / `roles` 会写入 `McpTransportContext`,
  供工具级鉴权与目标 API 使用。
- 用户 token 走 Authorization Code + PKCE(`mcp-client`),可获得 `tickets:write`。

## 当前限制

- 不支持 OpenAPI 自动导入、gRPC/SQL executor、stdio transport。
- 不支持自动重试。
- 未接入 OTel/Langfuse(后续可加 Micrometer/OTel bridge)。
