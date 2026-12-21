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


REVISION = "deployment.kubernetes.io/revision"


def owned_by(resource, kind, uid):
    owners = [owner for owner in resource["metadata"].get("ownerReferences", []) if owner.get("controller") is True]
    return len(owners) == 1 and owners[0].get("kind") == kind and owners[0].get("uid") == uid


def app_container(containers, app):
    matches = [item for item in containers if item["name"] == app]
    require(len(matches) == 1, f"{app} 应用容器缺失或重复")
    return matches[0]


def verify_rollout(manifest, name, deployment, replicasets, pods):
    app = "eagle-" + name + "-service"
    target = manifest["images"][name]
    ref = target["ref"]
    meta, spec, status = deployment["metadata"], deployment["spec"], deployment.get("status", {})
    desired = spec.get("replicas")
    generation = meta.get("generation")
    revision = meta.get("annotations", {}).get(REVISION)
    require(meta.get("name") == app and meta.get("uid") and not meta.get("deletionTimestamp")
            and not spec.get("paused") and revision and type(generation) is int and generation > 0
            and status.get("observedGeneration") == generation, f"{app} 部署未就绪或控制器代次落后")
    require(app_container(spec["template"]["spec"]["containers"], app)["image"] == ref,
            f"{app} 部署模板与批准镜像不符")
    require(type(desired) is int and desired > 0 and len(pods) == desired
            and all(status.get(key) == desired for key in ("replicas", "updatedReplicas", "readyReplicas", "availableReplicas"))
            and not status.get("unavailableReplicas") and not status.get("terminatingReplicas"),
            f"{app} 滚动尚未完成或副本数量不符")
    # 标签不能证明归属。只接受当前 Deployment 修订版本实际控制的副本。
    current = [rs for rs in replicasets if owned_by(rs, "Deployment", meta["uid"])
               and rs["metadata"].get("annotations", {}).get(REVISION) == revision
               and not rs["metadata"].get("deletionTimestamp")]
    require(len(current) == 1 and current[0]["metadata"].get("uid") and current[0]["spec"].get("replicas") == desired
            and app_container(current[0]["spec"]["template"]["spec"]["containers"], app)["image"] == ref,
            f"{app} 当前 ReplicaSet 归属、版本或镜像不符")
    uid = current[0]["metadata"]["uid"]
    seen = set()
    for pod in pods:
        state = pod.get("status", {})
        pod_id = pod["metadata"].get("uid")
        require(pod_id and pod_id not in seen and owned_by(pod, "ReplicaSet", uid)
                and not pod["metadata"].get("deletionTimestamp") and state.get("phase") == "Running"
                and [c.get("status") for c in state.get("conditions", []) if c.get("type") == "Ready"] == ["True"],
                f"{app} Pod 归属异常或整体未就绪")
        seen.add(pod_id)
        declared = app_container(pod["spec"]["containers"], app)
        runtime = app_container(state.get("containerStatuses", []), app)
        image = runtime.get("imageID", "").split("://")[-1]
        require(declared["image"] == ref and runtime.get("ready") is True
                and image in (ref, ref.split("@")[1], target["id"]), f"{app} 存在未就绪或混装的副本")


def verify_kubernetes(manifest, names, namespace, context=None):
    kube = ["kubectl", "--context", context] if context else ["kubectl"]

    def read(*args):
        return json.loads(subprocess.check_output(
            [*kube, "-n", namespace, "get", *args, "-o", "json", "--request-timeout=15s"]))

    checked = {}
    for name in names:
        app = "eagle-" + name + "-service"
        deployment = read("deployment", app)
        selector = deployment["spec"]["selector"]["matchLabels"]
        require(selector.get("app.kubernetes.io/name") == app, "工作负载选择器不符")
        labels = ",".join(f"{key}={value}" for key, value in selector.items())
        replicasets = read("replicasets", "-l", labels)
        pods = read("pods", "-l", labels)
        verify_rollout(manifest, name, deployment, replicasets["items"], pods["items"])
        checked[app] = deployment["metadata"]["resourceVersion"]
    # 多服务检查期间任一部署再变更，整批重查，避免拼接不同次发布的状态。
    for app, version in checked.items():
        require(version and read("deployment", app)["metadata"].get("resourceVersion") == version,
                f"{app} 核验期间发生变更，请重新核验")


def helm_values(manifest, name):
    return {"image": {"approvedRef": manifest["images"][name]["ref"], "run": manifest["run"]}}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("approval", type=Path)
    parser.add_argument("mode", choices=("lite", "ha", "services"))
    parser.add_argument("action", choices=("helm-values", "compose-env", "docker", "kubernetes"))
    parser.add_argument("--service", choices=SPLIT + ("monolith",))
    parser.add_argument("--namespace")
    parser.add_argument("--context", help="指定 kubectl 上下文，省略时沿用当前上下文")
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
        verify_kubernetes(manifest, names, args.namespace, args.context)


if __name__ == "__main__":
    main()
