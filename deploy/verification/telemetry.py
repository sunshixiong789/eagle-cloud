"""两个合成副本、真实 Prometheus/Alertmanager 和隔离网络内的回执服务。"""
from contextlib import ExitStack
from pathlib import Path
from tempfile import TemporaryDirectory
import json
import time
import uuid

from recovery import ROOT, docker, check

PROM = "prom/prometheus:v3.15.0"
ALERTS = "prom/alertmanager:v0.34.1"
PYTHON = "python:3.12.12-bookworm"
SERVER = """
from http.server import HTTPServer,BaseHTTPRequestHandler
import json
fast = total = 0
delayed = True
class Receiver(BaseHTTPRequestHandler):
    def log_message(self,*args): pass
    def do_GET(self):
        global fast,total,delayed
        if self.path == '/recover':
            delayed = False
        total += 1
        fast += int(not delayed)
        self.send_response(200)
        self.send_header("Content-Type","text/plain; version=0.0.4")
        self.end_headers()
        self.wfile.write((f'http_server_requests_seconds_bucket{{le="0.5"}} {fast}\\n'
                          f'http_server_requests_seconds_bucket{{le="2"}} {total}\\n'
                          f'http_server_requests_seconds_bucket{{le="+Inf"}} {total}\\n').encode())
    def do_POST(self):
        body=json.loads(self.rfile.read(int(self.headers['Content-Length'])))
        for alert in body['alerts']:
            labels=alert['labels']
            print(labels['alertname'],labels.get('instance',labels.get('service')),alert['status'],flush=True)
        self.send_response(200)
        self.end_headers()
HTTPServer(('0.0.0.0',8080),Receiver).serve_forever()
"""


def wait(fn, limit):
    deadline = time.monotonic() + limit
    while time.monotonic() < deadline:
        try:
            if fn():
                return
        except RuntimeError:
            pass
        time.sleep(1)
    raise TimeoutError("采集或通知未在时限内到达")


def main():
    folder = ROOT / "eagle-services/observability/prometheus"
    with TemporaryDirectory() as tmp, ExitStack() as stack:
        network = "eagle-p1-" + uuid.uuid4().hex[:12]
        docker("network", "create", "--internal", network)
        stack.callback(docker, "network", "rm", network)

        def start(name, image, *args, files=None):
            cid = docker("create", "--network", network, "--network-alias", name,
                         image, *args).decode().strip()
            stack.callback(docker, "rm", "-f", "-v", cid)
            for path, contents in (files or {}).items():
                source = Path(tmp) / Path(path).name
                source.write_text(contents)
                source.chmod(0o644)
                docker("cp", str(source), cid + ":" + path)
            docker("start", cid)
            return cid

        sink = start("sink", PYTHON, "python", "-u", "-c", SERVER)
        start("primary", PYTHON, "python", "-u", "-c", SERVER)
        other = start("secondary", PYTHON, "python", "-u", "-c", SERVER)
        start("alertmanager", ALERTS, "--config.file=/tmp/manager.yml", "--cluster.listen-address=", files={
            "/tmp/manager.yml": """route:
  group_by: [alertname,instance]
  group_wait: 1s
  group_interval: 1s
  repeat_interval: 5m
  receiver: isolated
receivers:
- name: isolated
  webhook_configs:
  - url: http://sink:8080/hook
    send_resolved: true
"""})
        config = (folder / "prometheus.yml").read_text().replace("/etc/prometheus/", "/tmp/")
        config = config.replace("targets/*.json", "targets.json").replace("15s","2s")
        config = config.replace("  scrape_interval: 2s", "  scrape_interval: 2s\n  scrape_timeout: 1s")
        config = config.replace("receivers/*.json", "receivers.json")
        specs = [{"targets":["primary:8080","secondary:8080"],
                  "labels":{"job":"eagle-monolith","service":"monolith"}}]
        start("prom", PROM, "--config.file=/tmp/prom.yml", files={
            "/tmp/receivers.json": json.dumps([{"targets":["alertmanager:9093"]}]),
            "/tmp/prom.yml": config, "/tmp/targets.json":json.dumps(specs),
            "/tmp/alerts.yml": (folder / "alerts.yml").read_text().replace("[5m]", "[20s]"),
            "/tmp/eagle-outbox.rules.yml": (ROOT/"config/prometheus/eagle-outbox.rules.yml").read_text()})

        def healthy():
            code = ("import urllib.request as u,json;print(json.load(u.urlopen("
                    "'http://prom:9090/api/v1/query?query=sum(up%7Bjob%3D%22eagle-monolith%22%7D)',timeout=2))"
                    "['data']['result'][0]['value'][1])")
            return docker("exec", sink, "python", "-c", code).strip() == b"2"

        wait(healthy, 60)
        docker("stop", "-t", "1", other)
        started = time.monotonic()
        wait(lambda: b"EagleServiceDown secondary:8080 firing" in docker("logs", sink), 140)
        fired = time.monotonic()
        docker("start", other)
        wait(healthy, 35)
        wait(lambda: b"EagleServiceDown secondary:8080 resolved" in docker("logs", sink), 60)
        resolved = time.monotonic()
        wait(lambda: b"EagleHighP99Latency monolith firing" in docker("logs", sink), 200)
        slow = time.monotonic()
        for node in ("primary", "secondary"):
            docker("exec", sink, "python", "-c", "import urllib.request as u;u.urlopen('http://" +
                   node + ":8080/recover', timeout=2).read()")
        wait(lambda: b"EagleHighP99Latency monolith resolved" in docker("logs", sink), 65)
        lines = docker("logs", sink).decode().splitlines()
        check(lines == ["EagleServiceDown secondary:8080 firing", "EagleServiceDown secondary:8080 resolved",
                        "EagleHighP99Latency monolith firing", "EagleHighP99Latency monolith resolved"],
              "告警重复、乱序或误报")
        print(json.dumps(dict(targets=2, receipts=lines, firing_seconds=round(fired-started,2),
                              resolved_seconds=round(resolved-fired,2), latency_fired_seconds=round(slow-started,2),
                              latency_resolved_seconds=round(time.monotonic()-slow,2))))



if __name__ == "__main__":
    main()
