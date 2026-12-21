import unittest

from capacity import check_samples, collect, numbers


class CapacityTest(unittest.TestCase):
    @staticmethod
    def series():
        return dict(pairs=60, errors=0, elapsedMs=60000,
                    read=dict(n=45, p95=300, p99=800), write=dict(n=15, p95=500, p99=1500),
                    jvm={(t, 0): dict(max=20, active=12, pending=0, timeouts=0, cpu=0.4, memory=100)
                         for t in range(0, 60, 15)},
                    db={t: dict(commit=1+t, rollback=t) for t in range(0, 60, 15)})

    def test_require_exact_rate_and_all_metrics(self):
        data = self.series()
        rows = check_samples("baseline", data, 60, 1, [20])
        self.assertEqual([0, 15, 30, 45], [row["second"] for row in rows])
        self.assertEqual(1, data["actual_pairs_per_second"])
        self.assertEqual(12, data["peak_per_jvm"]["active"])

    def test_partial_sampling_or_saturation_must_not_pass(self):
        for mutate in (lambda s: s.update(pairs=59), lambda s: s.update(errors=1),
                       lambda s: s.update(elapsedMs=63000), lambda s: s["read"].update(n=44),
                       lambda s: s["read"].update(p95=301), lambda s: s["write"].update(p99=1501),
                       lambda s: s["db"].pop(30), lambda s: s["jvm"].pop((15, 0)),
                       lambda s: s["jvm"][0, 0].update(timeouts=1),
                       lambda s: s["jvm"][0, 0].update(max=21)):
            stage = self.series()
            mutate(stage)
            with self.assertRaises(ValueError):
                check_samples("baseline", stage, 60, 1, [20])

    def test_missing_two_pairs_after_pausing_b_fails_even_with_good_percentiles(self):
        # 2026-12-20 的单组窗口。已发送请求都成功，两个时隙只有一个空闲线程。
        stage = dict(pairs=598, elapsedMs=300003, errors=0,
                     read=dict(n=449, p95=82, p99=398), write=dict(n=149, p95=71, p99=809))
        with self.assertRaisesRegex(ValueError, "remainingB 样本不足"):
            check_samples("remainingB", stage, 300, 2, [20])

    def test_artifact_contains_only_numeric_fields(self):
        self.assertEqual({"elapsedMs": 650}, numbers("OBJECT", ["elapsedMs=650"]))
        for invalid in [["elapsedMs=nan"], ["elapsedMs=650", "secret=123"], ["token=650"], ["elapsedMs=-1"]]:
            with self.assertRaises(ValueError):
                numbers("OBJECT", invalid)

    def test_incomplete_run_or_changed_topology_cannot_be_accepted(self):
        for log in ["", "CAP START ha groups=2\nCAP END ha", "CAP START lite groups=1\nCAP END lite",
                    "CAP START lite groups=1\nCAP BEGIN soak seconds=900 rate=2 sockets=3\nCAP END lite"]:
            with self.assertRaises(ValueError):
                collect("lite", log + "\nBUILD SUCCESSFUL")

    @staticmethod
    def services_log():
        check = "CAP CHECK roles=3 files=4 recovered=1 missing=0 pending=0"
        lines = ["CAP START services groups=2", check]
        for name, seconds, rate in (("baseline", 60, 1), ("step", 120, 2), ("burst", 30, 4),
                                    ("remainingA", 300, 2), ("remainingB", 300, 2), ("soak", 900, 2)):
            single = name.startswith("remaining")
            mixed = single or name == "soak"
            if single:
                lines.append(f"CAP PAUSE {name} verifiedMs=12000")
            lines.append(f"CAP BEGIN {name} seconds={seconds} rate={rate} sockets={3 if mixed else 0}")
            lines.append(f"CAP POOLS {name} maximum={40 if single else 80} postgres=100")
            for t in range(0, seconds, 15):
                lines.append(f"CAP DB {name} {t} commit=15 rollback=1 connections=10 queued=0")
                for i in range(3 if single else 6):
                    lines.append(f"CAP JVM {name} {t} {i} cpu=0.5 memory=300 active=0 pending=0 "
                                 f"max={0 if i % 3 == 2 else 20} timeouts=0 gcMs=1.1")
            if mixed:
                lines.extend(["CAP SPIKE requests=18 limited=6", "CAP QUEUE due=37 control=123",
                              "CAP OBJECT elapsedMs=902", "CAP SPIKE requests=18 limited=0",
                              "CAP OBJECT elapsedMs=902", "CAP HEAT cycles=45 files=84 retries=84 queued=37 limited=6"])
            n = seconds * rate
            lines.extend([f"CAP PHASE {name} pairs={n} elapsedMs={seconds * 1000} errors=0",
                          f"CAP RESULT {name} read n={n * 3 // 4} p95=200 p99=300",
                          f"CAP RESULT {name} write n={n // 4} p95=400 p99=600", check])
            if single:
                lines.extend([f"DRILL JWKS {name} reads=1", check, f"CAP REJOIN {name} entries=2"])
        return "\n".join([*lines, "CAP END services", "BUILD SUCCESSFUL"])

    def test_require_both_directions_and_live_auth_refresh(self):
        log = self.services_log()
        result, curves = collect("services", log)
        self.assertFalse(result["physical_host_verified"])
        self.assertEqual(564, len(curves))
        for old, new in (("DRILL JWKS remainingA reads=1", ""), ("remainingB reads=1", "remainingB reads=0"),
                         ("remainingA reads=1", "remainingB reads=1"), ("entries=2", "entries=1"),
                         ("CAP OBJECT elapsedMs=902", ""), ("CAP QUEUE due=37", "CAP QUEUE due=32"),
                         ("CAP SPIKE requests=18 limited=0", ""), ("cycles=45", "cycles=34"),
                         ("missing=0", "missing=1"), ("BUILD SUCCESSFUL", "BUILD FAILED")):
            with self.subTest(old=old, new=new), self.assertRaises(ValueError):
                collect("services", log.replace(old, new, 1))

    def test_pool_budget_is_verified_per_instance_even_when_sum_matches(self):
        log = self.services_log().replace("max=20", "max=19", 1).replace("max=20", "max=21", 1)
        with self.assertRaisesRegex(ValueError, "实例池预算"):
            collect("services", log)
