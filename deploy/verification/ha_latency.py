"""校验 HA 逐请求诊断。只汇总演练编号、时长和计数，不读取原始访问日志。"""


def require(ok, message):
    if not ok:
        raise ValueError(message)


def expected_requests(stages):
    expected = {"control-1-read": ("A", 200), "control-1-quota": ("A", 400)}
    for name, stage in stages.items():
        for i in range(stage["pairs"]):
            entry = {"remainingA": "B", "remainingB": "A"}.get(name, "AB"[(i // 4 + i) % 2])
            prefix = f"{name}-{i + 1}-"
            expected[prefix + "quota"] = (entry, 400)
            if i % 4 == 0:
                expected[prefix + "write"] = (entry, 201)
            else:
                expected[prefix + "read"] = (entry, 200)
    return expected


def parse(lines):
    http, sql, pauses, jvms = {}, [], [], {}
    counts = []
    for line in lines:
        if not line.startswith(("DRILL HTTP ", "DRILL SQL ", "DRILL PAUSE ", "DRILL JVM ", "DRILL SAMPLES ")):
            continue
        _, kind, *tokens = line.split()
        if kind == "HTTP":
            key, entry, start, client, server, status = tokens
            require(key not in http and entry in {"A", "B"}, "重复的请求编号或入口错误")
            require(all(t.isdecimal() for t in tokens[2:]), "HTTP 采样含非数值字段")
            http[key] = (entry, int(start), int(client), int(server), int(status))
        elif kind == "SQL":
            require(len(tokens) == 6 and all(t.isdecimal() for t in tokens), "数据库采样格式错误")
            sql.append(tuple(map(int, tokens)))
        elif kind == "PAUSE":
            entry, end, micros = tokens
            require(entry in ("A", "B") and end.isdecimal() and micros.isdecimal(), "安全点格式错误")
            pauses.append((entry, int(end), int(micros)))
        elif kind == "JVM":
            entry, n = tokens
            require(entry in ("A", "B") and entry not in jvms and int(n) > 0, "安全点来源无效")
            jvms[entry] = int(n)
        else:
            count, = tokens
            counts.append(int(count))
    require(sql and counts == [len(sql)] and len(jvms) == 2, "缺少控制连接或 JVM 采样")
    return http, sql, pauses, jvms


def summarize(log, stages):
    lines = log.splitlines()
    require(lines.count("DRILL CONTROL blockedQuota=1 independentRead=1") == 1, "缺少租户锁对照")
    http, sql, pauses, jvms = parse(lines)
    require({k: (r[0], r[4]) for k, r in http.items()} == expected_requests(stages),
            "请求缺失、入口错误或状态不符合预期")
    control = http.pop("control-1-quota")
    read = http.pop("control-1-read")
    require(control[3] >= 600 and control[1] <= read[1] and read[1] + read[2] < control[1] + control[2],
            "对照未观察到独立租户读取在解锁前完成")
    require(all(b[0] >= a[0] for a, b in zip(sql, sql[1:])), "数据库采样时钟倒退")
    require(sql[0][0] <= min(r[1] for r in http.values()) + 1000
            and sql[-1][0] + sql[-1][2] >= max(r[1] for r in http.values()) - 1000,
            "数据库采样未覆盖计时负载")
    phases = {}
    for name in stages:
        group = {k: r for k, r in http.items() if k.startswith(name + "-")}
        key = max(group, key=lambda k: group[k][2])
        node, start, elapsed, server, _ = group[key]
        # 对齐 250 ms 采样间隔。队列计数覆盖整库，不能归因给某一次请求。
        near = [r for r in sql if r[0] <= start + elapsed + 250 and r[0] + r[2] >= start - 250]
        overlapping = [us for entry, end, us in pauses
                       if entry == node and end >= start and end - us / 1000 <= start + elapsed]
        phases[name] = dict(requests=len(group), slow_500ms=sum(r[2] >= 500 for r in group.values()),
                            longest=key, entry=node, client_ms=elapsed, tomcat_ms=server,
                            nearby_db_rtt_ms=max((r[2] for r in near), default=None),
                            nearby_lock_waiters=max((r[3] for r in near), default=None),
                            overlapping_safepoint_us=max(overlapping, default=0))
    return dict(verified_requests=len(http), control_quota_ms=control[3], control_read_ms=read[3],
                sql_samples=len(sql), max_driver_lag_ms=max(r[1] for r in sql),
                max_db_rtt_ms=max(r[2] for r in sql), max_lock_waiters=max(r[3] for r in sql),
                max_io_waiters=max(r[4] for r in sql), max_lock_query_ms=max(r[5] for r in sql),
                safepoints=jvms, phases=phases)


def swap_windows(text):
    """本机 vm_stat 1 的每页首条是累计计数。按同页前 20 个增量还原跨页的 1 秒。"""
    windows = []
    last, total_in, total_out = 0, 0, 0
    for index, line in enumerate(text.splitlines()):
        tokens = line.split()
        require(len(tokens) == 23 and all(v.isdecimal() for v in (tokens[0], *tokens[-2:])),
                "vm_stat 需要时间戳及完整的 22 列计数")
        end, incoming, outgoing = map(int, (tokens[0], *tokens[-2:]))
        require(end > last, "vm_stat 采样时钟未前进")
        if index % 21 == 0:
            incoming -= total_in
            outgoing -= total_out
        require(min(incoming, outgoing) >= 0, "vm_stat 累计值不匹配，检查计数器重置或缺行")
        total_in += incoming
        total_out += outgoing
        if last:
            windows.append((last, end, incoming, outgoing))
        last = end
    require(windows, "缺少 vm_stat 增量")
    return windows


def host_memory(log, sample):
    """保留与慢请求相交的整秒换页数，不将宿主统计解释成单个容器的用量。"""
    http, *_ = parse(log.splitlines())
    windows = swap_windows(sample)
    observations = {}
    for key, (_, start, elapsed, server, _) in sorted(http.items()):
        if key.startswith("control-"):
            continue
        require(windows[0][0] <= start and windows[-1][1] >= start + elapsed, "换页数据未覆盖整个请求窗口")
        if elapsed >= 500:
            nearby = [(left - start, right - start, incoming, outgoing)
                      for left, right, incoming, outgoing in windows
                      if left < start + elapsed and right > start]
            observations[key] = dict(client_ms=elapsed, tomcat_ms=server, swap_windows=nearby)
    return observations
