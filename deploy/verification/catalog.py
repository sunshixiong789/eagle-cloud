"""检查运行代码中的缓存区域、事件生产者与消费端是否均已入册。"""
from collections import Counter
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[2]
SERVICES = ROOT / "eagle-services"
INVENTORY = ROOT / "docs/architecture/verification/P1-inventory.md"


# 一种消息可以有多条独立投递路径，消费组相同也不能合并交换机。
ROUTES = {
    "AccountRegistered": ("AccountRegisteredMessage", "eagle_auth_events", "account.registered", "system_account_registered"),
    "ProfileRegistration": ("AccountRegisteredMessage", "eagle_system_profiles", "account.registered", "system_account_registered"),
    "AccountDeleted": ("AccountDeletedMessage", "eagle_auth_events", "account.deleted", "system_account_deleted"),
    "AuthLogin": ("AuthLoginMessage", "eagle_auth_events", "auth.login", "system_auth_login"),
    "SendUserMessage": ("SendUserMessageMessage", "user_message_send", "#", "system_user_message_send"),
}


def verify_routes(sources, catalog):
    classes = {path.stem: text for path, text in sources.items()}
    parents = {}
    for name, text in classes.items():
        match = re.search(r"\bclass\s+" + name + r"\s+extends\s+(\w+)", text)
        if match:
            parents[name] = match[1]
    listeners = {"AbstractAmqpListener", "AbstractDlqListener"}
    while extra := {name for name, parent in parents.items() if parent in listeners} - listeners:
        listeners.update(extra)
    expected = {base + suffix for base in ROUTES for suffix in ("Consumer", "DlqListener")}
    if listeners - {"AbstractAmqpListener", "AbstractDlqListener"} != expected:
        raise ValueError("消息监听器与路径登记不符")

    def binding(name, method):
        while name in classes:
            match = re.search(r"\b" + method + r"\(\)\s*\{\s*return\s+([^;]+);", classes[name])
            if match:
                value = match[1].strip()
                if value.endswith(".class"):
                    return value[:-6]
                if value.startswith('"'):
                    return value.strip('"')
                owner, _, field = value.rpartition(".")
                constant = re.search(r'\b' + field + r'\s*=\s*"([^"]+)"', classes.get(owner or name, ""))
                if constant:
                    return constant[1]
                break
            name = parents.get(name)
        if name == "AbstractAmqpListener" and method == "getRoutingKey":
            return "#"
        raise ValueError(f"无法核对消息路径 {name}.{method}")

    def production_component(text):
        # 静态检查排除注释和仅限本机的组件。完整条件表达式与实例绑定由生产上下文测试验证。
        code = re.sub(r"/\*.*?\*/|//[^\n]*", "", text, flags=re.S)
        return (re.search(r"(?m)^\s*@Component\b", code)
                and not re.search(r'@(?:[\w.]+\.)?Profile\s*\(\s*"(?:local|!prod)"\s*\)', code))

    for base, route in ROUTES.items():
        main, dead = base + "Consumer", base + "DlqListener"
        message, exchange, key, group = route
        if (any(not production_component(classes[name]) for name in (main, dead))
                or tuple(binding(main, m) for m in ("getEventClass", "getTopic", "getRoutingKey", "getConsumerGroup")) != route
                or tuple(binding(dead, m) for m in ("getEventClass", "getOriginalTopic", "getOriginalConsumerGroup"))
                != (message, exchange, group) or f"{message} | {exchange} | {key} | {group} | {exchange}.{group}.dlq" not in catalog):
            raise ValueError(f"消息路径或死信绑定不符 {base}")
    publisher = classes["AuthIntegrationEventPublisher"]
    if not re.search(r'TOPIC\s*=\s*"eagle_auth_events"', publisher) or not re.search(
            r'publisher\.publish\(event\.name\(\)\s*==\s*null\s*\?\s*TOPIC\s*:\s*"eagle_system_profiles",\s*"account.registered",\s*integration\)', publisher):
        raise ValueError("注册投递未按姓名隔离")


def verify():
    sources = {p: p.read_text() for p in SERVICES.glob("eagle-*-service/src/main/java/**/*.java")}
    catalog = INVENTORY.read_text()
    verify_routes(sources, catalog)
    checks = {
        "快照": (r'@Cacheable\(\s*value\s*=\s*"([^"]+)"', {"DICT_TYPE", "DICT_TYPES", "DASHBOARD_STATS"}),
        "外发": (r'@OutboxHandler\(\s*id\s*=\s*"([^"]+)"', {
            "auth.account.registered", "auth.account.deleted", "auth.account.phone-changed"}),
        "消费": (r'extends AbstractAmqpListener<(\w+)>', {
            "AccountRegisteredMessage", "AccountDeletedMessage", "AuthLoginMessage", "SendUserMessageMessage"})
    }
    checks["死信"] = (r'extends AbstractDlqListener<(\w+)>', checks["消费"][1])
    for kind, (query, expected) in checks.items():
        actual = Counter(match for text in sources.values() for match in re.findall(query, text))
        if actual != Counter(expected):
            raise ValueError(f"{kind}登记与生产代码不符，实际为 {actual}")
        for name in expected:
            if f"\x60{name}\x60" not in catalog:
                raise ValueError(f"未说明{kind} {name}")
    for p, text in sources.items():
        if re.search(r"\b(?:RedissonClient|StringRedisTemplate|RedisTemplate)\b", text):
            if p.stem not in catalog:
                raise ValueError(f"Redis 使用方未登记 {p.stem}")
    print("缓存和事件清单通过，每个消息类型均有死信处理器")


if __name__ == "__main__":
    verify()
