"""汇总本机隔离压测的数值与曲线。该结果不能用作双机验收单。"""
import argparse
import csv
from hashlib import sha256
import json
from pathlib import Path
import re

if __package__:
    from .ha_latency import host_memory, summarize
    from .host_drill import LIMITS, check_plan
else:
    from ha_latency import host_memory, summarize
    from host_drill import LIMITS, check_plan

PLAN = Path(__file__).with_name("host-drill.example.json")
JVM = "cpu memory active pending max timeouts gcMs"
DB = "commit rollback connections queued"
FIELDS = {
    "START": "groups", "BEGIN": "seconds rate sockets", "PHASE": "pairs elapsedMs errors",
    "RESULT": "n p95 p99", "JVM": JVM, "DB": DB, "POOLS": "maximum postgres",
    "SPIKE": "requests limited", "OBJECT": "elapsedMs", "QUEUE": "due control",
    "HEAT": "cycles files retries queued limited", "PAUSE": "verifiedMs",
    "REJOIN": "entries", "JWKS": "reads", "CHECK": "roles files recovered missing pending",
}
COLUMNS = ["phase", "second", "instance", *JVM.split(), *DB.split()]


def require(condition, message):
    if not condition:
        raise ValueError(message)


def numbers(kind, fields):
    keys = FIELDS[kind].split()
    require(len(keys) == len(fields), f"{kind} 字段数不正确")
    out = {}
    for expected, field in zip(keys, fields):
        name, _, value = field.partition("=")
        pattern = r"\d+(?:\.\d{1,6})?" if name in {"cpu", "gcMs"} else r"\d+"
        require(expected == name and re.fullmatch(pattern, value), f"{kind} 含非白名单指标")
        out[name] = float(value) if "." in value else int(value)
    return out


def check_samples(name, stage, seconds, rate, pool_limits):
    instances = len(pool_limits)
    pairs = seconds * rate
    require(stage["pairs"] == pairs and stage["errors"] == 0, f"{name} 样本不足或请求失败")
    require(seconds * 1000 <= stage["elapsedMs"] <= seconds * 1000 + 1000 / rate,
            f"{name} 负载发生器未跟上计划")
    for op, (p95, p99) in LIMITS.items():
        row = stage[op]
        writes = (pairs + 3) // 4
        require(row["n"] == (writes if op == "write" else pairs - writes), f"{name} {op} 数量不符")
        require(0 <= row["p95"] <= row["p99"] <= p99 and row["p95"] <= p95, f"{name} {op} 延迟超标")
    jvm, db = stage.pop("jvm"), stage.pop("db")
    ticks = range(0, seconds, 15)
    require(set(db) == set(ticks) and set(jvm) == {(s, i) for s in ticks for i in range(instances)},
            f"{name} 缺失实例或时间点")
    curves = []
    for second in ticks:
        for index in range(instances):
            point = jvm[second, index]
            require(point["max"] == pool_limits[index], "Hikari 实例池预算不匹配")
            require(point["timeouts"] == 0 and point["active"] <= point["max"] and point["memory"] > 0,
                    "池超时或实例指标异常")
            curves.append(dict(phase=name, second=second, instance=index, **point, **db[second]))
    stage["peak_per_jvm"] = {key: max(point[key] for point in jvm.values())
                             for key in ("cpu", "memory", "active", "pending", "timeouts")}
    stage["actual_pairs_per_second"] = round(1000 * pairs / stage["elapsedMs"], 4)
    return curves


def collect(mode, log):
    plan = json.loads(PLAN.read_bytes())
    multi = mode != "lite"
    budget, = check_plan(plan, mode, "A" if multi else None)["budgets"]
    per_host = plan["databases"][mode][0]["per_host"]
    limits = [per_host["auth"], per_host["system"], 0] if mode == "services" else [per_host["monolith"]]
    directions = ["remainingA", "remainingB"] if multi else []
    sequence = ["baseline", "step", "burst", *directions, "soak"]
    require("BUILD SUCCESSFUL" in log and "BUILD FAILED" not in log, "Gradle 运行不完整")
    records = [line.split()[1:] for line in log.splitlines() if line.startswith(("CAP ", "DRILL JWKS "))]
    require(records and records[0] == ["START", mode, f"groups={1 + multi}"]
            and records[-1] == ["END", mode], "首尾标记或规格不符")
    stages, pauses, rejoins, checks = {}, {}, {}, []
    expected_checks = ["warm"] + [s for s in sequence for _ in range(2 if s in directions else 1)]
    current = "warm"
    for kind, *args in records[1:-1]:
        require(kind in FIELDS, "未知验收记录")
        if kind == "BEGIN":
            current = args[0]
            require(current in sequence and current not in stages, "未知或重复负载阶段")
            stages[current] = dict(jvm={}, db={}, spikes=0, blocked=0, batches=0, slow=0, **numbers(kind, args[1:]))
        elif kind == "CHECK":
            result = numbers(kind, args)
            require(len(checks) < len(expected_checks) and current == expected_checks[len(checks)],
                    "缺少对应阶段的对账")
            require(result["missing"] == result["pending"] == 0, "存在丢写或未恢复文件")
            checks.append(dict(phase=current, **result))
        elif kind == "JWKS":
            require(mode == "services" and current == args[0] and current in pauses
                    and current not in rejoins and "jwks_reads" not in pauses[current], "刷新记录与暂停方向不符")
            pauses[current]["jwks_reads"] = numbers(kind, args[1:])["reads"]
        elif kind in {"PAUSE", "REJOIN"}:
            items = pauses if kind == "PAUSE" else rejoins
            require(args[0] in directions and args[0] not in items, "退出方向无效")
            if kind == "PAUSE":
                require(args[0] not in stages, "未在单组阶段开始前暂停")
            else:
                require(current == args[0] and current in pauses, "恢复方向与暂停不符")
            items[args[0]] = numbers(kind, args[1:])
        elif current != "warm":
            stage = stages[current]
            if kind in {"JVM", "DB", "RESULT", "PHASE", "POOLS"}:
                require(args[0] == current, "阶段与记录不匹配")
            if kind in {"JVM", "DB"}:
                table = stage[kind.lower()]
                index = int(args[1]) if kind == "DB" else (int(args[1]), int(args[2]))
                require(index not in table, "重复资源采样")
                table[index] = numbers(kind, args[2:] if kind == "DB" else args[3:])
            elif kind == "RESULT":
                require(args[1] in LIMITS and args[1] not in stage, "重复或未知的读写样本")
                stage[args[1]] = numbers(kind, args[2:])
            elif kind in {"PHASE", "POOLS", "HEAT"}:
                row = numbers(kind, args if kind == "HEAT" else args[1:])
                require(not stage.keys() & row.keys(), "重复的阶段汇总")
                stage.update(row)
            elif kind == "SPIKE":
                row = numbers(kind, args)
                require(row["limited"] <= row["requests"] == 18, "限流样本异常")
                stage["spikes"] += 1
                stage["blocked"] += row["limited"]
            elif kind == "QUEUE":
                due = numbers(kind, args)["due"]
                require(due == 37, "未同时调度 36 个热租户任务和 1 个对照任务")
                stage["batches"] += due
            elif kind == "OBJECT":
                require(numbers(kind, args)["elapsedMs"] >= 650, "未观察到对象写入延迟")
                stage["slow"] += 1
    require(list(stages) == sequence and list(pauses) == list(rejoins) == directions, "阶段不完整")
    require(len(checks) == len(expected_checks), "缺少逐阶段对账")
    curves = []
    for name, stage in stages.items():
        config = plan["phases"]["remaining" if name in pauses else name]
        rate, seconds = config["pairs_per_second"], config["seconds"]
        mixed = name == "soak" or name in pauses
        require((stage["rate"], stage["seconds"], stage["sockets"]) == (rate, seconds, 3 if mixed else 0),
                "负载设置与计划不符")
        if mixed:
            # 与探针每 30 轮的第 6 轮突发、每 60 轮的第 36 轮集中到期对应。
            spikes = len(range(5, stage["cycles"], 30))
            queued = 37 * len(range(35, stage["cycles"], 60))
            require(stage["files"] == stage["retries"] >= stage["cycles"] > 0
                    and stage["blocked"] == stage["limited"] > 0 and stage["queued"] == stage["batches"] == queued > 0
                    and stage["spikes"] == spikes and stage["slow"] == (spikes if multi else 0),
                    "未持续施加全部租户压力")
        if name in pauses:
            require(pauses[name]["verifiedMs"] <= 300000 and rejoins[name]["entries"] == 2,
                    "单组恢复或重新接流未通过")
            require(mode != "services" or pauses[name].get("jwks_reads", 0) > 0, "未验证剩余 Auth 的 JWK 刷新")
        pools = budget["single_host" if name in pauses else "maximum"]
        require(stage["maximum"] == pools and stage["postgres"] >= pools + budget["reserve"], "数据库预算不符")
        curves.extend(check_samples(name, stage, seconds, rate, limits * (2 if multi and name not in pauses else 1)))
    result = dict(mode=mode, scope="single_docker_engine", physical_host_verified=False,
                  plan_sha256=sha256(PLAN.read_bytes()).hexdigest(), budget=budget, stages=stages,
                  local_pauses=pauses, local_rejoins=rejoins, checks=checks)
    if mode == "ha":
        result["diagnostics"] = summarize(log, stages)
    return result, curves


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("mode", choices=("lite", "ha", "services"))
    parser.add_argument("log", type=Path)
    parser.add_argument("--curves", type=Path)
    parser.add_argument("--vm-stat", type=Path, help="仅 HA，带毫秒时间戳的 macOS vm_stat 1 采样")
    args = parser.parse_args()
    log = args.log.read_text()
    result, curves = collect(args.mode, log)
    if args.vm_stat:
        require(args.mode == "ha", "仅 HA 演练支持逐请求换页对照")
        result["diagnostics"]["host_memory"] = host_memory(log, args.vm_stat.read_text())
    if args.curves:
        with args.curves.open("x", newline="") as stream:
            writer = csv.DictWriter(stream, fieldnames=COLUMNS, lineterminator="\n")
            writer.writeheader()
            writer.writerows(curves)
    print(json.dumps(result, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
