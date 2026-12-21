# eagle-redis-starter — Redis 缓存 + Redisson 分布式锁/限流/布隆/原子/延迟队列/Pub-Sub

## 何时使用

- Spring 缓存抽象（`@Cacheable`，多 cacheName 独立 TTL）
- 分布式锁（Redisson 实现 `DistributedLock`，自动注册）
- 缓存击穿/穿透/雪崩防护（`CacheProtectionUtil`）
- 限流（令牌桶 + 滑动窗口 Lua 实现，或 Redisson 原生 `RRateLimiter`）
- 布隆过滤器、原子计数（CAS 防超扣）、延迟队列、Pub/Sub Topic

## 多租户字典

平台字典的 Spring 缓存区名为 `DICT_TYPE` 和 `DICT_TYPES`，两者默认全局共享。显式覆盖 `eagle.tenant.global-cache-names` 时保留这两个名称，业务私有缓存使用独立名称。创建、更新、删除字典以及修改字典项均须在事务提交后失效单查和批查快照，回滚保留原值。字典 v5 键追加共享代次，公告 active:v2 键追加租户代次，均从 sys_snapshot_revision 读取。写入与代次同事务提交，读取只回填开始时选定的键。公告新读位按可见 ID 确认，时间仅用于快速排除。恢复数据库后重建相应快照。

升级至 v5 键时旧租户前缀的快照不再读取，按原 TTL 到期。新旧实例混跑期间先暂停字典写入，完成切流后再恢复，回退前先按应用前缀清理旧版字典快照。不要清空整库。

## Redis 适配边界

Redisson 4.8.0 通过 `redisson-spring-data-41` 接入 Spring Data Redis 4.2.0。连接未实现 `jsonCommands()`。业务 JSON 继续由现有序列化器配合普通 Redis 读写完成，禁止调用缺失的命令。升级或新增 API 时，先核对四个实际制品并完成前后版本交替读写。公告游标 v2 和 v3 不可直接混跑，切换和回退前都要停写、摘除旧实例并从持久值重建受影响的游标。详见 仓库 `deploy/verification/README.md` 的 Redis 版本兼容性章节。

## 何时不要使用

- 单机本地缓存（直接 Caffeine）
- 强一致性事务场景（DB + 唯一约束）
- 持久化消息队列（用 `eagle-amqp-starter`）

## 依赖与启用

```gradle
implementation 'com.eagle:eagle-redis-starter'
```

```yaml
spring.data.redis:
  host: ${REDIS_HOST:127.0.0.1}
  port: 6379
  password: ${REDIS_PASSWORD:}

eagle.redis:
  default-ttl: 30m              # @Cacheable 默认 TTL
  cache-null-values: true       # 缓存 null 防穿透
  key-prefix: "eagle:"          # 多服务共享 Redis 时防 key 冲突
  transaction-aware: true       # 事务提交后再写缓存
  cache-ttls: # 各 cacheName 独立 TTL
    USER_CACHE: 10m
    PERMISSION_CACHE: 60m
```

## 核心 API

| 类                          | 主要方法                                                                                                                                 |
|----------------------------|--------------------------------------------------------------------------------------------------------------------------------------|
| `CacheProtectionUtil`      | `getWithMutex(key, ttl, loader, type)` 防击穿；`jitter(base, ratio)` 防雪崩；`evict(key)`                                                    |
| `RedissonBloomFilterUtil`  | `init(name, expected, falseProb)` / `add` / `contains` / `addAll` / `count` / `delete`                                               |
| `RedisRateLimiter`（Lua）    | `tryAcquire(key, capacity, rate)` 令牌桶 / `tryAcquireWindow(key, max, window)` 滑动窗口                                                    |
| `RedissonRateLimiterUtil`  | `tryAcquire(key, rate, interval)` / 全参版含 `RateType.OVERALL/PER_CLIENT` 与 permits                                                     |
| `RedissonAtomicUtil`       | `initIfAbsent` / `increment` / `decrement` / `addAndGet` / **`decrementIfSufficient`（CAS 防超扣）** / `compareAndSet` / `get` / `delete` |
| `RedissonDelayedQueueUtil` | `offer(name, item, delay, unit)` / `take(name)` 阻塞 / `poll(name [, timeout, unit])` / `cancel` / `size`                              |
| `RedissonTopicUtil`        | `publish(topic, msg)` / `subscribe(topic, type, listenerKey, listener)` / `unsubscribe` / `countSubscribers`                         |
| `RedisDistributedLock`     | `DistributedLock` 默认实现（Bean 自动注册，业务注入 `DistributedLock` 即可）                                                                          |

Spring 缓存：`@Cacheable / @CacheEvict / @Caching` 直接用。

## 最小示例

```java

@Service
@RequiredArgsConstructor
public class UserService {

    private final CacheProtectionUtil cacheProtection;
    private final DistributedLock lock;
    private final RedissonAtomicUtil atomic;
    private final RedissonBloomFilterUtil bloom;
    private final UserRepository repository;

    /** 防击穿：单飞回源 + 空值占位防穿透 */
    public User findById(Long id) {
        return cacheProtection.getWithMutex(
                "eagle:user:" + id,
                cacheProtection.jitter(Duration.ofMinutes(30), 0.2),  // ±20% 抖动
                () -> repository.findById(id).orElse(null),
                User.class
        );
    }

    /** 布隆过滤器（启动期预热）*/
    @PostConstruct
    public void warmUpBloomFilter() {
        bloom.init("user:exist", 1_000_000, 0.001);
        bloom.addAll("user:exist", repository.findAllIds());
    }

    public Optional<User> tryFind(Long id) {
        if (!bloom.contains("user:exist", id)) return Optional.empty();
        return Optional.ofNullable(findById(id));
    }

    /** 库存原子扣减（CAS 防超扣）*/
    public void deductStock(Long skuId, int qty) {
        boolean ok = atomic.decrementIfSufficient("stock:sku:" + skuId, qty);
        if (!ok) throw OrderErrorCode.INSUFFICIENT_STOCK.toDomainException();
    }

    /** 分布式锁（注入 DistributedLock，参数为 long 秒）*/
    public void atomicUpdate(Long userId) {
        lock.tryLock("user:update:" + userId, 5L, 30L, () -> {
            // 临界区
        });
    }

    /** Spring 缓存抽象 */
    @Cacheable(value = "USER_CACHE", key = "#id", unless = "#result == null")
    public User getCached(Long id) {
        return repository.findById(id).orElse(null);
    }
}
```

## 配置项

| key | 类型 | 默认 | 说明 |
|---|---|---|---|
| `eagle.redis.default-ttl` | Duration | `30m` | 默认 TTL |
| `eagle.redis.cache-null-values` | boolean | `true` | 缓存 null（防穿透） |
| `eagle.redis.key-prefix` | String | `""` | Key 前缀 |
| `eagle.redis.transaction-aware` | boolean | `true` | 事务提交后才写缓存 |
| `eagle.redis.cache-ttls` | Map | `{}` | 按 `cacheName` 独立 TTL |
| `eagle.redis.allowed-type-prefixes` | List\<String\> | `["com.eagle.", "java.util.", "java.time.", "java.math.", "java.lang.", "org.springframework.data.domain."]` | Redis JSON 多态反序列化允许的包前缀白名单（直接配置会覆盖默认值） |
| `eagle.redis.extra-allowed-type-prefixes` | List\<String\> | `[]` | **追加**的包前缀白名单，非 `com.eagle.*` 外部业务服务推荐用此项追加自身包前缀 |

Redis 连接走 Spring Boot 标准 `spring.data.redis.*`。

## 常见错误

- ❌ `getWithLock` → ✅ 真实方法是 **`getWithMutex(key, ttl, loader, type)`**（4 参数含 Class）
- ❌ 把 Redisson 的 `lock.lock()` 直接用 → ✅ 注入 `DistributedLock`，统一抽象
- ❌ TTL 设为 -1 → ✅ 永不过期是反模式
- ❌ 布隆过滤器不 `init` 直接 `contains` → ✅ 启动期 init + 预热
- ❌ 高并发热点扣减用 SQL → ✅ `decrementIfSufficient`（CAS）
- ❌ 同 key 高 QPS 不防击穿 → ✅ 用 `getWithMutex`
- ❌ 列表全期一致 TTL → ✅ `jitter()` 加抖动防雪崩
- ❌ 非 `com.eagle.*` 服务直接覆盖 `allowed-type-prefixes` → ✅ 用 `eagle.redis.extra-allowed-type-prefixes` 追加自身包前缀（如 `com.easemind.`），保留内置基础类型白名单

## 关联参考

- `references/conventions.md` — 底座通用规范、DDD 分层、工程门禁与高频踩坑速查
## 平台缓存边界

共享业务快照走 Redis，Caffeine 只用于网关局部治理。字典 DICT_TYPE 和 DICT_TYPES 使用 v5 键，全局默认 TTL 为 30m，DASHBOARD_STATS 单独设为 5m。变更全局共享范围须同步处理旧键及回退窗口。
