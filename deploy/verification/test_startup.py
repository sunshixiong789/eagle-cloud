import json
from pathlib import Path
import tempfile
import unittest
from xml.etree import ElementTree as ET

from startup import MODES, SUITE, collect


class StartupEvidenceTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.run = "1" * 32
        for mode, task in MODES.items():
            folder = self.root / task
            folder.mkdir()
            xml = ET.Element("testsuite", name="多租户容器验证", tests="1", errors="0", skipped="0", failures="0")
            ET.SubElement(xml, "testcase", classname=SUITE, name="tenant_switch")
            names = ["system", "auth", "gateway"] if mode == "services" else ["monolith"]
            output = ET.SubElement(xml, "system-out")
            output.text = "private\n" + "\n".join(
                f"P3_STARTUP {self.run} {name} 1000 1024 2048" for name in names)
            if mode != "services":
                output.text += f"\nA08 clustered={str(mode == 'ha').lower()} fileRecoveryMs=300000"
            ET.ElementTree(xml).write(folder / f"TEST-{SUITE}.xml")
        self.file = self.root / MODES["services"] / f"TEST-{SUITE}.xml"

    def test_only_metrics_are_exported(self):
        result = collect(self.root, self.run)
        self.assertNotIn("private", json.dumps(result))
        self.assertEqual(result["monolith_file_recovery_ms"], {"ha": 300000, "lite": 300000})
        self.assertEqual(result["first_ready"]["services"]["auth"],
                         dict(ready_ms=1000, rss_kib=1024, peak_rss_kib=2048))

    def test_reject_mixed_incomplete_or_invalid_samples(self):
        tree = ET.parse(self.file)
        node = tree.find("system-out")
        lines = node.text.splitlines()
        for value in ("\n".join(lines[:-1]), node.text + "\n" + lines[1], node.text + " secret",
                      node.text.replace("2048", "512"), node.text.replace(self.run, "2" * 32)):
            with self.subTest(), self.assertRaises(ValueError):
                node.text = value
                tree.write(self.file)
                collect(self.root, self.run)

    def test_require_tenant_contract_when_other_tests_pass(self):
        tree = ET.parse(self.file)
        tree.find("testcase").set("name", "something else")
        tree.write(self.file)
        with self.assertRaises(ValueError):
            collect(self.root, self.run)

    def test_reject_failed_or_skipped_test_despite_zero_summary(self):
        tree = ET.parse(self.file)
        for tag in ("skipped", "error", "failure"):
            with self.subTest(tag=tag):
                case = tree.find("testcase")
                status = ET.SubElement(case, tag)
                tree.write(self.file)
                with self.assertRaises(ValueError):
                    collect(self.root, self.run)
                case.remove(status)

    def test_reject_swapped_monolith_reports_and_invalid_recovery(self):
        ha = self.root / MODES["ha"] / f"TEST-{SUITE}.xml"
        tree = ET.parse(ha)
        node = tree.find("system-out")
        prefix, sample = node.text.rsplit("\n", 1)
        for row in ("", sample.replace("true", "false"), sample.replace("300000", "300001"),
                    sample + "\n" + sample):
            with self.subTest(row=row), self.assertRaises(ValueError):
                node.text = prefix + "\n" + row
                tree.write(ha)
                collect(self.root, self.run)

    def test_reject_invalid_run_and_wrong_mode(self):
        for run in ("", self.run[:-1], "A" * 32):
            with self.subTest(run=run), self.assertRaises(ValueError):
                collect(self.root, run)
        lite = self.root / MODES["lite"] / f"TEST-{SUITE}.xml"
        self.file.write_bytes(lite.read_bytes())
        with self.assertRaises(ValueError):
            collect(self.root, self.run)
