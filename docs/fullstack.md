# Eagle Cloud 全栈开发

根目录是 Gradle 工程；`web/` 保留 pnpm workspace、锁文件和独立部署配置。只开发后端时继续使用 Gradle，无需安装 Node。前端使用 Node ≥ 22.22 和 `web/package.json` 指定的 pnpm。所有以下命令从根目录执行。

## 开始开发

```sh
make install-web
make dev-web             # 仅前端，默认 MSW，http://localhost:3000
```

真实联调需要 JDK 25、Docker Compose v2.24.4+ 和可用的 Docker 引擎。首次准备本机配置，保留已有文件。

```sh
test -f eagle-services/.env.dev || cp eagle-services/.env.dev.example eagle-services/.env.dev
# 设置本地专用 EAGLE_ADMIN_PASSWORD 和基础设施密码，切勿提交
make dev                 # 启动开发服务并关闭前端 Mock
# 结束前端后另行关闭本项目容器，保留开发数据
make stop
```

`make dev-backend` 使用 `stageBootJar` 和开发 Compose 覆盖文件，将本次构建的只读 JAR 挂载到 JRE 容器。只有网关发布在 127.0.0.1:8080。开发栈名默认为 `eagle-fullstack`，使用独立网络与命名卷。不要指向生产配置。并行工作树请分别指定 `STACK`、`WEB_PORT`、`GATEWAY_SERVER_PORT`，例如 `make dev STACK=eagle-demo WEB_PORT=3010 GATEWAY_SERVER_PORT=8090`，停止时使用相同参数。

`eagleWeb` 客户端首次初始化时注册 `http://localhost:3000/auth/callback` 和登出地址 `http://localhost:3000/login`。切换端口时应使用新的 STACK 或更新已有客户端的回调白名单。地址必须与浏览器使用的 localhost 和 WEB_PORT 一致。

## 开发和验证

| 目标 | 命令 | 范围 |
| --- | --- | --- |
| 同步契约 | `make api` | 从 Java 离线导出 Auth、System、错误码，生成前端快照、类型与索引 |
| 只读核对 | `make api-check` | 比较已导出的后端快照和前端各副本、SDK、索引，不执行 Java |
| 后端 | `make test-backend` | Gradle build 与 JaCoCo |
| 前端 | `make test-web` | 契约、静态检查、类型、Vitest、构建和覆盖率 |
| 全栈 | `make check` | 上述三项检查。修改构建插件时另跑 `./gradlew -p build-logic test` |
| 浏览器 | `make test-e2e` | Playwright + MSW，默认 3100 端口 |
| 真实联调 | `make dev-backend` 后 `make test-live` | 校验健康、OIDC、OpenAPI；登录测试须另提供测试账号 |
| 独立构建 | `./gradlew build`、`pnpm --dir web build` | 各自产出 JAR 或静态资源，`make build` 依次执行 |

真实浏览器测试自动启动关闭 Mock 的前端。已有前端时指定 `E2E_BASE_URL=http://localhost:3000`。在本机通过环境注入测试账号 `EAGLE_LIVE_USERNAME` 和 `EAGLE_LIVE_PASSWORD` 才会执行 PKCE、业务查询、STOMP 和登出。测试账号需要相应权限；不要把凭据放入代码、日志或提交记录。无凭据时第二条用例会跳过。

## 协作、发布与派生

- 开发前读 [根规范](../AGENTS.md)、[前端规范](../web/AGENTS.md) 与对应模块规则。一次变更包含必要的后端、快照、前端、测试。优先从 [接口导航](../web/contracts/API_INDEX.md) 定位调用方。
- 共享 Git 仓库以 `master` 为主分支。安装依赖不会改写 Git 配置。可执行 `.githooks/pre-commit` 手动检查暂存区，或在独立克隆中选择 `git config --local core.hooksPath .githooks`。该设置会影响同仓其他工作树，已有自定义钩子时请保留原入口。
- 后端 CI 检查 Java 和快照再生成，纯 `web/` 修改跳过后端构建；前端 CI 对前端、快照和相关工作流执行检查。可手动触发 `web-live.yml` 在独立 CI 环境中运行完整登录测试。后端发版沿用 `v1.2.3`，前端用 `web-v1.2.3`。前端镜像构建上下文为 `web/`；两端版本可独立升级。
- 后端模板用 `./gradlew exportProjectTemplate --brand=nova --target=../nova-cloud`，不带前端和联调入口。前端模板用 `pnpm --dir web export:template --name=nova-web --target=../../nova-web`，独立仓库使用 main 与 v 标签。请导出到仓库外的新目录。
