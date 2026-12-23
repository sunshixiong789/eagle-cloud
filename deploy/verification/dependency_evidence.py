"""与 DependencyBudgetSmokeTest 的调用次数、恢复结果和耗时边界一致。"""


def verify(rows):
    if not isinstance(rows, list) or len(rows) != 2:
        raise ValueError("依赖超时必须各有一个 GET 和 POST 样本")
    expected = {"GET": (3, 3500, 5500), "POST": (1, 0, 2999)}
    for row in rows:
        if not isinstance(row, dict) or set(row) != {"method", "attempts", "elapsedMs", "recovered"}:
            raise ValueError("依赖超时字段不完整或存在额外字段")
        method = row["method"]
        if type(method) is not str or method not in expected:
            raise ValueError("依赖超时方法重复或未知")
        count, minimum, maximum = expected.pop(method)
        if (any(type(row[k]) is not int for k in ("attempts", "elapsedMs", "recovered"))
                or row["attempts"] != count or row["recovered"] != 204
                or not minimum <= row["elapsedMs"] <= maximum):
            raise ValueError(f"{method} 依赖重试次数、耗时或恢复状态不符")
