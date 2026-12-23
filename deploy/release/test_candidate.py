import copy
import hashlib
import json
import os
import time
import tempfile
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path
from unittest.mock import patch

import candidate as c
import admission
import review_reports


def cache_lines():
    return [f"cache region={region} source={index} ttlSeconds={ttl} remainingSeconds={ttl - 1} "
            f"warmupMs={index * 250} toleranceSeconds=2"
            for index, (region, ttl) in enumerate((("DICT_TYPE", 1800), ("DICT_TYPES", 1800),
                    ("DASHBOARD_STATS", 300), ("ANNOUNCEMENT_ACTIVE", 60), ("ANNOUNCEMENT_CURSOR", 10)), 1)]


def evidence(task):
    if task == "failureSmokeTest":
        return ["rest method=GET attempts=3 elapsedMs=4200 recovered=204", "rest method=POST attempts=1 elapsedMs=1500 recovered=204",
                "nested outer=8 inner=8 active=16 max=20 waiting=0 committed=8 rolledBack=8"]
    count = {"monolithSmokeTest": 1, "monolithHaSmokeTest": 2, "smokeTest": 6}[task]
    lines = ["read n=60 p95Ms=25 p99Ms=31", "write n=20 p95Ms=40 p99Ms=45",
             "remaining n=30 p95Ms=35 p99Ms=44", "mixed quotaRejected=80 success=80 errors=0",
             "rollback previousWrite=1 currentRead=200", "recovery claims=3 published=2 tenants=2",
             "exit confirmed=20 lost=0 newWrites=1 elapsedMs=2000", f"pools count={min(4, count)} maximum={min(4, count)*20} dbMaximum=100",
             f"probes instances={count} histogram=true isolated=true ready=200,503,200 live=200",
             "correlation requestToEvent=true eventToConsumer=true"]
    lines.extend(cache_lines())
    if task == "smokeTest":
        lines.extend(["discovery replicasPerService=2", "discovery replicasPerService=1",
                      "gateway method=GET attempts=3 status=503 elapsedMs=4200",
                      "gateway method=POST attempts=1 status=503 elapsedMs=1800"])
    return lines


def fixture_manifest(folder):
    now = int(time.time())
    previous = {"sha": "b" * 40, "manifest_sha256": "b" * 64, "version": "1.0.0", "images": {}}
    manifest = {"sha": "a" * 40, "run": "c" * 32, "version": "2.0.0", "images": {},
                "started": now - 60, "finished": now, "migrations": c.migrations(),
                "promoted": True, "previous": previous}
    for index, name in enumerate(c.PORTS):
        for target, value in [(manifest, index), (previous, index + 4)]:
            digest = "sha256:" + str(value) * 64
            target["images"][name] = {"ref": "example.invalid/eagle-" + name + "-service@" + digest, "id": digest}
    for data in manifest["images"].values():
        data["jar_sha256"] = data["id"].split(":")[1]
    proof = {"sha": manifest["sha"], "run": manifest["run"],
             "jars": {k: v["jar_sha256"] for k, v in manifest["images"].items()},
             "checks": {name: dict(result="success", sha=manifest["sha"], run=manifest["run"], command=command,
                                   sha256=hashlib.sha256(name.encode()).hexdigest())
                        for name, command in (c.quality.LINT | c.quality.CHECKS).items()}}
    manifest.update(quality=proof, quality_sha256=c.quality.digest(proof))
    reports = {}
    for task, classes in c.SUITES.items():
        root = ET.Element("testsuite", tests=str(sum(classes.values())), errors="0", failures="0", skipped="0")
        for name, count in classes.items():
            for i in range(count):
                ET.SubElement(root, "testcase", classname=name, name=str(i))
        names = [] if task == "failureSmokeTest" else list(admission.SPLIT) if task == "smokeTest" else ["monolith"]
        lines = [f"EAGLE_PROBE {manifest['sha']} {manifest['run']}"]
        for name in names:
            image = manifest["images"][name]
            lines.extend([f"EAGLE_CANDIDATE {manifest['sha']} {name} {image['ref']} {image['id']} "
                          f"{manifest['run']} {task}"] * 2)
            if name != "gateway":
                old = previous["images"][name]
                lines.append(f"EAGLE_ROLLBACK {manifest['run']} {task} {name} {old['ref']} {old['id']}")
        lines.extend("P1_EVIDENCE " + line for line in evidence(task))
        ET.SubElement(root, "system-out").text = "\n".join(lines)
        (folder / task).mkdir()
        ET.ElementTree(root).write(folder / task / "TEST-release.xml")
        reports[task] = c.report(task, folder / task, manifest)
    return dict(manifest, reports=reports, junit=c.archive_reports(folder / "junit", folder, manifest, reports))


def fixture_approval(folder, manifest, **options):
    def write(name, body):
        raw = json.dumps(body).encode()
        (folder / name).write_bytes(raw)
        return hashlib.sha256(raw).hexdigest()
    verified = write("verified.json", manifest)
    external = {k: write(k + ".json", dict(verified_sha256=verified, mode="services", item=k,
                accepted=True, reviewer="fixture", evidence_uri="fixture")) for k in ("P1-07", "P1-13")}
    now = int(time.time())
    return write("approval.json", dict(approved=True, reviewer="fixture", verified_sha256=verified,
                 mode="services", external=external, approved_at=now, expires_at=now + 60, **options))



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
            samples = evidence(task) if task == "failureSmokeTest" else cache_lines()
            root.find("system-out").text += "".join("\nP1_EVIDENCE " + line for line in samples)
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


class PromotionTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.folder = Path(directory.name)
        self.manifest = fixture_manifest(self.folder)
        self.reports = self.manifest.pop("reports")
        for key, value in (("RESULTS", self.folder), ("OUTPUT", self.folder / "fresh")):
            patched = patch.object(c, key, value)
            patched.start()
            self.addCleanup(patched.stop)
        c.OUTPUT.mkdir()
        (c.OUTPUT / "quality").mkdir()
        for name in self.manifest["quality"]["checks"]:
            (c.OUTPUT / "quality" / (name + ".log")).write_text(name)

    def test_shared_checks_block_incomplete_mismatched_or_cancelled_candidates(self):
        for field, value in (("result", "failure"), ("result", "cancelled"), ("sha", "b" * 40),
                             ("run", "d" * 32), ("sha256", "0" * 64), ("command", []),
                             ("missing", None), ("jars", None)):
            with self.subTest(field=field, value=value), patch.object(c, "push") as push:
                manifest = copy.deepcopy(self.manifest)
                proof = manifest["quality"]
                if field == "missing":
                    del proof["checks"]["coverage-tiers"]
                elif field == "jars":
                    proof["jars"]["system"] = "0" * 64
                else:
                    proof["checks"]["redis-compat"][field] = value
                manifest["quality_sha256"] = c.quality.digest(proof)
                with self.assertRaises(ValueError):
                    c.finish(manifest, self.reports, True)
                push.assert_not_called()

    def test_promotion_requires_historical_target(self):
        del self.manifest["previous"]
        with self.assertRaises(ValueError), patch.object(c, "push") as push:
            c.finish(self.manifest, self.reports, True)
        push.assert_not_called()

    def test_reject_duplicate_elapsed_field_even_if_last_value_would_pass(self):
        content = json.dumps(dict(self.manifest, reports=self.reports)).encode()
        raw = content.replace(b'"elapsedMs": 4200', b'"elapsedMs": 60000, "elapsedMs": 4200')
        self.assertNotEqual(content, raw)
        (self.folder / "verified.json").write_bytes(raw)
        with self.assertRaisesRegex(ValueError, "重复字段"):
            review_reports.review(self.folder, hashlib.sha256(raw).hexdigest())

    def test_dependency_time_boundaries_in_collection_release_and_recomputed_archive(self):
        from verification.evidence import collect
        task = "failureSmokeTest"
        raw = self.folder / task / "TEST-release.xml"
        clean = self.folder / "junit" / task / raw.name
        text, archived = raw.read_text(), clean.read_text()
        for get, post in ((3500, 2999), (5500, 1500)):
            with self.subTest(get=get, post=post):
                raw.write_text(text.replace("4200", str(get)).replace("1500", str(post)))
                reports = {**self.reports, task: c.report(task, raw.parent, self.manifest)}
                c.validate_release(self.manifest, reports, int(time.time()))
                with tempfile.TemporaryDirectory() as tmp:
                    folder = Path(tmp)
                    junit = c.archive_reports(folder / "junit", self.folder, self.manifest, reports)
                    content = json.dumps(dict(self.manifest, junit=junit, reports=reports)).encode()
                    (folder / "verified.json").write_bytes(content)
                    review_reports.review(folder, hashlib.sha256(content).hexdigest())
        for before, after in ((" elapsedMs=4200", ""), (" elapsedMs=1500", ""),
                              ("elapsedMs=4200", "elapsedMs=4200 elapsedMs=4200"),
                              ("4200", "3499"), ("4200", "5501"), ("4200", "0"),
                              ("4200", "60000"), ("1500", "60000"), ("1500", "3000"),
                              ("1500", "true"), ("4200", "4200.0"), ("method=POST", "method=GET"),
                              ("attempts=3", "attempts=1"), ("recovered=204", "recovered=500")):
            with self.subTest(before=before, after=after):
                raw.write_text(text.replace(before, after))
                with self.assertRaises(ValueError):
                    collect(task, self.folder)
                with self.assertRaises(ValueError):
                    c.report(task, raw.parent, self.manifest)
                current = copy.deepcopy(self.reports[task])
                current["files"][raw.name] = hashlib.sha256(raw.read_bytes()).hexdigest()
                with tempfile.TemporaryDirectory() as tmp, self.assertRaises(ValueError):
                    c.archive_reports(Path(tmp), self.folder, self.manifest, {task: current})
                clean.write_text(archived.replace(before, after))
                modified = copy.deepcopy(dict(self.manifest, reports=self.reports))
                modified["junit"][task][raw.name] = hashlib.sha256(clean.read_bytes()).hexdigest()
                content = json.dumps(modified).encode()
                (self.folder / "verified.json").write_bytes(content)
                with self.assertRaises(ValueError):
                    review_reports.review(self.folder, hashlib.sha256(content).hexdigest())
        clean.write_text(archived)
        raw.write_text(text)
        for key, value in (("elapsedMs", 4200.0), ("elapsedMs", True), ("elapsedMs", "4200"),
                           ("elapsedMs", 3499), ("attempts", 3.0), ("recovered", 204.0)):
            revised = copy.deepcopy(self.reports)
            revised[task]["performance"]["rest"][0][key] = value
            with self.subTest(key=key, value=value):
                with self.assertRaises(ValueError):
                    c.validate_release(self.manifest, revised, int(time.time()))
                with self.assertRaises(ValueError):
                    c.verify_reports(self.folder, dict(self.manifest, reports=revised))

    def test_cache_labels_and_bounds_in_source_release_and_sanitized_download(self):
        from verification.evidence import collect
        for task in ("monolithSmokeTest", "monolithHaSmokeTest", "smokeTest"):
            raw = self.folder / task / "TEST-release.xml"
            clean = self.folder / "junit" / task / raw.name
            original, download = raw.read_text(), clean.read_text()
            for before, after in (("remainingSeconds=9 ", ""), ("remainingSeconds=9 ", "remainingSeconds=9999 "),
                                  ("remainingSeconds=9 ", "remainingSeconds=6 "), ("warmupMs=1250", "warmupMs=8000"),
                                  ("warmupMs=1250", "warmupMs=0"), ("toleranceSeconds=2", "toleranceSeconds=3"),
                                  ("region=DICT_TYPES ", "region=DICT_TYPE "), ("source=1 ", "source=2 "),
                                  ("ttlSeconds=60 ", "ttlSeconds=59 "), ("source=5 ", ""),
                                  ("region=DICT_TYPE ", "region=DICT_TYPES source=1 ")):
                with self.subTest(task=task, change=(before, after)):
                    raw.write_text(original.replace(before, after))
                    with self.assertRaises(ValueError):
                        collect(task, self.folder)
                    with self.assertRaises(ValueError):
                        c.report(task, raw.parent, self.manifest)
                    current = copy.deepcopy(self.reports[task])
                    current["files"][raw.name] = hashlib.sha256(raw.read_bytes()).hexdigest()
                    with tempfile.TemporaryDirectory() as dest, self.assertRaises(ValueError):
                        c.archive_reports(Path(dest), self.folder, self.manifest, {task: current})
                    clean.write_text(download.replace(before, after))
                    changed = copy.deepcopy(dict(self.manifest, reports=self.reports))
                    changed["junit"][task][raw.name] = hashlib.sha256(clean.read_bytes()).hexdigest()
                    with self.assertRaises(ValueError):
                        c.verify_reports(self.folder, changed)
                    clean.write_text(download)
            raw.write_text(original)
            for field, value in (("remainingSeconds", 9999), ("warmupMs", True),
                                 ("toleranceSeconds", 10), ("source", 2), ("region", "DICT_TYPES")):
                metrics = copy.deepcopy(self.reports[task]["performance"])
                metrics["cache"][0][field] = value
                with self.assertRaises(ValueError):
                    c.verify_metrics(task, metrics)
            metrics = copy.deepcopy(self.reports[task]["performance"])
            del metrics["cache"][0]["remainingSeconds"]
            with self.assertRaises(ValueError):
                c.verify_metrics(task, metrics)
            swapped = original.replace("region=DICT_TYPE ", "region=TEMP ").replace(
                "region=DICT_TYPES ", "region=DICT_TYPE ").replace("region=TEMP ", "region=DICT_TYPES ")
            raw.write_text(swapped)
            with self.assertRaises(ValueError):
                c.report(task, raw.parent, self.manifest)
            raw.write_text(original)

    def test_missing_or_regressed_evidence_is_rejected_even_after_rehash(self):
        task = "smokeTest"
        file = self.folder / task / "TEST-release.xml"
        source = file.read_text()
        for before, after in (("lost=0", "lost=1"), ("p99Ms=31", "p99Ms=801"), ("n=60", "n=1"),
                              ("elapsedMs=2000", "elapsedMs=300001"), ("P1_EVIDENCE exit", "absent"),
                              ("EAGLE_ROLLBACK", "absent"), ("P1_EVIDENCE write", "absent"),
                              ("previousWrite=1", "previousWrite=0"), ("P1_EVIDENCE recovery", "omitted")):
            with self.subTest(before=before):
                file.write_text(source.replace(before, after))
                with self.assertRaises(ValueError):
                    c.report(task, self.folder / task, self.manifest)

    def test_no_promote_on_expired_evidence_or_changed_migration(self):
        for key, value in (("started", int(time.time()) - 86401), ("migrations", {})):
            with patch.object(c, "push") as push, self.assertRaises(ValueError):
                c.finish(dict(self.manifest, **{key: value}), self.reports, True)
            push.assert_not_called()

    def test_missing_or_unpinned_previous_is_rejected_before_any_image_pull(self):
        path = self.folder / "untrusted.json"
        path.write_text("{}")
        with patch.dict(os.environ, EAGLE_PREVIOUS_SHA256="e" * 64), patch.object(c, "check_image") as check:
            with self.assertRaises(ValueError):
                c.load_previous(path, self.manifest["sha"], self.manifest["version"], "ghcr.io/example")
            check.assert_not_called()

    def test_unsigned_or_staged_release_and_expired_approval_are_rejected(self):
        path = self.folder / "approval.json"
        stage = dict(self.manifest, reports=self.reports, promoted=False)
        checksum = fixture_approval(self.folder, stage)
        with patch.dict(os.environ, EAGLE_APPROVAL_SHA256=checksum):
            with self.assertRaisesRegex(ValueError, "推广"):
                admission.approved(path, "services")
        checksum = fixture_approval(self.folder, dict(stage, promoted=True))
        with patch.dict(os.environ, EAGLE_APPROVAL_SHA256="f" * 64), self.assertRaisesRegex(ValueError, "摘要"):
            admission.approved(path, "services")
        with patch.dict(os.environ, EAGLE_APPROVAL_SHA256=checksum), patch.object(
                time, "time", return_value=time.time() + 180):
            with self.assertRaisesRegex(ValueError, "过期"):
                admission.approved(path, "services")

    def test_partial_promotion_never_publishes_a_manifest(self):
        prior = self.folder / "verified.json"
        prior.write_text("previous-complete")
        first = self.manifest["images"]["gateway"]["ref"]
        with patch.object(c, "run"), patch.object(c, "push", side_effect=[first, RuntimeError("offline")]):
            with self.assertRaises(RuntimeError):
                c.finish(self.manifest, self.reports, True)
        self.assertEqual(prior.read_text(), "previous-complete")
        self.assertFalse((c.OUTPUT / "verified.json").exists())

    def test_offline_review_recomputes_sanitized_bytes_and_rejects_missing_replaced_or_mixed_xml(self):
        import shutil
        source = self.folder / "smokeTest" / "TEST-release.xml"
        root = ET.parse(source)
        root.find("system-out").text += "\nAuthorization: secret-container-line"
        ET.SubElement(root.getroot(), "system-err").text = "secret-container-line"
        root.write(source)
        self.reports["smokeTest"] = c.report("smokeTest", source.parent, self.manifest)
        with patch.object(c, "run"), patch.object(c, "push", side_effect=lambda repo, tag: next(
                m["ref"] for m in self.manifest["images"].values() if m["ref"].startswith(repo + "@"))):
            c.finish(self.manifest, self.reports, True)
        isolated = self.folder / "download"
        shutil.copytree(c.OUTPUT / "junit", isolated / "junit")
        manifest = json.loads((c.OUTPUT / "verified.json").read_bytes())
        checksum = fixture_approval(isolated, manifest)
        from review_reports import review
        digest = hashlib.sha256((isolated / "verified.json").read_bytes()).hexdigest()
        self.assertEqual(review(isolated, digest)["junit"], manifest["junit"])
        with self.assertRaises(ValueError):
            review(isolated, "0" * 64)
        path = isolated / "approval.json"
        xml = isolated / "junit" / "smokeTest" / source.name
        original = xml.read_bytes()
        self.assertNotIn(b"secret-container-line", original)
        with patch.dict(os.environ, EAGLE_APPROVAL_SHA256=checksum), patch.object(c, "RESULTS", isolated / "absent"):
            self.assertEqual(admission.approved(path, "services"), manifest)
            for change in (None, original + b" ", original.replace(b"c" * 32, b"e" * 32)):
                if change is None:
                    xml.unlink()
                else:
                    xml.write_bytes(change)
                with self.assertRaises(ValueError):
                    admission.approved(path, "services")
            manifest["junit"]["smokeTest"][xml.name] = hashlib.sha256(xml.read_bytes()).hexdigest()
            with self.assertRaises(ValueError):
                c.verify_reports(isolated, manifest)

    def test_approved_release_is_bound_to_host_evidence_mode_and_digest(self):
        with patch.object(c, "run"), patch.object(c, "push", side_effect=lambda repo, tag: next(
                m["ref"] for m in self.manifest["images"].values() if m["ref"].startswith(repo + "@"))):
            c.finish(self.manifest, self.reports, True)
        candidate = json.loads((c.OUTPUT / "verified.json").read_text())
        checksum = fixture_approval(self.folder, candidate)
        path = self.folder / "approval.json"
        with patch.dict(os.environ, EAGLE_APPROVAL_SHA256=checksum):
            self.assertEqual(admission.approved(path, "services"), candidate)
            with self.assertRaises(ValueError):
                admission.approved(path, "ha")
            (self.folder / "P1-07.json").write_text("{}")
            with self.assertRaises(ValueError):
                admission.approved(path, "services")
            (self.folder / "verified.json").write_text("{}")
            with self.assertRaises(ValueError):
                admission.approved(path, "services")

    def test_mixed_live_instances_fail_for_both_runtimes(self):
        name = "system"
        target = self.manifest["images"][name]
        item = dict(Name="/eagle-system", Image=target["id"], Config=dict(Image=target["ref"]),
                    State=dict(Running=True, Health=dict(Status="healthy")))
        admission.verify_docker(self.manifest, [item], [name])
        with self.assertRaises(ValueError):
            admission.verify_docker(self.manifest, [dict(item, Image="wrong")], [name])
        deployment, replicasets, pods = self.rollout()
        admission.verify_rollout(self.manifest, name, deployment, replicasets, pods, self.pool_policy())
        pods[-1]["status"]["containerStatuses"][0]["imageID"] = "wrong"
        with self.assertRaises(ValueError):
            admission.verify_rollout(self.manifest, name, deployment, replicasets, pods, self.pool_policy())

    def split_approval(self):
        pools = {name: dict(minReplicas=2, minNodes=2, maxReplicas=2, rollingExtra=0, pool=20,
                            cluster="shared", database="eagle_" + name) for name in ("auth", "system")}
        pools["gateway"] = dict(minReplicas=2, minNodes=2)
        pools["databases"] = dict(shared=dict(host="postgres", port=5432, limit=100, reserved=20, background=0))
        return dict(mode="services", kubernetes=pools)

    def pool_policy(self, name="system"):
        return admission.kubernetes_topology(self.split_approval())[name]

    def test_split_pools_reject_overcommit_and_allow_distinct_servers(self):
        for change in (dict(maxReplicas=3), dict(rollingExtra=1), dict(pool=30)):
            approval = self.split_approval()
            values = approval["kubernetes"]
            values["system"].update(change)
            with self.subTest(change=change), self.assertRaisesRegex(ValueError, "需 120"):
                admission.kubernetes_topology(approval)
            shared = values["databases"]["shared"]
            shared.update(limit=125, background=5)
            policy = admission.kubernetes_topology(approval)["system"]
            data = self.rollout(policy=policy)
            admission.verify_rollout(self.manifest, "system", *data, policy)
            values["system"]["cluster"] = "other"
            values["databases"]["other"] = dict(shared, limit=85)
            with self.assertRaisesRegex(ValueError, "重复分配"):
                admission.kubernetes_topology(approval)
            values["databases"]["other"]["host"] = "second"
            shared.update(limit=65)
            admission.kubernetes_topology(approval)
            shared.update(limit=64)
            with self.assertRaisesRegex(ValueError, "超限"):
                admission.kubernetes_topology(approval)

    def test_split_runtime_requires_matching_templates_autoscaler_and_live_pool(self):
        policy = self.pool_policy()
        for which in range(4):
            deployment, rs, pods = self.rollout()
            if which == 0:
                deployment["spec"]["strategy"]["rollingUpdate"]["maxSurge"] = 1
            else:
                target = [deployment["spec"]["template"], rs[0]["spec"]["template"], pods[-1]][which-1]
                target["spec"]["containers"][0]["env"][0]["value"] = "30"
            with self.assertRaises(ValueError):
                admission.verify_rollout(self.manifest, "system", deployment, rs, pods, policy)
        app = "eagle-system-service"
        item = dict(spec=dict(scaleTargetRef=dict(kind="Deployment", name=app), minReplicas=2, maxReplicas=3))
        with self.assertRaises(ValueError):
            admission.verify_autoscaling(app, [item], policy)
        admission.verify_autoscaling(app, [], policy)
        approval = self.split_approval()
        approval["kubernetes"]["databases"]["shared"]["limit"] = 120
        approval["kubernetes"]["system"]["maxReplicas"] = 3
        elastic = admission.kubernetes_topology(approval)["system"]
        admission.verify_autoscaling(app, [item], elastic)
        for invalid in ([], [item, item], [dict(spec=dict(item["spec"], maxReplicas=4))]):
            with self.assertRaises(ValueError):
                admission.verify_autoscaling(app, invalid, elastic)
        policy.check_hikari('hikaricp_connections_max{pool="main"} 20.0')
        for metrics in ("", "hikaricp_connections_max NaN", "hikaricp_connections_max 30",
                        "hikaricp_connections_max 20\nhikaricp_connections_max 20"):
            with self.assertRaises(ValueError):
                policy.check_hikari(metrics)

    def test_split_reads_each_live_pool_through_pod_proxy_and_rejects_one_drift(self):
        for maximum in (2, 3):
            approval = self.split_approval()
            approval["kubernetes"]["databases"]["shared"]["limit"] = 120
            approval["kubernetes"]["system"]["maxReplicas"] = maximum
            policies = admission.kubernetes_topology(approval)
            deployment, sets, pods = self.rollout(policy=policies["system"])
            app = "eagle-system-service"
            hpa = dict(spec=dict(scaleTargetRef=dict(kind="Deployment", name=app),
                                 minReplicas=2, maxReplicas=maximum))
            fixtures = {"deployment": deployment, "replicasets": dict(items=sets), "pods": dict(items=pods),
                        "horizontalpodautoscalers.autoscaling": dict(items=[hpa] if maximum > 2 else [])}
            for drift in (False, True):
                reads = []

                def kubectl(command, **kwargs):
                    self.assertEqual(command[:4], ["kubectl", "-n", "blue", "get"])
                    resource, name = command[4:6]
                    if resource == "--raw":
                        self.assertEqual(name, f"/api/v1/namespaces/blue/pods/test-{len(reads)}:18080/proxy/actuator/prometheus")
                        reads.append(name)
                        return "hikaricp_connections_max " + ("30" if drift and len(reads) == 2 else "20")
                    if resource == "node":
                        return json.dumps(dict(metadata=dict(name=name, labels={"kubernetes.io/hostname": name}),
                                               status=dict(conditions=[dict(type="Ready", status="True")])))
                    return json.dumps(fixtures[resource])

                with self.subTest(maximum=maximum, drift=drift), patch.object(
                        admission.subprocess, "check_output", side_effect=kubectl):
                    if drift:
                        with self.assertRaisesRegex(ValueError, "Hikari"):
                            admission.verify_kubernetes(self.manifest, ["system"], "blue", policies=policies)
                    else:
                        admission.verify_kubernetes(self.manifest, ["system"], "blue", policies=policies)
                    self.assertEqual(len(reads), 2)

    def mono_policy(self, mode="ha", minimum=2, maximum=2):
        lite = mode == "lite"
        config = dict(minReplicas=1 if lite else minimum, minNodes=1 if lite else 2,
                      maxReplicas=1 if lite else maximum, pool=20, allocated=20 if lite else maximum * 20,
                      rollingExtra=0, storageBinding="production-files")
        return admission.kubernetes_topology(dict(mode=mode, kubernetes={"monolith": config}))["monolith"]

    def rollout(self, name="system", nodes=("node-a", "node-b"), policy=None):
        app = f"eagle-{name}-service"
        ref = self.manifest["images"][name]["ref"]
        labels = {"app.kubernetes.io/name": app}
        container = dict(name=app, image=ref)
        revision = {admission.REVISION: "5"}
        count = len(nodes)
        deployment = dict(
            metadata=dict(name=app, uid="deploy", resourceVersion="123", generation=12, annotations=revision),
            spec=dict(replicas=count, selector=dict(matchLabels=labels),
                      template=dict(spec=dict(containers=[container.copy()]))),
            status=dict(observedGeneration=12, replicas=count, updatedReplicas=count, readyReplicas=count, availableReplicas=count))
        rs = dict(metadata=dict(uid="rs", annotations=revision.copy(),
                                ownerReferences=[dict(controller=True, kind="Deployment", uid="deploy")]),
                  spec=dict(replicas=count, template=dict(spec=dict(containers=[container.copy()]))))
        pods = [dict(metadata=dict(uid=str(i), resourceVersion=str(i + 5), ownerReferences=[dict(controller=True, kind="ReplicaSet", uid="rs")]),
                     spec=dict(containers=[container.copy()], nodeName=node),
                     status=dict(phase="Running", conditions=[dict(type="Ready", status="True")],
                                 containerStatuses=[dict(name=app, imageID=ref, ready=True)])) for i, node in enumerate(nodes)]
        if name == "monolith":
            policy = policy or self.mono_policy()
            deployment["spec"]["strategy"] = (dict(type="Recreate") if policy.mode == "lite" else
                    dict(type="RollingUpdate", rollingUpdate=dict(maxSurge=0, maxUnavailable=1)))
            for pod in pods:
                pod["metadata"]["name"] = "test-" + pod["metadata"]["uid"]
            for item in [deployment["spec"]["template"], rs["spec"]["template"], *pods]:
                spec = item["spec"]
                app = spec["containers"][0]
                app["ports"] = [dict(name="management", containerPort=18080)]
                app["env"] = [dict(name=k, value=v) for k, v in policy.env().items()]
                if policy.mode == "lite":
                    app["volumeMounts"] = [dict(name="eagle-files", mountPath="/data/eagle/storage")]
                    spec["volumes"] = [dict(name="eagle-files", persistentVolumeClaim=dict(claimName=policy.binding))]
                else:
                    for key in ("EAGLE_STORAGE_MINIO_ENDPOINT", "EAGLE_STORAGE_MINIO_ACCESS_KEY",
                                "EAGLE_STORAGE_MINIO_SECRET_KEY", "EAGLE_FILE_BUCKET"):
                        app["env"].append(dict(name=key, valueFrom=dict(secretKeyRef=dict(name=policy.binding, key=key))))
        if name in ("auth", "system"):
            policy = policy or self.pool_policy(name)
            deployment["spec"]["strategy"] = dict(type="RollingUpdate", rollingUpdate=dict(maxSurge=policy.surge))
            for pod in pods:
                pod["metadata"]["name"] = "test-" + pod["metadata"]["uid"]
            for item in [deployment["spec"]["template"], rs["spec"]["template"], *pods]:
                container = item["spec"]["containers"][0]
                container["env"] = [dict(name=k, value=v) for k,v in policy.env().items()]
                container["ports"] = [dict(name="management", containerPort=18080)]
        return deployment, [rs], pods

    def test_ready_replicas_must_span_nodes_even_after_scale_down(self):
        for name in (*admission.SPLIT, "monolith"):
            policy = self.mono_policy() if name == "monolith" else self.pool_policy(name)
            admission.verify_rollout(self.manifest, name, *self.rollout(name), policy)
            for nodes in [("a",), ("a", "a"), ("a", None), ("a", " "), ("a", "a", "a")]:
                with self.subTest(name=name, nodes=nodes), self.assertRaises(ValueError):
                    admission.verify_rollout(self.manifest, name, *self.rollout(name, nodes), policy)

    def test_approved_topology_is_bound_to_envelope_and_each_service(self):
        manifest = dict(self.manifest, reports=self.reports)
        policies = self.split_approval()["kubernetes"]
        policies["system"].update(minReplicas=3, minNodes=3, maxReplicas=3)
        policies["databases"]["shared"]["limit"] = 120
        checksum = fixture_approval(self.folder, manifest, kubernetes=policies)
        path = self.folder / "approval.json"
        with patch.dict(os.environ, EAGLE_APPROVAL_SHA256=checksum):
            candidate, approval = admission.approved_inputs(path, "services")
            rules = admission.kubernetes_topology(approval)
            values = admission.helm_values(candidate, "system", rules["system"])
            self.assertEqual(values["topology"], dict(minReplicas=3, minNodes=3))
            for nodes in [("a", "b"), ("a", "a", "b")]:
                with self.assertRaises(ValueError):
                    admission.verify_rollout(candidate, "system", *self.rollout(nodes=nodes), rules["system"])
            admission.verify_rollout(candidate, "system", *self.rollout(nodes=("a", "b", "c")), rules["system"])
            approval["kubernetes"]["system"]["minNodes"] = 2
            path.write_text(json.dumps(approval))
            with self.assertRaisesRegex(ValueError, "签收摘要"):
                admission.approved_inputs(path, "services")

    def test_incomplete_or_weak_ha_policy_cannot_relax_signed_limits(self):
        for spec in [None, {}, {"system": {}}, {"monolith": dict(minReplicas=1, minNodes=1)},
                     {"monolith": dict(minReplicas=2, minNodes=1)},
                     {"monolith": dict(minReplicas=2, minNodes=3)},
                     {"monolith": dict(minReplicas="2", minNodes=2)},
                     {"monolith": dict(minReplicas=2, minNodes=True)}]:
            with self.subTest(spec=spec), self.assertRaises(ValueError):
                admission.kubernetes_topology(dict(mode="ha", kubernetes=spec))
        with self.assertRaises(ValueError):
            admission.kubernetes_topology(dict(mode="services", kubernetes={"system": dict(minReplicas=2, minNodes=2)}))
        lite, ha = self.mono_policy("lite"), self.mono_policy()
        resources = self.rollout("monolith", ("a",), lite)
        admission.verify_rollout(self.manifest, "monolith", *resources, lite)
        with self.assertRaises(ValueError):
            admission.verify_rollout(self.manifest, "monolith", *resources, ha)

    def test_signed_monolith_policy_requires_storage_upper_bound_and_pool_budget(self):
        for mode in ("lite", "ha"):
            with self.assertRaises(ValueError):
                admission.kubernetes_topology(dict(mode=mode))
            lite = mode == "lite"
            limit = 1 if lite else 2
            data = dict(minNodes=limit, minReplicas=limit, maxReplicas=limit, rollingExtra=0,
                        pool=20, allocated=20 * limit, storageBinding="files")
            for field in data:
                partial = data.copy()
                del partial[field]
                with self.subTest(mode=mode, field=field), self.assertRaises(ValueError):
                    admission.kubernetes_topology(dict(mode=mode, kubernetes=dict(monolith=partial)))
            for change in (dict(maxReplicas=3), dict(storageBinding=""), dict(allocated=0), dict(pool=False),
                           dict(rollingExtra=1), dict(minNodes=0), dict(minReplicas=0)):
                with self.subTest(mode=mode, change=change), self.assertRaises(ValueError):
                    admission.kubernetes_topology(dict(mode=mode, kubernetes=dict(monolith=data | change)))
        for mode, maximum in (("ha", 4), ("ha", 2), ("lite", 1)):
            policy = self.mono_policy(mode, maximum=maximum)
            values = admission.helm_values(self.manifest, "monolith", policy)
            self.assertEqual(values["autoscaling"]["maxReplicas"], maximum)
            self.assertEqual(values["autoscaling"]["enabled"], maximum > 2)
            self.assertEqual(values["database"], dict(pool=20, allocated=maximum * 20))
            self.assertEqual(values["monolith"]["storageBinding"], policy.binding)

    def test_monolith_rejects_drift_on_templates_and_running_instances(self):
        for policy in (self.mono_policy("lite"), self.mono_policy(), self.mono_policy(maximum=4)):
            nodes = ("a",) if policy.mode == "lite" else ("a", "b")
            good = self.rollout("monolith", nodes, policy)
            admission.verify_rollout(self.manifest, "monolith", *good, policy)
            with self.assertRaises(ValueError):
                admission.verify_rollout(self.manifest, "monolith", *good)
            for layer in range(3):
                for key in (*policy.env(), "binding", "missing"):
                    deployment, rs, pods = copy.deepcopy(good)
                    spec = (deployment["spec"]["template"], rs[0]["spec"]["template"], pods[-1])[layer]["spec"]
                    container = spec["containers"][0]
                    if key == "binding":
                        if policy.mode == "lite":
                            spec["volumes"][0]["persistentVolumeClaim"]["claimName"] = "other"
                        else:
                            container["env"][-1]["valueFrom"]["secretKeyRef"]["name"] = "other"
                    elif key == "missing":
                        del container["env"]
                    else:
                        next(x for x in container["env"] if x["name"] == key)["value"] = "wrong"
                    with self.subTest(layer=layer, key=key, mode=policy.mode), self.assertRaises(ValueError):
                        admission.verify_rollout(self.manifest, "monolith", deployment, rs, pods, policy)
        ha = self.mono_policy()
        bad = self.rollout("monolith", policy=ha)
        for pod in bad[2]:
            for entry in pod["spec"]["containers"][0]["env"]:
                if entry["name"] == "EAGLE_STORAGE_TYPE":
                    entry["value"] = "local"
                if entry["name"] == "EAGLE_DEPLOYMENT_REPLICAS":
                    entry["value"] = "1"
        with self.assertRaises(ValueError):
            admission.verify_rollout(self.manifest, "monolith", *bad, ha)
        with self.assertRaises(ValueError):
            admission.verify_rollout(self.manifest, "monolith", *self.rollout("monolith", ("a","b","c")), ha)

    def test_hpa_limits_and_docker_mounts_must_match_the_approved_installation(self):
        app = "eagle-monolith-service"
        item = dict(spec=dict(scaleTargetRef=dict(kind="Deployment", name=app), minReplicas=2, maxReplicas=4))
        elastic = self.mono_policy(maximum=4)
        admission.verify_autoscaling(app, [item], elastic)
        for bad in [[], [item, item], [dict(spec=dict(item["spec"], maxReplicas=5))]]:
            with self.assertRaises(ValueError):
                admission.verify_autoscaling(app, bad, elastic)
        for rule in [self.mono_policy(), self.mono_policy("lite")]:
            with self.assertRaises(ValueError):
                admission.verify_autoscaling(app, [item], rule)
            values = rule.env()
            if rule.mode == "ha":
                values.update(EAGLE_FILE_BUCKET=rule.binding, EAGLE_STORAGE_MINIO_ENDPOINT="http://store",
                              EAGLE_STORAGE_MINIO_ACCESS_KEY="fixture", EAGLE_STORAGE_MINIO_SECRET_KEY="fixture")
            target = self.manifest["images"]["monolith"]
            live = dict(Name="/eagle-monolith", Image=target["id"], State=dict(Running=True, Health=dict(Status="healthy")),
                        Config=dict(Image=target["ref"], Env=[k+"="+v for k, v in values.items()]),
                        Mounts=[dict(Type="volume", Name=rule.binding, RW=True, Destination="/data/eagle/storage")])
            admission.verify_docker(self.manifest, [live], ["monolith"], rule)
            if rule.mode == "lite":
                live["Mounts"][0]["RW"] = False
            else:
                live["Config"]["Env"].pop()
            with self.assertRaises(ValueError):
                admission.verify_docker(self.manifest, [live], ["monolith"], rule)

    def test_hpa_cannot_scale_below_signed_replica_floor(self):
        spec = dict(scaleTargetRef=dict(kind="Deployment", name="eagle-system-service"))
        for minimum in (1, None, 2):
            item = dict(spec=dict(spec, minReplicas=minimum)) if minimum else dict(spec=spec)
            with self.subTest(minimum=minimum), self.assertRaisesRegex(ValueError, "HPA"):
                admission.verify_autoscaling("eagle-system-service", [item], admission.PoolTopology(3, 2, 4))
        admission.verify_autoscaling("eagle-system-service", [dict(spec=dict(spec, minReplicas=3, maxReplicas=4))],
                                     admission.PoolTopology(3, 2, 4))

    def test_current_ha_rollout_rejects_missing_node_and_stale_host_distribution(self):
        policy = self.mono_policy(minimum=3, maximum=3)
        resources = self.rollout("monolith", ("a", "b", "a"), policy)
        admission.verify_rollout(self.manifest, "monolith", *resources, policy)
        del resources[2][0]["spec"]["nodeName"]
        with self.assertRaisesRegex(ValueError, "调度节点"):
            admission.verify_rollout(self.manifest, "monolith", *resources, policy)
        with self.assertRaisesRegex(ValueError, "副本数量"):
            admission.verify_rollout(self.manifest, "monolith", *self.rollout("monolith"), policy)

    def test_incomplete_rollouts_cannot_pass_with_old_healthy_containers(self):
        for path, value in [
            ("0.spec.template.spec.containers.0.image", "wrong"),
            ("0.spec.paused", True), ("0.metadata.deletionTimestamp", "now"),
            ("0.status.observedGeneration", 11), ("0.status", {}),
            ("0.status.replicas", 3), ("0.status.updatedReplicas", 1), ("0.status.readyReplicas", 1),
            ("0.status.availableReplicas", 1), ("0.status.unavailableReplicas", 1),
            ("0.status.terminatingReplicas", 1),
            ("1.0.metadata.ownerReferences.0.uid", "other"), ("1.0.metadata.annotations", {}),
            ("1.0.spec.template.spec.containers.0.image", "wrong"),
            ("2.0.metadata.ownerReferences.0.uid", "old-rs"), ("2.0.metadata.uid", "1"),
            ("2.0.metadata.deletionTimestamp", "now"), ("2.0.status.phase", "Pending"),
            ("2.0.spec.nodeName", ""), ("2.0.status.conditions", []), ("2.0.status.conditions.0.status", "False"),
            ("2.0.status.containerStatuses.0.ready", False), ("2.0.status.containerStatuses", []),
            ("2.0.spec.containers.0.image", "wrong")
        ]:
            with self.subTest(path=path):
                resources = self.rollout()
                parent = resources
                *keys, last = path.split(".")
                for key in keys:
                    parent = parent[int(key) if key.isdigit() else key]
                parent[last] = value
                with self.assertRaises(ValueError):
                    admission.verify_rollout(self.manifest, "system", *resources, self.pool_policy())

    def test_lite_requires_a_bound_claim_at_runtime(self):
        policy = self.mono_policy("lite")
        deployment, rs, pods = self.rollout("monolith", ("node-a",), policy)
        claim = dict(metadata=dict(name=policy.binding), spec=dict(volumeName="disk"), status=dict(phase="Bound"))
        metrics = f"hikaricp_connections_max{{pool=\"HikariPool-1\"}} {policy.pool}.0\n"

        def verify(pvc, prom=metrics):
            items = [json.dumps(x) for x in (deployment, dict(items=rs), dict(items=pods), pvc)]
            items.append(prom)
            items.extend(json.dumps(x) for x in (dict(items=[]), dict(items=pods), deployment))
            with patch.object(admission.subprocess, "check_output", side_effect=items) as read:
                admission.verify_kubernetes(self.manifest, ["monolith"], "local", "offline-only",
                                            policies={"monolith": policy})
                self.assertIn(policy.binding, read.call_args_list[3].args[0])

        verify(claim)
        with self.assertRaisesRegex(ValueError, "Hikari"):
            verify(claim, "hikaricp_connections_max 99.0\n")
        for change in (dict(status={}), dict(status=dict(phase="Pending")), dict(spec={}),
                       dict(metadata=dict(name="other")), dict(metadata=dict(name=policy.binding, deletionTimestamp="now"))):
            with self.subTest(change=change), self.assertRaisesRegex(ValueError, "持久卷"):
                verify(claim | change)

    def test_monolith_and_pool_reject_override_bypass_vectors(self):
        policy = self.mono_policy("ha")
        _, _, pods = self.rollout("monolith", ("node-a", "node-b"), policy)
        base_spec = pods[0]["spec"]
        base_app = base_spec["containers"][0]
        policy.check_pod(base_spec, base_app)
        for key, value in (("command", ["sh", "-c", "unset EAGLE_DEPLOYMENT_SPEC"]),
                           ("args", ["--spring.datasource.hikari.maximum-pool-size=100"]),
                           ("envFrom", [{"secretRef": {"name": "extra"}}])):
            mutated = copy.deepcopy(base_app)
            mutated[key] = value
            with self.assertRaisesRegex(ValueError, "绕过"):
                policy.check_pod(base_spec, mutated)
        for bad_env in ("_JAVA_OPTIONS", "JAVA_TOOL_OPTIONS", "SPRING_DATASOURCE_URL"):
            mutated = copy.deepcopy(base_app)
            mutated["env"].append({"name": bad_env, "value": "override"})
            with self.assertRaisesRegex(ValueError, "覆盖"):
                policy.check_pod(base_spec, mutated)
        pool = self.pool_policy()
        _, _, sys_pods = self.rollout("system", ("node-a", "node-b"), pool)
        sys_app = copy.deepcopy(sys_pods[0]["spec"]["containers"][0])
        sys_app["env"].append({"name": "_JAVA_OPTIONS", "value": "-Dspring.datasource.url=jdbc:postgresql://evil"})
        with self.assertRaisesRegex(ValueError, "覆盖"):
            pool.check_container(sys_app)

    def test_kubernetes_requires_distinct_ready_hosts_and_stable_replicas(self):
        def node(name):
            return dict(metadata=dict(name=name, labels={"kubernetes.io/hostname": name}),
                        status=dict(conditions=[dict(type="Ready", status="True")]))

        for case in ("ok", "same-host", "missing-label", "not-ready", "deleting", "rescheduled", "changed"):
            deployment, replicasets, pods = self.rollout()
            final = copy.deepcopy(deployment)
            latest = copy.deepcopy(pods)
            second = node("node-b")
            if case == "changed":
                final["metadata"]["resourceVersion"] = "124"
            elif case == "rescheduled":
                latest[-1]["metadata"]["uid"] = "new"
            elif case == "same-host":
                second["metadata"]["labels"]["kubernetes.io/hostname"] = "node-a"
            elif case == "missing-label":
                second["metadata"]["labels"].clear()
            elif case == "not-ready":
                second["status"]["conditions"][0]["status"] = "False"
            elif case == "deleting":
                second["metadata"]["deletionTimestamp"] = "now"
            outputs = [json.dumps(item) for item in (deployment, dict(items=replicasets), dict(items=pods),
                       node("node-a"), second, dict(items=[]), dict(items=latest), final)]
            outputs[5:5] = ["hikaricp_connections_max 20"] * 2
            with self.subTest(case=case), patch.object(admission.subprocess, "check_output", side_effect=outputs) as run:
                policies = {"system": self.pool_policy()}
                if case == "ok":
                    admission.verify_kubernetes(self.manifest, ["system"], "local", "local-only", policies=policies)
                    self.assertEqual(len(run.call_args_list), len(outputs))
                    for call in run.call_args_list:
                        self.assertEqual(call.args[0][:5], ["kubectl", "--context", "local-only", "-n", "local"])
                else:
                    error = "核验期间" if case in ("changed", "rescheduled") else "节点|主机"
                    with self.assertRaisesRegex(ValueError, error):
                        admission.verify_kubernetes(self.manifest, ["system"], "local", policies=policies)
