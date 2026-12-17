import unittest
from rules import check, verify
from coverage_tiers import classify


class PlatformTest(unittest.TestCase):
    def test_live_guides(self):
        verify()

    def test_contradictory_guidance(self):
        for change in ["注册和删除支持 HTTP 兜底", "Redisson + Caffeine", "多级缓存"]:
            with self.assertRaises(ValueError):
                check("README.md", "禁止点对点 HTTP 兜底。\n" + change)

    def test_tiers(self):
        for module, package, counter, target in [
                ("system", "com/eagle/system/tenant/domain/model", "BRANCH", 85),
                ("system", "com/eagle/system/file/domain/model", "BRANCH", 75),
                ("auth", "com/eagle/auth/core/application/service", "BRANCH", 75),
                ("system", "com/eagle/system/file/infrastructure", "INSTRUCTION", 60),
                ("eagle-redis-starter", "com/eagle/redis", "INSTRUCTION", 80),
                ("eagle-resource-server-starter", "com/eagle/resource", "BRANCH", 85)]:
            self.assertEqual(classify(module, package)[1:], (counter, target))
