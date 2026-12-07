# Java Tool Gateway (multi-module)

MCP 工具网关 + Spring Authorization Server 的 Maven 多模块项目。

## 模块

| 模块 | 端口 | 职责 |
|---|---|---|
| `tool-gateway/` | 8082 | 配置驱动的 MCP Tool Gateway：把 `tools.yaml` 中的 HTTP API 暴露为 MCP tools |
| `token-service/` | 9000 | Spring Authorization Server：OAuth 2.1 / OIDC，签发用户与服务 token |
| `java-agent/` | 8090 | Java 客服（Spring Boot + LangChain4j）：用 `client_credentials` 取 JWT，通过 MCP 调用 Gateway 的 `search_knowledge_base`，SSE 流式回答 |

根 `pom.xml` 是 parent/aggregator，继承 `spring-boot-starter-parent`。

## 构建与测试

```bash
cd java-tool-gateway
mvn test                              # 构建三个模块并跑全部测试
mvn -pl tool-gateway -am package      # 只打包 Gateway
mvn -pl token-service -am package     # 只打包 Token Service
mvn -pl java-agent -am package        # 只打包 Java Agent
```

产物:

- `tool-gateway/target/tool-gateway.jar`
- `token-service/target/token-service.jar`
- `java-agent/target/java-agent.jar`

## 本地运行

```bash
# 终端 A：Authorization Server
cd token-service
mvn spring-boot:run

# 终端 B：Gateway
cd tool-gateway
mvn spring-boot:run

# 终端 C：Java 客服（需要 Gateway 暴露 search_knowledge_base）
cd java-agent
mvn spring-boot:run
```

鉴权链路：`java-agent` 用 `service-client` / `service-secret` 向 token-service 取
`tools:read` token，作为 Bearer 调 Gateway；Gateway 校验 issuer/audience 后执行工具。
本地 mvn 运行时如需改地址，设置：

```bash
AGENTLAB_MCP_URL=http://127.0.0.1:8082/mcp \
TOKEN_URI=http://127.0.0.1:9000/oauth2/token \
MCP_CLIENT_SECRET=service-secret \
DASHSCOPE_API_KEY=... mvn -pl java-agent spring-boot:run
```

Gateway 默认读取当前目录的 `tools.yaml`;如需换配置:

```bash
GATEWAY_TOOLS_FILE=/path/to/tools.yaml GATEWAY_ALLOWED_HOSTS=api.example.com \
  mvn -pl tool-gateway spring-boot:run
```

> 从项目根用 `mvn -pl tool-gateway spring-boot:run` 时工作目录是根目录,需显式设置 `GATEWAY_TOOLS_FILE=tool-gateway/tools.yaml`。

## Docker Compose（token-service + tool-gateway）

根目录 `docker-compose.yml` 一次启动认证服务器与 MCP 网关（不包含 java-agent）：

```bash
cp .env.example .env          # 可按需修改端口、demo 凭据
docker compose up -d --build
docker compose ps
docker compose logs -f token-service tool-gateway
```

验证：

```bash
curl -s http://localhost:9000/oauth2/jwks
curl -s http://localhost:8082/health

TOKEN=$(curl -s -X POST http://localhost:9000/oauth2/token \
  -u 'service-client:service-secret' \
  -H 'Content-Type: application/x-www-form-urlencoded' \
  -d 'grant_type=client_credentials&scope=tools%3Aread' | jq -r .access_token)

curl -s "http://localhost:8082/weather?city=北京" -H "Authorization: Bearer $TOKEN"
```

- 默认端口：token-service `9000`、gateway `8082`。
- 宿主机端口被占用时：

  ```bash
  TOKEN_PORT=19000 GATEWAY_PORT=18082 \
  AUTH_ISSUER=http://localhost:19000 \
  docker compose up -d --build
  ```

  `AUTH_ISSUER` 必须与 token-service 的实际公开地址一致。
- `tool-gateway/tools.yaml` 以只读方式挂载，修改后 `docker compose restart tool-gateway` 即可生效。
- 网关默认只允许 `127.0.0.1`；要调用宿主机服务时设置
  `GATEWAY_ALLOWED_HOSTS=127.0.0.1,host.docker.internal`。
- 生产部署请挂载固定的 RSA JWK 文件并设置 `AUTH_KEY_FILE`，否则容器重启后旧 token 会失效。
- 使用临时 key 时，重建 token-service 后 gateway 可能短暂 401（JWKS 缓存最长 5 分钟）；开发期可 `docker compose restart tool-gateway` 立即恢复。

单独构建镜像（不使用 compose）：

```bash
docker build -f tool-gateway/Dockerfile -t agentlab/tool-gateway .
docker build -f token-service/Dockerfile -t agentlab/token-service .
docker build -f java-agent/Dockerfile -t agentlab/java-agent .
```

## 文档

- Gateway: [`tool-gateway/README.md`](tool-gateway/README.md)
- Auth Server: [`token-service/README.md`](token-service/README.md)
- Java Agent: [`java-agent/README.md`](java-agent/README.md)
- Gateway JWT 校验补丁: [`GATEWAY_JWT_PATCH.md`](GATEWAY_JWT_PATCH.md)
