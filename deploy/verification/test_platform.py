import unittest
from rules import check, check_phone_default, verify
from coverage_tiers import classify


class PlatformTest(unittest.TestCase):
    def test_live_guides(self):
        verify()

    def test_contradictory_guidance(self):
        for change in ["注册和删除支持 HTTP 兜底", "Redisson + Caffeine", "多级缓存"]:
            with self.assertRaises(ValueError):
                check("README.md", "禁止点对点 HTTP 兜底。\n" + change)

    def test_prevent_inconsistent_phone_event_defaults(self):
        key = "EAGLE_AUTH_EVENTS_PHONE_CHANGED_EXTERNALIZATION_ENABLED"
        config = "externalization-enabled: $" + "{" + key + ":false}"
        guide = f"`{key}` 默认值为 `false`"
        check_phone_default(guide, [config, config])
        for changed in ("", config.replace("false", "true"), config + "\n" + config):
            with self.assertRaises(ValueError):
                check_phone_default(guide, [config, changed])
        for bad_guide in ("", guide.replace("false", "true") + "，可设为 `false`", guide + "\n" + guide):
            with self.assertRaises(ValueError):
                check_phone_default(bad_guide, [config, config])

    def test_tiers(self):
        for module, package, counter, target in [
                ("system", "com/eagle/system/tenant/domain/model", "BRANCH", 85),
                ("system", "com/eagle/system/file/domain/model", "BRANCH", 75),
                ("auth", "com/eagle/auth/core/application/service", "BRANCH", 75),
                ("system", "com/eagle/system/file/infrastructure", "INSTRUCTION", 60),
                ("eagle-redis-starter", "com/eagle/redis", "INSTRUCTION", 80),
                ("eagle-resource-server-starter", "com/eagle/resource", "BRANCH", 85)]:
            self.assertEqual(classify(module, package)[1:], (counter, target))
