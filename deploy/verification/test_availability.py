"""安装清单的离线负例，通过模拟探测区分入口与管理面。"""
from pathlib import Path
import sys
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "eagle-services/observability/prometheus"))
import availability as monitor


class AvailabilityTest(unittest.TestCase):
    def test_partial_inventory_does_not_reduce_the_ha_requirement(self):
        config = {"profile": "ha", "entry": "https://edge",
                  "management": {"monolith": ["http://a:18080"]}}
        with self.assertRaises(ValueError):
            monitor.check_installation(config)
        with patch.object(monitor, "probe", side_effect=lambda url, path: int(path == monitor.READY)):
            body = monitor.metrics(config).decode()
        self.assertIn('eagle_expected_replicas{profile="ha",service="monolith"} 2', body)
        self.assertIn('eagle_ready_replicas{profile="ha",service="monolith"} 1', body)
        self.assertIn('eagle_entry_success{profile="ha"} 0', body)

    def test_duplicate_missing_or_credentialed_targets_cannot_report_healthy(self):
        with patch.object(monitor, "probe", return_value=1):
            for group in ({}, {"system": ["http://a"]}, {"monolith": ["http://a", "http://a/"]},
                          {"monolith": []}, {"monolith": ["http://demo@a"]}):
                with self.subTest(group=group), self.assertRaises(ValueError):
                    monitor.metrics({"profile": "ha", "entry": "https://edge", "management": group})

    def test_redirect_timeout_and_invalid_health_body_do_not_count_as_ready(self):
        with patch.object(monitor, "HTTPConnection") as client:
            result = client.return_value.getresponse.return_value
            for status, data in [(302, b'{"status":"UP"}'), (503, b'{"status":"UP"}'),
                                 (200, b'{"status":"DOWN"}'), (200, b"not-json")]:
                result.status = status
                result.read.return_value = data
                self.assertEqual(monitor.probe("http://demo", monitor.READY), 0)
            client.return_value.request.side_effect = TimeoutError()
            self.assertEqual(monitor.probe("http://demo", monitor.READY), 0)

    def test_canonical_duplicates_fail_before_any_probe(self):
        for a, b in [("HTTP://Host", "http://host.:80/"), ("https://a", "https://A:443"),
                     ("http://[::1]", "http://[0:0:0:0:0:0:0:1]:80"),
                     ("http://127.0.0.1", "http://[::ffff:127.0.0.1]")]:
            with patch.object(monitor, "probe") as call:
                with self.subTest(a=a), self.assertRaises(ValueError):
                    monitor.metrics(dict(profile="ha", entry="https://edge", management=dict(monolith=[a, b])))
                call.assert_not_called()
        config = dict(profile="services", entry="https://edge",
                      management={s: ["http://a", "http://b"] for s in monitor.PROFILES["services"]})
        with self.assertRaises(ValueError):
            monitor.metrics(config)

    def test_pod_snapshot_keeps_unready_replicas_and_requires_identity(self):
        def pod(uid, address):
            return dict(metadata=dict(uid=uid, labels={"app.kubernetes.io/name": "eagle-monolith-service"}),
                        spec=dict(containers=[dict(ports=[dict(name="management", containerPort=18080)])]),
                        status=dict(phase="Running", podIP=address, conditions=[dict(type="Ready", status="False")]))
        pods = {"items": [pod("one", "10.1.0.1"), pod("two", "2001:db8::1")]}
        rows = monitor.pod_inventory(pods)
        self.assertEqual([row["url"] for row in rows], ["http://10.1.0.1:18080", "http://[2001:db8::1]:18080"])
        config = dict(profile="ha", entry="https://edge", management=dict(monolith=[row["url"] for row in rows]))
        specs = [dict(targets=[row["url"].removeprefix("http://")],
                      labels=dict(job="eagle-monolith", service="monolith", instance=row["instance"])) for row in rows]
        monitor.check_installation(config)
        monitor.reconcile(config, rows, specs)
        pods["items"][1]["metadata"]["uid"] = "one"
        with self.assertRaises(ValueError):
            monitor.reconcile(config, monitor.pod_inventory(pods), specs)
        pods["items"][0]["spec"]["containers"][0]["ports"].append({"containerPort": 8080})
        self.assertEqual(len(monitor.pod_inventory(pods)), 2)
        pods["items"][1]["status"]["phase"] = "Pending"
        with self.assertRaises(ValueError):
            monitor.pod_inventory(pods)

    def test_exact_deployed_instances_and_scrapes(self):
        config = dict(profile="ha", entry="https://edge", management=dict(monolith=["http://a", "http://b"]))
        live = [dict(service="monolith", instance=n, url="http://" + n + ":80") for n in ("a", "b")]
        specs = [dict(targets=[n + ":80"], labels=dict(job="eagle-monolith", service="monolith", instance=n))
                 for n in ("a", "b")]
        monitor.reconcile(config, live, specs)
        for deploy, targets in [(live[:1], specs), (live, specs[:1]), (live, specs + specs[:1]),
                                (live, specs[::-1] + specs), (live, [specs[0], specs[1] | dict(targets=["a:80"])])]:
            with self.assertRaises(ValueError):
                monitor.reconcile(config, deploy, targets)
        for change in (dict(instance="a"), dict(instance="wrong"), dict(service="auth"),
                       dict(job="eagle-auth"), dict(__scheme__="https")):
            with self.subTest(change=change), self.assertRaises(ValueError):
                monitor.reconcile(config, live, [specs[0], specs[1] | dict(labels=specs[1]["labels"] | change)])
