"""只探测运维清单中指定的副本与业务入口，抓取方无法传入 URL。"""
from concurrent.futures import ThreadPoolExecutor
from http.client import HTTPConnection, HTTPSConnection, HTTPException
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import argparse
import ipaddress
import json
import re
import sys
from pathlib import Path
from urllib.parse import urlsplit

PROFILES = {"lite": {"monolith": 1}, "ha": {"monolith": 2},
            "services": {"gateway-server": 2, "auth": 2, "system": 2}}
READY = "/actuator/health/readiness"


def endpoint(url):
    if not isinstance(url, str) or re.search(r"[\s\\%?#]", url):
        raise ValueError("地址格式错误")
    parsed = urlsplit(url)
    if (parsed.scheme not in ("http", "https") or not parsed.hostname or parsed.username is not None
            or parsed.netloc.endswith(":") or parsed.port == 0 or parsed.path not in ("", "/")):
        raise ValueError("请填写不含凭据、路径和参数的入口或管理地址")
    host = parsed.hostname.removesuffix(".")
    try:
        ipaddress.ip_address(host)
    except ValueError:
        if not all(re.fullmatch(r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?", label) for label in host.split(".")):
            raise ValueError("主机名格式错误")
        if re.fullmatch(r"[0-9.]+", host):
            raise ValueError("请使用标准 IP 地址")
    return parsed


def identity(url):
    target = endpoint(url)
    host = target.hostname.removesuffix(".")
    try:
        ip = ipaddress.ip_address(host)
        host = str(getattr(ip, "ipv4_mapped", None) or ip)
    except ValueError:
        pass
    return target.scheme, host, target.port or (443 if target.scheme == "https" else 80)


def validate(config):
    expected = PROFILES[config["profile"]]
    groups = config["management"]
    if not isinstance(groups, dict) or set(groups) != set(expected):
        raise ValueError("监控清单的服务组和规格不符")
    seen = {identity(config["entry"])}
    rows = set()
    for service, urls in groups.items():
        if not isinstance(urls, list) or not 1 <= len(urls) <= 16:
            raise ValueError("管理地址数无效")
        for url in urls:
            address = identity(url)
            if address in seen:
                raise ValueError("入口和所有副本必须使用独立地址")
            seen.add(address)
            rows.add((service, address))
    return rows


def reconcile(config, deployed, specs):
    """将独立发布记录、管理地址与 Prometheus file_sd 逐实例对齐。"""
    rows = validate(config)
    desired, actual = set(), set()
    identifiers = set()
    for item in deployed:
        instance = item["instance"]
        if not isinstance(instance, str) or not instance or instance != instance.strip() or instance in identifiers:
            raise ValueError("部署实例标识为空或重复")
        identifiers.add(instance)
        desired.add((item["service"], instance, identity(item["url"])))
    if len(desired) != len(rows) or {(s, url) for s, _, url in desired} != rows:
        raise ValueError("部署实例与管理地址不一致")
    for spec in specs:
        labels = spec["labels"]
        service = labels["service"]
        if (labels.get("job") != "eagle-" + service.split("-")[0] or not spec["targets"]
                or set(labels).intersection({"__address__", "__metrics_path__"})):
            raise ValueError("抓取作业或目标不符")
        for target in spec["targets"]:
            address = identity(labels.get("__scheme__", "http") + "://" + target)
            row = (service, labels.get("instance", target), address)
            if row in actual:
                raise ValueError("抓取目标重复")
            actual.add(row)
    if desired != actual:
        raise ValueError("抓取目标、服务或实例标识与部署不一致")


def pod_inventory(pods):
    """只读取 Helm 安装范围内的 Pod 快照，保留未就绪实例，禁止把 Service 地址当副本。"""
    names = {"eagle-" + name + "-service": name for name in ("auth", "system", "monolith")}
    names["eagle-gateway-service"] = "gateway-server"
    result = []
    for pod in pods["items"]:
        metadata = pod["metadata"]
        service = names[metadata["labels"]["app.kubernetes.io/name"]]
        ports = [port["containerPort"] for container in pod["spec"]["containers"]
                 for port in container.get("ports", []) if port.get("name") == "management"]
        if len(ports) != 1 or metadata.get("deletionTimestamp") or pod["status"]["phase"] != "Running":
            raise ValueError("请在部署收敛后核对管理端口和副本")
        address = ipaddress.ip_address(pod["status"]["podIP"])
        host = f"[{address}]" if address.version == 6 else str(address)
        result.append(dict(service=service, instance=metadata["uid"], url=f"http://{host}:{ports[0]}"))
    return result


def check_installation(config):
    validate(config)
    for service, minimum in PROFILES[config["profile"]].items():
        if len(config["management"][service]) < minimum:
            raise ValueError(f"{service} 未达到安装规格要求的 {minimum} 个副本")


def load_inventory(folder):
    def read(path):
        return json.loads(path.read_text())
    config = read(folder / "availability.json")
    specs = [item for path in sorted((folder / "targets").glob("*.json")) for item in read(path)]
    reconcile(config, read(folder / "deployed.json"), specs)
    return config


def probe(url, path):
    target = endpoint(url)
    client = HTTPSConnection if target.scheme == "https" else HTTPConnection
    connection = client(target.hostname.removesuffix("."), port=target.port, timeout=2)
    try:
        connection.request("GET", path, headers={"Accept": "application/json"})
        response = connection.getresponse()
        if response.status != 200:
            return 0
        data = json.loads(response.read(65536))
        if path == READY:
            return int(isinstance(data, dict) and data.get("status") == "UP")
        return int(isinstance(data, dict) and isinstance(data.get("keys"), list) and bool(data["keys"]))
    except (ValueError, OSError, HTTPException):
        return 0
    finally:
        connection.close()


def metrics(config):
    profile = config["profile"]
    expected = PROFILES[profile]
    validate(config)
    groups = config["management"]
    results = []
    with ThreadPoolExecutor(max_workers=12) as pool:
        entry = pool.submit(probe, config["entry"], "/oauth2/jwks")
        tasks = {}
        for name, urls in groups.items():
            tasks[name] = [pool.submit(probe, url, READY) for url in urls]
        for name, minimum in expected.items():
            labels = f'profile="{profile}",service="{name}"'
            results.append(f'eagle_expected_replicas{{{labels}}} {max(minimum, len(tasks[name]))}')
            results.append(f'eagle_ready_replicas{{{labels}}} {sum(job.result() for job in tasks[name])}')
        results.append(f'eagle_entry_success{{profile="{profile}"}} {entry.result()}')
    return ("\n".join(results) + "\n").encode()


class Handler(BaseHTTPRequestHandler):
    timeout = 5

    def log_message(self, *args):
        pass

    def do_GET(self):
        if self.path != "/metrics":
            self.send_error(404)
            return
        try:
            body = metrics(load_inventory(Path(__file__).parent))
        except (OSError, ValueError, KeyError, TypeError):
            self.send_error(503, "invalid inventory")
            return
        self.send_response(200)
        self.send_header("Content-Type", "text/plain; version=0.0.4")
        self.end_headers()
        self.wfile.write(body)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--check", type=Path, help="校验安装目录，要求满足最低副本数")
    mode.add_argument("--pods", action="store_true", help="从标准输入的 PodList 导出部署记录")
    options = parser.parse_args()
    if options.check:
        check_installation(load_inventory(options.check))
    elif options.pods:
        print(json.dumps(pod_inventory(json.load(sys.stdin)), indent=2))
    else:
        server = ThreadingHTTPServer(("0.0.0.0", 9095), Handler)
        server.daemon_threads = True
        server.serve_forever()
