"""从本次 JaCoCo XML 生成 ADR-0011 基线差异，不替代现行 Gradle 门禁。"""
import argparse
from collections import defaultdict
import json
from pathlib import Path
import re
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]


def classify(module, package):
    core = any(token in package.split("/") for token in ("auth", "tenant", "security", "authorization"))
    if "resource-server" in module or core and any(s in package.split("/") for s in ("security", "authorization")):
        return "安全关键", "BRANCH", 85
    if "/domain/model" in package:
        return ("核心领域", "BRANCH", 85) if core else ("普通领域", "BRANCH", 75)
    if module.endswith("-starter"):
        return "Starter", "INSTRUCTION", 80
    if "/application/service" in package:
        return "应用服务", "BRANCH", 75
    if "/infrastructure" in package:
        return "基础设施", "INSTRUCTION", 60
    return "接口、装配与其他", "INSTRUCTION", 0


# 应用服务之外的写入约束、日志与缓存适配器也纳入逐文件审查。
EXTRA = {"TenantAvailabilityQueryImpl", "TenantMembershipCommandImpl", "FileUploadTransactions",
         "AnnouncementCache", "LogMask", "RedisBlacklistCacheStore", "AbstractAmqpListener",
         "GatewayExceptionHandler", "TenantTrafficInterceptor", "UploadLimitAdvice"}
BASELINE = Path(__file__).with_name("coverage-baseline.json")
FLOOR = Path(__file__).with_name("coverage-floor.json")


def critical_files(module, packages):
    files = {}
    for package in packages:
        name = package.get("name")
        group, _, _ = classify(module, name)
        for source in package.findall("sourcefile"):
            filename = source.get("name")
            if group not in {"安全关键", "核心领域", "应用服务"} and filename.removesuffix(".java") not in EXTRA:
                continue
            node = source.find("counter[@type='BRANCH']")
            if node is None:
                continue
            covered = int(node.get("covered"))
            total = covered + int(node.get("missed"))
            if total:
                files[f"{module}:{name.replace('/', '.')}.{filename}"] = [covered, total]
    return files


def regressions(previous, current):
    failures = []
    if not previous or not current:
        raise ValueError("关键文件覆盖率数据缺失")
    for data in (previous, current):
        for name, (hits, total) in data.items():
            if type(hits) is not int or type(total) is not int or not 0 <= hits <= total or total == 0:
                raise ValueError(f"{name} 分支计数异常")
    for key, (hits, count) in current.items():
        prior, total = previous.get(key, (0, 0))
        module, filename = key.split(":", 1)
        group = classify(module, filename.replace(".", "/"))[0]
        goal = 85 if group in {"核心领域", "安全关键"} else 75
        # 按整数精确比较，禁止在低基线文件里增加大段未覆盖分支。
        if hits * total < prior * count or (count > total and (hits - prior) * 100 < (count - total) * goal):
            failures.append(f"{key} {prior}/{total} → {hits}/{count}，新增分支目标 {goal}%")
    for key in sorted(previous.keys() - current.keys()):
        failures.append(f"{key} 已消失，核查删除、重命名和排除项")
    return failures


def check_baselines(current, floor, accepted):
    # 两版均来自已审查提交，不以本次待测 XML 重写。删除、改名和新增分支同时对照两版。
    invalid = regressions(floor, accepted)
    if invalid:
        raise ValueError("签收基线低于固定下限：" + "，".join(invalid))
    return list(dict.fromkeys(regressions(accepted, current) + regressions(floor, current)))


def report(root=ROOT, critical=None):
    projects = re.findall(r"include '(eagle-(?:starter|services):[^']+)'", (root / "settings.gradle").read_text())
    rows = []
    totals = defaultdict(lambda: [0, 0])
    for project in projects:
        if project.endswith("-smoke-test"):
            continue
        module = project.split(":")[1]
        xml = root / project.replace(":", "/") / "build/reports/jacoco/test/jacocoTestReport.xml"
        packages = ET.parse(xml).findall("package")
        if not packages:
            raise ValueError(f"{module} 缺少覆盖率数据")
        if critical is not None:
            critical.update(critical_files(module, packages))
        for package in packages:
            name = package.attrib["name"]
            group, counter, target = classify(module, name)
            node = package.find(f"counter[@type='{counter}']")
            covered, missed = (int(node.get(k)) for k in ("covered", "missed")) if node is not None else (0, 0)
            total = covered + missed
            gap = max(0, (total * target + 99) // 100 - covered)
            totals[group, counter, target][0] += covered
            totals[group, counter, target][1] += total
            rows.append((gap, module, name.replace("/", "."), group, covered, total, target))
    if not rows:
        raise ValueError("未找到模块")
    lines = ["# ADR-0011 分级覆盖率差异", "",
             "以包为粒度，缺口表示达到目标至少还需覆盖的分支或指令数。无分支的包不计为达标。行为类不设数值指标。", "",
             "| 类别 | 计数 | 目标 | 实测 | 未达标包数 |", "|---|---|---|---|---|"]
    for (group, counter, target), (hits, count) in sorted(totals.items()):
        pct = f"{hits/count:.2%}" if count else "—"
        failures = sum(1 for row in rows if row[3] == group and row[0])
        lines.append(f"| {group} | {counter} | {str(target)+'%' if target else '行为'} | {pct} | {failures} |")
    lines.extend(["", "| 模块 | 包 | 类别 | 命中 / 总量 | 缺口 |", "|---|---|---|---|---|"])
    for gap, module, name, group, covered, total, target in sorted(rows, reverse=True):
        lines.append(f"| {module} | {name} | {group} | {covered}/{total} | {gap if total and target else '—'} |")
    return "\n".join(lines) + "\n"


if __name__ == "__main__":
    path = ROOT / "build/reports/coverage-tiers.md"
    path.parent.mkdir(exist_ok=True, parents=True)
    parser = argparse.ArgumentParser()
    parser.add_argument("--check", action="store_true", help="关键文件覆盖倒退或消失时失败")
    args = parser.parse_args()
    files = {}
    body = report(critical=files)
    baseline = json.loads(BASELINE.read_text())
    floor = json.loads(FLOOR.read_text())
    failed = check_baselines(files, floor["files"], baseline["files"])
    body += f'\n## 关键文件分支差异\n\n固定下限 {floor["revision"]}，上次签收 {baseline["revision"]}，本次 {len(files)} 个文件，异常 {len(failed)} 项。\n'
    body += "".join(f"\n- {line}" for line in failed)
    path.write_text(body.rstrip() + "\n")
    print(path)
    if args.check and failed:
        raise SystemExit("\n".join(failed))
