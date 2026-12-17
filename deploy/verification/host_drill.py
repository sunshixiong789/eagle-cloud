"""P1 双机演练的外部客户端。默认只检查计划，不连接目标、不控制主机。"""
import argparse
from concurrent.futures import ThreadPoolExecutor
from hashlib import sha256
from http.client import HTTPSConnection, HTTPException
import json
from math import ceil
import os
from pathlib import Path
import re
import ssl
import sys
from threading import Event, Lock
import time
from urllib.parse import urlsplit
import uuid

PHASES = ("baseline", "step", "burst", "soak", "remaining")
ROLES = "/system/roles"
FILES = "/system/api/files"
MEMBERS = "/system/api/tenant/members"
LIMITS = {"read": (300, 800), "write": (500, 1500)}


class DrillError(ValueError):
    """可安全显示的演练中止原因。"""


def require(condition, message):
    if not condition:
        raise DrillError(message)


def positive(value):
    return type(value) is int and value > 0


def check_plan(plan, mode, target):
    entry = urlsplit(plan["entry"])
    require(entry.scheme == "https" and entry.hostname and entry.username is None
            and entry.path in ("", "/") and not entry.query and not entry.fragment
            and entry.port != 0, "入口必须为无凭据、无路径参数的 HTTPS 地址")
    require(mode in ("lite", "ha", "services") and
            (target is None if mode == "lite" else target in ("A", "B")), "仅双机规格须指定退出主机 A 或 B")
    nodes = plan["host_ids"]
    hosts = {"A", "B"} if target else {"A"}
    require(hosts.issubset(nodes) and len({nodes[k] for k in hosts}) == len(hosts) and
            all(re.fullmatch("[0-9a-f]{64}", nodes[k]) for k in hosts), "宿主机指纹重复或缺失")
    tenants = (plan["tenant"], plan["quota_tenant"])
    require(tenants[0] != tenants[1] and all(re.fullmatch("[a-z0-9][a-z0-9_-]*", v) for v in tenants)
            and positive(plan["candidate_account"]), "需不同的合成租户及有效候选账号")
    require(positive(plan["workers"]) and plan["workers"] >= 2, "并发双租户至少需要两个工作线程")
    phases = plan["phases"]
    require(set(phases) == set(PHASES), "负载阶段不完整")
    for stage in phases.values():
        require(positive(stage["seconds"]) and positive(stage["pairs_per_second"])
                and stage["seconds"] * stage["pairs_per_second"] >= 4, "每段至少安排四对请求")
    base, step, burst, soak, remaining = (phases[k]["pairs_per_second"] for k in PHASES)
    require(base < step < burst and remaining >= soak, "需要递增的阶梯与突发，退出后至少维持长稳请求速率")
    pools = []
    budgets = []
    for db in plan["databases"][mode]:
        require(positive(db["max"]) and type(db["reserve"]) is int and db["reserve"] >= 0
                and db["per_host"] and all(positive(v) for v in db["per_host"].values()), "连接预算无效")
        pools.extend(db["per_host"])
        one = sum(db["per_host"].values())
        minimum = 1 if mode == "lite" else 2
        replicas, surge = db["max_replicas"], db["rolling_extra"]
        require(set(replicas) == set(surge) == set(db["per_host"])
                and all(type(n) is int and n >= minimum for n in replicas.values())
                and all(type(n) is int and n >= 0 for n in surge.values())
                and type(db["background"]) is int and db["background"] >= 0,
                "各池必须包含最大副本数、滚动并发和额外后台连接")
        maximum = sum(size * (replicas[name] + surge[name]) for name, size in db["per_host"].items())
        free = db["max"] - db["reserve"] - db["background"] - maximum
        require(free >= 0, "应用池上限与预留连接之和超过数据库上限")
        budgets.append(dict(maximum=maximum, single_host=one, background=db["background"],
                            reserve=db["reserve"], unallocated=free))
    require(sorted(pools) == (["auth", "system"] if mode == "services" else ["monolith"]),
            "应用连接池缺失或重复")
    return dict(mode=mode, exit_host=target, budgets=budgets, phases=list(PHASES if target else PHASES[:-1]))


def candidate(path, mode):
    raw = path.read_bytes()
    images = json.loads(raw)["images"]
    names = ("auth", "system", "gateway") if mode == "services" else ("monolith",)
    digests = {}
    for name in names:
        match = re.fullmatch(r".+/eagle-" + name + r"-service@(sha256:[a-f0-9]{64})", images[name]["ref"])
        require(match, "候选镜像需绑定服务和不可变摘要")
        digests[name] = match[1]
    return dict(manifest_sha256=sha256(raw).hexdigest(), images=digests)


def https_client(entry, token):
    url = urlsplit(entry)
    context = ssl.create_default_context()

    def send(tenant, path, body, content_type):
        # 独立连接经过实际负载均衡，不跟随重定向，不把鉴权头透传给其他域。
        conn = HTTPSConnection(url.hostname, url.port, timeout=10, context=context)
        headers = {"Authorization": "Bearer " + token, "X-Tenant-Id": tenant}
        if body is not None:
            headers["Content-Type"] = content_type
        try:
            conn.request("GET" if body is None else "POST", path, body, headers)
            response = conn.getresponse()
            return response.status, response.read(1024 * 1024)
        finally:
            conn.close()

    return send


def metrics(samples):
    stats = {}
    for kind, (limit95, limit99) in LIMITS.items():
        values = sorted(ms for op, ms in samples if op == kind)
        require(values, "读写样本不完整")
        n = len(values)
        p95, p99 = (values[ceil(n * q / 100) - 1] for q in (95, 99))
        stats[kind] = dict(n=n, p95_ms=p95, p99_ms=p99, within_limits=p95 <= limit95 and p99 <= limit99)
    return stats


class Drill:
    def __init__(self, plan, send, log):
        self.plan = plan
        self.send = send
        self.log = log
        self.lock = Lock()
        self.run = uuid.uuid4().hex
        self.started = time.monotonic()
        self.tenant, self.other = plan["tenant"], plan["quota_tenant"]
        self.roles = {}
        self.files = {}
        self.phase = "prepare"
        self.samples = []
        self.requests = self.errors = self.transport_errors = 0

    def event(self, name, **fields):
        with self.lock:
            row = dict(run=self.run, phase=self.phase, ms=ceil((time.monotonic() - self.started) * 1000),
                       event=name, **fields)
            print(json.dumps(row), file=self.log, flush=True)

    def request(self, op, path, expected=200, *, other=False, data=None, boundary=None, raw=False):
        body = json.dumps(data).encode() if data is not None and not boundary else data
        mime = "multipart/form-data; boundary=" + boundary if boundary else "application/json"
        start = time.monotonic()
        try:
            status, payload = self.send(self.other if other else self.tenant, path, body, mime)
        except (HTTPException, OSError):
            status, payload = 0, b""
        elapsed = ceil((time.monotonic() - start) * 1000)
        self.event(op, duration_ms=elapsed, status=status, expected=expected)
        with self.lock:
            self.requests += 1
            self.errors += int(500 <= status < 600)
            self.transport_errors += int(status == 0)
            if self.phase in PHASES and op in LIMITS and status == expected:
                self.samples.append((op, elapsed))
        if status == 0 or 500 <= status < 600:
            raise ConnectionError("入口异常或响应超时")
        require(status == expected, f"{op} 预期 {expected}，实际 {status}")
        return payload if raw or expected == 404 else json.loads(payload)

    def fixture(self):
        for name in (self.tenant, self.other):
            tenant = self.request("tenant", "/system/api/tenants/" + name)
            require(tenant["tenantId"] == name and tenant["status"] == "ACTIVE", "演练租户不可用")
            if name == self.other:
                require(tenant["maxMembers"] == 1, "配额租户须恰好满员")
        page = self.request("members", f"/system/api/tenants/{self.other}/members/export?size=2")
        require(page["total"] == 1 and len(page["items"]) == 1, "配额租户须恰好满员")
        member = page["items"][0]
        require(member["status"] == "ACTIVE" and member["tenantId"] == self.other and
                int(member["accountId"]) != self.plan["candidate_account"], "成员夹具不符")
        return int(member["accountId"])

    def quota(self):
        result = self.request("quota", MEMBERS, 400, other=True, data=self.invite)
        require(str(result["errorCode"]) == "41011", "未命中成员配额拒绝")

    def create(self, suffix):
        code = f"p1_{self.run}_{suffix}"
        role = self.request("write", ROLES, 201, data=dict(roleName=code, roleCode=code, roleDesc="fixture", sortOrder=20))
        key = int(role["id"])
        require(key > 0 and role["roleCode"] == code, "写入确认不匹配")
        with self.lock:
            require(key not in self.roles, "角色 ID 重复")
            self.roles[key] = code
        self.event("confirmed", id=key, code=code)
        return key

    def read(self, key):
        role = self.request("read", f"{ROLES}/{key}")
        require(int(role["id"]) == key and role["roleCode"] == self.roles[key], "业务键对账失败")

    def upload(self, label):
        value = (self.run + "_" + label).encode()
        boundary = uuid.uuid4().hex
        body = (f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="p1.txt"\r\n'
                'Content-Type: text/plain\r\n\r\n').encode() + value + f"\r\n--{boundary}--\r\n".encode()
        key = int(self.request("upload", FILES, 201, data=body, boundary=boundary)["id"])
        require(key > 0 and key not in self.files, "上传确认无效")
        self.files[key] = value
        self.event("file", id=key, sha256=sha256(value).hexdigest())
        self.download(key)

    def download(self, key):
        require(self.request("download", f"{FILES}/{key}", raw=True) == self.files[key], "文件内容与写入不一致")

    def reconcile(self):
        require(self.fixture() == self.member, "配额租户成员被替换")
        for key in self.roles:
            self.read(key)
        for key in self.files:
            self.download(key)
            self.request("isolation", f"{FILES}/{key}", 404, other=True)
        self.event("reconciled", writes=len(self.roles), files=len(self.files))

    def load(self, phase):
        self.phase = phase
        self.samples = []
        config = self.plan["phases"][phase]
        rate = config["pairs_per_second"]
        count = config["seconds"] * rate
        self.event("load_start", pairs=count, pairs_per_second=rate)
        start = time.monotonic()
        pending = set()
        workers = self.plan["workers"]
        with ThreadPoolExecutor(max_workers=workers) as pool:
            for i in range(count):
                # 不用无界队列掩盖压测端饱和。无法按时发出下一对请求时保留失败现场。
                deadline = start + i / rate
                time.sleep(max(0, deadline - time.monotonic()))
                finished = {f for f in pending if f.done()}
                for job in finished:
                    job.result()
                pending -= finished
                require(len(pending) <= workers - 2 and time.monotonic() < deadline + 1 / rate,
                        "压测端无法维持计划速率，核实并发、入口延迟和资源")
                pending.add(pool.submit(self.quota))
                pending.add(pool.submit(self.read, self.anchor) if i % 4
                            else pool.submit(self.create, f"{phase}_{i}"))
            for job in pending:
                job.result()
            time.sleep(max(0, start + config["seconds"] - time.monotonic()))
        require(len(self.samples) == count, "实际读写样本数与计划不符")
        stats = metrics(self.samples)
        elapsed = time.monotonic() - start
        stats.update(quota_rejected=count, elapsed_ms=ceil(elapsed * 1000),
                     actual_pairs_per_second=round(count / elapsed, 3), target_pairs_per_second=rate)
        self.event("load_end", **stats)
        require(all(stats[k]["within_limits"] for k in LIMITS), f"{phase} 读写延迟超出门槛")
        return stats

    def poll_transition(self, stop):
        # 操作员核实主机确已退出时也保留入口失败样本，尚未退出时的成功不能计为恢复。
        while not stop.is_set():
            try:
                self.read(self.anchor)
            except ConnectionError:
                self.event("unavailable")
            stop.wait(1)

    def recover(self, target, confirm):
        self.phase = "exit"
        confirm("EXIT " + target)
        start = time.monotonic()
        self.event("exit_start", target=target)
        stop = Event()
        with ThreadPoolExecutor(max_workers=1) as worker:
            probe = worker.submit(self.poll_transition, stop)
            try:
                confirm("OFFLINE " + target)
            finally:
                stop.set()
            probe.result()
        self.event("offline", target=target)
        # 只有幂等读取可在摘流期间重试。写入确认不明确时保留现场，禁止盲目重放。
        good = 0
        while good < 3:
            require(time.monotonic() - start <= 300, "恢复超时")
            try:
                self.read(self.anchor)
                self.download(self.original)
                good += 1
            except ConnectionError:
                good = 0
            if good < 3:
                time.sleep(1)
        self.read(self.create("remaining_check"))
        self.upload("remaining")
        elapsed = ceil((time.monotonic() - start) * 1000)
        self.event("core_restored", rto_ms=elapsed)
        require(elapsed <= 300000, "核心读写恢复超出 300 秒")
        return elapsed

    def run_drill(self, info, confirm):
        summary = dict(**info, run=self.run, utc_start_ms=time.time_ns() // 1_000_000,
                       review="external_evidence_required", load={})
        self.event("start", utc_start_ms=summary["utc_start_ms"], **info)
        self.member = self.fixture()
        roles = self.request("user_role", ROLES + "/query?roleCode=user", other=True)["content"]
        user_id, = [int(r["id"]) for r in roles if r["roleCode"] == "user"]
        self.invite = dict(accountId=self.plan["candidate_account"], roleIds=[user_id], owner=False)
        self.quota()
        self.anchor = self.create("anchor")
        self.upload("before")
        self.original = next(iter(self.files))
        self.reconcile()
        for phase in PHASES[:-1]:
            summary["load"][phase] = self.load(phase)
        self.phase = "before"
        self.reconcile()
        summary["before_exit_writes"] = len(self.roles)
        target = info["exit_host"]
        if target:
            summary["rto_ms"] = self.recover(target, confirm)
            self.reconcile()
            summary["load"]["remaining"] = self.load("remaining")
            self.phase = "survivor"
            self.reconcile()
            confirm("RESTORE " + target)
            self.event("restore_start")
            confirm("BACK " + target)
            self.phase = "rejoined"
            self.event("back")
            self.read(self.create("rejoined"))
            self.reconcile()
        counts = dict(requests=self.requests, http_5xx=self.errors, transport_errors=self.transport_errors)
        summary.update(confirmed_and_read_back=len(self.roles), files_read_back=len(self.files), **counts)
        self.event("end", **counts)
        require(self.errors * 1000 <= self.requests - self.transport_errors, "全窗口 HTTP 5xx 超出千分之一")
        return summary


def prompt(expected):
    require(input(f"请核对现场操作，输入 {expected} 继续，其他输入终止 > ") == expected, "操作已终止")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("plan", type=Path)
    parser.add_argument("--mode", choices=("lite", "ha", "services"), required=True)
    parser.add_argument("--exit-host", choices=("A", "B"))
    parser.add_argument("--manifest", type=Path, help="候选清单")
    parser.add_argument("--collect", type=Path, help="仅在获准的独占测试环境发起读写，指定全新的输出目录")
    args = parser.parse_args()
    raw = args.plan.read_bytes()
    plan = json.loads(raw)
    info = check_plan(plan, args.mode, args.exit_host)
    info["plan_sha256"] = sha256(raw).hexdigest()
    if args.manifest:
        info.update(candidate(args.manifest, args.mode))
    if not args.collect:
        print(json.dumps(dict(offline_plan_only=True, **info), indent=2))
        return

    token = os.environ.get("EAGLE_DRILL_TOKEN")
    require(args.manifest and token, "实采需要候选清单和独立测试令牌")
    hosts = ("A",) if args.mode == "lite" else ("A", "B")
    require(not urlsplit(plan["entry"]).hostname.endswith(".invalid")
            and all(len(set(plan["host_ids"][k])) > 1 for k in hosts), "请替换示例入口与主机指纹")
    prompt("BEGIN " + plan["entry"])
    args.collect.mkdir(mode=0o700, parents=True, exist_ok=False)
    with (args.collect / "events.jsonl").open("x") as log:
        drill = Drill(plan, https_client(plan["entry"], token), log)
        try:
            result = drill.run_drill(info, prompt)
        except (Exception, KeyboardInterrupt):
            drill.event("aborted")
            raise
    (args.collect / "observations.json").write_text(json.dumps(result, indent=2) + "\n")
    print("入口采样完成，仍须复核实际双机、资源、会话、事件和告警证据。")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, KeyError, TypeError, EOFError, AttributeError) as exc:
        # 不把响应、连接参数和凭据带入日志。
        print(str(exc) if isinstance(exc, DrillError)
              else "采样未完成，请核对计划和最后一条脱敏记录。", file=sys.stderr)
        sys.exit(1)
