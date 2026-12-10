# eagle-system-service 模块规则

本服务为 **Spring Modulith 9 模块模块化单体**（`com.eagle.system.*`），模块内部遵循 DDD 四层：`interfaces -> application -> domain <- infrastructure`。详细模块依赖表见 `../docs/service-modules.md`，文件存储与实时推送说明见 `../docs/oss-minio.md` 与 `../docs/websocket.md`。

## 模块边界与协作红线

- 9 个业务模块：`userrole`、`tenant`、`log`、`operations`、`message`、`realtime`、`file`、`dictionary`、`base`。
- 角色归属边界：`userrole` 管理**角色定义（`Role`）**与用户档案（`User`），`tenant` 管理**某账号在某租户下的成员资格与角色分配（`TenantMember`，单/多租户唯一权威来源）**。
- 同服务跨模块协作只走以下合法路径（`ModulithArchitectureTest` 无豁免拦截）：
  - **同步读/存储**：上游核心域或 `base` 通过 `@NamedInterface("query")` / `"dead-letter"` 暴露纯只读或基础存储 OHS（严禁在 `query` 中混入写副作用），下游在自身 `domain/port/` + `infrastructure/adapter/` 做 ACL 转换；禁止核心域与 `base` 反向依赖边缘域，禁止直接透传上游 DTO 给下游 Controller。
  - **受控同事务写协同（仅核心域强一致生命周期）**：上游通过显式 `@NamedInterface("command")`（如 `tenant::command`）或反转 `@NamedInterface("port")`（如 `tenant::port` 的角色校验/预置端口）暴露受控写契约，使模块依赖图清晰表达写入关系，禁止扩散到边缘模块。
  - **异步通知**：发布方在 `domain/event/` 通过 `@NamedInterface("event")` 暴露事件（如 `message::event`、`message::announcement-event`），订阅方（`realtime`）在 `allowedDependencies` 声明消费，禁止业务域旁路自建第二套推送/广播通道。
- 跨服务调用 `eagle-auth-service` 的 HTTP 客户端与 ACL 归属各自业务域（`userrole` / `operations`）的 `infrastructure/remote/` 与 `infrastructure/adapter/`，禁止堆入 `base`，也**禁止在 `@Transactional` 数据库事务内发起跨服务 HTTP 调用**。
- `system.file`（MinIO / 本地文件存储）与 `system.realtime`（STOMP WebSocket + Redis 广播）为服务内模块能力，直接在服务内按模块化边界使用与维护。
- 消费 `eagle-auth-service` 集成事件时，在消费侧各自 `{module}/application/event` 独立声明 `XxxMessage` 并按 `BaseEvent.eventId` 幂等，**禁止** import `auth` 侧事件类。
- 修改 `@Entity` 表结构、字段或索引时，必须在 `src/main/resources/db/migration/` 新增 Flyway 迁移脚本（默认 `ddl-auto: validate`）。

## 常用验证命令

```bash
./gradlew :eagle-services:eagle-system-service:test :eagle-services:eagle-system-service:checkstyleMain
./gradlew :eagle-services:eagle-system-service:test --tests "*ModulithArchitectureTest"
./gradlew :eagle-services:eagle-system-service:test --tests "*IntegrationEventContractTest" --tests "*InternalApiContractTest"
```
