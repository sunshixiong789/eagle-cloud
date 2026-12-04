# eagle-system-service 模块规则

本服务为 **Spring Modulith 8 模块模块化单体**（`com.eagle.system.*`），模块内部遵循 DDD 四层：`interfaces -> application -> domain <- infrastructure`。详细模块依赖表见 `../docs/service-modules.md`，文件存储与实时推送说明见 `../docs/oss-minio.md` 与 `../docs/websocket.md`。

## 模块边界与协作红线

- 8 个业务模块：`userrole`、`log`、`operations`、`message`、`realtime`、`file`、`dictionary`、`base`。
- 跨模块调用**只允许**通过显式声明的 `allowedDependencies` + `@NamedInterface` / Port 协作，禁止穿透其他模块内部包（`ModulithArchitectureTest` 无豁免拦截）。
- `system.file`（MinIO / 本地文件存储）与 `system.realtime`（STOMP WebSocket + Redis 广播）为服务内模块能力，旧 `eagle-oss-minio-starter` / `eagle-websocket-starter` 已移除，勿再引用。
- 消费 `eagle-auth-service` 集成事件时，在消费侧独立声明 `XxxMessage` 并按 `BaseEvent.eventId` 幂等，**禁止** import `auth` 侧事件类。
- 修改 `@Entity` 表结构、字段或索引时，必须在 `src/main/resources/db/migration/` 新增 Flyway 迁移脚本（默认 `ddl-auto: validate`）。

## 常用验证命令

```bash
./gradlew :eagle-services:eagle-system-service:test :eagle-services:eagle-system-service:checkstyleMain
./gradlew :eagle-services:eagle-system-service:test --tests "*ModulithArchitectureTest"
./gradlew :eagle-services:eagle-system-service:test --tests "*IntegrationEventContractTest" --tests "*InternalApiContractTest"
```
