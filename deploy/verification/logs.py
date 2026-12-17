"""临时 Compose 项目内验证白名单采集与双向数据源跳转，结束后只移除该项目。"""
import json
import os
import secrets
import subprocess
import uuid
from pathlib import Path
from tempfile import TemporaryDirectory

ROOT = Path(__file__).resolve().parents[2]
PROBE = r"""
import base64, json, re, sys, time, urllib.request, urllib.parse
password, trace = sys.stdin.read().splitlines()
auth = base64.b64encode(("admin:" + password).encode()).decode()

def call(url, payload=None):
    raw = json.dumps(payload).encode() if payload else None
    headers = {"Content-Type":"application/json"}
    if url.startswith("http://grafana:"):
        headers["Authorization"] = "Basic " + auth
    with urllib.request.urlopen(urllib.request.Request(url, raw, headers), timeout=5) as r:
        return json.loads(r.read())

def wait(label, query):
    deadline = time.monotonic() + 150
    last = None
    while time.monotonic() < deadline:
        try:
            result = query()
            if result:
                return result
        except (OSError, ValueError) as e:
            last = str(e)
        time.sleep(2)
    raise RuntimeError(f"{label} timed out {last}")

api = "http://grafana:3000/api/datasources/"
loki = wait("Loki provisioning", lambda: call(api + "uid/Loki"))
tempo = wait("Tempo provisioning", lambda: call(api + "uid/Tempo"))
link = loki["jsonData"]["derivedFields"][0]
reverse = tempo["jsonData"]["tracesToLogsV2"]
assert link["datasourceUid"] == "Tempo" and link["url"] == "${__value.raw}"
assert reverse["datasourceUid"] == "Loki" and reverse["customQuery"]
now = time.time_ns()
span = dict(traceId=trace, spanId="1234567890abcdef", name="contract-test", kind=2,
            startTimeUnixNano=str(now-1000000), endTimeUnixNano=str(now))
body = dict(resourceSpans=[dict(resource=dict(attributes=[dict(key="service.name",value=dict(stringValue="fixture"))]),
                                scopeSpans=[dict(scope=dict(name="probe"),spans=[span])])])
call("http://tempo:4318/v1/traces", body)

def logs(expr):
    url = api + "proxy/uid/Loki/loki/api/v1/query_range?" + urllib.parse.urlencode({"query":expr})
    return call(url)["data"]["result"]

rows = wait("Alloy ingestion", lambda: logs('{job="eagle"}'))
lines = [v[1] for row in rows for v in row["values"]]
assert lines == ["level=INFO trace_id=" + trace], "原文或非法字段穿过白名单"
assert all(marker not in json.dumps(rows) for marker in (
    "fixture-secret", "filename", "quarantine-marker", "privacy-check@example.invalid", "13988372961"))
target = re.search(link["matcherRegex"], lines[0]).group(1)
data = wait("Tempo trace", lambda: call(api + "proxy/uid/Tempo/api/traces/" + target))
assert "contract-test" in json.dumps(data)
assert logs(reverse["query"].replace("${__span.traceId}", target)) == rows
print("Grafana → Loki → Tempo → Loki OK, valid=1 rejected=3")
"""


def main():
    with TemporaryDirectory() as tmp:
        project = "p2" + uuid.uuid4().hex[:12]
        trace = uuid.uuid4().hex
        password = secrets.token_hex(20)
        env = dict(os.environ, EAGLE_ECS_DIR=tmp, EAGLE_LOGS_UI_PORT="0", EAGLE_LOGS_OTLP_PORT="0",
                   GRAFANA_ADMIN_PASSWORD=password)
        sample = Path(tmp) / "fixture-secret.json"
        sample.write_text("\n".join([json.dumps({"trace.id": trace, "log.level": "INFO",
                                                  "message": "privacy-check@example.invalid 13988372961",
                                                  "error.stack_trace": "quarantine-marker",
                                                  "authorization": "fixture-secret"}),
                                     json.dumps({"traceId": "fixture-secret", "level": "WARN"}),
                                     json.dumps({"traceId": trace, "level": "fixture-secret"}),
                                     "fixture-secret"]) + "\n")
        compose = ["docker","compose","--env-file",os.devnull,"-f",str(ROOT/"eagle-services/docker-compose.logs.yml"),
                   "-p",project,"--profile","logs"]

        def run(*args):
            return subprocess.run(compose + list(args), env=env, capture_output=True, text=True,
                                  timeout=180, check=True).stdout.strip()

        try:
            run("config","-q")
            run("up","-d","--pull","never")
            for service in ("alloy", "loki", "tempo", "grafana"):
                if service not in run("ps", "--services", "--status", "running").splitlines():
                    raise subprocess.CalledProcessError(1, service)
            subprocess.run(["docker","run","--rm","-i","--network",project+"_default","python:3.12.12-slim-bookworm",
                            "python","-c",PROBE], input=password+"\n"+trace, text=True,
                           timeout=505, check=True)
        except subprocess.CalledProcessError as ex:
            if ex.stderr:
                print(ex.stderr[-1000:].replace(password, "[redacted]"))
            print(run("ps","-a","--format","{{.Service}} {{.State}}"))
            for service in ("alloy", "loki", "tempo", "grafana"):
                print(run("logs","--tail=4",service)[-600:].replace(password, "[redacted]"))
            raise SystemExit(1) from None
        finally:
            run("down","--volumes","--timeout","10")
        assert not run("ps","-aq")
        print("isolated logs stack stopped")


if __name__ == "__main__":
    main()
