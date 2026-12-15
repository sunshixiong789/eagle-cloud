"""用临时宿主机目录验证部署入口，无需启动守护进程或连接外部服务。"""
import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest


class ProductionComposeTest(unittest.TestCase):
    def setUp(self):
        scratch = TemporaryDirectory()
        self.addCleanup(scratch.cleanup)
        self.root = Path(scratch.name)
        key = self.root / "fixture.p12"
        key.touch()
        self.config = dict(CONSUL_HOST="10.20.0.21", CONSUL_INSTANCE_IP="10.20.0.11",
                           CONSUL_TOKEN="synthetic-credential", GATEWAY_TRUSTED_PROXIES="^10[.]20[.]0[.]10$",
                           JWT_KEYSTORE_FILE=str(key))
        for name in ("AUTH", "SYSTEM", "GATEWAY"):
            self.config[name + "_IMAGE"] = "example.invalid/" + name.lower()
            self.config[name + "_SHA256"] = "d" * 64

    def check_config(self, **overrides):
        env_file = self.root / "runtime.env"
        env_file.write_text("".join(f"{k}={v}\n" for k, v in {**self.config, **overrides}.items()))
        result = subprocess.run([sys.executable, Path(__file__).with_name("verify.py"), "--env-file", env_file],
                                env={k: os.environ[k] for k in ("PATH", "HOME", "DOCKER_CONFIG") if k in os.environ},
                                capture_output=True, text=True)
        self.assertNotIn("synthetic-credential", result.stdout + result.stderr)
        return result.returncode

    def test_accepts_both_hosts_and_custom_management_port(self):
        self.assertEqual(self.check_config(), 0)
        self.assertEqual(self.check_config(CONSUL_INSTANCE_IP="10.20.0.12", AUTH_MANAGEMENT_PORT="19191"), 0)

    def test_rejects_invalid_deployments(self):
        for field, value in (("AUTH_SHA256", "wrong"), ("CONSUL_INSTANCE_IP", "0.0.0.0"),
                             ("SERVER_PORT", "9090"), ("JWT_KEYSTORE_FILE", self.root / "missing"),
                             ("GATEWAY_TRUSTED_PROXIES", ".*"), ("CONSUL_TOKEN", "")):
            with self.subTest(field=field):
                self.assertNotEqual(self.check_config(**{field: value}), 0)


if __name__ == "__main__":
    unittest.main()
