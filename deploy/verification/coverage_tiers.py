"""从本次 JaCoCo XML 生成 ADR-0011 基线差异，不替代现行 Gradle 门禁。"""
from collections import defaultdict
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


def report(root=ROOT):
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
    path.write_text(report())
    print(path)
