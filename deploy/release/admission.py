"""核对受保护的生产签收摘要、候选清单、部署规格和实例实际镜像。"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import time

if __package__:
    from .candidate import validate_release, require
else:
    from candidate import validate_release, require

SPLIT = ("gateway", "auth", "system")


def approved(path, mode):
    raw = path.read_bytes()
    require(hashlib.sha256(raw).hexdigest() == os.environ.get("EAGLE_APPROVAL_SHA256"),
            "缺少独立签收或签收摘要不符")
    approval = json.loads(raw)
    now = int(time.time())
    require(approval["mode"] == mode and approval["approved"] is True and approval["reviewer"].strip()
            and approval["approved_at"] <= now < approval["expires_at"], "生产签收未通过、已过期或规格不符")
    raw = path.with_name("verified.json").read_bytes()
    require(hashlib.sha256(raw).hexdigest() == approval["verified_sha256"], "候选清单未获批准")
    manifest = json.loads(raw)
    require(manifest["promoted"] is True and manifest["started"] <= manifest["finished"] <= approval["approved_at"],
            "候选未完成推广或时间不符")
    validate_release(manifest, manifest["reports"], now)
    if mode != "lite":
        for item in ("P1-07", "P1-13"):
            evidence = path.with_name(item + ".json").read_bytes()
            require(hashlib.sha256(evidence).hexdigest() == approval["external"][item], "跨主机签收证据摘要不符")
            witness = json.loads(evidence)
            require(witness["mode"] == mode and witness["verified_sha256"] == approval["verified_sha256"]
                    and witness["item"] == item and witness["accepted"] is True
                    and witness["reviewer"].strip() and witness["evidence_uri"].strip(),
                    "跨主机验收未通过或不属于本候选")
    return manifest


def verify_docker(manifest, containers, names):
    require(len(containers) == len(names), "运行容器不全")
    by_name = {item["Name"]: item for item in containers}
    for name in names:
        actual = by_name["/eagle-" + name]
        target = manifest["images"][name]
        require(actual["State"]["Running"] and actual["State"]["Health"]["Status"] == "healthy"
                and actual["Image"] == target["id"] and actual["Config"]["Image"] == target["ref"],
                f"{name} 实际镜像或健康状态不符")


def verify_pods(manifest, name, pods, desired):
    require(desired > 0 and len(pods) == desired, f"{name} 副本数量不符")
    target = manifest["images"][name]
    ref = target["ref"]
    for pod in pods:
        container = "eagle-" + name + "-service"
        spec = next(c for c in pod["spec"]["containers"] if c["name"] == container)
        status = next(c for c in pod["status"]["containerStatuses"] if c["name"] == container)
        image = status["imageID"].split("://")[-1]
        require(spec["image"] == ref and status["ready"] is True and not pod["metadata"].get("deletionTimestamp")
                and image in (ref, ref.split("@")[1], target["id"]), f"{name} 存在未就绪或混装的副本")


def helm_values(manifest, name):
    return {"image": {"approvedRef": manifest["images"][name]["ref"], "run": manifest["run"]}}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("approval", type=Path)
    parser.add_argument("mode", choices=("lite", "ha", "services"))
    parser.add_argument("action", choices=("helm-values", "compose-env", "docker", "kubernetes"))
    parser.add_argument("--service", choices=SPLIT + ("monolith",))
    parser.add_argument("--namespace")
    args = parser.parse_args()
    manifest = approved(args.approval, args.mode)
    names = SPLIT if args.mode == "services" else ("monolith",)
    if args.action == "helm-values":
        require(args.service in names, "服务与批准规格不符")
        print(json.dumps(helm_values(manifest, args.service)))
    elif args.action == "compose-env":
        for name in names:
            repo, digest = manifest["images"][name]["ref"].split("@sha256:")
            print(f"{name.upper()}_IMAGE={repo}\n{name.upper()}_SHA256={digest}")
    elif args.action == "docker":
        items = json.loads(subprocess.check_output(["docker", "inspect", *["eagle-" + n for n in names]]))
        verify_docker(manifest, items, names)
    else:
        require(args.namespace and re.fullmatch("[a-z0-9][a-z0-9-]*", args.namespace), "请指定命名空间")
        for name in names:
            base = ["kubectl", "-n", args.namespace, "get"]
            app = "eagle-" + name + "-service"
            deployment = json.loads(subprocess.check_output([*base, "deployment", app, "-o", "json"]))
            selector = deployment["spec"]["selector"]["matchLabels"]
            require(selector.get("app.kubernetes.io/name") == app, "工作负载选择器不符")
            labels = ",".join(f"{key}={value}" for key, value in selector.items())
            pods = json.loads(subprocess.check_output([*base, "pods", "-l", labels, "-o", "json"]))
            verify_pods(manifest, name, pods["items"], deployment["spec"]["replicas"])


if __name__ == "__main__":
    main()
