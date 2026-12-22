package com.eagle.auth.core.infrastructure.adapter;

import org.springframework.data.redis.core.script.DefaultRedisScript;

/** 会话原件与派生索引使用同一个 Redis。所有过期判断以 Redis 时钟为准。 */
final class OnlineIndexScripts {
    static final String EPOCH = "online:v2:epoch";
    static final String READY = "online:v2:ready";
    static final String LEASE = "online:v2:building";

    static final DefaultRedisScript<Long> BEGIN = new DefaultRedisScript<>("""
            if redis.call('get',KEYS[2]) and redis.call('get',KEYS[2]) == redis.call('get',KEYS[1]) then return 0 end
            if not redis.call('set',KEYS[3],ARGV[1],'NX','EX',120) then return 0 end
            redis.call('set',KEYS[1],ARGV[1])
            return 1
            """, Long.class);

    static final DefaultRedisScript<Long> FINISH = new DefaultRedisScript<>("""
            if redis.call('get',KEYS[1]) ~= ARGV[1] or redis.call('get',KEYS[3]) ~= ARGV[1] then return 0 end
            redis.call('set',KEYS[2],ARGV[1])
            redis.call('del',KEYS[3])
            return 1
            """, Long.class);

    private static final String CLOCK = """
            local t = redis.call('time')
            local now = tonumber(t[1])*1000 + math.floor(tonumber(t[2])/1000)
            """;

    // 只在建索引时扫描旧原件。重读同一字节且检查撤销标记，避免把已登出会话加回来。
    static final DefaultRedisScript<Long> UPDATE = new DefaultRedisScript<>(CLOCK + """
            local action, scope, identity, token, member, body, ttl, owner = unpack(ARGV)
            local epoch = redis.call('get',KEYS[1])
            if action == 'restore' then
              if epoch ~= owner or redis.call('get',KEYS[5]) ~= owner then return 0 end
              redis.call('expire',KEYS[5],120)
              if redis.call('get',KEYS[2]) ~= body or redis.call('exists',KEYS[3]) == 1 then return 1 end
            elseif action == 'login' then
              if redis.call('exists',KEYS[3]) == 1 then return 0 end
              local old = redis.call('get',KEYS[2])
              if old and old ~= body then return 0 end
              if not old then redis.call('set',KEYS[2],body,'EX',ttl) end
            else
              redis.call('del',KEYS[2])
            end
            local deadline = now + redis.call('pttl',KEYS[2])
            if string.sub(identity,1,2) == 'u:' then
              if action == 'logout' then
                redis.call('srem',KEYS[4],token)
              elseif deadline > now then
                redis.call('sadd',KEYS[4],token)
                if redis.call('pttl',KEYS[4]) < deadline-now then redis.call('pexpireat',KEYS[4],deadline) end
              end
            end
            if not epoch then return 1 end
            local function update(suffix)
              local index = 'online:v2:'..epoch..':'..suffix
              local tokens = index..':'..identity
              if action == 'logout' then
                redis.call('zrem',tokens,member)
              elseif deadline > now then
                redis.call('zadd',tokens,deadline,member)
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
              if #max > 0 then redis.call('pexpireat',index,max[2]) end
            end
            update('global')
            if scope ~= 'global' then update(scope) end
            return 1
            """, Long.class);

    private static final String SCOPE = CLOCK + """
            local epoch = redis.call('get',KEYS[1])
            if not epoch or epoch ~= redis.call('get',KEYS[2]) then return redis.error_reply('index unavailable') end
            local index = 'online:v2:'..epoch..':'..ARGV[1]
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
                local tokens = redis.call('zrangebyscore',index..':'..id,'('..now,'+inf','LIMIT',0,101)
                if #tokens == 0 or #tokens > 100 then return redis.error_reply('invalid session fanout') end
                local latest = tokens[1]
                for _,member in ipairs(tokens) do if member > latest then latest = member end end
                local token = string.sub(latest,string.find(latest,'|',1,true)+1)
                local body = redis.call('get','online:users:'..token)
                if not body or redis.call('exists','token:blacklist:'..token) == 1 then
                  return redis.error_reply('session unavailable')
                end
                table.insert(result,body)
              end
            end
            return cjson.encode(result)
            """, String.class);

    private OnlineIndexScripts() {
    }
}
