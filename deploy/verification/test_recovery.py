"""离线校验恢复切换判定。真实表与 PostgreSQL 导出回归由 recovery.py 负责。"""
import unittest

import recovery


class RecoveryInventoryTest(unittest.TestCase):
    def setUp(self):
        self.rows = ["sys_account_lifecycle|1|" + "a" * 64, "sys_tenant_invitation|2|" + "b" * 64]
        self.source = recovery.parse_inventory("\n".join(self.rows))

    def test_accepts_reordered_full_inventory(self):
        restored = recovery.parse_inventory("\n".join(reversed(self.rows)))
        recovery.require_match(self.source, restored)

    def test_rejects_missing_extra_empty_and_corrupt_inventory(self):
        for invalid in ("", "secret", "table|1|bad", "table|-1|" + "e" * 64,
                        "\n".join(self.rows * 2), self.rows[0] + "|secret"):
            with self.subTest(invalid=invalid), self.assertRaisesRegex(RuntimeError, "清单") as error:
                recovery.parse_inventory(invalid)
            self.assertNotIn("secret", str(error.exception))
        for changed in (self.rows[:1], self.rows + ["new_table|0|" + "0" * 64]):
            with self.subTest(changed=changed), self.assertRaisesRegex(RuntimeError, "停止切流"):
                recovery.require_match(self.source, recovery.parse_inventory("\n".join(changed)))

    def test_reports_only_affected_table_for_missing_row_and_same_count_change(self):
        for row in ("sys_tenant_invitation|1|" + "c" * 64, "sys_tenant_invitation|2|" + "d" * 64):
            restored = recovery.parse_inventory(self.rows[0] + "\n" + row)
            self.assertEqual(["sys_tenant_invitation"], list(recovery.differences(self.source, restored)))
            with self.assertRaisesRegex(RuntimeError, "停止切流.*sys_tenant_invitation"):
                recovery.require_match(self.source, restored)


if __name__ == "__main__":
    unittest.main()
