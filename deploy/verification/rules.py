"""比对当前规则、实现与操作指南。历史评审纪要保留原始发现。"""
from pathlib import Path
import re

if __package__:
    from . import internal_contracts
else:
    import internal_contracts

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


def check_phone_default(guide, configs):
    # 只比对两种部署实际绑定的默认值，启用旧订阅的显式覆盖属于部署决策。
    key = "EAGLE_AUTH_EVENTS_PHONE_CHANGED_EXTERNALIZATION_ENABLED"
    pattern = r"(?m)^\s*externalization-enabled:\s*\$\{" + key + r":(true|false)\}\s*$"
    defaults = [re.findall(pattern, config) for config in configs]
    documented = re.findall(key + r"[^\n。]*?默认值(?:均)?为\s*`(true|false)`", guide)
    if defaults != [["false"], ["false"]] or documented != ["false"]:
        raise ValueError("请核对 Auth、单体及运维指南的手机号事件默认外发策略")


def check_module(module, declaration, guide):
    dependencies, = re.findall(r'allowedDependencies\s*=\s*\{([^}]+)\}', declaration)
    expected = set(re.findall(r'"([^"]+)"', dependencies))
    rows = [row for row in guide.splitlines()
            if re.match(r"^\| `(?:[\w.]+\.)?" + module + r"` \|", row)]
    if (len(rows) != 1 or "完全隔离" in rows[0]
            or set(re.findall(r"[\w-]+::[\w-]+", rows[0])) != expected):
        raise ValueError(f"{module} 依赖与模块声明不符")


def verify():
    internal_contracts.verify(ROOT)
    base = ROOT / "eagle-services/eagle-system-service/src/main/java"
    for module in ("file", "message", "userrole"):
        declaration = next(base.glob(f"**/system/{module}/package-info.java")).read_text()
        for guide in (".agents/rules/02-architecture.md", REF + "conventions.md", "eagle-services/docs/service-modules.md"):
            check_module(module, declaration, (ROOT / guide).read_text())
    for name in set(EVENT + CACHE):
        check(name, (ROOT / name).read_text())
    services = ROOT / "eagle-services"
    check_phone_default((services / "eagle-auth-service/README.md").read_text(),
                        [(services / f"eagle-{name}-service/src/main/resources/application.yml").read_text()
                         for name in ("auth", "monolith")])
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
    print("内部接口、Outbox、Redis、架构规则及 Skill 引用一致")


if __name__ == "__main__":
    verify()
