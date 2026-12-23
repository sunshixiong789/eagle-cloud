# Eagle Cloud Web 极简静态部署指南

本目录提供面向 `eagle-cloud` 后端（`eagle-monolith-service` 或 `eagle-gateway-service`）的极简静态部署方案：**非 root Nginx 容器镜像 + Docker Compose + 运行期 `env-config.js` 注入 + CDN/OSS 静态发布脚本**。

## 1. 一次构建，多环境注入（`/env-config.js`）

容器启动时由 `deploy/docker/entrypoint.sh` 读取环境变量自动生成 `/usr/share/nginx/html/env-config.js`（挂载至 `window.__EAGLE_RUNTIME_CONFIG__`），同一份静态镜像可直接部署到 Dev / Staging / Prod：

| 环境变量                   | 默认值                             | 说明                                                 |
| -------------------------- | ---------------------------------- | ---------------------------------------------------- |
| `EAGLE_GATEWAY_UPSTREAM`   | `http://host.docker.internal:8080` | Nginx 反向代理的上游网关/单体地址                    |
| `EAGLE_MAX_UPLOAD_MB`      | `10m`                              | 上传体上限（对齐后端 `EAGLE_FILE_MAX_SIZE_MB + 2m`） |
| `EAGLE_OAUTH_CLIENT_ID`    | `eagleWeb`                         | OAuth2 公开客户端 ID                                 |
| `EAGLE_ENABLE_MOCK`        | `false`                            | 生产必须保持 `false`                                 |
| `EAGLE_ENABLE_REMOTE_MF`   | `false`                            | 是否启用 MF 2.0 动态远程模块加载                     |
| `EAGLE_REMOTES_JSON`       | `[]`                               | 运行期动态 MF 2.0 远程清单 JSON 数组                 |
| `EAGLE_ENABLE_AI`          | `true`                             | 是否显示全局 `@eagle/ai` Copilot 入口                |
| `EAGLE_AI_ENDPOINT`        | `/system/api/ai/chat`              | 后端 AI 流式接口路径                                 |
| `EAGLE_TELEMETRY_ENDPOINT` | `""`                               | 可选前端观测信标上报地址                             |

## 2. Docker Compose 快速启动

```bash
# 单基座模式（对接本机 :8080 网关或 eagle-monolith-service）
docker compose -f deploy/docker-compose.yml up --build -d

# 启用 MF 2.0 远程微模块双容器联调
EAGLE_ENABLE_REMOTE_MF=true docker compose -f deploy/docker-compose.yml --profile mf up --build -d
```

## 3. CDN / MinIO / OSS 静态发布

```bash
# 预览缓存策略（index.html / env-config.js / mf-manifest.json 禁缓存，static/* 1 年不可变长缓存）
node deploy/scripts/publish-static.mjs --dir=apps/shell/dist --dry-run

# 推送至 S3 兼容对象存储 / MinIO
node deploy/scripts/publish-static.mjs \
  --dir=apps/shell/dist \
  --target=s3://eagle-web/shell \
  --endpoint=http://localhost:9000
```
