"""用受保护的归档原摘要启动本机隔离演练，不生成审批或修改运行环境。"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import uuid

from candidate import PORTS, DIGEST, require, validate_version


def run(path, modes):
    raw = path.read_bytes()
    checksum = hashlib.sha256(raw).hexdigest()
    require(checksum == os.environ.get("EAGLE_PREVIOUS_SHA256"), "历史清单摘要不符")
    target = json.loads(raw)
    require(target["promoted"] is True and set(target["images"]) == set(PORTS)
            and re.fullmatch("[a-f0-9]{40}", target["sha"]), "历史版本不完整")
    validate_version(target["version"])
    endpoint = subprocess.check_output(
        ["docker", "context", "inspect", "--format", "{{.Endpoints.docker.Host}}"], text=True).strip()
    require(endpoint.startswith("unix://") and not os.getenv("DOCKER_HOST"), "仅支持本机隔离容器")
    env = dict(os.environ, EAGLE_CANDIDATE_RUN=uuid.uuid4().hex)
    for name, image in target["images"].items():
        ref = image["ref"]
        require(re.fullmatch(r"[a-z0-9./:_-]+/eagle-" + name + "-service@" + DIGEST, ref), "不可变引用无效")
        inspected = json.loads(subprocess.check_output(["docker", "image", "inspect", ref]))[0]
        labels = inspected["Config"]["Labels"]
        require(ref in inspected["RepoDigests"] and image["id"] == inspected["Id"]
                and labels["org.opencontainers.image.revision"] == target["sha"]
                and labels["org.opencontainers.image.version"] == target["version"], "本地镜像不属于历史版本")
        env["EAGLE_PREVIOUS_" + name.upper()] = ref
        env["EAGLE_PREVIOUS_ID_" + name.upper()] = image["id"]
    print("rollback target", target["version"], checksum, "modes", modes, flush=True)
    for mode in modes:
        command = ["./gradlew", "--offline", "--no-parallel", "--max-workers=2", "--console=plain"]
        if os.getenv("EAGLE_SMOKE_MINIO_IMAGE"):
            command.append("-PeagleSmokeMinioImage=" + os.environ["EAGLE_SMOKE_MINIO_IMAGE"])
        subprocess.run(command + [":eagle-services:eagle-smoke-test:" + mode + "RecoveryProbe", "--rerun"],
                       check=True, env=env)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("archive", type=Path)
    parser.add_argument("modes", nargs="+", choices=("lite", "ha", "services"))
    args = parser.parse_args()
    run(args.archive, args.modes)
