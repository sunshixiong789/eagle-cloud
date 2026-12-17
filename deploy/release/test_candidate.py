import tempfile
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path
from unittest.mock import patch

import candidate as c


class CandidateGateTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.base = Path(directory.name)
        patcher = patch.object(c, "RESULTS", self.base)
        patcher.start()
        self.addCleanup(patcher.stop)
        self.manifest = {
            "sha": "a" * 40, "run": "fresh", "version": "2.0.0-RC1",
            "images": {k: {"ref": "local/eagle-" + k + "-service@sha256:" + str(i) * 64,
                           "id": "sha256:" + str(i) * 64} for i, k in enumerate(c.PORTS)}
        }
        self.reports = {}
        for task, classes in c.SUITES.items():
            folder = self.base / task
            folder.mkdir()
            root = ET.Element("testsuite", tests=str(sum(classes.values())), errors="0", failures="0", skipped="0")
            for name, count in classes.items():
                for i in range(count):
                    ET.SubElement(root, "testcase", classname=name, name=str(i))
            names = ("gateway", "auth", "system") if task == "smokeTest" else ("monolith",)
            if task == "failureSmokeTest":
                names = ()
            ET.SubElement(root, "system-out").text = "\n".join(
                "EAGLE_CANDIDATE {} {} {} {} fresh {}".format(
                    self.manifest["sha"], k, self.manifest["images"][k]["ref"],
                    self.manifest["images"][k]["id"], task) for k in names * 2)
            if task in ("failureSmokeTest", "smokeTest"):
                root.find("system-out").text += "\nEAGLE_PROBE {} fresh".format(self.manifest["sha"])
            ET.ElementTree(root).write(folder / "TEST-fixture.xml")
            self.reports[task] = c.report(task, folder, self.manifest)

    def test_complete(self):
        c.gate(self.manifest, self.reports)

    def test_missing_mode(self):
        for task in self.reports:
            with self.assertRaises(ValueError):
                c.gate(self.manifest, {k: v for k, v in self.reports.items() if k != task})

    def test_replaced_digest(self):
        self.manifest["images"]["auth"]["ref"] = "local/eagle-auth-service@sha256:" + "f" * 64
        with self.assertRaises(ValueError):
            c.gate(self.manifest, self.reports)

    def test_stale_xml_wrong_mode_or_failed_case(self):
        file = self.base / "monolithSmokeTest" / "TEST-fixture.xml"
        original = file.read_text()
        for old, new in [("fresh", "stale"), ("a" * 40, "b" * 40), ("monolithSmokeTest", "monolithHaSmokeTest"),
                         ('failures="0"', 'failures="1"'), ('skipped="0"', 'skipped="1"'), ("testcase ", "ignored ")]:
            file.write_text(original.replace(old, new))
            with self.assertRaises(ValueError):
                c.gate(self.manifest, self.reports)

    def test_missing_second_instance(self):
        folder = self.base / "monolithHaSmokeTest"
        file = folder / "TEST-fixture.xml"
        root = ET.parse(file).getroot()
        out = root.find("system-out")
        out.text = out.text.splitlines()[0]
        ET.ElementTree(root).write(file)
        with self.assertRaises(ValueError):
            c.report("monolithHaSmokeTest", folder, self.manifest)

    def test_missing_budget_scenarios(self):
        for task, klass in (("smokeTest", "GatewayBudgetSmokeTest"),
                            ("failureSmokeTest", "DependencyBudgetSmokeTest")):
            with self.subTest(task=task):
                folder = self.base / task
                file = folder / "TEST-fixture.xml"
                root = ET.parse(file).getroot()
                root.remove(root.find(f"testcase[@classname='{klass}']"))
                root.set("tests", str(len(root.findall("testcase"))))
                ET.ElementTree(root).write(file)
                with self.assertRaisesRegex(ValueError, klass):
                    c.report(task, folder, self.manifest)

    def test_invalid_version(self):
        for value in ("", "latest", "2.0.0-SNAPSHOT", "2.0.0;exit", "v2.0.0", "2.0.0\n"):
            with self.assertRaises(ValueError):
                c.validate_version(value)
