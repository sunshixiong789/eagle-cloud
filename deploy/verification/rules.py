"""比对当前规则、实现与操作指南。历史评审纪要保留原始发现。"""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[2]
REF = ".agents/skills/eagle-cloud/references/"
EVENT = ["README.md", "AGENTS.md", ".agents/rules/02-architecture.md",
         "eagle-services/eagle-system-service/README.md", "eagle-services/eagle-auth-service/README.md",
         "eagle-starter/eagle-outbox-starter/USAGE.md", REF + "outbox.md"]
CACHE = ["README.md", "docs/新建项目与模块指南.md", "docs/EagleStarter集中索引.md",
         "eagle-starter/eagle-redis-starter/USAGE.md", REF + "redis.md"]


def check(name, text):
    if name in EVENT:
        if not re.search(r"(?:禁|不设)[^\n]{0,40}点对点 HTTP 兜底", text):
            raise ValueError(f"{name} 缺少 Outbox 失败边界")
        if re.search(r"(?:支持|允许|含|改为)[^。\n]{0,28}HTTP (?:同步)?兜底|注册和删除支持 HTTP|失败时的 HTTP 同步", text):
            raise ValueError(f"{name} 错误描述 HTTP 补发")
    if name in CACHE and re.search(r"多级缓存|(?:Redis|Redisson)[^。\n]{0,18}\+\s*Caffeine", text):
        raise ValueError(f"{name} 错误描述通用缓存层次")
    if name in CACHE[-2:] and not all(s in text for s in ("DICT_TYPE", "DICT_TYPES", "v5", "30m", "DASHBOARD_STATS", "5m")):
        raise ValueError(f"{name} 缓存范围或时效缺失")


def verify():
    for name in set(EVENT + CACHE):
        check(name, (ROOT / name).read_text())
    services = ROOT / "eagle-services"
    publisher = next(services.glob("*/src/main/**/AuthIntegrationEventPublisher.java")).read_text()
    if (publisher.count("@OutboxHandler(") != 3 or publisher.count("throw mqEx;") != 3
            or re.search("RestClient|HttpClient|/internal/|infrastructure.remote", publisher)):
        raise ValueError("请复核 Outbox 三条投递路径及失败重抛")
    cache = "".join(p.read_text() for p in services.glob("*/src/main/**/dictionary/**/*.java"))
    if len(re.findall(r'@Cacheable\(value = "DICT_TYPES?", key = "\x27v5:', cache)) != 2:
        raise ValueError("字典键版本变化，请同步迁移说明")
    for name in ("system", "monolith"):
        config = (services / f"eagle-{name}-service/src/main/resources/application.yml").read_text()
        if "DASHBOARD_STATS: 5m" not in config:
            raise ValueError(f"{name} 看板时效已改变")
    ttl = next((ROOT / "eagle-starter").glob("eagle-redis-starter/src/main/**/RedisProperties.java")).read_text()
    if "defaultTtl = Duration.ofMinutes(30)" not in ttl:
        raise ValueError("Redis 默认时效变化")
    print("Outbox、Redis、架构规则及 Skill 引用一致")


if __name__ == "__main__":
    verify()
