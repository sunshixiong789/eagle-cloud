import hashlib
import json
import unittest
from unittest.mock import patch

import archive
import candidate


class ArchiveTest(unittest.TestCase):
    def setUp(self):
        self.registry = "ghcr.io/example"
        self.previous = {"sha": "a" * 40, "version": "1.0.0", "promoted": True, "finished": 1, "images": {}}
        for name in candidate.PORTS:
            self.previous["images"][name] = {
                "ref": f"{self.registry}/eagle-{name}-service@sha256:" + "1" * 64, "id": "sha256:" + "2" * 64}

    def validate(self, **changes):
        raw = json.dumps(dict(self.previous, **changes)).encode()
        return candidate.validate_previous(raw, "b" * 40, "2.0.0", self.registry, hashlib.sha256(raw).hexdigest())

    def test_expired_artifact_still_requires_four_matching_images(self):
        with patch.object(candidate, "check_image", return_value="sha256:" + "2" * 64) as check:
            self.assertEqual(self.validate()["images"], self.previous["images"])
            self.assertEqual(check.call_count, 4)
            check.return_value = "sha256:" + "3" * 64
            with self.assertRaises(ValueError):
                self.validate()

    def test_invalid_approval_or_wrong_registry_cannot_trigger_a_pull(self):
        with patch.object(candidate, "check_image") as check:
            for changed in [dict(promoted=False), dict(promoted=1), dict(images={}), dict(sha="b"*40),
                            dict(version="2.0.0"), dict(version="bogus")]:
                with self.assertRaises(ValueError):
                    self.validate(**changed)
            self.previous["images"]["system"]["ref"] = "other.invalid/eagle-system-service@sha256:" + "c"*64
            with self.assertRaises(ValueError):
                self.validate()
            check.assert_not_called()

    def test_rejects_missing_digest_and_mutable_tags(self):
        with patch.object(archive, "run") as run:
            for digest in ("", "latest", "sha256:bad", "sha256:" + "a"*64 + "/other"):
                with self.assertRaises(ValueError):
                    archive.fetch(self.registry, digest, "a"*64)
            run.assert_not_called()
