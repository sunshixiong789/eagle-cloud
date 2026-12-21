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
