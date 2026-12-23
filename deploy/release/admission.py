"""核对受保护的生产签收摘要、候选清单、部署规格和实例实际镜像。"""
import argparse
import hashlib
import json
import os
import re
import subprocess
import time
from dataclasses import dataclass
from pathlib import Path

if __package__:
    from .monolith import MonolithPolicy
    from .candidate import parse_manifest, validate_release, require, validate_previous, migrations, verify_reports
else:
    from monolith import MonolithPolicy
    from candidate import parse_manifest, validate_release, require, validate_previous, migrations, verify_reports

SPLIT = ("gateway", "auth", "system")


@dataclass(frozen=True)
class Topology:
    replicas: int = 2
    nodes: int = 2


@dataclass(frozen=True)
class PoolTopology(Topology):
    maximum: int = 2
    surge: int = 0
    pool: int = 20
    host: str = ""
    port: int = 5432
    database: str = ""

    def env(self):
        return dict(DB_POOL_MAX=str(self.pool), DB_HOST=self.host, DB_PORT=str(self.port), DB_NAME=self.database)

    def check_container(self, app):
        require(not app.get("envFrom") and not app.get("command") and not app.get("args"), "无法证明数据库配置来源")
        env = {}
        for item in app.get("env", []):
            key = item["name"]
            normalized = re.sub("[^A-Z0-9]", "", key.upper())
            require(key not in env and not normalized.startswith(("SPRINGDATASOURCE", "SPRINGAPPLICATIONJSON",
                    "SPRINGCONFIG", "JAVATOOLOPTIONS", "JDKJAVAOPTIONS", "JAVAOPTS", "JAVAOPTIONS")), "连接配置存在覆盖")
            env[key] = item.get("value")
        require(self.host and all(env.get(k) == v for k, v in self.env().items()), "数据库归属或连接池不符")

    def check_hpa(self, matches):
        if self.maximum == self.replicas:
            require(not matches, "固定副本不可绑定 HPA")
        else:
            require(len(matches) == 1 and matches[0].get("minReplicas") == self.replicas
                    and type(matches[0].get("maxReplicas")) is int
                    and matches[0]["maxReplicas"] == self.maximum, "HPA 上下限与连接预算不符")

    def check_hikari(self, text):
        samples = [s for s in text.splitlines() if re.match(r"^hikaricp_connections_max(?:\{|\s)", s)]
        require(len(samples) == 1, "缺少 Hikari 实测或存在未签收连接池")
        match = re.fullmatch(r'hikaricp_connections_max(?:\{[^}]*\})?\s+([0-9]+(?:\.0+)?)(?:\s+[0-9]+)?', samples[0])
        require(match and float(match[1]) == self.pool, "Hikari 实测连接池上限不符")


def split_budget(values):
    databases = values["databases"]
    require(isinstance(databases, dict) and databases, "缺少数据库连接预算")
    used, addresses = {}, set()
    for key, item in databases.items():
        require(isinstance(key, str) and key and isinstance(item, dict)
                and set(item) == {"host", "port", "limit", "reserved", "background"}
                and isinstance(item["host"], str) and re.fullmatch(r"[a-z0-9][a-z0-9.-]*[a-z0-9]|[a-z0-9]", item["host"])
                and all(type(item[k]) is int and item[k] >= 0 for k in ("port", "limit", "reserved", "background"))
                and 0 < item["port"] <= 65535, "数据库连接预算字段错误")
        address = (item["host"], item["port"])
        require(address not in addresses, "同一数据库端点重复分配")
        addresses.add(address)
        used[key] = item["reserved"] + item["background"]
    result, bound = {}, set()
    for name in SPLIT:
        policy = values[name]
        fields = {"minReplicas", "minNodes"}
        if name != "gateway":
            fields |= {"maxReplicas", "rollingExtra", "pool", "cluster", "database"}
        require(isinstance(policy, dict) and set(policy) == fields, f"{name} 签收的拓扑字段不符")
        replicas, nodes = policy["minReplicas"], policy["minNodes"]
        require(type(replicas) is int and type(nodes) is int and replicas >= nodes >= 2,
                f"{name} 签收的副本或节点下限不符")
        if name == "gateway":
            result[name] = Topology(replicas, nodes)
            continue
        key = policy["cluster"]
        maximum, surge, pool = policy["maxReplicas"], policy["rollingExtra"], policy["pool"]
        require(isinstance(key, str) and key in databases and isinstance(policy["database"], str)
                and re.fullmatch(r"[a-zA-Z_][a-zA-Z_0-9-]*", policy["database"])
                and all(type(x) is int for x in (maximum, surge, pool))
                and maximum >= replicas and surge >= 0 and pool > 0, "数据库归属或扩容参数无效")
        bound.add(key)
        used[key] += (maximum + surge) * pool
        database = databases[key]
        require(used[key] <= database["limit"], f"{key} 连接预算超限，需 {used[key]}，上限 {database['limit']}")
        result[name] = PoolTopology(replicas, nodes, maximum, surge, pool,
                                    database["host"], database["port"], policy["database"])
    require(bound == databases.keys(), "数据库预算存在未绑定项")
    return result


def kubernetes_topology(approval):
    mode = approval["mode"]
    if mode in ("lite", "ha"):
        return {"monolith": MonolithPolicy.parse(approval)}
    require(mode == "services", "未知 Kubernetes 部署规格")
    values = approval.get("kubernetes")
    require(isinstance(values, dict) and set(values) == set(SPLIT) | {"databases"}, "缺少或多出 Kubernetes 服务签收")
    return split_budget(values)


def approved(path, mode):
    return approved_inputs(path, mode)[0]


def approved_inputs(path, mode):
    raw = path.read_bytes()
    require(hashlib.sha256(raw).hexdigest() == os.environ.get("EAGLE_APPROVAL_SHA256"),
            "缺少独立签收或签收摘要不符")
    approval = json.loads(raw)
    require(approval.get("purpose", "deploy") == "deploy", "回退许可不可用于新部署")
    now = int(time.time())
    require(approval["mode"] == mode and approval["approved"] is True and approval["reviewer"].strip()
            and approval["approved_at"] <= now < approval["expires_at"], "生产签收未通过、已过期或规格不符")
    raw = path.with_name("verified.json").read_bytes()
    require(hashlib.sha256(raw).hexdigest() == approval["verified_sha256"], "候选清单未获批准")
    manifest = parse_manifest(raw)
    require(manifest["promoted"] is True and manifest["started"] <= manifest["finished"] <= approval["approved_at"],
            "候选未完成推广或时间不符")
    validate_release(manifest, manifest["reports"], now)
    verify_reports(path.parent, manifest)
    check_witnesses(path, mode, approval)
    return manifest, approval


def check_witnesses(path, mode, approval):
    if mode != "lite":
        for item in ("P1-07", "P1-13"):
            evidence = path.with_name(item + ".json").read_bytes()
            require(hashlib.sha256(evidence).hexdigest() == approval["external"][item], "跨主机签收证据摘要不符")
            witness = json.loads(evidence)
            require(witness["mode"] == mode and witness["verified_sha256"] == approval["verified_sha256"]
                    and witness["item"] == item and witness["accepted"] is True
                    and witness["reviewer"].strip() and witness["evidence_uri"].strip(),
                    "跨主机验收未通过或不属于本候选")


def rollback_inputs(path, mode):
    """只接受受保护的在役版本及其原始上版。审批和复演均有独立的时效与用途。"""
    def load(filename, digest):
        raw = path.with_name(filename).read_bytes()
        require(hashlib.sha256(raw).hexdigest() == digest, f"{filename} 摘要不符")
        return json.loads(raw)

    approval = load(path.name, os.environ.get("EAGLE_ROLLBACK_SHA256"))
    now = int(time.time())
    require(approval["purpose"] == "rollback" and approval["mode"] == mode
            and approval["approved"] is True and approval["reviewer"].strip()
            and approval["approved_at"] <= now < approval["expires_at"] <= approval["approved_at"] + 3600,
            "回退审批无效、规格错误或超出一小时时间窗")
    source = approval["source_sha256"]
    require(source == os.environ.get("EAGLE_DEPLOYED_SHA256"), "在役版本不符")
    current = load("deployed.json", source)
    target = approval["verified_sha256"]
    require(current["promoted"] is True and current["previous"]["manifest_sha256"] == target
            and current["migrations"] == migrations(), "在役迁移或原回退目标不符")
    previous = load("verified.json", target)
    proof = load("rollback-evidence.json", approval["evidence_sha256"])
    runtime = "docker" if "docker" in approval else "kubernetes"
    require(runtime != "docker" or "kubernetes" not in approval, "回退只能指定一个部署目标")
    require(proof["mode"] == mode and proof["source_sha256"] == source and proof["target_sha256"] == target
            and proof["migrations"] == current["migrations"] and proof["topology"] == approval.get(runtime, {})
            and current["finished"] <= proof["started"] <= proof["finished"] <= approval["approved_at"]
            and now - proof["started"] <= 86400, "复验版本、拓扑、迁移或时效不符")
    for name in ("current_data", "migration", "pending_events", "topology", "return_to_current"):
        result = proof["checks"][name]
        raw = path.with_name("rollback-" + name + ".log").read_bytes()
        require(result["passed"] is True and result["evidence_uri"].strip() and raw.strip()
                and hashlib.sha256(raw).hexdigest() == result["sha256"], f"回退复验未通过 {name}")
    if runtime == "docker":
        if mode != "services":
            MonolithPolicy.parse(approval, runtime)
        else:
            require(isinstance(approval["docker"], dict) and approval["docker"],
                    "服务模式 Docker 回退缺少目标拓扑")
    else:
        kubernetes_topology(approval)
    check_witnesses(path, mode, approval)
    registry = current["images"]["monolith"]["ref"].rsplit("/", 1)[0]
    verified = validate_previous(path.with_name("verified.json").read_bytes(), current["sha"],
                                 current["version"], registry, target)
    require(verified == current["previous"], "回退摘要与在役清单不符")
    return previous, approval


def verify_docker(manifest, containers, names, policy=None):
    require(len(containers) == len(names), "运行容器不全")
    by_name = {item["Name"]: item for item in containers}
    for name in names:
        actual = by_name["/eagle-" + name]
        target = manifest["images"][name]
        require(actual["State"].get("Running") is True
                and (actual["State"].get("Health") or {}).get("Status") == "healthy"
                and actual["Image"] == target["id"] and actual["Config"]["Image"] == target["ref"],
                f"{name} 实际镜像或健康状态不符")
        if name == "monolith":
            require(isinstance(policy, MonolithPolicy), "缺少单体容器签收")
            policy.check_docker(actual)


REVISION = "deployment.kubernetes.io/revision"


def owned_by(resource, kind, uid):
    owners = [owner for owner in resource["metadata"].get("ownerReferences", []) if owner.get("controller") is True]
    return len(owners) == 1 and owners[0].get("kind") == kind and owners[0].get("uid") == uid


def app_container(containers, app):
    matches = [item for item in containers if item["name"] == app]
    require(len(matches) == 1, f"{app} 应用容器缺失或重复")
    return matches[0]


def verify_rollout(manifest, name, deployment, replicasets, pods, topology=Topology()):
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
    require(type(desired) is int and desired >= topology.replicas and len(pods) == desired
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
    if name in ("auth", "system"):
        require(isinstance(topology, PoolTopology) and desired <= topology.maximum, "缺少连接预算或副本超出上限")
        strategy = spec.get("strategy", {})
        surge = strategy.get("rollingUpdate", {}).get("maxSurge")
        require(strategy.get("type") == "RollingUpdate" and type(surge) is int
                and surge == topology.surge, "滚动连接预算不符")
        for template in (spec["template"], current[0]["spec"]["template"]):
            topology.check_container(app_container(template["spec"]["containers"], app))
    if name == "monolith":
        require(isinstance(topology, MonolithPolicy) and desired <= topology.maximum,
                "单体缺少规格或副本超过签收上限")
        strategy = spec.get("strategy", {})
        if topology.mode == "lite":
            require(strategy.get("type") == "Recreate", "Lite 必须先停旧实例再挂载持久卷")
        else:
            rolling = strategy.get("rollingUpdate", {})
            require(strategy.get("type") == "RollingUpdate" and rolling.get("maxSurge") == topology.surge
                    and rolling.get("maxUnavailable") == 1, "滚动副本预算不符")
        for template in (spec["template"], current[0]["spec"]["template"]):
            pod_spec = template["spec"]
            topology.check_pod(pod_spec, app_container(pod_spec["containers"], app))
    uid = current[0]["metadata"]["uid"]
    seen = set()
    nodes = set()
    for pod in pods:
        state = pod.get("status", {})
        pod_id = pod["metadata"].get("uid")
        require(pod_id and pod_id not in seen and owned_by(pod, "ReplicaSet", uid)
                and not pod["metadata"].get("deletionTimestamp") and state.get("phase") == "Running"
                and [c.get("status") for c in state.get("conditions", []) if c.get("type") == "Ready"] == ["True"],
                f"{app} Pod 归属异常或整体未就绪")
        seen.add(pod_id)
        node = pod["spec"].get("nodeName")
        require(isinstance(node, str) and node and node == node.strip(), f"{app} 缺少实际调度节点")
        nodes.add(node)
        declared = app_container(pod["spec"]["containers"], app)
        if name == "monolith":
            topology.check_pod(pod["spec"], declared)
        if isinstance(topology, PoolTopology):
            topology.check_container(declared)
        runtime = app_container(state.get("containerStatuses", []), app)
        image = runtime.get("imageID", "").split("://")[-1]
        require(declared["image"] == ref and runtime.get("ready") is True
                and image in (ref, ref.split("@")[1], target["id"]), f"{app} 存在未就绪或混装的副本")
    require(len(nodes) >= topology.nodes, f"{app} 独立调度节点不足")
    return nodes


def verify_hosts(app, nodes, topology, read):
    if topology.nodes == 1:
        return
    hosts = set()
    for name in sorted(nodes):
        node = read("node", name)
        meta = node["metadata"]
        host = meta.get("labels", {}).get("kubernetes.io/hostname")
        ready = [c["status"] for c in node.get("status", {}).get("conditions", []) if c.get("type") == "Ready"]
        require(meta.get("name") == name and not meta.get("deletionTimestamp") and ready == ["True"]
                and isinstance(host, str) and host and host == host.strip(), f"{app} 节点未就绪或缺少主机标识")
        hosts.add(host)
    require(len(hosts) >= topology.nodes, f"{app} 独立主机不足")


def verify_autoscaling(app, autoscalers, topology):
    matches = []
    for hpa in autoscalers:
        spec = hpa["spec"]
        target = spec["scaleTargetRef"]
        if target["kind"] == "Deployment" and target["name"] == app:
            matches.append(spec)
            minimum = spec.get("minReplicas", 1)
            require(type(minimum) is int and minimum >= topology.replicas, f"{app} HPA 缩容下限不足")
    if app in ("eagle-auth-service", "eagle-system-service"):
        require(isinstance(topology, PoolTopology), "HPA 缺少连接预算")
    if isinstance(topology, (MonolithPolicy, PoolTopology)):
        topology.check_hpa(matches)


def verify_kubernetes(manifest, names, namespace, context=None, *, policies):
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
        policy = policies[name]
        nodes = verify_rollout(manifest, name, deployment, replicasets["items"], pods["items"], policy)
        verify_hosts(app, nodes, policy, read)
        if isinstance(policy, MonolithPolicy) and policy.mode == "lite":
            claim = read("persistentvolumeclaim", policy.binding)
            require(claim["metadata"]["name"] == policy.binding and not claim["metadata"].get("deletionTimestamp")
                    and claim.get("status", {}).get("phase") == "Bound" and claim.get("spec", {}).get("volumeName"),
                    "Lite 持久卷未绑定或正在释放")
        if isinstance(policy, (PoolTopology, MonolithPolicy)):
            for pod in pods["items"]:
                container = app_container(pod["spec"]["containers"], app)
                ports = [p["containerPort"] for p in container.get("ports", []) if p.get("name") == "management"]
                pod_name = pod["metadata"].get("name", "")
                require(len(ports) == 1 and type(ports[0]) is int and 0 < ports[0] <= 65535
                        and re.fullmatch(r"[a-z0-9][a-z0-9.-]*", pod_name), "缺少受核验的 Pod 管理端口")
                endpoint = f"/api/v1/namespaces/{namespace}/pods/{pod_name}:{ports[0]}/proxy/actuator/prometheus"
                policy.check_hikari(subprocess.check_output(
                    [*kube, "-n", namespace, "get", "--raw", endpoint, "--request-timeout=15s"], text=True))
        checked[app] = (deployment["metadata"]["resourceVersion"], labels,
                        {p["metadata"]["uid"]: p["metadata"]["resourceVersion"] for p in pods["items"]})
    # 多服务检查期间任一部署再变更，整批重查，避免拼接不同次发布的状态。
    autoscalers = read("horizontalpodautoscalers.autoscaling")["items"]
    for name in names:
        app = "eagle-" + name + "-service"
        verify_autoscaling(app, autoscalers, policies[name])
        version, labels, versions = checked[app]
        latest = read("pods", "-l", labels)["items"]
        require(len(latest) == len(versions) and all(versions.values())
                and {p["metadata"]["uid"]: p["metadata"]["resourceVersion"] for p in latest} == versions
                and version and read("deployment", app)["metadata"].get("resourceVersion") == version,
                f"{app} 核验期间发生变更，请重新核验")


def helm_values(manifest, name, topology=Topology()):
    result = {"image": {"approvedRef": manifest["images"][name]["ref"], "run": manifest["run"]},
              "topology": {"minReplicas": topology.replicas, "minNodes": topology.nodes}}
    if name == "monolith":
        require(isinstance(topology, MonolithPolicy), "缺少单体签收规格")
        result.update(topology.values())
    if name in ("auth", "system"):
        require(isinstance(topology, PoolTopology), "缺少连接预算")
        result.update(replicaCount=topology.replicas, rollingExtra=topology.surge,
                      autoscaling=dict(enabled=topology.maximum > topology.replicas, minReplicas=topology.replicas,
                                       maxReplicas=topology.maximum),
                      database=dict(pool=topology.pool, allocated=(topology.maximum + topology.surge) * topology.pool,
                                    host=topology.host, port=topology.port, name=topology.database))
    return result


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("approval", type=Path)
    parser.add_argument("mode", choices=("lite", "ha", "services"))
    parser.add_argument("action", choices=("helm-values", "compose-env", "docker", "kubernetes"))
    parser.add_argument("--service", choices=SPLIT + ("monolith",))
    parser.add_argument("--rollback", action="store_true", help="仅允许独立签收的原摘要回退")
    parser.add_argument("--namespace")
    parser.add_argument("--context", help="指定 kubectl 上下文，省略时沿用当前上下文")
    args = parser.parse_args()
    gate = rollback_inputs if args.rollback else approved_inputs
    manifest, approval = gate(args.approval, args.mode)
    names = SPLIT if args.mode == "services" else ("monolith",)
    if args.rollback and args.action in ("compose-env", "docker"):
        require("docker" in approval, "回退审批未绑定 Docker 运行时")
    docker_policy = None
    if args.mode != "services" and args.action in ("compose-env", "docker"):
        docker_policy = MonolithPolicy.parse(approval, "docker")
    if args.action == "helm-values":
        require(args.service in names, "服务与批准规格不符")
        print(json.dumps(helm_values(manifest, args.service, kubernetes_topology(approval)[args.service])))
    elif args.action == "compose-env":
        if docker_policy:
            for key, value in docker_policy.env().items():
                print(f"{key}={value}")
            binding = "EAGLE_FILE_BUCKET" if args.mode == "ha" else "MONOLITH_VOLUME"
            print(f"{binding}={docker_policy.binding}")
        for name in names:
            repo, digest = manifest["images"][name]["ref"].split("@sha256:")
            print(f"{name.upper()}_IMAGE={repo}\n{name.upper()}_SHA256={digest}")
    elif args.action == "docker":
        items = json.loads(subprocess.check_output(["docker", "inspect", *["eagle-" + n for n in names]]))
        verify_docker(manifest, items, names, docker_policy)
    else:
        require(args.namespace and re.fullmatch("[a-z0-9][a-z0-9-]*", args.namespace), "请指定命名空间")
        verify_kubernetes(manifest, names, args.namespace, args.context, policies=kubernetes_topology(approval))


if __name__ == "__main__":
    main()
