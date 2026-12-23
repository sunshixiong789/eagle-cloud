"""在专属测试容器上运行 P1 模式验收，利用保留的上版镜像检查前后兼容性。"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess

MODES = {"lite": "monolithSmokeTest", "ha": "monolithHaSmokeTest", "services": "smokeTest"}


def verify_manifest(raw, expected_sha=None):
    if expected_sha is not None and hashlib.sha256(raw).hexdigest() != expected_sha:
        raise ValueError("历史镜像清单摘要与 EAGLE_PREVIOUS_SHA256 不符")
    previous = json.loads(raw)
    if previous.get("promoted") is not True or not re.fullmatch(r"[0-9a-f]{40}", str(previous.get("sha", ""))):
        raise ValueError("回退演练需要经验证的历史镜像清单")
    if not str(previous.get("version", "")).strip():
        raise ValueError("历史镜像清单缺少版本标识")
    return previous


def verify_image(service, meta, previous, inspect_output):
    ref = meta["ref"]
    if not re.fullmatch(r"[a-z0-9./:_-]+/eagle-" + service + r"-service@sha256:[0-9a-f]{64}", ref):
        raise ValueError("无效的历史镜像引用")
    data = json.loads(inspect_output)[0]
    labels = data.get("Config", {}).get("Labels") or {}
    if (data.get("Id") != meta["id"]
            or ref not in (data.get("RepoDigests") or [])
            or labels.get("org.opencontainers.image.revision") != previous["sha"]
            or labels.get("org.opencontainers.image.version") != previous["version"]):
        raise ValueError("历史镜像与清单不符")
    return ref, meta["id"]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("manifest", type=Path)
    parser.add_argument("modes", nargs="+", choices=tuple(MODES))
    parser.add_argument("--offline", action="store_true")
    parser.add_argument("--full", action="store_true", help="同时运行各规格原有的全部回归用例")
    parser.add_argument("--manifest-sha256", help="显式指定历史清单 SHA-256（也可通过 EAGLE_PREVIOUS_SHA256 传入）")
    args = parser.parse_args()
    expected_sha = args.manifest_sha256
    if expected_sha is None and "EAGLE_PREVIOUS_SHA256" in os.environ:
        expected_sha = os.environ["EAGLE_PREVIOUS_SHA256"]
    previous = verify_manifest(args.manifest.read_bytes(), expected_sha)
    env = dict(os.environ, EAGLE_RELIABILITY="true")
    required = {"auth", "system"} if "services" in args.modes else set()
    if "lite" in args.modes or "ha" in args.modes:
        required.add("monolith")
    for service in sorted(required):
        meta = previous["images"][service]
        ref = meta["ref"]
        inspect_output = subprocess.check_output(["docker", "image", "inspect", ref])
        verified_ref, image_id = verify_image(service, meta, previous, inspect_output)
        env["EAGLE_PREVIOUS_" + service.upper()] = verified_ref
        env["EAGLE_PREVIOUS_ID_" + service.upper()] = image_id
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
