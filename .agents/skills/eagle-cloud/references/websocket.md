---
name: eagle-websocket
description: Use when implementing STOMP WebSocket, realtime push, or distributed WebSocket delivery in Eagle System.
---

# Eagle System 实时推送

- `system.realtime` 持有 STOMP 长连接和聊天入口，直接依赖 Spring Boot 的 WebSocket Starter。
- 对外端点是网关的 `/system/ws-stomp`，System 内部端点默认是 `/ws-stomp`。
- 客户端在 STOMP CONNECT 帧中发送 `Authorization: Bearer <JWT>`。鉴权后用用户 ID 路由私信。客户端通过 `/user/queue/...` 订阅，内部会话队列只由服务端访问。
- `system.message` 持有站内信和公告，定义 `RealtimePushPort`（`@NamedInterface("realtime-push")`）；`system.realtime` 中的 `WebSocketSessionManager` 同时实现 `RealtimePushPort` 与 `ChatPushPort`，底层推送异常仅记录告警日志而不中断主流程。有 Redisson 时，实时推送经 `eagle.websocket.cluster.topic` 广播到各实例，默认 Topic 是 `eagle:ws:cluster`。
- `ChatPushPort` 负责聊天点对点发送与跨实例广播；`RealtimePushPort#broadcastLocally` 用于公告经 Redis Topic 分发到各实例后的本地会话下发，避免重复跨节点转发。站内信离线时可通过已有 REST 接口查询。

客户端订阅、连接示例与消息契约见 [WebSocket API](../../../../eagle-services/eagle-system-service/docs/websocket-api.md)。
