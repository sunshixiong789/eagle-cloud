"""将已推广清单按内容摘要保留在同一受控仓库。恢复只读取清单，不启动归档镜像。"""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import re
import subprocess
import tarfile
import tempfile

from candidate import DIGEST, push, read, require, run, validate_previous


def fetch(registry, digest, checksum):
    require(re.fullmatch(r"ghcr\.io/[a-z0-9-]+|127\.0\.0\.1:[0-9]+", registry)
            and re.fullmatch(DIGEST, digest) and re.fullmatch("[a-f0-9]{64}", checksum), "缺少可信归档定位或摘要")
    ref = f"{registry}/eagle-release-archive@{digest}"
    run("docker", "pull", ref)
    cid = read("docker", "create", "--network", "none", ref, "/not-executed")
    try:
        data = subprocess.check_output(["docker", "cp", cid + ":/verified.json", "-"])
        with tarfile.open(fileobj=io.BytesIO(data)) as archive:
            item, = archive.getmembers()
            require(item.isfile() and item.name == "verified.json" and item.size <= 4_194_304, "归档内容异常")
            raw = archive.extractfile(item).read()
        require(hashlib.sha256(raw).hexdigest() == checksum, "清单与受保护的摘要不符")
        return raw
    finally:
        run("docker", "rm", "-v", cid)


def retain(registry, path, sha):
    raw = path.read_bytes()
    checksum = hashlib.sha256(raw).hexdigest()
    require(json.loads(raw)["sha"] == sha, "归档必须属于本次推广提交")
    verified = validate_previous(raw, "", "", registry, checksum)
    for image in verified["images"].values():
        repo = image["ref"].split("@")[0]
        tag = "rollback-" + checksum
        run("docker", "tag", image["ref"], repo + ":" + tag)
        require(push(repo, tag) == image["ref"], "回退保留标签摘要不符")
    repo = registry + "/eagle-release-archive"
    with tempfile.TemporaryDirectory() as directory:
        folder = Path(directory)
        (folder / "verified.json").write_bytes(raw)
        (folder / "Dockerfile").write_text("FROM scratch\nCOPY verified.json /verified.json\n")
        run("docker", "build", "-t", repo + ":" + checksum, directory)
        digest = push(repo, checksum).split("@")[1]
    require(fetch(registry, digest, checksum) == raw, "回读清单不一致")
    return {"EAGLE_PREVIOUS_ARCHIVE_DIGEST": digest, "EAGLE_PREVIOUS_SHA256": checksum}


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("action", choices=["retain", "restore"])
    parser.add_argument("registry", type=str.lower)
    parser.add_argument("path", type=Path)
    parser.add_argument("--digest", default="")
    parser.add_argument("--sha", default="")
    args = parser.parse_args()
    if args.action == "restore":
        manifest = fetch(args.registry, args.digest, os.environ["EAGLE_PREVIOUS_SHA256"])
        with args.path.open("xb") as output:
            output.write(manifest)
    else:
        result = retain(args.registry, args.path, args.sha)
        print(json.dumps(result, sort_keys=True))
        if os.environ.get("GITHUB_STEP_SUMMARY"):
            with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
                for name, value in result.items():
                    print(f"- {name} = {value}", file=summary)
