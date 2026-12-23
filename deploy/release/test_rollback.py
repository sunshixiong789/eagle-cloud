"""回退许可不能放宽普通候选时效，也不能复用其他在役版本和证据。"""
import hashlib
import json
import os
from pathlib import Path
import tempfile
import time
import unittest
from unittest.mock import patch

import admission
import candidate


class RollbackTest(unittest.TestCase):
    def save(self, name, value):
        raw = json.dumps(value).encode()
        (self.dir / name).write_bytes(raw)
        return hashlib.sha256(raw).hexdigest()

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dir = Path(tmp.name)
        self.path = self.dir / "rollback.json"
        self.now = int(time.time())
        self.old = dict(promoted=True, sha="b"*40, version="1.0.0", started=self.now-40*86400, images={})
        for i, name in enumerate(candidate.PORTS):
            digest = "sha256:" + str(i)*64
            self.old["images"][name] = dict(ref="ghcr.io/test/eagle-"+name+"-service@"+digest, id=digest)
        target = self.save("verified.json", self.old)
        self.current = dict(promoted=True, sha="a"*40, version="2.0.0", finished=self.now-900,
                            migrations=candidate.migrations(), images={"monolith": {"ref": "ghcr.io/test/current"}},
                            previous=dict(sha=self.old["sha"], version=self.old["version"],
                                          manifest_sha256=target, images=self.old["images"]))
        source = self.save("deployed.json", self.current)
        self.proof = dict(mode="lite", source_sha256=source, target_sha256=target, started=self.now-600,
                          finished=self.now-30, migrations=self.current["migrations"], topology={},
                          checks={k: dict(passed=True, evidence_uri="fixture", sha256="c"*64)
                                  for k in ("current_data", "migration", "pending_events", "topology", "return_to_current")})
        for key, check in self.proof["checks"].items():
            check["sha256"] = self.save("rollback-" + key + ".log", {"case": key})
        self.approval = dict(purpose="rollback", mode="lite", source_sha256=source, verified_sha256=target,
                             approved=True, reviewer="reviewer", approved_at=self.now-15, expires_at=self.now+120)
        lite = {"monolith": dict(minReplicas=1, minNodes=1, maxReplicas=1, pool=20, allocated=20,
                                  rollingExtra=0, storageBinding="files")}
        self.approval["kubernetes"] = lite
        self.proof["topology"] = lite
        env = patch.dict(os.environ, EAGLE_DEPLOYED_SHA256=source)
        env.start()
        self.addCleanup(env.stop)
        images = patch.object(candidate, "check_image", side_effect=lambda ref, *_: ref.split("@")[1])
        self.pull = images.start()
        self.addCleanup(images.stop)
        self.sign()

    def sign(self):
        self.approval["evidence_sha256"] = self.save("rollback-evidence.json", self.proof)
        os.environ["EAGLE_ROLLBACK_SHA256"] = self.save(self.path.name, self.approval)

    def test_exact_four_images_only_for_rollback(self):
        self.assertEqual(admission.rollback_inputs(self.path, "lite")[0], self.old)
        self.assertEqual(self.pull.call_count, 4)
        os.environ["EAGLE_APPROVAL_SHA256"] = os.environ["EAGLE_ROLLBACK_SHA256"]
        with self.assertRaisesRegex(ValueError, "回退许可"):
            admission.approved_inputs(self.path, "lite")
        with self.assertRaisesRegex(ValueError, "已过期"):
            candidate.validate_release(self.old, {}, self.now)

    def test_monolith_rollback_binds_exactly_one_runtime_and_its_storage(self):
        self.approval["docker"] = self.approval["kubernetes"]
        self.sign()
        with self.assertRaisesRegex(ValueError, "一个部署目标"):
            admission.rollback_inputs(self.path, "lite")
        del self.approval["kubernetes"]
        self.sign()
        self.assertEqual(admission.rollback_inputs(self.path, "lite")[0], self.old)
        self.proof["topology"] = {"monolith": self.approval["docker"]["monolith"] | {"storageBinding": "other"}}
        self.sign()
        with self.assertRaisesRegex(ValueError, "拓扑"):
            admission.rollback_inputs(self.path, "lite")

    def test_expired_or_unbound_proof_rejected_before_pull(self):
        for key, bad in (("expires_at", self.now-1), ("expires_at", self.now+3601), ("mode", "services"),
                         ("reviewer", " "), ("purpose", "deploy"), ("source_sha256", "e"*64)):
            with self.subTest(key=key), patch.dict(self.approval, {key: bad}):
                self.sign()
                with self.assertRaises(ValueError):
                    admission.rollback_inputs(self.path, "lite")
        for key, bad in (("topology", {"other": {}}), ("migrations", {}), ("target_sha256", "d"*64)):
            with self.subTest(key=key), patch.dict(self.proof, {key: bad}):
                self.sign()
                with self.assertRaises(ValueError):
                    admission.rollback_inputs(self.path, "lite")
        self.proof["checks"]["pending_events"]["passed"] = False
        self.sign()
        with self.assertRaisesRegex(ValueError, "pending_events"):
            admission.rollback_inputs(self.path, "lite")
        self.pull.assert_not_called()

    def test_mutated_proof_rejected_before_pull(self):
        self.save("rollback-current_data.log", {"case": "other"})
        with self.assertRaisesRegex(ValueError, "current_data"):
            admission.rollback_inputs(self.path, "lite")
        self.pull.assert_not_called()

    def test_ha_requires_target_host_witnesses(self):
        topology = {"monolith": dict(minReplicas=2, minNodes=2, maxReplicas=2, pool=20, allocated=40,
                                      rollingExtra=0, storageBinding="shared-store")}
        self.approval.update(mode="ha", kubernetes=topology, external={})
        self.proof.update(mode="ha", topology=topology)
        self.sign()
        with self.assertRaises(FileNotFoundError):
            admission.rollback_inputs(self.path, "ha")
        for item in ("P1-07", "P1-13"):
            self.approval["external"][item] = self.save(item + ".json", dict(
                mode="ha", item=item, accepted=True, reviewer="fixture", evidence_uri="fixture",
                verified_sha256=self.approval["source_sha256"]))
        self.sign()
        with self.assertRaisesRegex(ValueError, "跨主机"):
            admission.rollback_inputs(self.path, "ha")
        self.pull.assert_not_called()

    def test_mutated_archive_rejected_before_pull(self):
        self.old["images"]["gateway"]["ref"] += "0"
        self.save("verified.json", self.old)
        with self.assertRaisesRegex(ValueError, "摘要"):
            admission.rollback_inputs(self.path, "lite")
        self.pull.assert_not_called()

    def test_private_registry_allowed_and_malformed_registry_rejected(self):
        registry = "registry.corp.internal:5000/team/eagle"
        old = dict(self.old, images={
            name: dict(ref=f"{registry}/eagle-{name}-service@sha256:{i}" + str(i) * 63,
                       id=f"sha256:{i}" + str(i) * 63)
            for i, name in enumerate(candidate.PORTS)
        })
        raw = json.dumps(old).encode()
        digest = hashlib.sha256(raw).hexdigest()
        verified = candidate.validate_previous(raw, "a" * 40, "2.0.0", registry, digest)
        self.assertEqual(verified["images"], old["images"])
        self.pull.reset_mock()
        for bad in ("https://ghcr.io/team", "ghcr.io/../team", "GHCR.IO/team", ""):
            with self.subTest(bad=bad), self.assertRaisesRegex(ValueError, "回退仓库"):
                candidate.validate_previous(raw, "a" * 40, "2.0.0", bad, digest)
        self.pull.assert_not_called()

    def test_services_docker_compose_rollback_allowed_without_kubernetes(self):
        compose_target = {"compose": "eagle-prod"}
        self.approval.pop("kubernetes")
        self.approval.update(mode="services", docker=compose_target, external={})
        self.proof.update(mode="services", topology=compose_target)
        for item in ("P1-07", "P1-13"):
            self.approval["external"][item] = self.save(item + ".json", dict(
                mode="services", item=item, accepted=True, reviewer="fixture", evidence_uri="fixture",
                verified_sha256=self.approval["verified_sha256"]))
        self.sign()
        manifest, approval = admission.rollback_inputs(self.path, "services")
        self.assertEqual(manifest, self.old)
        self.assertEqual(approval["docker"], compose_target)
        self.approval["docker"] = {}
        self.proof["topology"] = {}
        self.sign()
        with self.assertRaisesRegex(ValueError, "目标拓扑"):
            admission.rollback_inputs(self.path, "services")
