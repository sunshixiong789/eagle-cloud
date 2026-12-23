package com.eagle.auth.core.infrastructure.adapter;

import org.springframework.data.redis.core.script.DefaultRedisScript;

/** 后台修复使用共享进度和租约。每批有界，失败不确认，耗尽后保留供人工重试。 */
final class OnlineMaintenanceScripts {
    static final String PENDING = "online:revoke:pending";
    static final String ATTEMPTS = "online:revoke:attempts";
    static final String EXHAUSTED = "online:revoke:exhausted";
    static final String META = "online:revoke:meta";

    static final DefaultRedisScript<String> CLAIM = new DefaultRedisScript<>(OnlineIndexScripts.CLOCK + """
            local due = redis.call('zrangebyscore',KEYS[1],'-inf',now,'LIMIT',0,32)
            local result = {}
            for _,token in ipairs(due) do
              if redis.call('hincrby',KEYS[2],token,1) > 8 then
                redis.call('sadd',KEYS[3],token)
                redis.call('zrem',KEYS[1],token)
                redis.call('hdel',KEYS[2],token)
              else
                redis.call('zadd',KEYS[1],now+5000,token)
                table.insert(result,token)
              end
            end
            return cjson.encode({redis.call('zcard',KEYS[1]),redis.call('scard',KEYS[3]),
                                 redis.call('exists','online:v3:damage'),unpack(result)})
            """, String.class);

    static final DefaultRedisScript<Long> ACK = new DefaultRedisScript<>("""
            redis.call('zrem',KEYS[1],ARGV[1])
            redis.call('hdel',KEYS[2],ARGV[1])
            redis.call('srem',KEYS[3],ARGV[1])
            redis.call('hdel','online:revoke:meta',ARGV[1])
            return 1
            """, Long.class);

    // 新索引按会话到期时间倒排。迁移期间只在尚未回填完成时分批读取旧集合。
    static final DefaultRedisScript<String> REVERSE = new DefaultRedisScript<>(OnlineIndexScripts.CLOCK + """
            local cursor, mode = ARGV[1], ARGV[2]
            if mode == '' then
              local verified = redis.call('get','online:v3:verified')
              mode = verified and verified == redis.call('get','online:v2:ready')
                and redis.call('exists',KEYS[1]) == 1 and 'sorted' or 'legacy'
            end
            local items
            if mode == 'sorted' then
              -- 使用 ZSCAN 游标扫描，避免并发下线/过期导致 LIMIT offset 前移漏查有效 JTI，顺带淘汰已过期成员。
              local batch = redis.call('zscan',KEYS[1],cursor,'COUNT',64)
              cursor = batch[1]
              items = {}
              local expired = {}
              for i=1,#batch[2],2 do
                local jti, deadline = batch[2][i], tonumber(batch[2][i+1])
                if deadline <= now then
                  table.insert(expired,jti)
                else
                  table.insert(items,jti)
                end
              end
              if #expired > 0 then
                redis.call('zrem',KEYS[1],unpack(expired))
                redis.call('srem',KEYS[2],unpack(expired))
              end
            else
              local batch = redis.call('sscan',KEYS[2],cursor,'COUNT',64)
              cursor, items = batch[1],batch[2]
            end
            local result = {cursor,mode}
            for _,jti in ipairs(items) do
              if redis.call('exists','online:users:'..jti) == 1 then
                if redis.call('exists','token:blacklist:'..jti) == 0 then table.insert(result,jti) end
              elseif mode == 'legacy' then
                redis.call('srem',KEYS[2],jti)
              end
            end
            return cjson.encode(result)
            """, String.class);

    static final DefaultRedisScript<String> SAMPLE = new DefaultRedisScript<>("""
            if not redis.call('set','online:v3:sample','1','NX','PX',1500) then return '["0"]' end
            local batch = redis.call('scan',redis.call('get',KEYS[1]) or '0','MATCH','online:users:*','COUNT',128)
            redis.call('set',KEYS[1],batch[1])
            return cjson.encode({batch[1],unpack(batch[2])})
            """, String.class);

    private OnlineMaintenanceScripts() {
    }
}
