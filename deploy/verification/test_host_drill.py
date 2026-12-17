"""跨主机采样器的离线契约与反例，禁止访问实际入口。"""
import io
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

import host_drill as drill

EXAMPLE = Path(__file__).with_name("host-drill.example.json")


class Clock:
    def __init__(self):
        self.now = 0

    def sleep(self, seconds):
        self.now += seconds

    def monotonic(self):
        return self.now

    def time_ns(self):
        return int(self.now * 1e9)


class Fixture:
    def __init__(self):
        self.roles = {}
        self.files = {}
        self.quota = 41011
        self.maximum = 1
        self.expose = False
        self.outage = False

    def __call__(self, tenant, path, body, mime):
        status, value = self.answer(tenant, path, body, mime)
        return status, value if isinstance(value, bytes) else json.dumps(value).encode()

    def answer(self, tenant, path, body, mime):
        if path.endswith("/members/export?size=2"):
            return 200, dict(total=1, items=[dict(tenantId="drill-red", status="ACTIVE", accountId="72")])
        if path.startswith("/system/api/tenants/"):
            return 200, dict(tenantId=path.split("/")[-1], status="ACTIVE", maxMembers=self.maximum)
        if path == drill.ROLES + "/query?roleCode=user" and tenant == "drill-red":
            return 200, dict(content=[dict(roleCode="user", id="45")])
        if path == drill.MEMBERS and tenant == "drill-red":
            if json.loads(body) != dict(roleIds=[45], accountId=12345, owner=False):
                return 403, {}
            return 400, dict(errorCode=self.quota, detail="never-export")
        if path == drill.ROLES and tenant == "drill-blue":
            key = 100 + len(self.roles)
            self.roles[key] = dict(id=str(key), roleCode=json.loads(body)["roleCode"])
            return 201, self.roles[key]
        if path.startswith(drill.ROLES + "/") and tenant == "drill-blue":
            if self.outage:
                return 503, b"never-export"
            return 200, self.roles[int(path.split("/")[-1])]
        if path == drill.FILES:
            key = 600 + len(self.files)
            boundary = mime.split("boundary=")[1].encode()
            self.files[key] = body.split(b"\r\n\r\n")[1].split(b"\r\n--" + boundary)[0]
            return 201, dict(id=key)
        if path.startswith(drill.FILES + "/"):
            if tenant == "drill-red" and not self.expose:
                return 404, b""
            return 200, self.files[int(path.split("/")[-1])]
        raise AssertionError(path)


class HostDrillTest(unittest.TestCase):
    def setUp(self):
        self.plan = json.loads(EXAMPLE.read_text())
        self.plan["workers"] = 24
        for phase, rate in zip(drill.PHASES, [4, 6, 8, 4, 4]):
            self.plan["phases"][phase] = dict(seconds=1, pairs_per_second=rate)
        self.clock = Clock()
        self.patch_time = patch.object(drill, "time", self.clock)
        self.patch_time.start()
        self.addCleanup(self.patch_time.stop)
        self.log = io.StringIO()
        self.api = Fixture()
        self.client = drill.Drill(self.plan, self.api, self.log)

    def exercise(self, confirm, mode="ha", target="A"):
        info = drill.check_plan(self.plan, mode, target)
        return self.client.run_drill(info, confirm)

    def test_offline_plan_cannot_open_connection(self):
        args = ["host_drill", str(EXAMPLE), "--mode", "services", "--exit-host", "B"]
        with patch.object(sys, "argv", args), patch.object(sys, "stdout", io.StringIO()) as out, \
                patch.object(drill, "https_client", side_effect=AssertionError):
            drill.main()
            result = json.loads(out.getvalue())
            self.assertTrue(result["offline_plan_only"])
            self.assertEqual(80, result["budgets"][0]["maximum"])
            with tempfile.TemporaryDirectory() as root:
                args.extend(["--collect", root + "/new"])
                with self.assertRaises(drill.DrillError):
                    drill.main()
                self.assertFalse((Path(root) / "new").exists())

    def test_rejects_same_host_bad_entry_unfunded_pools_and_missing_stages(self):
        for change in [
            lambda p: p["host_ids"].update(B=p["host_ids"]["A"]),
            lambda p: p.update(entry="http://test.invalid"),
            lambda p: p.update(entry="https://user:secret@test.invalid"),
            lambda p: p.update(tenant=p["quota_tenant"]),
            lambda p: p["databases"]["services"][0].update(reserve=21),
            lambda p: p["databases"]["services"][0]["max_replicas"].update(auth=8, system=8),
            lambda p: p["databases"]["services"][0]["rolling_extra"].update(auth=1),
            lambda p: p["databases"]["services"][0].update(background=1),
            lambda p: p["databases"]["services"][0]["max_replicas"].update(system=True),
            lambda p: p["databases"]["services"][0]["per_host"].pop("system"),
            lambda p: p["phases"].pop("soak"),
            lambda p: p["phases"]["remaining"].update(pairs_per_second=1),
        ]:
            plan = json.loads(EXAMPLE.read_text())
            change(plan)
            with self.subTest(change=change), self.assertRaises(drill.DrillError):
                drill.check_plan(plan, "services", "A")
        for mode, host in (("lite", "A"), ("ha", None), ("services", "C")):
            with self.assertRaises(drill.DrillError):
                drill.check_plan(self.plan, mode, host)

    def test_requires_candidate_digest_for_every_service(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "manifest.json"
            images = {name: {"ref": "example.invalid/eagle-" + name + "-service@sha256:" + "a"*64}
                      for name in ("gateway", "auth", "system")}
            path.write_text(json.dumps(dict(images=images)))
            self.assertEqual(3, len(drill.candidate(path, "services")["images"]))
            images["auth"]["ref"] = "example.invalid/eagle-auth-service:latest"
            path.write_text(json.dumps(dict(images=images)))
            with self.assertRaises(drill.DrillError):
                drill.candidate(path, "services")

    def test_lite_records_only_capacity(self):
        report = self.exercise(self.fail, "lite", None)
        self.assertNotIn("rto_ms", report)
        self.assertNotIn("remaining", report["load"])
        self.assertEqual(len(self.api.roles), report["confirmed_and_read_back"])

    def test_collection_preserves_failures_and_never_overwrites_results(self):
        with tempfile.TemporaryDirectory() as tmp:
            base = Path(tmp)
            self.plan.update(entry="https://drill.example.test", host_ids={"A": "fa" * 32})
            (base / "plan").write_text(json.dumps(self.plan))
            ref = "example.test/eagle-monolith-service@sha256:" + "a" * 64
            (base / "manifest").write_text(json.dumps({"images": {"monolith": {"ref": ref}}}))
            args = ["host_drill", str(base / "plan"), "--mode", "lite", "--manifest", str(base / "manifest"),
                    "--collect", str(base / "first")]
            with patch.object(sys, "argv", args), patch.object(sys, "stdout", io.StringIO()), \
                    patch.dict(drill.os.environ, EAGLE_DRILL_TOKEN="synthetic-token"), \
                    patch.object(drill, "https_client", return_value=self.api), patch.object(drill, "prompt"):
                drill.main()
                events = (base / "first/events.jsonl").read_text()
                result = (base / "first/observations.json").read_text()
                self.assertNotIn("synthetic-token", events + result)
                self.assertEqual(0, json.loads(result)["transport_errors"])
                with self.assertRaises(FileExistsError):
                    drill.main()
                self.assertEqual(events, (base / "first/events.jsonl").read_text())
                args[-1] = str(base / "second")
                self.api.quota = 400
                with self.assertRaises(drill.DrillError):
                    drill.main()
                self.assertFalse((base / "second/observations.json").exists())
                self.assertIn('"aborted"', (base / "second/events.jsonl").read_text())

    def test_records_all_acks_and_excludes_responses_and_credentials(self):
        actions = []
        report = self.exercise(actions.append, "services", "B")
        self.assertEqual(["EXIT B", "OFFLINE B", "RESTORE B", "BACK B"], actions)
        self.assertEqual(2000, report["rto_ms"])
        self.assertEqual(2, report["files_read_back"])
        self.assertEqual(4, report["load"]["remaining"]["quota_rejected"])
        self.assertEqual("external_evidence_required", report["review"])
        raw = self.log.getvalue()
        self.assertNotIn("never-export", raw)
        self.assertNotIn(self.plan["tenant"], raw)
        acks = [r["id"] for r in map(json.loads, raw.splitlines()) if r["event"] == "confirmed"]
        self.assertCountEqual(self.api.roles, acks)
        self.assertEqual(len(acks), report["confirmed_and_read_back"])

    def test_does_not_write_to_unfilled_tenant_or_misclassify_http_400(self):
        self.api.maximum = 2
        with self.assertRaisesRegex(drill.DrillError, "满员"):
            self.exercise(self.fail)
        self.api.maximum = 1
        self.api.quota = 400
        with self.assertRaisesRegex(drill.DrillError, "未命中"):
            self.exercise(self.fail)
        self.assertFalse(self.api.roles)

    def test_other_tenant_must_not_read_uploaded_bytes(self):
        self.api.expose = True
        with self.assertRaisesRegex(drill.DrillError, "isolation"):
            self.exercise(self.fail)

    def test_detects_meaningful_data_loss_despite_success_status(self):
        def lose_role(action):
            if action.startswith("OFFLINE"):
                self.api.roles[101]["roleCode"] = "lost"
        with self.assertRaisesRegex(drill.DrillError, "业务键对账"):
            self.exercise(lose_role)

    def test_detects_file_corruption_after_rejoin(self):
        def corrupt(action):
            if action.startswith("BACK"):
                self.api.files[600] = b"tampered"
        with self.assertRaisesRegex(drill.DrillError, "文件内容"):
            self.exercise(corrupt)

    def test_rto_accepts_exactly_300_seconds(self):
        def at_limit(action):
            if action.startswith("OFFLINE"):
                self.clock.sleep(298)
        self.assertEqual(300000, self.exercise(at_limit)["rto_ms"])

    def test_rto_includes_wait_for_offline(self):
        def late(action):
            if action.startswith("OFFLINE"):
                self.clock.sleep(299)
        with self.assertRaisesRegex(drill.DrillError, "恢复超时"):
            self.exercise(late)

    def test_does_not_retry_ambiguous_write(self):
        calls = []

        def timeout(tenant, path, body, mime):
            if path == drill.ROLES:
                calls.append(path)
                raise TimeoutError()
            return self.api(tenant, path, body, mime)

        self.client.send = timeout
        with self.assertRaises(ConnectionError):
            self.exercise(self.fail)
        self.assertEqual([drill.ROLES], calls)

    def test_persistent_outage_cannot_be_accepted(self):
        def fail(action):
            if action.startswith("OFFLINE"):
                self.api.outage = True
        with self.assertRaisesRegex(drill.DrillError, "恢复超时"):
            self.exercise(fail)
        self.assertGreater(self.client.errors, 0)
        self.assertNotIn("never-export", self.log.getvalue())

    def test_5xx_is_counted_even_if_read_recovers(self):
        def once(tenant, path, body, mime):
            if self.api.outage:
                self.api.outage = False
                return 503, b""
            return self.api(tenant, path, body, mime)

        def fail_once(action):
            if action.startswith("OFFLINE"):
                self.api.outage = True

        self.client.send = once
        with self.assertRaisesRegex(drill.DrillError, "5xx"):
            self.exercise(fail_once)
        self.assertEqual(1, self.client.errors)
        self.assertEqual(0, self.client.transport_errors)

    def test_thresholds_are_inclusive_with_nearest_rank(self):
        rows = [("read", 300)] * 95 + [("read", 800)] * 5 + [("write", 500)] * 20
        self.assertTrue(drill.metrics(rows)["read"]["within_limits"])
        self.assertFalse(drill.metrics(rows + [("write", 1501)])["write"]["within_limits"])
