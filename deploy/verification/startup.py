"""汇总同一批三种规格的首副本观测，只保留定长批次号、服务与数值。"""
import argparse
import json
from pathlib import Path
import re
from xml.etree import ElementTree

from reliability import MODES

RESULTS = Path(__file__).resolve().parents[2] / "eagle-services/eagle-smoke-test/build/test-results"
SUITE = "com.eagle.smoke.MultiTenancySmokeTest"
MARKER = re.compile(r"P3_STARTUP ([0-9a-f]{32}) (monolith|gateway|auth|system) ([1-9][0-9]*) ([1-9][0-9]*) ([1-9][0-9]*)")
FILE_RECOVERY = re.compile(r"A08 clustered=(true|false) fileRecoveryMs=([1-9][0-9]*)")


def collect(folder, run):
    if not re.fullmatch("[0-9a-f]{32}", run):
        raise ValueError("批次号必须是 32 位小写十六进制")
    result = {}
    file_recovery = {}
    for mode, task in MODES.items():
        suite = ElementTree.parse(folder / task / f"TEST-{SUITE}.xml").getroot()
        cases = suite.findall("testcase")
        if (not cases or len(cases) != int(suite.attrib["tests"])
                or any(case.get("classname") != SUITE for case in cases)
                or not any("tenant_switch" in case.get("name", "") for case in cases)
                or any(int(suite.attrib[key]) != 0 for key in ("skipped", "failures", "errors"))
                or any(case.find(tag) is not None for case in cases for tag in ("skipped", "failure", "error"))):
            raise ValueError(f"{task} 的多租户全链路用例缺失或出现未通过的用例")
        services = {}
        for line in suite.findtext("system-out", "").splitlines():
            # 两种单体的主进程都叫 monolith，用实际写入副本退出记录交叉核对规格。
            if line.startswith("A08 "):
                sample = FILE_RECOVERY.fullmatch(line)
                if (not sample or mode == "services" or mode in file_recovery
                        or (sample[1] == "true") != (mode == "ha") or int(sample[2]) > 300_000):
                    raise ValueError(f"{task} 的单体副本规格或文件恢复时间异常")
                file_recovery[mode] = int(sample[2])
                continue
            if not line.startswith("P3_STARTUP"):
                continue
            row = MARKER.fullmatch(line)
            if not row or row[1] != run or row[2] in services:
                raise ValueError(f"{task} 存在无效、跨批或重复样本")
            ready, rss, high = map(int, row.groups()[2:])
            if high < rss:
                raise ValueError("峰值不能小于当前驻留内存")
            services[row[2]] = dict(ready_ms=ready, rss_kib=rss, peak_rss_kib=high)
        expected = {"system", "auth", "gateway"} if mode == "services" else {"monolith"}
        if set(services) != expected:
            raise ValueError(f"{task} 缺少首副本或混入其他服务")
        result[mode] = services
    if set(file_recovery) != {"lite", "ha"}:
        raise ValueError("单体写入实例退出后的文件验证记录不完整")
    return dict(run=run, first_ready=result, monolith_file_recovery_ms=file_recovery)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run", help="同一次 EAGLE_P3_RUN 的值")
    args = parser.parse_args()
    print(json.dumps(collect(RESULTS, args.run), indent=2))


if __name__ == "__main__":
    main()
