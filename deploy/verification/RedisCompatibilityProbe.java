import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.redis.config.RedisCacheConfig;
import com.eagle.redis.properties.RedisProperties;
import com.eagle.redis.util.RedisRateLimiter;
import com.eagle.resource.server.config.BlacklistCheckingJwtDecoder;
import com.eagle.resource.server.properties.ResourceServerProperties;
import com.eagle.system.dictionary.application.dto.DictItemView;
import com.eagle.system.dictionary.application.dto.DictView;
import com.eagle.system.dictionary.application.service.DictApplicationService;
import com.eagle.system.message.announcement.application.dto.AnnouncementSnapshot;
import com.eagle.system.message.announcement.domain.model.AnnouncementCategory;
import com.eagle.system.message.announcement.domain.model.TargetType;
import com.eagle.system.message.announcement.infrastructure.cache.AnnouncementCache;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.redisson.spring.data.connection.RedissonConnectionFactory;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.cache.CacheManager;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.StringRedisSerializer;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.session.data.redis.RedisSessionRepository;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Scanner;

/** 从指定的实际制品加载组件。两个 JVM 轮流读对方写入的状态，测试数据全部留在临时 Redis。 */
public final class RedisCompatibilityProbe {
    private static final LocalDateTime START = LocalDateTime.parse("2026-01-01T10:00:00.123456");
    private static final String ACTIVE = "t:red:announcement:active:v1";
    private static final String SESSION = "fixture:session";
    private final StringRedisTemplate strings;
    private final SessionRepository<Session> sessions;
    private final CacheManager caches;
    private final String singleKey;
    private final String batchKey;
    private final RedisRateLimiter limiter;
    private final BlacklistCheckingJwtDecoder decoder;
    private final AnnouncementCache announcements;
    private final RedissonClient client;
    private final JsonMapper mapper = JsonMapper.builder().findAndAddModules().build();

    @SuppressWarnings({"rawtypes", "unchecked"})
    private RedisCompatibilityProbe(RedissonClient client) throws Exception {
        this.client = client;
        var factory = new RedissonConnectionFactory(client);
        factory.afterPropertiesSet();
        try (var connection = factory.getConnection()) {
            var accessor = connection.getClass().getMethod("jsonCommands");
            check(Modifier.isAbstract(accessor.getModifiers()), "适配能力已变化，请重新审核 JSON 命令限制");
        }
        strings = new StringRedisTemplate(factory);
        var config = new RedisCacheConfig();
        var props = new RedisProperties();
        var yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yml"));
        var defaults = yaml.getObject();
        props.setKeyPrefix(defaults.getProperty("eagle.redis.key-prefix", props.getKeyPrefix()));
        check(props.getKeyPrefix().isEmpty(), "默认缓存前缀变化，请审核跨版本读写");
        singleKey = dictionaryKey("getDictByType", String.class, "dictType", "NOTICE_TYPE", "DICT_TYPE");
        batchKey = dictionaryKey("getDictByTypes", List.class, "dictTypes", List.of("NOTICE_TYPE"), "DICT_TYPES");
        var serializer = config.redisJsonSerializer(config.redisObjectMapper(props));
        caches = config.cacheManager(factory, serializer, props);
        limiter = new RedisRateLimiter(strings);
        var template = new RedisTemplate<String, Object>();
        template.setConnectionFactory(factory);
        template.setKeySerializer(StringRedisSerializer.UTF_8);
        template.setHashKeySerializer(StringRedisSerializer.UTF_8);
        template.afterPropertiesSet();
        var repository = new RedisSessionRepository(template);
        var namespace = defaults.getProperty("spring.session.data.redis.namespace");
        check("${EAGLE_SESSION_NAMESPACE:eagle:monolith:sessions}".equals(namespace), "会话命名空间变化");
        repository.setRedisKeyNamespace("eagle:monolith:sessions");
        sessions = (SessionRepository) repository;
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("strings", strings);
        var blacklist = new ResourceServerProperties.TokenBlacklist();
        blacklist.setFailOpen(false);
        decoder = new BlacklistCheckingJwtDecoder(token -> Jwt.withTokenValue(token).header("alg", "fixture")
                .claim("jti", token).build(), beans.getBeanProvider(StringRedisTemplate.class), blacklist);
        // 快照必须来自对侧制品。不给仓储回源，缓存丢失或反序列化失败即终止。
        announcements = new AnnouncementCache(client, null, mapper);
    }

    private static void check(boolean valid, String reason) {
        if (!valid) {
            throw new AssertionError(reason);
        }
    }

    private static String dictionaryKey(String method, Class<?> type, String param, Object argument,
                                        String expectedCache) throws Exception {
        var annotation = DictApplicationService.class.getMethod(method, type).getAnnotation(Cacheable.class);
        check(List.of(annotation.value()).equals(List.of(expectedCache)), "字典缓存名称变化");
        var context = new StandardEvaluationContext();
        context.setVariable(param, argument);
        return new SpelExpressionParser().parseExpression(annotation.key()).getValue(context, String.class);
    }

    private static DictView dict(int step) {
        var item = new DictItemView(42L, 1L, "A", "子项", "NOTICE_TYPE", 0L, null, 1, "ACTIVE", null, START, null);
        return new DictView(1L, "NOTICE_TYPE", "字典" + step, null, false, "ACTIVE", null, START, List.of(item));
    }

    private static AnnouncementSnapshot snapshot(int step) {
        return new AnnouncementSnapshot(11L, AnnouncementCategory.SYSTEM, "公告" + step, "内容",
                TargetType.ALL, null, START, null);
    }

    private Object loadActive() throws Exception {
        try {
            return AnnouncementCache.class.getMethod("loadActive", LocalDateTime.class).invoke(announcements, START);
        } catch (NoSuchMethodException previous) {
            return AnnouncementCache.class.getMethod("loadActive").invoke(announcements);
        }
    }

    private void exchange(int step, boolean drained) throws Exception {
        var single = caches.getCache("DICT_TYPE");
        var batch = caches.getCache("DICT_TYPES");
        var ops = strings.opsForValue();
        Session session;
        if (step == 0) {
            session = sessions.createSession();
            session.setAttribute("SPRING_SECURITY_CONTEXT", new SecurityContextImpl(
                    new UsernamePasswordAuthenticationToken("fixture", null, List.of())));
            ops.set(SESSION, session.getId());
            decoder.decode("revoked");
        } else {
            var expected = dict(step - 1);
            check(expected.equals(single.get(singleKey).get()), "字典单查不兼容");
            check(List.of(expected).equals(batch.get(batchKey).get()), "字典批查不兼容");
            check(Boolean.TRUE.equals(strings.hasKey("DICT_TYPE::v5:NOTICE_TYPE"))
                    && Boolean.TRUE.equals(strings.hasKey("DICT_TYPES::v5:1:[NOTICE_TYPE]")), "全局字典键变化");
            session = sessions.findById(ops.get(SESSION));
            check(session != null && Integer.valueOf(step - 1).equals(session.getAttribute("step")), "Session 不兼容");
            SecurityContextImpl context = session.getAttribute("SPRING_SECURITY_CONTEXT");
            check("fixture".equals(context.getAuthentication().getName()), "Session 主体丢失");
            check(List.of(snapshot(step - 1)).equals(loadActive()), "公告快照不兼容");
            check(!limiter.tryAcquireWindow("limited", 1, Duration.ofMinutes(5)), "Lua 限流计量未共享");
            try {
                decoder.decode("revoked");
                throw new AssertionError("撤权记录未生效");
            } catch (BadJwtException expectedFailure) {
                check("Token has been revoked".equals(expectedFailure.getMessage()), "非撤权错误");
            }
            decoder.decode("valid");
            var prior = START.plusSeconds(step - 1);
            if (drained) {
                // 显式模拟停写切换。只清理本次合成用户的两个派生键，用已知持久值重建。
                strings.delete(List.of("t:red:announcement:cursor:v2:42", "t:red:announcement:cursor:v3:42"));
                check(announcements.getCursor(42L) == null, "清理后仍命中游标");
                announcements.setCursor(42L, prior);
            }
            check(prior.equals(announcements.getCursor(42L)), "不允许滚动：游标未共享");
        }
        session.setAttribute("step", step);
        sessions.save(session);
        single.put(singleKey, dict(step));
        batch.put(batchKey, List.of(dict(step)));
        client.<String>getBucket(ACTIVE).set(mapper.writeValueAsString(List.of(snapshot(step))), Duration.ofSeconds(60));
        if (step == 0) {
            check(limiter.tryAcquireWindow("limited", 1, Duration.ofMinutes(5)), "Lua 首次限流异常");
        }
        ops.set("token:blacklist:revoked", "1", Duration.ofMinutes(5));
        var cursor = START.plusSeconds(step);
        announcements.setCursor(42L, cursor);
        announcements.setCursor(42L, START.minusSeconds(1));
        check(cursor.equals(announcements.getCursor(42L)), "游标倒退");
        TenantContextHolder.runAsTenant("blue", () -> {
            check(announcements.getCursor(42L) == null, "跨租户游标");
            check(dict(step).equals(single.get(singleKey).get()), "共享字典被错误分区");
        });
    }

    public static void main(String[] args) throws Exception {
        var tenant = new TenantProperties();
        tenant.setEnabled(true);
        TenantRuntime.configureForTest(tenant);
        TenantContextHolder.setTenantId("red");
        var config = new Config().setNettyThreads(2).setThreads(2);
        config.useSingleServer().setAddress("redis://127.0.0.1:" + Integer.parseInt(args[0]))
                .setConnectionMinimumIdleSize(1).setConnectionPoolSize(4);
        var client = Redisson.create(config);
        try (var in = new Scanner(System.in)) {
            var probe = new RedisCompatibilityProbe(client);
            Path status = Path.of(args[1]);
            Files.writeString(status, "ready");
            while (in.hasNextInt()) {
                int step = in.nextInt();
                probe.exchange(step, "drained".equals(args[2]));
                Files.writeString(status, Integer.toString(step));
            }
        } finally {
            client.shutdown();
        }
    }
}
