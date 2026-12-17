# 双机生产部署与验收

每台应用机各运行一套 Gateway、Auth 和 System。负载均衡器接受外部 HTTPS 请求，分别转发到两台 Gateway。三服务通过 Consul 发现对端，跨机共享 PostgreSQL、Redis、RabbitMQ 和 MinIO。应用机故障后，已建立的连接可能中断，客户端必须能重连。负载均衡器和中间件的高可用需要单独部署、验收。

## 1. 准备网络与依赖

以下地址仅供示例，部署前替换为本环境地址。应用机使用 Linux、Docker Engine 与支持 `up --wait` 的 Docker Compose v2 或更高版本。两个项目名相同的 bridge 网络分别留在各自的宿主机。

| 地址 | 端口 | 访问方 |
|---|---|---|
| 入口 10.20.0.10 | 443 | 外部客户端，域名 api.example.com |
| 内部入口 10.20.0.10 | 9443 | 两台应用机，经 auth.internal.example.com 取机器令牌与公钥 |
| 应用 A 10.20.0.11、B 10.20.0.12 | 8080 | 前置负载均衡 |
| 两台应用机 | 9090、8082 | 同一应用集群，另允许内部入口访问 9090 |
| 两台应用机 | 18080、19090、18082 | Consul 探针、负载均衡、运维监控 |
| Consul 内网入口 10.20.0.21 | 8500 | 应用机注册、发现和读取配置 |

只在内网发布端口，使用网络访问控制限制来源。确认容器能回访本机和另一台机器的注册 IP。外部入口只接 Gateway。使用[HAProxy 3.2 示例](../../deploy/compose/haproxy.cfg)时替换两处证书、主机、域名和地址，私钥由部署平台注入，执行 `haproxy -c -f /etc/haproxy/haproxy.cfg` 后再加载。内部证书须被应用 JVM 信任。生产可用冗余代理或托管负载均衡提供相同的两个入口。探针以管理口 `/actuator/health/readiness` 返回 200 为准，WebSocket 使用长连接超时。

- 预建 `eagle_auth`、`eagle_system` 数据库，配置数据库备份和恢复点。准备共享 RabbitMQ vhost，两个服务使用相同的生产 exchange 前缀。应用机时钟保持同步。
- 三服务使用同一个受控 Redis 实例和逻辑库 0，避免与其他项目或环境共享。为会话、验证码、撤销记录和缓存预留容量并监控内存，生产建议使用 noeviction 和高可用实例。不要直接把单机中间件示例当作容灾方案。
- 预建私有对象桶，验证两台 System 都能读写目标桶。生产 System 要求 MinIO 或兼容端点。单进程聚合壳仍可使用本地文件。
- 两台 Auth 挂载同一签名密钥集，PKCS12 的活动别名默认 `eagle-jwt`。宿主机文件须允许镜像内 spring 用户读取，挂载为只读。禁止用开发密钥启动生产服务。
- 预先确认单台剩余应用机能够承担目标负载。容量数字需要在预发实测。

## 2. 配置生产环境

在配置平台为每台机器生成仓库外的 `/etc/eagle/runtime.env`，只允许部署账号读取。以下占位符必须替换。镜像仓库不带 tag，摘要仅填 64 位十六进制值，由 Compose 拼接 `@sha256:`。两台机器同一版必须来自同一份发布清单。

```dotenv
CONSUL_INSTANCE_IP=10.20.0.11
CONSUL_HOST=10.20.0.21
CONSUL_PORT=8500
CONSUL_TOKEN=<由平台注入>
GATEWAY_TRUSTED_PROXIES='^10[.]20[.]0[.]10$'
JWT_KEYSTORE_FILE=/etc/eagle/jwt-keystore.p12
AUTH_IMAGE=ghcr.io/<owner>/eagle-auth-service
AUTH_SHA256=<auth 摘要>
SYSTEM_IMAGE=ghcr.io/<owner>/eagle-system-service
SYSTEM_SHA256=<system 摘要>
GATEWAY_IMAGE=ghcr.io/<owner>/eagle-gateway-service
GATEWAY_SHA256=<gateway 摘要>
```

B 机的 `CONSUL_INSTANCE_IP` 改为 `10.20.0.12`。代理正则须匹配网关实际看到的直连代理地址。非默认端口调整时同步更新代理、探针、网络规则和监控。管理端口变量为 `AUTH_MANAGEMENT_PORT`、`SYSTEM_MANAGEMENT_PORT`、`GATEWAY_MANAGEMENT_PORT`，业务端口为 `AUTH_SERVER_PORT`、`SERVER_PORT` 和固定的网关 8080。

参考 [Consul 配置说明](consul-config.md) 为各服务分别准备 YAML。令牌需要对应服务及管理实例的注册、发现和配置读取权限。敏感值使用部署平台的密钥注入机制，不能提交到仓库。环境变量优先于 KV，不要传空字符串覆盖已有配置。

| KV 路径 | 需要准备的配置 |
|---|---|
| 三个服务各自的配置 | `REDIS_HOST`、`REDIS_PORT`、`REDIS_PASSWORD`，一致的多租户设置 |
| Auth 和 System 各自的配置 | `DB_HOST`、`DB_PORT`、`DB_USERNAME`、`DB_PASSWORD`、`RABBITMQ_HOST`、`RABBITMQ_PORT`、`RABBITMQ_USERNAME`、`RABBITMQ_PASSWORD`、`RABBITMQ_VHOST`、`RABBITMQ_EXCHANGE_PREFIX`、`EAGLE_SYSTEM_TO_AUTH_SECRET`、`EAGLE_OAUTH_ISSUER`、`EAGLE_OAUTH_TOKEN_URI` |
| `config/auth,prod/data` | `EAGLE_AUTH_TO_SYSTEM_SECRET`、`EAGLE_JWT_KEYSTORE_PASSWORD`、`EAGLE_ADMIN_PASSWORD`、`EAGLE_REMEMBER_ME_KEY`、`EAGLE_OAUTH_REDIRECT_URIS`、`EAGLE_OAUTH_POST_LOGOUT_REDIRECT_URIS`、`SMS_WEBHOOK_URL`、`SMS_WEBHOOK_TOKEN` |
| `config/system,prod/data` | `EAGLE_OAUTH_JWK_SET_URI`、`EAGLE_STORAGE_MINIO_ENDPOINT`、`EAGLE_STORAGE_MINIO_ACCESS_KEY`、`EAGLE_STORAGE_MINIO_SECRET_KEY`、`EAGLE_FILE_BUCKET` |
| `config/gateway-server,prod/data` | `CORS_ALLOWED_ORIGINS`，填写允许的前端 HTTPS Origin，禁止通配 |

示例中 issuer 为 `https://api.example.com`，机器令牌和 JWK 地址分别为 `https://auth.internal.example.com:9443/oauth2/token`、`https://auth.internal.example.com:9443/oauth2/jwks`。两个方向的机器客户端使用不同密钥。不同应用机共用同一个 Auth 会话命名空间，默认 `eagle:auth:sessions`，可通过 `EAGLE_SESSION_NAMESPACE` 覆盖。短信按手机号共享 60 秒发送窗口，验证码有效期 5 分钟且仅能成功消费一次。Redis 无法确认时请勿切回进程内缓存。

## 3. 存量项目迁移

1. 记录当前镜像摘要、Compose、KV 版本和数据库恢复点。备份每台机器的原 `system-storage` 卷，暂时冻结上传，等 `sys_pending_file_upload` 暂存清空，保留未完成项供重试。没有历史文件的新项目可跳过文件搬迁。
2. 按原卷的 `<bucket>/<objectKey>` 层次迁移到同名桶，核对每个对象的大小和校验和。多台机器同键内容不同时暂停并人工核对。切换默认桶不会重写历史元数据。先用两台机器分别抽检历史下载，再恢复写入。保留原卷直到回退窗口结束。
3. 首次从容器内 Session 和本机验证码切换时安排维护窗口。原登录流程和未使用的验证码不会自动迁移，提示用户重新登录或重发验证码。此时不要让旧版和新版 Auth 同时承接登录流量。后续发布须验证 Session 序列化兼容性。

## 4. 启动和验证

在候选版本的仓库根目录执行。离线分发时保留相对目录结构，包含 Compose 文件、部署和发布验证脚本，以及该版本服务与 Starter 的所有数据库迁移文件。签收时会逐个计算迁移摘要，缺文件或内容变更都会阻断部署。校验脚本使用 Python 3 标准库，不打印渲染后的环境变量。

用 `compose-env` 输出的仓库名和摘要生成两台机器的镜像配置，保留各自的主机参数。先核对[生产准入](../../deploy/release/README.md)和 [Consul 注册升级注意事项](consul-config.md#三服务生产注册)，在独立 Bash 脚本中执行以下命令。

```bash
set -eu
# 由受保护的部署环境提供 EAGLE_APPROVAL_SHA256，签收包与运行配置分开管理
python3 -B deploy/release/admission.py /etc/eagle/approval.json services compose-env
python3 -B deploy/compose/verify.py --env-file /etc/eagle/runtime.env --approval /etc/eagle/approval.json
production_compose() {
    docker compose --env-file /etc/eagle/runtime.env -f eagle-services/docker-compose.prod.yml "$@"
}
production_compose pull
production_compose up -d --wait --wait-timeout 360 system
production_compose up -d --wait --wait-timeout 360 auth
production_compose up -d --wait --wait-timeout 360 gateway
production_compose ps
python3 -B deploy/release/admission.py /etc/eagle/approval.json services docker
```

首次空库先启动 A，等待管理员同步完成后再启动 B，避免同时初始化。先确认本机容器健康，再从 Consul 所在网络验证下列检查。通过部署平台注入只读 `CONSUL_HTTP_TOKEN` 与 `CONSUL_HTTP_ADDR`，不要将令牌写入命令历史。

```bash
for ip in 10.20.0.11 10.20.0.12; do
  for port in 18080 19090 18082; do
    curl -fsS --max-time 5 "http://$ip:$port/actuator/health/readiness" || exit 1
  done
done
for svc in auth system gateway-server; do
  curl -fsS --max-time 5 -H "X-Consul-Token: $CONSUL_HTTP_TOKEN" \
    "$CONSUL_HTTP_ADDR/v1/health/service/$svc?passing=true" |
    jq -e 'map(.Service.Address) | sort == ["10.20.0.11","10.20.0.12"]' || exit 1
done
```

只有两个不同地址都通过健康检查后才能全量放行。生产发现只选 passing 实例，检查间隔 10 秒，负载均衡列表缓存 5 秒。独立管理端口不经公网代理。若容器健康而 Consul 无健康实例，检查注册地址、管理端口、跨机路由和 ACL。Auth、System 就绪探针还检查数据库与 Redis，存活探针不绑定这些外部依赖。

如需每台应用机各自采集指标，在 `runtime.env` 注入 `GRAFANA_ADMIN_PASSWORD`，按[监控说明](../../README.md#可观测性与链路追踪prometheus--grafana按需启用-tempo)叠加启动。若变更管理端口，请同步修改 Prometheus 抓取目标。集中监控使用两台机器的内网管理地址，至少告警健康实例数不足、5xx、延迟、Redis 拒写及对象上传积压。失去一台机器也要能收到告警。

## 5. 故障演练与回退

- 预发验证 A 发起授权、B 完成登录、A 恢复授权。验证 A 发码、B 校验，重复消费失败。B 上传文件，A 下载内容一致。强制下线后旧访问令牌在另一实例返回 401。Redis 写入失败时强退必须返回失败，恢复后可按同一 JTI 重试。该操作针对访问令牌，不等同于注销所有浏览器会话和刷新令牌。
- 计划停机时先从两个入口摘除目标机，再将该机的 Auth 与 System 在 Consul 设置为维护状态，等待发现缓存刷新和在途请求结束。仅停止该机应用组。确认剩余地址仍为 passing，重新登录、访问业务、下载文件和重连 WebSocket 均成功。模拟非计划故障时记录错误窗口、恢复耗时和剩余机器资源水位。长连接需要客户端重连。
- 恢复节点后取消维护状态，等待两个地址均通过验证再放量。对另一台机重复。Compose 给予 75 秒退出时间，Spring 每阶段优雅退出预算为 30 秒。
- 出现持续登录失败、数据不一致或健康地址不足时停止发布。摘掉新节点，核对上一版完整清单和有效签收，若已过期则重新验收。恢复对应清单与兼容 KV，在单机上复验后再恢复流量。首次文件迁移后如需切回本地卷，先冻结写入并对新增文件做反向同步和校验，避免旧版本读不到新对象。数据库仅在确认旧应用兼容时直接回退应用。
- 分别演练数据库备份恢复、Redis 故障恢复、RabbitMQ 积压追平、Consul 快照恢复与对象存储恢复。记录实际停机时间及数据差异。单节点 `docker-compose.middleware.yml` 不具备中间件主机容灾能力。

按[生产验收标准](../../docs/architecture/Eagle-Cloud-生产验收标准.md)分别记录应用进程退出和真实应用主机退出。在剩余容量充足、持久层完好的前提下，目标是 5 分钟内恢复核心读写并逐笔核对已确认写入，数据零丢失。按[双机演练手册](../../deploy/verification/host-drill.md)记录每台机的版本、故障时间、首次稳定成功时间、剩余容量和核对结果。

## 6. 仓库验收

```bash
python3 deploy/compose/verify.py
python3 deploy/compose/test_verify.py
./gradlew :eagle-services:eagle-smoke-test:smokeTest
```

第一条命令用合成变量检查默认生产 Compose 和监控叠加渲染。第二条用临时环境文件验证两台机器及六种错误配置。第三条使用 Docker 隔离网络、临时密钥、模拟短信端点和 MinIO，验证 Redis 拒写与恢复重试、跨实例行为及一组容器退出后的结果。可用 `-PeagleSmokeMinioImage=<同版本镜像>` 选择内网镜像，冷启动较慢时可指定 `-PeagleSmokeStartupTimeout=PT6M`。容器验证不能代替两台物理主机上的负载均衡、网络与故障演练。
