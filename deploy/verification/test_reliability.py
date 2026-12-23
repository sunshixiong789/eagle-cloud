"""离线校验 reliability.py 对历史清单摘要、RepoDigests 与 OCI 标签的校验。"""
import hashlib
import json
import unittest

import reliability


class ReliabilityVerificationTest(unittest.TestCase):
    def setUp(self):
        self.sha = "a" * 40
        self.ref = "ghcr.io/example/eagle-monolith-service@sha256:" + "1" * 64
        self.image_id = "sha256:" + "2" * 64
        self.manifest = {
            "promoted": True,
            "sha": self.sha,
            "version": "1.0.0",
            "images": {"monolith": {"ref": self.ref, "id": self.image_id}},
        }
        self.raw = json.dumps(self.manifest).encode()
        self.digest = hashlib.sha256(self.raw).hexdigest()
        self.inspect = json.dumps([{
            "Id": self.image_id,
            "RepoDigests": [self.ref],
            "Config": {
                "Labels": {
                    "org.opencontainers.image.revision": self.sha,
                    "org.opencontainers.image.version": "1.0.0",
                }
            },
        }])

    def test_accepts_verified_manifest_and_image(self):
        parsed = reliability.verify_manifest(self.raw, self.digest)
        self.assertEqual(parsed["version"], "1.0.0")
        ref, image_id = reliability.verify_image("monolith", parsed["images"]["monolith"], parsed, self.inspect)
        self.assertEqual((ref, image_id), (self.ref, self.image_id))

    def test_rejects_mismatched_manifest_sha256_or_unpromoted(self):
        with self.assertRaisesRegex(ValueError, "EAGLE_PREVIOUS_SHA256"):
            reliability.verify_manifest(self.raw, "0" * 64)
        for bad in (dict(self.manifest, promoted=False), dict(self.manifest, version=" "),
                    dict(self.manifest, sha="short")):
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                reliability.verify_manifest(json.dumps(bad).encode())

    def test_rejects_mismatched_repo_digest_or_version_label(self):
        parsed = reliability.verify_manifest(self.raw, self.digest)
        meta = parsed["images"]["monolith"]
        for field, mutator in (
            ("repo_digest", lambda item: item.update(RepoDigests=["ghcr.io/example/other@sha256:" + "9" * 64])),
            ("version", lambda item: item["Config"]["Labels"].update({"org.opencontainers.image.version": "2.0.0"})),
            ("revision", lambda item: item["Config"]["Labels"].update({"org.opencontainers.image.revision": "b" * 40})),
            ("id", lambda item: item.update(Id="sha256:" + "9" * 64)),
        ):
            with self.subTest(field=field):
                payload = json.loads(self.inspect)
                mutator(payload[0])
                with self.assertRaisesRegex(ValueError, "不符"):
                    reliability.verify_image("monolith", meta, parsed, json.dumps(payload))


if __name__ == "__main__":
    unittest.main()
