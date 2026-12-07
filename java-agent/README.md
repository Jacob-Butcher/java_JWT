# Java 智能客服（Spring Boot + LangChain4j）

Java 21 + Spring Boot 3 模块：RAG 检索通过 MCP 调用同项目的 `tool-gateway`（或任意 MCP 服务），Java 侧负责客服提示词、多轮记忆与 SSE 流式输出。

```
浏览器 ──POST /api/chat(SSE)──▶ java-agent :8090
                                  ├─ client_credentials ──▶ token-service :9000
                                  ├─ MCP(Bearer JWT) ──▶ tool-gateway :8082 /mcp
                                  │                       └─ search_knowledge_base
                                  └─ DashScope（OpenAI 兼容接口）流式回答
```

## 前置条件

- Java 21、Maven 3.9+（或直接用 Docker）
- 已启动 `token-service`（:9000）与 `tool-gateway`（:8082）
- Gateway 暴露 `search_knowledge_base` 工具，并为它配置了 `requiredScopes`
- token-service 中的 `service-client` 拥有对应 scope（默认 `tools:read`）
- `DASHSCOPE_API_KEY`

## 本地运行

1. 启动 token-service 与 MCP Gateway（在项目根目录）：

   ```bash
   # 终端 A
   cd token-service && mvn spring-boot:run
   # 终端 B
   cd tool-gateway && mvn spring-boot:run
   ```

2. 配置并启动本模块（在 `java-agent/` 目录或项目根使用 `mvn -pl java-agent -am spring-boot:run`）：

   ```bash
   cp .env.example .env
   vi .env   # 填 DASHSCOPE_API_KEY；本地运行把 AGENTLAB_MCP_URL/TOKEN_URI 指向 127.0.0.1

   set -a; source .env; set +a
   mvn spring-boot:run
   ```

   本地 mvn 运行时通常需要：

   ```bash
   AGENTLAB_MCP_URL=http://127.0.0.1:8082/mcp \
   TOKEN_URI=http://127.0.0.1:9000/oauth2/token \
   DASHSCOPE_API_KEY=... mvn spring-boot:run
   ```

3. 打开 http://localhost:8090 。

Agent 启动时用 `service-client` 走 `client_credentials` 取 token；token 15 分钟过期前会自动刷新，不需要重启。

## Docker

```bash
cp .env.example .env
vi .env          # 填 DASHSCOPE_API_KEY；生产替换 MCP_CLIENT_SECRET
# 在 java-agent/ 目录执行；compose 构建上下文是项目根
docker compose up -d --build
curl -s localhost:8090/health
```

- 默认通过 `host.docker.internal:8082` / `:9000` 访问宿主机上的 Gateway 与 token-service（Linux 已配置 `host-gateway`）。
- 服务在另一台机器时，把 `.env` 里的 `AGENTLAB_MCP_URL` / `TOKEN_URI` 改成对应地址。
- 本项目使用独立的 compose 项目名 `java-agent`，启停不影响 agent-lab。

## 接口

| 接口 | 说明 |
|---|---|
| `POST /api/chat` | SSE；body `{"sessionId":"...","message":"..."}`；事件 `meta` / `citation` / `token` / `done` / `error` |
| `GET /api/sessions/{sessionId}/messages` | 最近消息（页面刷新恢复） |
| `GET /health` | 探活 |

`sessionId` 需匹配 `^[A-Za-z0-9_-]{8,64}$`；同一 session 同时只允许一轮对话。

## 测试

```bash
mvn test
```

- 单元测试不依赖网络（Mockito）。
- 真实 MCP 联调测试默认跳过，显式提供环境变量后运行：

```bash
AGENTLAB_MCP_URL=http://127.0.0.1:8082/mcp \
AGENTLAB_MCP_TOKEN=<service-client 的 access_token> \
  mvn test -Dtest=LiveMcpSmokeTest
```

手动取 token：

```bash
curl -s -X POST http://localhost:9000/oauth2/token \
  -u 'service-client:service-secret' \
  -H 'Content-Type: application/x-www-form-urlencoded' \
  -d 'grant_type=client_credentials&scope=tools%3Aread' | jq -r .access_token
```

## 说明

- 每个 session 的最近 20 条消息保存在进程内存，重启即失效；多副本需粘性会话或改用 Redis `ChatMemoryStore`。
- 检索使用 MCP `search_knowledge_base`；无命中时直接回复「知识库暂未收录相关内容」，不调用大模型。
- 聊天接口没有登录鉴权，公网部署需在反向代理层加访问控制与限流。
- 服务持有 `service-client` 凭据，可获取 `tools:read` 权限的 token；`MCP_CLIENT_SECRET` 必须用密钥管理注入，不要提交 `.env`。
- 用户级权限（`tickets:write` 等）需要由前端/网关走 Authorization Code 流程获取，不应给服务账号加写权限。
