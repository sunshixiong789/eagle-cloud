"""只探测运维清单中指定的副本与业务入口，抓取方无法传入 URL。"""
from concurrent.futures import ThreadPoolExecutor
from http.client import HTTPConnection, HTTPSConnection, HTTPException
from http.server import BaseHTTPRequestHandler, HTTPServer
import json
from pathlib import Path
from urllib.parse import urlsplit

PROFILES = {"lite": {"monolith": 1}, "ha": {"monolith": 2},
            "services": {"gateway-server": 2, "auth": 2, "system": 2}}
READY = "/actuator/health/readiness"


def endpoint(url):
    parsed = urlsplit(url)
    if (parsed.scheme not in ("http", "https") or not parsed.hostname or parsed.username is not None
            or parsed.query or parsed.fragment or parsed.path not in ("", "/")):
        raise ValueError("请填写不含凭据、路径和参数的入口或管理地址")
    return parsed


def probe(url, path):
    target = endpoint(url)
    client = HTTPSConnection if target.scheme == "https" else HTTPConnection
    connection = client(target.hostname, port=target.port, timeout=2)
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
    groups = config["management"]
    if set(groups) != set(expected):
        raise ValueError("监控清单的服务组和规格不符")
    results = []
    with ThreadPoolExecutor(max_workers=12) as pool:
        entry = pool.submit(probe, config["entry"], "/oauth2/jwks")
        tasks = {}
        for name, urls in groups.items():
            if not isinstance(urls, list) or not 1 <= len(urls) <= 16 or len({endpoint(u).netloc.lower() for u in urls}) != len(urls):
                raise ValueError("每个副本需要独立管理地址")
            tasks[name] = [pool.submit(probe, url, READY) for url in urls]
        for name, minimum in expected.items():
            labels = f'profile="{profile}",service="{name}"'
            results.append(f'eagle_expected_replicas{{{labels}}} {max(minimum, len(tasks[name]))}')
            results.append(f'eagle_ready_replicas{{{labels}}} {sum(job.result() for job in tasks[name])}')
        results.append(f'eagle_entry_success{{profile="{profile}"}} {entry.result()}')
    return ("\n".join(results) + "\n").encode()


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        if self.path != "/metrics":
            self.send_error(404)
            return
        try:
            body = metrics(json.loads(Path(__file__).with_name("availability.json").read_text()))
        except (OSError, ValueError, KeyError, TypeError):
            self.send_error(503, "invalid inventory")
            return
        self.send_response(200)
        self.send_header("Content-Type", "text/plain; version=0.0.4")
        self.end_headers()
        self.wfile.write(body)


if __name__ == "__main__":
    HTTPServer(("0.0.0.0", 9095), Handler).serve_forever()
