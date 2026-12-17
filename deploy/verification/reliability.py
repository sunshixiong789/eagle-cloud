"""在专属测试容器上运行 P1 模式验收，利用保留的上版镜像检查前后兼容性。"""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess

MODES = {"lite": "monolithSmokeTest", "ha": "monolithHaSmokeTest", "services": "smokeTest"}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("manifest", type=Path)
    parser.add_argument("modes", nargs="+", choices=tuple(MODES))
    parser.add_argument("--offline", action="store_true")
    parser.add_argument("--full", action="store_true", help="同时运行各规格原有的全部回归用例")
    args = parser.parse_args()
    previous = json.loads(args.manifest.read_text())
    if not previous.get("promoted"):
        raise ValueError("回退演练需要经验证的历史镜像清单")
    env = dict(os.environ, EAGLE_RELIABILITY="true")
    required = {"auth", "system"} if "services" in args.modes else set()
    if "lite" in args.modes or "ha" in args.modes:
        required.add("monolith")
    for service in sorted(required):
        meta = previous["images"][service]
        ref = meta["ref"]
        if not re.fullmatch(r"[a-z0-9./:_-]+/eagle-" + service + r"-service@sha256:[0-9a-f]{64}", ref):
            raise ValueError("无效的历史镜像引用")
        data = json.loads(subprocess.check_output(["docker", "image", "inspect", ref]))[0]
        if data["Id"] != meta["id"] or data["Config"]["Labels"]["org.opencontainers.image.revision"] != previous["sha"]:
            raise ValueError("历史镜像与清单不符")
        env["EAGLE_PREVIOUS_" + service.upper()] = ref
    for mode in args.modes:
        cmd = ["./gradlew", "--console=plain", "--max-workers=2"]
        if args.offline:
            cmd.append("--offline")
        if os.environ.get("EAGLE_SMOKE_MINIO_IMAGE"):
            cmd.append("-PeagleSmokeMinioImage=" + os.environ["EAGLE_SMOKE_MINIO_IMAGE"])
        cmd += [":eagle-services:eagle-smoke-test:check", ":eagle-services:eagle-smoke-test:" + MODES[mode]]
        if not args.full:
            cmd += ["--tests", "*MultiTenancySmokeTest.shouldEnforceEndToEndMultiTenancyAcrossContainers"]
        subprocess.run(cmd, env=env, check=True)


if __name__ == "__main__":
    main()
