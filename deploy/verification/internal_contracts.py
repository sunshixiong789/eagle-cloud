"""交叉核对内部接口台账、两端映射、授权规则与机器权限。DTO 由双边 Java 契约测试校验。"""
from collections import Counter
import json
import re

# 无现役 HTTP 调用端的兼容路径。账号写操作由集成事件承担。
COMPATIBILITY = {
    "auth": {("GET", "/internal/accounts/{accountId}"), ("POST", "/internal/accounts/by-phones"),
             ("GET", "/internal/online-users")},
    "system": {("POST", "/internal/users/from-account"), ("DELETE", "/internal/users/from-account/{accountId}")},
}


def matches(actual, expected, subject):
    if actual != expected:
        raise ValueError(f"{subject} 不一致，实际 {actual}，期望 {expected}")


def routes(sources, client):
    base, suffix = ("HttpExchange", "Exchange") if client else ("RequestMapping", "Mapping")
    result = Counter()
    for source in sources:
        prefixes = re.findall(r'^\s*@' + base + r'\("(/internal/[^"]+)"\)', source, re.M)
        if prefixes:
            prefix, = prefixes
            for method, path in re.findall(r'^\s*@(Get|Post|Put|Delete|Patch)' + suffix +
                                           r'(?:\("([^"]+)"\))?\s*$', source, re.M):
                result[method.upper(), prefix + path] += 1
    return result


def check_service(name, caller, doc, providers, clients, security, registration, grants):
    table = {}
    for row in doc.splitlines():
        if not row.startswith("| "):
            continue
        fields = [item.strip().strip("`") for item in row.strip("|").split("|")]
        if fields[0].lower() not in (name, f"eagle-{name}-service"):
            continue
        _, consumer, method, path, scope, _, _ = fields
        if consumer.lower() not in (caller, f"eagle-{caller}-service") or (method, path) in table:
            raise ValueError(f"台账调用方有误或重复 {method} {path}")
        table[method, path] = scope
    if not table:
        raise ValueError(f"缺少 {name} 内部接口台账")
    matches(routes(providers, False), Counter(table.keys()), name + " 控制器")
    expected = Counter(table.keys())
    for route in COMPATIBILITY[name]:
        expected[route] -= 1
    if name == "system":
        # 显式租户和偏好租户共用 GET 路由，两个客户端声明都必须保留。
        expected["GET", "/internal/authorization/{accountId}"] += 1
        for source in (providers, clients):
            declarations = "\n".join(source)
            if ('@RequestParam(value = "tenantId", required = false)' not in declarations
                    or not re.search(r'@RequestParam\((?:value = )?"preferredTenantId"', declarations)):
                raise ValueError("授权缺少可选租户或偏好租户参数")
    matches(routes(clients, True), expected, caller + " 客户端")

    rules = {}
    for method, paths, scope in re.findall(
            r'\.requestMatchers\(HttpMethod\.(\w+),([^)]+)\)\s*\.hasAuthority\("([^"]+)"\)', security):
        for path in re.findall(r'"(/internal/[^"]+)"', paths):
            key = method, path.replace("{id:[0-9]+}", "{accountId}")
            if key in rules:
                raise ValueError(f"重复授权规则 {key}")
            rules[key] = scope
    matches(rules, table, name + " 授权规则")
    client = f"{caller}-to-{name}"
    scopes = {value.removeprefix("SCOPE_") for value in table.values()}
    registered, = re.findall(r'(?m)^ +client-id: ' + client + r'\n(?: +.*\n)*? +scope: (.+)$', registration)
    matches(set(registered.split(",")), scopes, client + " 调用权限")
    granted, = re.findall(r'\("' + client + '", "' + name + r'",\s*Set\.of\(([^)]+)\)', grants)
    matches(set(re.findall(r'"([^"]+)"', granted)), scopes, client + " 签发权限")


def inputs(root, name):
    caller = "system" if name == "auth" else "auth"
    services = root / "eagle-services"
    auth = services / "eagle-auth-service/src/main"
    server = services / f"eagle-{name}-service/src/main"
    other = services / f"eagle-{caller}-service/src/main"
    config = "AuthInternalSecurityConfig" if name == "auth" else "SystemSecurityConfig"
    return dict(name=name, caller=caller, doc=(root / "docs/contracts/internal/README.md").read_text(),
                providers=[p.read_text() for p in server.glob("java/**/controller/internal/*.java")],
                clients=[p.read_text() for p in other.glob("java/**/remote/*Client.java")],
                security=next(server.glob(f"java/**/{config}.java")).read_text(),
                registration=(other / "resources/application.yml").read_text(),
                grants=next(auth.glob("java/**/MachineClient.java")).read_text())


def check_samples(samples):
    matches(samples["auth-account-blacklist-batch-request"], samples["auth-account-batch-request"], "批查请求")
    matches(samples["auth-account-blacklist-batch-response"], [samples["auth-account-blacklist"]], "批查响应")
    legacy = samples["system-authorization-view"]
    if "tenantId" in legacy:
        raise ValueError("旧授权样例应省略 tenantId")
    matches(samples["system-authorization-tenant-view"], dict(legacy, tenantId="t-alpha"), "租户授权响应")


def verify(root):
    check_samples({p.stem: json.loads(p.read_text()) for p in (root / "docs/contracts/internal").glob("*.json")})
    for name in COMPATIBILITY:
        check_service(**inputs(root, name))
