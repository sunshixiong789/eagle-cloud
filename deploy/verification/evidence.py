"""汇总本次完整本机演练，拒绝缺项和含失败用例的报告，只导出白名单指标。"""
from collections import defaultdict
import argparse
import json
from pathlib import Path
import re
import sys
from xml.etree import ElementTree

if __package__:
    from . import cache_evidence, dependency_evidence
    from .reliability import MODES
else:
    import cache_evidence, dependency_evidence
    from reliability import MODES

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from release.candidate import SUITES

RESULTS = Path("eagle-services/eagle-smoke-test/build/test-results")
SCENARIOS = {"correlation", "cache", "recovery", "read", "write", "mixed",
             "pools", "probes", "exit", "remaining", "rollback"}
LABELS = {"requestToEvent", "eventToConsumer", "claims", "published",
          "tenants", "n", "p95Ms", "p99Ms", "quotaRejected", "success", "errors", "count", "maximum",
          "dbMaximum", "replicasPerService", "elapsedMs", "instances", "histogram", "isolated", "ready", "live",
          "confirmed", "lost", "newWrites", "previousWrite", "currentRead", "method", "status", "attempts",
          "recovered", "outer", "inner", "active", "max", "waiting", "committed", "rolledBack"}


def collect(task, results=None):
    data = defaultdict(list)
    tests = defaultdict(set)
    for report in sorted(((results or RESULTS) / task).glob("TEST-*.xml")):
        root = ElementTree.parse(report).getroot()
        if any(int(root.attrib[k]) != 0 for k in ("skipped", "failures", "errors")):
            raise ValueError(f"报告包含失败或跳过的测试 {report.name}")
        cases = root.findall("testcase")
        if len(cases) != int(root.attrib["tests"]):
            raise ValueError(f"用例数与报告不符 {report.name}")
        for case in cases:
            if any(case.find(status) is not None for status in ("skipped", "failure", "error")):
                raise ValueError(f"包含未通过的用例 {report.name}")
            tests[case.attrib["classname"].split(".")[-1]].add(case.attrib["name"])
        for line in root.findtext("system-out", "").splitlines():
            if not line.startswith("P1_EVIDENCE "):
                continue
            _, scenario, *fields = line.split()
            if scenario == "cache":
                data[scenario].append(cache_evidence.parse(line))
                continue
            row = {}
            for field in fields:
                key, value = field.split("=", 1)
                if key not in LABELS or not re.fullmatch(r"[0-9]+|200,503,200|GET|POST|true", value):
                    raise ValueError(f"禁止导出未知指标 {key}")
                row[key] = int(value) if value.isdigit() else (True if value == "true" else value)
            if len(row) != len(fields) or not row:
                raise ValueError("重复或空指标")
            data[scenario].append(row)
    for name, minimum in SUITES[task].items():
        if len(tests[name]) < minimum:
            raise ValueError(f"缺少完整的 {name}")
    expected = {"rest", "nested"} if task == "failureSmokeTest" else SCENARIOS.copy()
    if task == "smokeTest":
        expected.update({"discovery", "gateway"})
    if set(data) != expected:
        raise ValueError(f"{task} 指标项目不符 {expected.symmetric_difference(data)}")
    if "cache" in data:
        cache_evidence.verify(data["cache"])
    if "rest" in data:
        dependency_evidence.verify(data["rest"])
    if "gateway" in data and sorted(r["method"] for r in data["gateway"]) != ["GET", "POST"]:
        raise ValueError("gateway 超时样本覆盖不全")
    return {"passed": sum(len(names) for names in tests.values()), **data}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("recovery", type=Path)
    parser.add_argument("telemetry", type=Path)
    args = parser.parse_args()
    evidence = {mode: collect(task) for mode, task in MODES.items()}
    evidence["dependencies"] = collect("failureSmokeTest")
    evidence["restore"] = json.loads(args.recovery.read_text())
    evidence["alerts"] = json.loads(args.telemetry.read_text())
    print(json.dumps(evidence, indent=2, ensure_ascii=False))


if __name__ == "__main__":
    main()
