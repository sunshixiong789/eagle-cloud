"""单体签收中的副本、连接预算与存储约束，供生成值和运行核对共用。"""
from dataclasses import dataclass
import re

if __package__:
    from .candidate import require
else:
    from candidate import require

APP = "eagle-monolith-service"
PATH = "/data/eagle/storage"
VOLUME = "eagle-files"
STORE_KEYS = ("EAGLE_STORAGE_MINIO_ENDPOINT", "EAGLE_STORAGE_MINIO_ACCESS_KEY",
              "EAGLE_STORAGE_MINIO_SECRET_KEY", "EAGLE_FILE_BUCKET")


@dataclass(frozen=True)
class MonolithPolicy:
    mode: str
    replicas: int
    nodes: int
    maximum: int
    pool: int
    allocated: int
    surge: int
    binding: str

    @classmethod
    def parse(cls, approval, runtime="kubernetes"):
        mode = approval["mode"]
        values = approval.get(runtime)
        require(mode in ("lite", "ha") and isinstance(values, dict) and set(values) == {"monolith"},
                "缺少单体部署签收")
        data = values["monolith"]
        numeric = ("minReplicas", "minNodes", "maxReplicas", "pool", "allocated", "rollingExtra")
        require(isinstance(data, dict) and set(data) == {*numeric, "storageBinding"}
                and all(type(data[k]) is int and 0 <= data[k] <= 2147483647 for k in numeric),
                "单体签收字段不全或格式错误")
        policy = cls(mode, *(data[k] for k in numeric), data["storageBinding"])
        require(isinstance(policy.binding, str) and len(policy.binding) <= 253
                and all(re.fullmatch(r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?", label)
                        for label in policy.binding.split(".")), "存储绑定名称无效")
        if mode == "lite":
            require(policy.nodes == policy.replicas == policy.maximum == 1 and policy.surge == 0,
                    "Lite 仅支持固定单副本和持久卷")
        else:
            require(policy.maximum >= policy.replicas >= policy.nodes >= 2, "HA 副本或独立节点不足")
        if runtime == "docker":
            require(policy.maximum == policy.replicas, "Docker 使用固定副本")
        require(policy.pool > 0 and policy.pool * (policy.maximum + policy.surge) <= policy.allocated,
                "单体数据库连接预算不足")
        return policy

    def env(self):
        result = {"SPRING_PROFILES_ACTIVE": "prod", "EAGLE_DEPLOYMENT_SPEC": self.mode,
                  "EAGLE_DEPLOYMENT_REPLICAS": str(self.maximum), "DB_POOL_MAX": str(self.pool),
                  "EAGLE_DEPLOYMENT_POOL": str(self.pool), "EAGLE_DEPLOYMENT_ALLOCATED": str(self.allocated),
                  "EAGLE_DEPLOYMENT_SURGE": str(self.surge),
                  "EAGLE_STORAGE_TYPE": "local" if self.mode == "lite" else "minio"}
        if self.mode == "lite":
            result["EAGLE_STORAGE_BASE_PATH"] = PATH
        return result

    def values(self):
        return dict(nameOverride=APP, fullnameOverride=APP, replicaCount=self.replicas, rollingExtra=self.surge,
                    autoscaling=dict(enabled=self.maximum > self.replicas,
                                     minReplicas=self.replicas, maxReplicas=self.maximum),
                    database=dict(pool=self.pool, allocated=self.allocated),
                    monolith=dict(mode=self.mode, storageBinding=self.binding, maxReplicas=self.maximum))

    def check_pod(self, spec, app):
        require(not app.get("envFrom") and not app.get("command") and not app.get("args"),
                "单体容器不得通过 envFrom/command/args 绕过签收声明")
        env = app.get("env", [])
        by_name = {}
        for item in env:
            key = item["name"]
            normalized = re.sub("[^A-Z0-9]", "", key.upper())
            require(key not in by_name and not normalized.startswith(("SPRINGDATASOURCE", "SPRINGAPPLICATIONJSON",
                    "SPRINGCONFIG", "JAVATOOLOPTIONS", "JDKJAVAOPTIONS", "JAVAOPTS", "JAVAOPTIONS")),
                    "单体容器存在未签收的覆盖变量")
            by_name[key] = item
        require(len(env) == len(by_name) and all(by_name.get(k, {}).get("value") == value
                and "valueFrom" not in by_name[k] for k, value in self.env().items()),
                "单体副本声明、存储或池配置与签收不符")
        if self.mode == "lite":
            mounts = [m for m in app.get("volumeMounts", []) if m["mountPath"] == PATH]
            claims = [v.get("persistentVolumeClaim", {}) for v in spec.get("volumes", []) if v["name"] == VOLUME]
            require(len(mounts) == len(claims) == 1 and mounts[0]["name"] == VOLUME
                    and not any(mounts[0].get(k) for k in ("readOnly", "subPath", "subPathExpr"))
                    and claims[0].get("claimName") == self.binding and not claims[0].get("readOnly"),
                    "Lite 必须挂载签收的可写持久卷")
        else:
            for key in STORE_KEYS:
                item = by_name.get(key, {})
                ref = item.get("valueFrom", {}).get("secretKeyRef", {})
                require(not item.get("value") and ref.get("name") == self.binding and ref.get("key") == key
                        and not ref.get("optional"), "HA 共享存储 Secret 不符")

    def check_hikari(self, text):
        samples = [s for s in text.splitlines() if re.match(r"^hikaricp_connections_max(?:\{|\s)", s)]
        require(len(samples) == 1, "单体缺少 Hikari 实测或存在未签收连接池")
        match = re.fullmatch(r'hikaricp_connections_max(?:\{[^}]*\})?\s+([0-9]+(?:\.0+)?)(?:\s+[0-9]+)?', samples[0])
        require(match and float(match[1]) == self.pool, "单体 Hikari 实测连接池上限不符")

    def check_hpa(self, matches):
        if self.maximum == self.replicas:
            require(not matches, "固定副本不得附加 HPA")
        else:
            require(len(matches) == 1 and matches[0].get("minReplicas", 1) == self.replicas
                    and matches[0].get("maxReplicas") == self.maximum, "HPA 副本上下限与签收不符")

    def check_docker(self, container):
        config = container["Config"]
        require(not config.get("Entrypoint") and not config.get("Cmd"),
                "单体容器不得通过自定义启动命令绕过签收声明")
        entries = config.get("Env", [])
        env = {}
        for item in entries:
            key, val = item.split("=", 1)
            normalized = re.sub("[^A-Z0-9]", "", key.upper())
            require(key not in env and not normalized.startswith(("SPRINGDATASOURCE", "SPRINGAPPLICATIONJSON",
                    "SPRINGCONFIG", "JAVATOOLOPTIONS", "JDKJAVAOPTIONS", "JAVAOPTS", "JAVAOPTIONS")),
                    "单体容器存在未签收的覆盖变量")
            env[key] = val
        require(len(entries) == len(env) and all(env.get(k) == v for k, v in self.env().items()),
                "单体容器配置与签收不符")
        if self.mode == "lite":
            mounts = [m for m in container.get("Mounts", []) if m.get("Destination") == PATH]
            require(len(mounts) == 1 and mounts[0].get("Type") == "volume"
                    and mounts[0].get("Name") == self.binding and mounts[0].get("RW") is True,
                    "Lite 未挂载签收的可写命名卷")
        else:
            require(all(env.get(k, "").strip() for k in STORE_KEYS) and env["EAGLE_FILE_BUCKET"] == self.binding,
                    "HA 容器缺少共享存储或桶与签收不符")
