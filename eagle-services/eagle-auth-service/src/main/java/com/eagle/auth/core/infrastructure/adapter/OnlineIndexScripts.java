package com.eagle.auth.core.infrastructure.adapter;

import org.springframework.data.redis.core.script.DefaultRedisScript;

/** 会话原件与派生索引使用同一个 Redis。所有过期判断以 Redis 时钟为准。 */
final class OnlineIndexScripts {
    static final String EPOCH = "online:v2:epoch";
    static final String READY = "online:v2:ready";
    static final String LEASE = "online:v2:building";

    static final DefaultRedisScript<Long> BEGIN = new DefaultRedisScript<>("""
            local ready = redis.call('get',KEYS[2])
            if ready and ready == redis.call('get',KEYS[1]) and ready == redis.call('get','online:v3:verified') then return 0 end
            if not redis.call('set',KEYS[3],ARGV[1],'NX','EX',120) then return 0 end
            redis.call('set',KEYS[1],ARGV[1])
            return 1
            """, Long.class);

    static final DefaultRedisScript<Long> FINISH = new DefaultRedisScript<>("""
            if redis.call('get',KEYS[1]) ~= ARGV[1] or redis.call('get',KEYS[3]) ~= ARGV[1] then return 0 end
            redis.call('set','online:v3:verified',ARGV[1])
            redis.call('set',KEYS[2],ARGV[1])
            redis.call('del',KEYS[3])
            return 1
            """, Long.class);

    static final DefaultRedisScript<Long> RELEASE = new DefaultRedisScript<>("""
            if redis.call('get',KEYS[1]) ~= ARGV[1] then return 0 end
            redis.call('del',KEYS[1])
            return 1
            """, Long.class);

    static final String CLOCK = """
            local t = redis.call('time')
            local now = tonumber(t[1])*1000 + math.floor(tonumber(t[2])/1000)
            """;

    // 只在建索引时扫描旧原件。重读同一字节且检查撤销标记，避免把已登出会话加回来。
    static final DefaultRedisScript<Long> UPDATE = new DefaultRedisScript<>(CLOCK + """
            local action, scope, identity, token, member, body, ttl, owner = unpack(ARGV)
            local epoch = redis.call('get',KEYS[1])
            local reverse = 'online:deadline:'..identity
            if action == 'inspect' then
              if redis.call('get',KEYS[2]) ~= body then return 1 end
              if redis.call('exists',KEYS[3]) == 1 then return 2 end
              if not epoch or epoch ~= redis.call('get','online:v2:ready') then return 1 end
              local deadline = redis.call('pexpiretime',KEYS[2])
              local function matches(suffix)
                local index = 'online:v2:'..epoch..':'..suffix
                return tonumber(redis.call('zscore',index,identity) or 0) >= deadline
                  and tonumber(redis.call('zscore',index..':'..identity,member)) == deadline
                  and tonumber(redis.call('get',index..':card')) == redis.call('zcard',index)
              end
              if not matches('global') or not matches(scope) or
                (string.sub(identity,1,2) == 'u:' and tonumber(redis.call('zscore',reverse,token)) ~= deadline) then
                redis.call('set','online:v3:damage','1','EX',300)
                redis.call('del','online:v2:ready')
                return 3
              end
              return 1
            elseif action == 'restore' then
              if epoch ~= owner or redis.call('get',KEYS[5]) ~= owner then return 0 end
              redis.call('expire',KEYS[5],120)
              if redis.call('get',KEYS[2]) ~= body or redis.call('exists',KEYS[3]) == 1 then return 1 end
            elseif action == 'login' then
              if redis.call('exists',KEYS[3]) == 1 then return 0 end
              local old = redis.call('get',KEYS[2])
              if old and old ~= body then return 0 end
              if not old then redis.call('set',KEYS[2],body,'EX',ttl) end
            else
              local old = redis.call('get',KEYS[2])
              if old and old ~= body then return 0 end
              if action == 'logout' then
                local remaining = redis.call('pttl',KEYS[2])
                if remaining <= 0 then remaining = 3600000 end
                -- 标记和清理任务同一脚本登记。先拒绝令牌，再收回派生状态，绝不提前确认数据库清理。
                -- 留出 15 秒事务宽限期，避免后台补偿抢先删行导致强退/登出审计归属退化为后台清理。
                redis.call('set',KEYS[3],'1','NX','PX',remaining)
                redis.call('zadd','online:revoke:pending','NX',now+15000,token)
              end
              if not old then return 1 end
              redis.call('del',KEYS[2])
            end
            local deadline = redis.call('pexpiretime',KEYS[2])
            if string.sub(identity,1,2) == 'u:' then
              local expired = redis.call('zrangebyscore',reverse,'-inf',now,'LIMIT',0,64)
              if #expired > 0 then
                redis.call('zrem',reverse,unpack(expired))
                redis.call('srem',KEYS[4],unpack(expired))
              end
              if action == 'logout' or action == 'cleanup' then
                redis.call('srem',KEYS[4],token)
                redis.call('zrem',reverse,token)
              elseif deadline > now then
                redis.call('zadd',reverse,deadline,token)
                if redis.call('pttl',reverse) < deadline-now then redis.call('pexpireat',reverse,deadline) end
                -- 保留旧版可读的 Set，过渡期间每次写只核对一个小批次。
                local cursor = 'online:legacy:'..identity
                local batch = redis.call('sscan',KEYS[4],redis.call('get',cursor) or '0','COUNT',32)
                for _,jti in ipairs(batch[2]) do
                  if redis.call('exists','online:users:'..jti) == 0 then redis.call('srem',KEYS[4],jti) end
                end
                if batch[1] ~= '0' then redis.call('set',cursor,batch[1],'EX',600) else redis.call('del',cursor) end
                redis.call('sadd',KEYS[4],token)
                if redis.call('pttl',KEYS[4]) < deadline-now then redis.call('pexpireat',KEYS[4],deadline) end
              end
            end
            if not epoch then return 1 end
            local function update(suffix)
              local index = 'online:v2:'..epoch..':'..suffix
              local tokens = index..':'..identity
              if epoch == redis.call('get','online:v3:verified') and
                  tonumber(redis.call('get',index..':card') or '0') ~= redis.call('zcard',index) then
                redis.call('set','online:v3:damage','1','EX',300)
                redis.call('del','online:v2:ready')
              end
              if action == 'logout' or action == 'cleanup' then
                redis.call('zrem',tokens,member)
              elseif deadline > now then
                redis.call('zadd',tokens,deadline,member)
                local overflow = redis.call('zcard',tokens) - 100
                if overflow > 0 then
                  redis.call('zremrangebyrank',tokens,0,overflow-1)
                end
              end
              for _,key in ipairs({index,tokens}) do
                local stale = redis.call('zrangebyscore',key,'-inf',now,'LIMIT',0,64)
                if #stale > 0 then redis.call('zrem',key,unpack(stale)) end
              end
              local last = redis.call('zrevrange',tokens,0,0,'WITHSCORES')
              if #last == 0 then
                redis.call('zrem',index,identity)
              else
                redis.call('zadd',index,last[2],identity)
                redis.call('pexpireat',tokens,last[2])
              end
              local max = redis.call('zrevrange',index,0,0,'WITHSCORES')
              if #max > 0 then
                redis.call('pexpireat',index,max[2])
                redis.call('set',index..':card',redis.call('zcard',index),'PXAT',max[2])
              else
                redis.call('del',index..':card')
              end
            end
            update('global')
            if scope ~= 'global' then update(scope) end
            return 1
            """, Long.class);

    private static final String SCOPE = CLOCK + """
            local epoch = redis.call('get',KEYS[1])
            if not epoch or epoch ~= redis.call('get',KEYS[2]) or epoch ~= redis.call('get','online:v3:verified') then
              return redis.error_reply('index unavailable')
            end
            local index = 'online:v2:'..epoch..':'..ARGV[1]
            local function damaged()
              redis.call('set','online:v3:damage','1','EX',300)
              redis.call('del',KEYS[2])
              return redis.error_reply('index inconsistent')
            end
            if tonumber(redis.call('get',index..':card') or '0') ~= redis.call('zcard',index) then return damaged() end
            local total = redis.call('zcount',index,'('..now,'+inf')
            """;

    static final DefaultRedisScript<Long> COUNT = new DefaultRedisScript<>(SCOPE + "return total", Long.class);

    static final DefaultRedisScript<String> ACCOUNTS = new DefaultRedisScript<>(SCOPE + """
            local online = {}
            for i=2,#ARGV do
              local deadline = redis.call('zscore',index,'u:'..ARGV[i])
              if deadline and tonumber(deadline) > now then table.insert(online,ARGV[i]) end
            end
            return table.concat(online,',')
            """, String.class);

    // 排名分页只读取当前页。每个身份按登录时间选最新记录，异常扇出时明确失败。
    static final DefaultRedisScript<String> PAGE = new DefaultRedisScript<>(SCOPE + """
            local offset, size = tonumber(ARGV[2]), tonumber(ARGV[3])
            local result = {tostring(total)}
            if offset < total then
              local ids = redis.call('zrevrange',index,offset,math.min(total,offset+size)-1)
              for _,id in ipairs(ids) do
                local tokens = redis.call('zrevrangebyscore',index..':'..id,'+inf','('..now,'LIMIT',0,100)
                if #tokens == 0 then return damaged() end
                local latest = tokens[1]
                for _,member in ipairs(tokens) do if member > latest then latest = member end end
                local token = string.sub(latest,string.find(latest,'|',1,true)+1)
                local body = redis.call('get','online:users:'..token)
                if not body then return damaged() end
                if redis.call('exists','token:blacklist:'..token) == 1 then
                  return cjson.encode({'revoked',token})
                end
                table.insert(result,body)
              end
            end
            return cjson.encode(result)
            """, String.class);

    private OnlineIndexScripts() {
    }
}
