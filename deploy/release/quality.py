"""CI 和正式候选共用的专项。候选直接执行，禁止从工作目录导入旧结果。"""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys

LINT = {
    "actionlint": ["actionlint"],
    "compose": ["python3", "-B", "deploy/compose/verify.py"],
    "compose-tests": ["python3", "-B", "deploy/compose/test_verify.py"],
    "helm": ["bash", "-eu", "deploy/release/check_helm.sh"],
}
CHECKS = {
    "coverage-tiers": ["python3", "-B", "deploy/verification/coverage_tiers.py", "--check"],
    "redis-compat": ["python3", "-B", "deploy/verification/redis_compat.py"],
    "rules": ["python3", "-B", "deploy/verification/rules.py"],
    "catalog": ["python3", "-B", "deploy/verification/catalog.py"],
    "verification-tests": ["python3", "-B", "-m", "unittest", "discover", "-s", "deploy/verification"],
    "release-tests": ["python3", "-B", "-m", "unittest", "discover", "-s", "deploy/release"],
}


def digest(data):
    return hashlib.sha256(json.dumps(data, sort_keys=True, separators=(",", ":")).encode()).hexdigest()


def jar_hashes():
    return {name: hashlib.sha256(Path(f"eagle-services/eagle-{name}-service/build/docker/application.jar")
                                 .read_bytes()).hexdigest() for name in ("auth", "system", "gateway", "monolith")}


def execute(checks, sha, run, directory):
    directory.mkdir(parents=True, exist_ok=True)
    proof = {"sha": sha, "run": run, "checks": {}, "jars": jar_hashes() if "redis-compat" in checks else {}}
    for name, command in checks.items():
        print("执行", name, flush=True)
        log = directory / (name + ".log")
        with log.open("wb") as target:
            result = subprocess.run(command, stdout=target, stderr=subprocess.STDOUT)
        record = dict(sha=sha, run=run, command=command, result="success" if result.returncode == 0 else "failure",
                      sha256=hashlib.sha256(log.read_bytes()).hexdigest())
        proof["checks"][name] = record
        (directory / "checks.json").write_text(json.dumps(proof, indent=2, sort_keys=True) + "\n")
        if result.returncode:
            print(log.read_text(errors="replace")[-4000:], file=sys.stderr)
            result.check_returncode()
    if proof["jars"] and proof["jars"] != jar_hashes():
        raise ValueError("专项执行期间制品发生变化")
    return proof


def validate(manifest, directory=None):
    proof = manifest.get("quality", {})
    checks = proof.get("checks", {})
    expected = LINT | CHECKS
    if (not proof or manifest.get("quality_sha256") != digest(proof) or set(checks) != set(expected)
            or any(proof.get(k) != manifest[k] for k in ("sha", "run"))):
        raise ValueError("专项缺失、摘要或批次不符")
    for name, command in expected.items():
        record = checks[name]
        if (record.get("result") != "success" or record.get("command") != command
                or any(record.get(k) != manifest[k] for k in ("sha", "run"))
                or not re.fullmatch("[0-9a-f]{64}", record.get("sha256", ""))):
            raise ValueError("专项失败、取消或提交不符 " + name)
        if directory is not None and hashlib.sha256((directory / (name + ".log")).read_bytes()).hexdigest() != record["sha256"]:
            raise ValueError("专项原始证据不符 " + name)
    jars = {name: image.get("jar_sha256") for name, image in manifest["images"].items()}
    if proof.get("jars") != jars or not all(re.fullmatch("[0-9a-f]{64}", value or "") for value in jars.values()):
        raise ValueError("专项制品与候选镜像不符")


if __name__ == "__main__":
    selected = {"lint": LINT, "checks": CHECKS}[sys.argv[1]]
    head = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
    if head != os.environ.get("GITHUB_SHA", head):
        raise ValueError("专项签出提交不一致")
    execute(selected, head, os.environ.get("GITHUB_RUN_ID", "local"), Path("build/quality") / sys.argv[1])
