# ADR-0004 模块归属与受控协作

已接受 · 2026-12-15 · [决策索引](README.md)

## 背景

租户管理成员及角色分配，用户域定义角色。创建租户时必须原子地预置角色，同时不能引入双向模块依赖。

## 决策

### Q14 按业务领域组织扩展

System 保留平台通用九模块。新产品领域建立按业务命名的服务或模块组，内部继续采用 Modulith。单体通过启动壳装配。服务拆分需有独立扩容、交付、故障隔离或数据所有权依据。

### Q17 按一致性要求选择路径

| 场景 | 允许的协作 |
|---|---|
| 同聚合或同模块 | 聚合维护规则，应用服务在本地事务编排 |
| 同服务跨模块读 | 上游 `query` 只读契约，下游 Port 与 ACL 转换 |
| 核心生命周期强一致写 | 显式 `command` 或反转 `port`，记录不变量及回滚测试 |
| 同服务非核心副作用 | 事务提交后消费领域事件，依赖发布方 `event` |
| 跨服务读 | 事务外调用 `/internal/**` 与域内 ACL，单体替换传输 |
| 跨服务写 | 聚合注册事件，持久化 Outbox，由对应模式投递 |

依赖方向保持 `interfaces → application → domain ← infrastructure`。核心域与 base 不反向依赖边缘域。禁止从 query 执行写入、访问其他模块内部 Repository 或直接向 Controller 透传上游 DTO。

## 取舍与影响

全部异步会让租户初始化出现中间状态。受控同步写仅限同服务核心协同，边缘域订阅事件。如 message 向 realtime 发布事件，避免第二套广播路径。

## 验收

[模块地图](../../eagle-services/docs/service-modules.md)与 [Modulith 验证](../../eagle-services/eagle-system-service/src/test/java/com/eagle/system/ModulithArchitectureTest.java)一致。预置角色失败时，租户、角色和初始成员均回滚。
