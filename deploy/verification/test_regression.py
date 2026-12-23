from io import BytesIO
import unittest
from xml.etree.ElementTree import fromstring
from zipfile import ZipFile

import json

from coverage_tiers import BASELINE, FLOOR, check_baselines, critical_files, regressions
from redis_compat import ADAPTER, DATA, verify_jar


class CoverageTest(unittest.TestCase):
    app = "eagle-system-service:com.eagle.system.file.application.service.Upload.java"
    auth = "eagle-auth-service:com.eagle.auth.core.infrastructure.security.Grant.java"

    def test_accepted_snapshot_blocks_disappearing_files_and_lost_improvements(self):
        previous = json.loads(BASELINE.read_text())["files"]
        minimum = json.loads(FLOOR.read_text())["files"]
        self.assertEqual([], check_baselines(previous, minimum, previous))
        for filename, damage in (("RedisBlacklistCacheStore", None), ("TenantTrafficInterceptor", [28, 34])):
            key, = (name for name in previous if name.endswith("." + filename + ".java"))
            current = dict(previous)
            if damage is None:
                del current[key]
            else:
                current[key] = damage
            self.assertEqual([], regressions(minimum, current))
            failures = check_baselines(current, minimum, previous)
            self.assertEqual(1, len(failures))
            self.assertIn(key, failures[0])

    def test_floor_cannot_be_replaced_by_a_weaker_snapshot(self):
        with self.assertRaisesRegex(ValueError, "固定下限"):
            check_baselines({self.app: [7, 8]}, {self.app: [4, 4]}, {self.app: [7, 8]})

    def test_keep_historical_gap_but_fail_on_decline_and_removal(self):
        baseline = {self.app: [1, 3], self.auth: [5, 7]}
        self.assertEqual([], regressions(baseline, baseline))
        self.assertEqual(2, len(regressions(baseline, {self.auth: [4, 7]})))

    def test_require_additional_branches_and_overall_rate(self):
        baseline = {self.app: [1, 4]}
        self.assertEqual([], regressions(baseline, {self.app: [4, 8], self.auth: [17, 20]}))
        self.assertEqual(2, len(regressions(baseline, {self.app: [3, 8], self.auth: [16, 20]})))
        self.assertTrue(regressions({self.app: [4, 4]}, {self.app: [7, 8]}))

    def test_missing_and_invalid_data_do_not_pass(self):
        for bad in ({}, {self.app: [0, 0]}, {self.app: [3, 2]}, {self.app: [-1, 2]}):
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                regressions({self.app: [1, 2]}, bad)

    def test_include_named_adapters_and_uncovered_files_only_if_branch_data_exists(self):
        package = fromstring("""<package name="com/eagle/system/message/announcement/infrastructure/cache">
          <sourcefile name="AnnouncementCache.java"><counter type="BRANCH" missed="2" covered="0"/></sourcefile>
          <sourcefile name="Other.java"><counter type="BRANCH" missed="3" covered="3"/></sourcefile>
        </package>""")
        data = critical_files("eagle-system-service", [package])
        self.assertEqual([[0, 2]], list(data.values()))
        package.set("name", "com/eagle/auth/core/infrastructure/security")
        package.append(fromstring('<sourcefile name="Marker.java"/>'))
        self.assertEqual(2, len(critical_files("eagle-auth-service", [package])))


class RedisArtifactTest(unittest.TestCase):
    libs = (DATA, ADAPTER, "redisson-4.8.0.jar")

    @staticmethod
    def archive(libs, direct=b"", nested=b""):
        out, inner = BytesIO(), BytesIO()
        with ZipFile(inner, "w") as jar:
            jar.writestr("com/eagle/Cache.class", nested)
        with ZipFile(out, "w") as jar:
            for name in libs:
                jar.writestr("BOOT-INF/lib/" + name, b"")
            jar.writestr("BOOT-INF/lib/eagle-redis-starter.jar", inner.getvalue())
            jar.writestr("BOOT-INF/classes/com/eagle/App.class", direct)
        return out

    def test_check_gateway_and_server_dependencies_separately(self):
        self.assertEqual([DATA], verify_jar(self.archive([DATA]), "gateway"))
        self.assertEqual(sorted(self.libs), verify_jar(self.archive(self.libs), "system"))
        for libs in ([DATA], self.libs + ("spring-data-redis-4.1.0.jar",),
                     (DATA, "redisson-spring-data-42-5.0.0.jar", "redisson-5.0.0.jar")):
            with self.subTest(libs=libs), self.assertRaises(ValueError):
                verify_jar(self.archive(libs), "monolith")

    def test_reject_unsupported_api_in_application_or_nested_starter(self):
        for location in ("direct", "nested"):
            with self.subTest(location=location), self.assertRaisesRegex(ValueError, "jsonCommands"):
                verify_jar(self.archive(self.libs, **{location: b"jsonCommands"}), "auth")
