# Eagle System 实时推送

- `system.realtime` 持有 STOMP 长连接和聊天入口，直接依赖 Spring Boot 的 WebSocket Starter。
- 对外端点是网关的 `/system/ws-stomp`，System 内部端点默认是 `/ws-stomp`。
- 客户端在 STOMP CONNECT 帧中发送 `Authorization: Bearer <JWT>`。鉴权后用用户 ID 路由私信。客户端通过 `/user/queue/...` 订阅，内部会话队列只由服务端访问。
- `system.message` 持有站内信和公告（`allowedDependencies = {}`），仅通过领域事件 `UserMessageCreatedEvent`（`message::event`）与 `AnnouncementPublishedEvent`（`message::announcement-event`）对外通知；`system.realtime` 中的 `MessageRealtimePushListener` 在 `AFTER_COMMIT` 订阅这两类事件，统一交由 `WebSocketSessionManager` 和 `WebSocketMessageDispatcher` 完成单播与集群广播，底层推送异常仅记录告警日志而不中断主流程。有 Redisson 时，实时推送经 `eagle.websocket.cluster.topic` 广播到各实例，默认 Topic 是 `eagle:ws:cluster`。
- `ChatPushPort` 对控制层暴露语义化聊天推送契约（`sendPrivate` / `broadcastPublic`，STOMP 目的地细节收口在 `WebSocketSessionManager` 内）；业务域不再自建独立 Redis Pub/Sub 通道。站内信和定向公告离线时可通过已有 REST 接口查询。
- 当开启多租户（`eagle.tenant.enabled=true`）时，`JwtWebSocketChannelInterceptor` 在 `CONNECT`/`STOMP` 帧校验 JWT `tenant_id` 并生成 `{tenantId}:{userId}` Principal，在 `SUBSCRIBE` 拦截跨租户或未隔离 `/topic/**` 订阅（要求 `/topic/tenants/{tenantId}/announcements` 与 `/topic/tenants/{tenantId}/public`），并通过 `ExecutorChannelInterceptor` 在消息投递线程绑定与恢复 `TenantContextHolder`。
- 多租户模式下每个实例按鉴权后的租户计数，`eagle.websocket.tenant-session-limit` 默认 100。满额后新连接收到 STOMP ERROR，断线事件按会话 ID 释放额度。代理层另行限制未鉴权握手及空闲连接。

客户端订阅、连接示例与消息契约见 [WebSocket API](../eagle-system-service/docs/websocket-api.md)。
