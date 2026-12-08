package com.eagle.gateway.filter;

import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.dto.ErrorResult;
import com.eagle.common.tenant.TenantIdValidator;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.gateway.config.GatewayDynamicGovernanceService;
import com.eagle.gateway.config.GatewayDynamicGovernanceService.RateLimitOverride;
import com.eagle.gateway.config.GatewayRateLimitProperties;
import com.eagle.gateway.config.GatewayRateLimitProperties.KeyDimension;
import com.eagle.gateway.config.GatewayRateLimitProperties.Rule;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collections;
import java.util.List;

/**
 * 网关边缘集群限流过滤器（Redis 原子令牌桶）。
 *
 * <p>order = {@code HIGHEST_PRECEDENCE + 15}，在 {@link InternalPathBlockingFilter} 拦截非法路径之后、
 * 路由转发之前执行，按「规则桶 + 客户端 IP」维度的集群令牌桶限流。
 *
 * @author eagle
 */
@Slf4j
@Component
@EnableConfigurationProperties(GatewayRateLimitProperties.class)
public class GatewayRateLimitFilter extends OncePerRequestFilter implements Ordered {

    static final String HEADER_RATE_LIMIT_REMAINING = "X-RateLimit-Remaining";
    static final String HEADER_RETRY_AFTER = "Retry-After";
    private static final String KEY_PREFIX = "gateway:rl:";

    private static final String TOKEN_BUCKET_LUA = """
            local key = KEYS[1]
            local capacity = tonumber(ARGV[1])
            local rate = tonumber(ARGV[2])
            local now_ms = tonumber(ARGV[3])
            local ttl_sec = tonumber(ARGV[4])

            local data = redis.call('HMGET', key, 'tokens', 'ts')
            local tokens = tonumber(data[1])
            local last_ts = tonumber(data[2])

            if tokens == nil or last_ts == nil then
                tokens = capacity
                last_ts = now_ms
            else
                local elapsed = math.max(0, now_ms - last_ts) / 1000.0
                tokens = math.min(capacity, tokens + elapsed * rate)
                last_ts = now_ms
            end

            local allowed = 0
            if tokens >= 1 then
                tokens = tokens - 1
                allowed = 1
            end

            redis.call('HSET', key, 'tokens', tostring(tokens), 'ts', tostring(last_ts))
            redis.call('EXPIRE', key, ttl_sec)
            return {allowed, math.floor(tokens)}
            """;

    @SuppressWarnings("rawtypes")
    private static final DefaultRedisScript<List> TOKEN_BUCKET_SCRIPT = buildScript();

    private final GatewayRateLimitProperties properties;
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;
    private final ObjectMapper objectMapper;
    private final @Nullable GatewayDynamicGovernanceService governanceService;
    private final AntPathMatcher pathMatcher = new AntPathMatcher();

    @Autowired
    public GatewayRateLimitFilter(GatewayRateLimitProperties properties,
                                  ObjectProvider<StringRedisTemplate> redisTemplateProvider,
                                  ObjectMapper objectMapper,
                                  ObjectProvider<GatewayDynamicGovernanceService> governanceServiceProvider) {
        this.properties = properties;
        this.redisTemplateProvider = redisTemplateProvider;
        this.objectMapper = objectMapper;
        this.governanceService = governanceServiceProvider.getIfAvailable();
    }

    GatewayRateLimitFilter(GatewayRateLimitProperties properties,
                           ObjectProvider<StringRedisTemplate> redisTemplateProvider,
                           ObjectMapper objectMapper) {
        this.properties = properties;
        this.redisTemplateProvider = redisTemplateProvider;
        this.objectMapper = objectMapper;
        this.governanceService = null;
    }

    @SuppressWarnings("rawtypes")
    private static DefaultRedisScript<List> buildScript() {
        DefaultRedisScript<List> script = new DefaultRedisScript<>();
        script.setScriptText(TOKEN_BUCKET_LUA);
        script.setResultType(List.class);
        return script;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!properties.isEnabled() || HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true;
        }
        String path = request.getRequestURI();
        for (String pattern : properties.getExcludePaths()) {
            if (pathMatcher.match(pattern, path)) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        StringRedisTemplate redisTemplate = redisTemplateProvider.getIfAvailable();
        if (redisTemplate == null) {
            handleRedisUnavailable(request, response, filterChain, null);
            return;
        }

        String path = request.getRequestURI();
        BucketSpec bucket = resolveBucket(path);
        String clientIp = resolveClientIp(request);
        String dimensionKey = resolveDimensionKey(request, bucket.dimension(), clientIp);
        String redisKey = KEY_PREFIX + bucket.name() + ":" + dimensionKey;
        long ttlSeconds = Math.max(60L, (long) Math.ceil(bucket.capacity() / Math.max(bucket.refillRate(), 0.001) * 2.0));

        List<?> result;
        try {
            result = redisTemplate.execute(
                    TOKEN_BUCKET_SCRIPT,
                    Collections.singletonList(redisKey),
                    String.valueOf(bucket.capacity()),
                    String.valueOf(bucket.refillRate()),
                    String.valueOf(System.currentTimeMillis()),
                    String.valueOf(ttlSeconds)
            );
        } catch (RuntimeException ex) {
            handleRedisUnavailable(request, response, filterChain, ex);
            return;
        }

        if (result == null || result.size() < 2) {
            handleRedisUnavailable(request, response, filterChain, null);
            return;
        }

        long allowed = toLong(result.get(0));
        long remaining = Math.max(0L, toLong(result.get(1)));
        if (allowed == 1L) {
            response.setHeader(HEADER_RATE_LIMIT_REMAINING, String.valueOf(remaining));
            filterChain.doFilter(request, response);
            return;
        }

        long retryAfterSec = Math.max(1L, (long) Math.ceil(1.0 / Math.max(bucket.refillRate(), 0.001)));
        log.warn("Gateway rate limit exceeded: bucket={}, clientIp={}, path={}", bucket.name(), clientIp, path);
        response.setHeader(HEADER_RATE_LIMIT_REMAINING, "0");
        response.setHeader(HEADER_RETRY_AFTER, String.valueOf(retryAfterSec));
        writeError(response, HttpStatus.TOO_MANY_REQUESTS, "请求过于频繁，请稍后重试", path);
    }

    private void handleRedisUnavailable(HttpServletRequest request,
                                        HttpServletResponse response,
                                        FilterChain filterChain,
                                        @Nullable RuntimeException ex) throws ServletException, IOException {
        if (properties.isFailOpen()) {
            log.warn("Gateway rate limit bypassed (fail-open), path={}: {}",
                    request.getRequestURI(), ex != null ? ex.getMessage() : "Redis unavailable");
            filterChain.doFilter(request, response);
            return;
        }
        log.error("Gateway rate limit rejected request (fail-closed), path={}", request.getRequestURI(), ex);
        writeError(response, HttpStatus.SERVICE_UNAVAILABLE, "限流服务暂时不可用，请稍后重试", request.getRequestURI());
    }

    private void writeError(HttpServletResponse response,
                            HttpStatus status,
                            String message,
                            String path) throws IOException {
        ErrorResult body = ErrorResult.of(status, message, path);
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }

    private BucketSpec resolveBucket(String path) {
        Rule matched = null;
        for (Rule rule : properties.getRules()) {
            String prefix = rule.getPathPrefix();
            if (path.startsWith(prefix) && (matched == null || prefix.length() > matched.getPathPrefix().length())) {
                matched = rule;
            }
        }
        BucketSpec base = matched != null
                ? new BucketSpec(matched.getName(), matched.getCapacity(), matched.getRefillRate(), matched.getDimension())
                : new BucketSpec("default", properties.getDefaultCapacity(), properties.getDefaultRefillRate(), KeyDimension.IP);
        if (governanceService == null) {
            return base;
        }
        RateLimitOverride override = governanceService.findRateLimitOverride(base.name());
        if (override == null) {
            return base;
        }
        Integer ovCap = override.capacity();
        Double ovRate = override.refillRate();
        KeyDimension ovDim = override.dimension();
        int capacity = (ovCap != null && ovCap > 0) ? ovCap : base.capacity();
        double refillRate = (ovRate != null && ovRate > 0) ? ovRate : base.refillRate();
        KeyDimension dimension = ovDim != null ? ovDim : base.dimension();
        return new BucketSpec(base.name(), capacity, refillRate, dimension);
    }

    private String resolveDimensionKey(HttpServletRequest request, KeyDimension dimension, String clientIp) {
        String baseKey = switch (dimension) {
            case IP -> clientIp;
            case USER -> {
                String subject = extractJwtSubject(request);
                yield subject != null ? "user:" + subject : "ip:" + clientIp;
            }
            case API_KEY -> {
                String apiKey = request.getHeader(properties.getApiKeyHeader());
                yield (apiKey != null && !apiKey.isBlank()) ? "key:" + apiKey.trim() : "ip:" + clientIp;
            }
            case GLOBAL -> "global";
        };
        if (dimension != KeyDimension.GLOBAL && TenantRuntime.isEnabled()) {
            String tenantId = extractJwtTenantId(request);
            if (tenantId != null) {
                return "t:" + tenantId + ":" + baseKey;
            }
        }
        return baseKey;
    }

    private @Nullable String extractJwtSubject(HttpServletRequest request) {
        JsonNode claims = extractJwtClaims(request);
        if (claims == null) {
            return null;
        }
        try {
            String sub = claims.path("sub").asString(null);
            return (sub != null && !sub.isBlank()) ? sub.trim() : null;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private @Nullable String extractJwtTenantId(HttpServletRequest request) {
        JsonNode claims = extractJwtClaims(request);
        if (claims == null) {
            return null;
        }
        try {
            String rawTenantId = claims.path(SecurityConstants.DETAILS_TENANT_ID).asString(null);
            if (rawTenantId == null || rawTenantId.isBlank()) {
                return null;
            }
            String tenantId = rawTenantId.trim();
            return TenantIdValidator.isValid(tenantId) ? tenantId : null;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private @Nullable JsonNode extractJwtClaims(HttpServletRequest request) {
        String auth = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (auth == null || auth.length() <= 7 || !auth.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return null;
        }
        String token = auth.substring(7).trim();
        String[] parts = token.split("\\.");
        if (parts.length != 3 || parts[1].isBlank()) {
            return null;
        }
        try {
            byte[] decoded = Base64.getUrlDecoder().decode(parts[1]);
            return objectMapper.readTree(decoded);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private String resolveClientIp(HttpServletRequest request) {
        Object attr = request.getAttribute(RequestEnrichmentFilter.CLIENT_IP_ATTRIBUTE);
        if (attr instanceof String ip && !ip.isBlank()) {
            return ip;
        }
        String remoteAddr = request.getRemoteAddr();
        return remoteAddr != null && !remoteAddr.isBlank() ? remoteAddr : "unknown";
    }

    private static long toLong(@Nullable Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text) {
            return Long.parseLong(text);
        }
        return 0L;
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 15;
    }

    private record BucketSpec(String name, int capacity, double refillRate, KeyDimension dimension) {
    }
}
