"""从脱敏记录复算五个缓存区域。顺序和来源编号独立于被验报告。"""
import re

REGIONS = (("DICT_TYPE", 1800), ("DICT_TYPES", 1800), ("DASHBOARD_STATS", 300),
           ("ANNOUNCEMENT_ACTIVE", 60), ("ANNOUNCEMENT_CURSOR", 10))
NUMBERS = {"source", "ttlSeconds", "remainingSeconds", "warmupMs", "toleranceSeconds"}
PREFIX = "P1_EVIDENCE cache "


def parse(line):
    if not line.startswith(PREFIX):
        raise ValueError("无效的缓存记录")
    row = {}
    for item in line[len(PREFIX):].split():
        name, _, value = item.partition("=")
        if name in row:
            raise ValueError("缓存指标重复")
        if name == "region" and value in dict(REGIONS):
            row[name] = value
        elif name in NUMBERS and re.fullmatch(r"[0-9]{1,9}", value):
            row[name] = int(value)
        else:
            raise ValueError("无效的缓存字段或区域")
    if set(row) != NUMBERS | {"region"}:
        raise ValueError("缺少缓存字段")
    return row


def verify(rows):
    if not isinstance(rows, list) or len(rows) != len(REGIONS):
        raise ValueError("缓存区域覆盖不全")
    last = 0
    for index, ((region, ttl), row) in enumerate(zip(REGIONS, rows), 1):
        if (not isinstance(row, dict) or set(row) != NUMBERS | {"region"}
                or any(type(row[key]) is not int for key in NUMBERS)
                or row["region"] != region or row["source"] != index
                or row["ttlSeconds"] != ttl or row["toleranceSeconds"] != 2):
            raise ValueError(f"缓存区域、来源或目标不符 {region}")
        elapsed = row["warmupMs"]
        # 同一起点到各区域采样结束，最短 TTL 10 秒，保留 2 秒取整误差后仍须有正余量。
        if not last <= elapsed < 8000 or not ttl - elapsed // 1000 - 2 <= row["remainingSeconds"] <= ttl:
            raise ValueError(f"缓存预热时间或剩余寿命越界 {region}")
        last = elapsed
