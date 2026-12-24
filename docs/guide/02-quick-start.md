# 02 · 本地快速上手与排错

> 上一篇：[01 · 平台全景与架构地图](01-platform-overview.md) · 下一篇：[03 · 产品开发实战（从 0 到 1）](03-product-development.md)

本手册提供三种本地启动路线、首请求验证步骤、Profile 差异表与高频排错速查。

---

## 一、前置环境准备

- **JDK 25**：执行 `java -version` 确认主版本为 `25`（项目使用 Gradle Wrapper `./gradlew`，无需本机安装 Gradle）。
- **Docker Desktop / Docker Engine**（Compose v2.24.4+）：运行三服务全栈、中间件栈或容器冒烟测试时必需。
- **IDE 配置**（IntelliJ IDEA）：
  - Project SDK 选择 JDK 25；
  - 开启 Annotation Processing（供 Lombok、NullAway 与 Spring Configuration Processor 工作）；
  - 通过根 `settings.gradle` 导入 Gradle 项目。
<!-- fullstack:start -->
- **前端环境（仅开发或联调 `web/` 时需要）**：Node.js ≥ `22.22.0` + pnpm（按 `web/package.json` 的 `packageManager` 字段自动对齐）。纯后端开发无需安装 Node。
<!-- fullstack:end -->

---

## 二、三种本地启动路线

### 路线 A：单体模式本地运行（最轻量，推荐日常后端调试）

仅需本机运行 PostgreSQL（默认库 `eagle_monolith`）与 Redis（`127.0.0.1:6379`），无需 Consul 与 RabbitMQ：

```bash
# 如首次启动，先在本地 PostgreSQL 创建空库 eagle_monolith
export EAGLE_ADMIN_PASSWORD='LocalDev#Password1'
./gradlew :eagle-services:eagle-monolith-service:bootRun --args='--spring.profiles.active=local'
```

- 默认端口：`http://localhost:8080`
- Swagger UI：`http://localhost:8080/swagger-ui.html`（内置 `all` / `auth` / `system` 分组）
- 首次启动会自动依次执行 `auth` 与 `system` 的 Flyway 迁移，并初始化管理员账号 `admin`（密码由 `EAGLE_ADMIN_PASSWORD` 指定）。

### 路线 B：三服务 Docker Compose 一键全栈（完整体验 Gateway + Auth + System）

```bash
# 1. 首次准备本地环境变量（切勿提交 .env.dev）
test -f eagle-services/.env.dev || cp eagle-services/.env.dev.example eagle-services/.env.dev
# 编辑 eagle-services/.env.dev，设置本地专用密码（EAGLE_ADMIN_PASSWORD 及基础设施密码）

# 2. 打包可挂载 Boot JAR
./gradlew stageBootJar

# 3. 拉起中间件 + 三服务
docker compose --env-file eagle-services/.env.dev -f eagle-services/docker-compose.yml up -d --wait
```

- 网关聚合入口：`http://localhost:8080/swagger-ui.html`
- 关闭栈：`docker compose --env-file eagle-services/.env.dev -f eagle-services/docker-compose.yml down`

### 路线 C：Docker 起中间件 + 本机 IDE / `bootRun` 联调

```bash
# 仅启动基础设施容器（PostgreSQL / Redis / Consul / RabbitMQ）
docker compose --env-file eagle-services/.env.dev -f eagle-services/docker-compose.yml up -d postgres redis consul rabbitmq

# 按需在 IDE 或终端启动单个服务（使用 local Profile，通过 LOCAL_* 指向本机映射端口）
export CONSUL_TOKEN=<你的开发 Consul Token>
./gradlew :eagle-services:eagle-auth-service:bootRun --args='--spring.profiles.active=local'
./gradlew :eagle-services:eagle-system-service:bootRun --args='--spring.profiles.active=local'
./gradlew :eagle-services:eagle-gateway-service:bootRun --args='--spring.profiles.active=local'
```
<!-- fullstack:start -->

### 附加路线：全栈前后端一体化联调

详见 [docs/fullstack.md](../fullstack.md)，所有命令从仓库根目录执行：

```bash
make install-web
make dev-web    # 仅前端，MSW Mock 开箱可用（http://localhost:3000）
make dev        # 启动隔离后端栈(:8080) + 真实网关前端(:3000)
make stop       # 停止隔离后端容器（保留数据卷）
```
<!-- fullstack:end -->

---

## 三、验证环境是否跑通

### 1. 关键入口对照

| 能力 | 单体模式 (`:8080`) | 微服务网关模式 (`:8080`) |
|---|---|---|
| 健康检查 | `GET /actuator/health` | `GET /actuator/health` |
| Swagger UI | `http://localhost:8080/swagger-ui.html` | `http://localhost:8080/swagger-ui.html` |
| OIDC Discovery | `GET /.well-known/openid-configuration` | `GET /.well-known/openid-configuration` |
| OAuth2 Token | `POST /oauth2/token` | `POST /oauth2/token` |
| WebSocket (STOMP) | `ws://localhost:8080/ws-stomp` | `ws://localhost:8080/system/ws-stomp` |

### 2. 首请求与离线测试验证

```bash
# 1. 检查网关/单体健康与 OIDC 发现文档
curl -fsS http://localhost:8080/actuator/health
curl -fsS http://localhost:8080/.well-known/openid-configuration | head -c 200

# 2. 离线验证编译、Checkstyle、ArchUnit 与 Spring Modulith（无需 DB / Redis / Docker）
./gradlew checkstyleMain test
```

> 默认初始化 OAuth2 客户端为 `eagleWeb`（授权码 + PKCE，回调 `http://localhost:3000/auth/callback`）与 `eagleApp`（移动端/短信登录）。在 Swagger UI 中可直接点击 **Authorize** 完成 OAuth2 PKCE 或粘贴 Bearer JWT 调试受保护接口。

---

## 四、Profile 体系与配置注入规则

| Profile | 定位 | 关键行为 |
|---|---|---|
| `application.yml`（基线） | 生产安全默认值 | `ddl-auto: validate`、`show-sql: false`、Actuator `show-details: never`、关闭高危默认放行 |
| `local` | 本机 IDE 调试 | 关闭 Consul Discovery，支持 `LOCAL_*` 环境变量覆盖连接地址；可设 `SPRING_FLYWAY_ENABLED=false` 连共享开发库 |
| `dev` | Docker Compose 联调 | 连接容器网络内中间件，放开调试日志与运维端点 |
| `prod` | 生产部署 | 关闭 Swagger / `/v3/api-docs`，管理端口独立隔离（`18080`/`18082`/`19090`），启用 ECS JSON 日志，缺失强密钥/白名单时启动期 fail-fast |

---

## 五、高频启动问题排错表

| 现象 | 常见原因 | 处理方式 |
|---|---|---|
| Gradle 编译报 Java 版本或 NullAway 错误 | 本机 `JAVA_HOME` 不是 JDK 25 | 切换 JDK 25，或通过 `-Dorg.gradle.java.home=/path/to/jdk25` 指定 |
| 启动失败提示缺少 `EAGLE_ADMIN_PASSWORD` / `CORS_ALLOWED_ORIGINS` | 生产安全基线 fail-fast 保护 | 检查 `.env.dev` 是否已创建并注入必要变量（见 `.env.dev.example`） |
| `bootRun` 报 Consul 403 或连接拒绝 | 未设置 `CONSUL_TOKEN` 或未启动 Consul | 仅调试业务优先用单体模式（不依赖 Consul）；微服务调试先启动 Consul 并导出 `CONSUL_TOKEN` |
| Flyway 启动报 `Validate failed` 或表已存在 | 连到了非空旧库且未清空历史表 | 本地开发使用全新空库；连接共享库调试时在 `local` 下设置 `SPRING_FLYWAY_ENABLED=false` |
| 并行多个 worktree 启动 Compose 端口冲突 | 默认端口 `:8080` / `:3000` 与默认栈名冲突 | 指定独立环境变量，例如 `STACK=eagle-demo WEB_PORT=3010 GATEWAY_SERVER_PORT=8090` |
