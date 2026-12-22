import json
import os
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

import stability


class StabilityTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.folder = Path(tmp.name)

    def run_probe(self, output, code=0):
        command = [sys.executable, "-c", f"print({output!r}); raise SystemExit({code})"]
        with patch.dict(stability.gate.SUITES, {"smokeTest": {"Probe": 1}}):
            stability.task_run(self.folder, command, os.environ, "smokeTest")

    def timeline(self):
        return [json.loads(line) for line in (self.folder / "timeline.jsonl").read_text().splitlines()]

    def test_only_inactive_containers_may_remain_before_cold_start(self):
        for states in ("", "paused", "paused\npaused"):
            with patch.object(stability.gate, "read", return_value=states):
                stability.require_idle()
        for states in ("running", "paused\nrunning", "restarting", "unknown"):
            with patch.object(stability.gate, "read", return_value=states), self.assertRaises(ValueError):
                stability.require_idle()

    def test_interrupted_suite_keeps_last_success_and_active_case(self):
        with self.assertRaises(ValueError):
            self.run_probe("V07 1 end Probe.a SUCCESS ms=2\nV07 3 begin Probe.b", 1)
        rows = self.timeline()
        self.assertEqual(rows[-1]["status"], 1)
        self.assertEqual(rows[-1]["passed"], 1)
        self.assertEqual(rows[-2]["event"], "V07 3 begin Probe.b")

    def test_missing_samples_fail_even_if_all_cases_pass(self):
        with self.assertRaisesRegex(ValueError, "jvm"):
            self.run_probe("V07 1 end Probe.a SUCCESS ms=2")

    def test_rejects_incomplete_suite_and_keeps_only_diagnostic_lines(self):
        with self.assertRaises(ValueError):
            self.run_probe("discarded\nV07 1 begin Probe.a")
        self.assertEqual(len(self.timeline()), 3)
        self.assertEqual(self.timeline()[-1]["passed"], 0)

    def test_keeps_evidence_per_task(self):
        self.run_probe(" V07 1 ready system\n V07 2 registered count=2\n V07 3 jvm pending=0\n"
                       " V07 4 request POST /login status=200 ms=10\n V03 switch=A,B,A within60=true\n"
                       "V05 audited=logout\nV05 audited=force\nV07 5 end Probe.a SUCCESS ms=15")
        self.assertEqual(self.timeline()[-1]["passed"], 1)
