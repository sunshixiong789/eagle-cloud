"""汇总脚本只接受完整回归，禁止把测试机密带进归档。"""
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
from xml.etree import ElementTree as ET

import evidence


class EvidenceTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        folder = Path(tmp.name)
        replace = patch.object(evidence, "RESULTS", folder)
        replace.start()
        self.addCleanup(replace.stop)
        self.task = "failureSmokeTest"
        (folder / self.task).mkdir()
        self.file = folder / self.task / "TEST-example.xml"
        self.root = ET.Element("testsuite", tests="3", errors="0", skipped="0", failures="0")
        for name, count in evidence.SUITES[self.task].items():
            for i in range(count):
                ET.SubElement(self.root, "testcase", classname=name, name=str(i))
        self.out = ET.SubElement(self.root, "system-out")
        self.out.text = ("internal log is private\nP1_EVIDENCE rest method=GET attempts=3 elapsedMs=4200 recovered=204\n"
                         "P1_EVIDENCE rest method=POST attempts=1 elapsedMs=1500 recovered=204\nP1_EVIDENCE nested waiting=0")

    def collect(self):
        ET.ElementTree(self.root).write(self.file)
        return evidence.collect(self.task)

    def test_exports_only_evidence_lines(self):
        self.assertNotIn("private", str(self.collect()))
        self.assertEqual(3, self.collect()["passed"])

    def test_rejects_unexpected_labels(self):
        self.out.text += " tenantId=42"
        with self.assertRaisesRegex(ValueError, "tenantId"):
            self.collect()

    def test_rejects_partial_reports(self):
        self.root.remove(self.root.find("testcase"))
        self.root.set("tests", "2")
        with self.assertRaisesRegex(ValueError, "RedisFailureSmokeTest"):
            self.collect()

    def test_rejects_failure_despite_zero_summary(self):
        ET.SubElement(self.root.find("testcase"), "failure")
        with self.assertRaisesRegex(ValueError, "未通过"):
            self.collect()
