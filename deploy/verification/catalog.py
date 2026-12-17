"""检查运行代码中的缓存区域、事件生产者与消费端是否均已入册。"""
from collections import Counter
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[2]
SERVICES = ROOT / "eagle-services"
INVENTORY = ROOT / "docs/architecture/verification/P1-inventory.md"


def verify():
    sources = {p: p.read_text() for p in SERVICES.glob("eagle-*-service/src/main/java/**/*.java")}
    catalog = INVENTORY.read_text()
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
