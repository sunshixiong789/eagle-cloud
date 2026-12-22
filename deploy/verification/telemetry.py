"""两个合成副本、真实 Prometheus/Alertmanager 和隔离网络内的回执服务。"""
from contextlib import ExitStack
from pathlib import Path
from tempfile import TemporaryDirectory
import json
import sys
import time
import uuid

from recovery import ROOT, docker, check

PROM = "prom/prometheus:v3.15.0"
ALERTS = "prom/alertmanager:v0.34.1"
PYTHON = "python:3.12.12-slim-bookworm"
DEFAULT_MANAGER = """route:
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
"""
SERVER = """
from http.server import ThreadingHTTPServer as HTTPServer,BaseHTTPRequestHandler
import time
import json
fast = total = 0
delayed = True
ready = True
sampling = True
backlog = 0
attempts = 0
outbox = 'healthy'
class Receiver(BaseHTTPRequestHandler):
    def log_message(self,*args): pass
    def do_GET(self):
        global fast,total,delayed,ready,backlog,sampling,outbox
        if self.path in ('/nan','/missing','/healthy','/delayed'):
            outbox = self.path[1:]
        if self.path in ('/stall','/resume'):
            sampling = self.path == '/resume'
        if self.path == '/clear':
            backlog = 0
        if self.path in ('/disable', '/enable', '/actuator/health/readiness', '/oauth2/jwks'):
            if self.path in ('/disable','/enable'):
                ready = self.path == '/enable'
            self.send_response(200 if ready or self.path == '/disable' else 503)
            self.end_headers()
            self.wfile.write(b'{"keys":[{}]}' if self.path == '/oauth2/jwks' else b'{"status":"UP"}')
            return
        if self.path == '/recover':
            delayed = False
        total += 1
        fast += int(not delayed)
        self.send_response(200)
        self.send_header("Content-Type","text/plain; version=0.0.4")
        self.end_headers()
        if outbox != 'missing':
            oldest = 'NaN' if outbox == 'nan' else 405 if outbox == 'delayed' else 0
            failed = 'NaN' if outbox == 'nan' else int(outbox == 'delayed')
            self.wfile.write((f'eagle_outbox_last_success_seconds {int(time.time())}\\n'
                              f'eagle_outbox_oldest_pending_seconds {oldest}\\n'
                              f'outbox_records{{outbox_record_status="failed"}} {failed}\\n').encode())
        self.wfile.write((f'eagle_file_recovery_exhausted {backlog}\\n'
                          f'eagle_file_recovery_last_success_seconds {int(time.time()) if sampling else 0}\\n'
                          f'eagle_file_recovery_oldest_seconds {backlog*123}\\n'
                          f'http_server_requests_seconds_bucket{{le="0.5"}} {fast}\\n'
                          f'http_server_requests_seconds_bucket{{le="2"}} {total}\\n'
                          f'http_server_requests_seconds_bucket{{le="+Inf"}} {total}\\n').encode())
    def do_POST(self):
        body=json.loads(self.rfile.read(int(self.headers['Content-Length'])))
        for alert in body['alerts']:
            labels=alert['labels']
            if labels['alertname'].startswith('EagleOutbox'):
                print(labels['alertname'],labels.get('installation'),labels.get('service'),alert['status'],flush=True)
                continue
            if labels['alertname']=='EagleFileRecoverySamplingStale':
                print('sampling 200',alert['status'],flush=True)
                continue
            if labels['alertname']=='EagleFileRecoveryExhausted':
                global attempts
                attempts+=1
                if set(labels) != {'alertname','service','severity'} or set(alert['annotations']) != {'summary','description'}:
                    print('unexpected notification fields',flush=True)
                if attempts==1:
                    print('recovery 503',flush=True)
                    self.send_response(503)
                    self.end_headers()
                    return
                if attempts==2:
                    print('recovery timeout',flush=True)
                    time.sleep(5)
                    return
                print('recovery 200',alert['status'],flush=True)
                continue
            if labels['alertname'] in ('EagleServiceDown','EagleHighP99Latency'):
                print(labels['alertname'],labels.get('instance',labels.get('service')),alert['status'],flush=True)
            else:
                print(labels['alertname'],labels['severity'],alert['status'],flush=True)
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


def verify_availability(profile, prom, sink, specs, folder, exporter, deployed):
    expected = len(specs[0]["targets"])
    timings = {}

    def query(expr):
        code = ("import urllib.request as u,urllib.parse as p,json;data=json.load(u.urlopen("
                "'http://prom:9090/api/v1/query?query='+p.quote(" + repr(expr) + "),timeout=3))"
                "['data']['result'];print(data[0]['value'][1] if data else 'none')")
        return docker("exec", sink, "python", "-c", code).decode().strip()

    def toggle(host, ready):
        path = "/enable" if ready else "/disable"
        docker("exec", sink, "python", "-c", "import urllib.request as u;u.urlopen('http://" +
               host + ":8080" + path + "', timeout=2).read()")

    def inventory(targets):
        path = folder / "updated.json"
        path.write_text(json.dumps(targets))
        path.chmod(0o644)
        docker("cp", str(path), prom + ":/tmp/targets.json")

    def receipts():
        return docker("logs", sink).decode().splitlines()

    def received(name, severity, state, since):
        label = f"Eagle{name} {severity} {state}"
        wait(lambda: label in receipts(), 60)
        timings[name + "_" + state] = round(time.monotonic() - since, 2)

    service = specs[0]["labels"]["service"]
    up = 'sum(up{service="' + service + '"})'
    ready = 'eagle_ready_replicas{service="' + service + '"}'
    wait(lambda: query(up) == query(ready) == str(expected)
         and query("eagle_entry_success") == "1", 90)
    events = [("ReadyUnavailable", "critical"), ("EntryUnavailable", "critical"), ("TargetsMissing", "critical")]
    if expected == 2:
        events.append(("ReadyDegraded", "warning"))
        start = time.monotonic()
        toggle("secondary", False)
        received("ReadyDegraded", "warning", "firing", start)
        check(query(up) == "2" and query(ready) == "1", "管理口或降级状态不符")
    outage = time.monotonic()
    toggle("primary", False)
    received("ReadyUnavailable", "critical", "firing", outage)
    if expected == 2:
        received("ReadyDegraded", "warning", "resolved", outage)
    check(query(up) == str(expected) and query(ready) == "0", "管理可采但零就绪未复现")
    for group in specs[1:]:
        other = group["labels"]["service"]
        check(query('eagle_ready_replicas{service="' + other + '"}') == str(len(group["targets"])),
              "单组失联污染了其他组")
    time.sleep(6)
    toggle("primary", True)
    recovered = time.monotonic()
    if expected == 2:
        toggle("secondary", True)
    received("ReadyUnavailable", "critical", "resolved", recovered)
    wait(lambda: query(ready) == str(expected), 30)
    start = time.monotonic()
    start_entry = start
    toggle("entry", False)
    received("EntryUnavailable", "critical", "firing", start)
    check(query(ready) == str(expected), "入口故障误改管理口状态")
    toggle("entry", True)
    restored = time.monotonic()
    received("EntryUnavailable", "critical", "resolved", restored)
    start = time.monotonic()
    inventory(specs[1:])
    received("TargetsMissing", "critical", "firing", start)
    check(query(up) == "none", "抓取目标仍在")
    inventory(specs)
    back = time.monotonic()
    received("TargetsMissing", "critical", "resolved", back)
    wait(lambda: query(up) == str(expected), 30)
    if profile == "services":
        # 保持所有应用与抓取正常，只让部署记录漏掉一个实例。
        events.append(("AvailabilityProbeDown", "critical"))
        for rows, state in ((deployed[:-1], "firing"), (deployed, "resolved")):
            snapshot = folder / "inventory-update.json"
            snapshot.write_text(json.dumps(rows))
            snapshot.chmod(0o644)
            start = time.monotonic()
            docker("cp", str(snapshot), exporter + ":/tmp/deployed.json")
            received("AvailabilityProbeDown", "critical", state, start)
            check(query(up) == str(expected), "部署记录误改实际采集")
            check(query(ready) == ("none" if state == "firing" else str(expected)), "清单错误未阻断就绪输出")
    lines = receipts()
    check(sorted(lines) == sorted(f"Eagle{kind} {level} {state}" for kind, level in events
                                  for state in ("firing", "resolved")), f"漏报、重复或误报 {lines}")
    print(json.dumps(dict(profile=profile, management_up=expected, timings=timings, receipts=lines,
                          zero_ready_seconds=round(recovered-outage, 2), entry_down_seconds=round(restored-start_entry, 2))),
          flush=True)


def main(profile=None):
    folder = ROOT / "eagle-services/observability/prometheus"
    with TemporaryDirectory() as tmp, ExitStack() as stack:
        network = "eagle-p1-" + uuid.uuid4().hex[:12]
        docker("network", "create", "--internal", network)
        stack.callback(docker, "network", "rm", network)

        instances = {}

        def start(name, image, *args, files=None):
            cid = docker("create", "--network", network, "--network-alias", name,
                         image, *args).decode().strip()
            stack.callback(docker, "rm", "-f", "-v", cid)
            for path, contents in (files or {}).items():
                source = Path(tmp) / Path(path).name
                source.write_text(contents)
                source.chmod(0o644)
                if path.startswith("/tmp/targets/"):
                    dest = Path(tmp) / "targets"
                    dest.mkdir()
                    source.rename(dest / source.name)
                    docker("cp", str(dest), cid + ":/tmp/")
                else:
                    docker("cp", str(source), cid + ":" + path)
            docker("start", cid)
            instances[name] = cid
            return cid

        server = SERVER.replace("delayed = True", "delayed = False") if profile else SERVER
        if profile == "files":
            server = server.replace("backlog = 0\nattempts", "backlog = 1\nattempts")
        if profile == "outbox":
            server = server.replace("outbox = 'healthy'", "outbox = 'delayed'")
        sink = start("sink", PYTHON, "python", "-u", "-c", server)
        first = start("primary", PYTHON, "python", "-u", "-c", server)
        other = start("secondary", PYTHON, "python", "-u", "-c", server)
        start("entry", PYTHON, "python", "-u", "-c", server)
        nodes = ["primary:8080"] if profile == "lite" else ["primary:8080", "secondary:8080"]
        groups = {"system" if profile == "services" else "monolith": nodes}
        if profile == "services":
            for name in ("auth", "gateway-server"):
                groups[name] = []
                for suffix in ("-a", "-b"):
                    start(name + suffix, PYTHON, "python", "-u", "-c", server)
                    groups[name].append(name + suffix + ":8080")
        inventory = {"profile": "ha" if profile in ("files", "outbox") else profile or "ha", "entry": "http://entry:8080",
                     "management": {name: ["http://" + node for node in addresses]
                                    for name, addresses in groups.items()}}
        # 取实际容器的网络别名与发布时记录的服务、实例名比对。注册地址不用探针自行推断。
        deployed = []
        observed = set()
        for name, addresses in groups.items():
            for target in addresses:
                alias = target.split(":")[0]
                node = instances[alias]
                details = json.loads(docker("inspect", node))[0]
                aliases = details["NetworkSettings"]["Networks"][network]["Aliases"]
                check(alias in aliases and details["State"]["Running"], "缺少在役副本别名")
                check(details["Id"] not in observed, "同一容器重复计入")
                observed.add(details["Id"])
                deployed.append(dict(service=name, instance=alias + ":8080", url="http://" + alias + ":8080"))
        specs = [{"targets": addresses, "labels": {"job": "eagle-" + name.split("-")[0], "service": name}}
                 for name, addresses in groups.items()]
        if profile == "outbox":
            specs[0]["labels"]["installation"] = "fixture"
        exporter = start("availability", PYTHON, "python", "-B", "/tmp/availability.py", files={
            "/tmp/deployed.json": json.dumps(deployed),
            "/tmp/targets/services.json": json.dumps(specs),
            "/tmp/availability.py": (folder / "availability.py").read_text(),
            "/tmp/availability.json": json.dumps(inventory)})
        manager = {"/tmp/manager.yml": DEFAULT_MANAGER}
        if profile == "files":
            config = (folder / "file-recovery.alertmanager.yml").read_text()
            manager = {"/tmp/manager.yml": config.replace("group_wait: 10s", "group_wait: 1s")
                       .replace("group_interval: 30s", "group_interval: 3s").replace("timeout: 5s", "timeout: 1s")
                       .replace("/run/secrets/file-recovery-url", "/tmp/file-recovery-url"),
                       "/tmp/file-recovery-url": "http://sink:8080/hook"}
        start("alertmanager", ALERTS, "--config.file=/tmp/manager.yml", "--cluster.listen-address=", files=manager)
        config = (folder / "prometheus.yml").read_text().replace("/etc/prometheus/", "/tmp/")
        config = config.replace("targets/*.json", "targets.json").replace("15s","2s")
        config = config.replace("  scrape_interval: 2s", "  scrape_interval: 2s\n  scrape_timeout: 1s")
        config = config.replace("receivers/*.json", "receivers.json")
        rules = (folder / "alerts.yml").read_text().replace("[5m]", "[20s]")
        if profile == "files":
            rules = rules.replace("keep_firing_for: 2m", "keep_firing_for: 12s")
        prom = start("prom", PROM, "--config.file=/tmp/prom.yml", files={
            "/tmp/receivers.json": json.dumps([{"targets":["alertmanager:9093"]}]),
            "/tmp/prom.yml": config, "/tmp/targets.json":json.dumps(specs),
            "/tmp/availability.rules.yml": (folder / "availability.rules.yml").read_text(),
            "/tmp/alerts.yml": rules,
            "/tmp/eagle-outbox.rules.yml": (ROOT/"config/prometheus/eagle-outbox.rules.yml").read_text()})

        if profile == "outbox":
            def notify(target, state):
                docker("exec", sink, "python", "-c", "import urllib.request as u;u.urlopen('http://"
                       + target + ":8080/" + state + "')")

            def events():
                return [line for line in docker("logs", sink).decode().splitlines() if line.startswith("EagleOutbox")]

            def received(alert, status):
                return "EagleOutbox" + alert + " fixture monolith " + status in events()

            pending = ("DeliveryDelayed", "DeliveryFailed")
            wait(lambda: all(received(key, "firing") for key in pending), 195)
            notify("primary", "nan")
            wait(lambda: received("SamplingStale", "firing"), 80)
            notify("secondary", "missing")
            time.sleep(14)
            check(not any("resolved" in event for event in events()), "全部未知时出现错误恢复通知")
            notify("secondary", "delayed")
            time.sleep(10)
            check(not any("resolved" in event for event in events()), "仍有积压却已恢复")
            notify("secondary", "healthy")
            wait(lambda: all(received(key, "resolved") for key in pending), 50)
            check(not received("SamplingStale", "resolved"), "单副本异常仍存在")
            notify("primary", "healthy")
            wait(lambda: received("SamplingStale", "resolved"), 50)
            print(json.dumps(dict(outbox=events(), allUnknownHeld=True, backlogHeld=True)))
            return

        if profile == "files":
            def receipts():
                return docker("logs", sink).decode().splitlines()
            wait(lambda: "recovery 200 firing" in receipts(), 120)
            for cid in (first, other):
                docker("restart", "-t", "1", cid)
                time.sleep(6)
            def toggle(name, action):
                docker("exec", sink, "python", "-c", "import urllib.request as u;u.urlopen('http://" +
                       name + ":8080/" + action + "')")
            toggle("primary", "stall")
            wait(lambda: "sampling 200 firing" in receipts(), 65)
            toggle("secondary", "stall")
            time.sleep(23)
            check("recovery 200 resolved" not in receipts(), "全部采样停更被误判为清零")
            toggle("secondary", "clear")
            toggle("secondary", "resume")
            wait(lambda: "recovery 200 resolved" in receipts(), 90)
            check("sampling 200 resolved" not in receipts(), "陈旧副本未恢复")
            toggle("primary", "clear")
            toggle("primary", "resume")
            wait(lambda: "sampling 200 resolved" in receipts(), 65)
            time.sleep(7)
            lines = receipts()
            check(lines == ["recovery 503", "recovery timeout", "recovery 200 firing",
                            "sampling 200 firing", "recovery 200 resolved", "sampling 200 resolved"],
                  "文件通知回执不匹配 " + str(lines))
            print(json.dumps(dict(restarted=2, receipts=lines)))
            return

        if profile:
            verify_availability(profile, prom, sink, specs, Path(tmp), exporter, deployed)
            return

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
        readiness = [line for line in lines if line.startswith("EagleReadyDegraded ")]
        check(readiness == ["EagleReadyDegraded warning firing", "EagleReadyDegraded warning resolved"],
              "副本停机时未收到降级和恢复")
        check([line for line in lines if line not in readiness] == ["EagleServiceDown secondary:8080 firing", "EagleServiceDown secondary:8080 resolved",
                        "EagleHighP99Latency monolith firing", "EagleHighP99Latency monolith resolved"],
              "告警重复、乱序或误报")
        print(json.dumps(dict(targets=2, receipts=lines, firing_seconds=round(fired-started,2),
                              resolved_seconds=round(resolved-fired,2), latency_fired_seconds=round(slow-started,2),
                              latency_resolved_seconds=round(time.monotonic()-slow,2))))



if __name__ == "__main__":
    if sys.argv[1:] == ["--outbox"]:
        main("outbox")
    elif sys.argv[1:] == ["--files"]:
        main("files")
    elif sys.argv[1:] == ["--availability"]:
        for mode in ("ha", "lite", "services"):
            main(mode)
    else:
        main()
