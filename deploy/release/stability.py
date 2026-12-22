"""在独占的本机 Docker 执行器上一次构建，按同一摘要串行复验三批。只使用回环仓库，不推广。"""
import argparse
import json
import os
from pathlib import Path
import platform
import re
import shutil
import subprocess
import threading
import time
import uuid

if __package__:
    from . import candidate as gate
else:
    import candidate as gate


def resources():
    info = gate.read("docker", "info", "--format", "{{.NCPU}} {{.MemTotal}}").split()
    disk = shutil.disk_usage(".")
    return dict(dockerCPU=int(info[0]), dockerMemory=int(info[1]), diskBytes=disk.total,
                hostCPU=os.cpu_count(), hostMemory=os.sysconf("SC_PHYS_PAGES") * os.sysconf("SC_PAGE_SIZE")
                if platform.system() == "Linux" else int(gate.read("sysctl", "-n", "hw.memsize")))


def memory():
    if platform.system() == "Darwin":
        text = gate.read("vm_stat")
        return {key: int(re.search(key + r":\s+(\d+)", text)[1])
                for key in ("Pageins", "Pageouts", "Swapins", "Swapouts")}
    return {key: int(value) for key, value in (line.split() for line in Path("/proc/vmstat").read_text().splitlines())
            if key in ("pswpin", "pswpout", "pgpgin", "pgpgout")}


def record(path, fields):
    with path.open("a") as output:
        print(json.dumps(dict(at=int(time.time()), **fields), ensure_ascii=False), file=output, flush=True)


def sample(path, stop):
    while not stop.is_set():
        try:
            record(path, dict(diskFree=shutil.disk_usage(".").free, load=os.getloadavg(), paging=memory()))
        except (OSError, ValueError, subprocess.SubprocessError, TypeError) as error:
            record(path, dict(error=type(error).__name__))
            return
        stop.wait(3)


def task_run(folder, command, env, task):
    start = time.monotonic()
    timeline = folder / "timeline.jsonl"
    record(timeline, dict(task=task, stage="start"))
    trace = folder / (task + ".log")
    passed = 0
    missing = set()
    if task != "failureSmokeTest":
        missing.update({"ready", "jvm", "request", "switch=A,B,A", "audited=logout", "audited=force"})
    if task == "smokeTest":
        missing.add("registered")
    with trace.open("w") as raw, subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                                 env=env, text=True, errors="replace") as child:
        try:
            for line in child.stdout:
                raw.write(line)
                raw.flush()
                event = line.strip()
                if event.startswith(("V07 ", "V03 switch=", "V05 audited=")):
                    record(timeline, dict(task=task, event=event))
                    fields = event.split()
                    if fields[0] != "V07":
                        missing.discard(fields[1])
                        continue
                    if len(fields) < 3:
                        continue
                    missing.discard(fields[2])
                    if fields[2] == "end" and " SUCCESS " in event:
                        passed += 1
        except BaseException:
            child.terminate()
            raise
    elapsed = round(time.monotonic() - start, 3)
    record(timeline, dict(task=task, status=child.returncode, stage="finished", seconds=elapsed, passed=passed))
    gate.require(child.returncode == 0 and passed == sum(gate.SUITES[task].values()),
                 f"{task} 失败或缺少完成记录，查看 {trace}")
    gate.require(not missing, f"{task} 缺少验证记录 {sorted(missing)}")
    return elapsed


def clean(sha):
    gate.require(gate.read("git", "rev-parse", "HEAD") == sha and not gate.read("git", "status", "--porcelain"),
                 "提交或工作区不符")


def require_idle():
    states = gate.read("docker", "ps", "--format", "{{.State}}").splitlines()
    gate.require(all(state == "paused" for state in states), "执行器已有其他活动容器，不能独占复验")


def run(version, port):
    gate.require(1024 <= port <= 65535, "请使用本机非特权端口")
    gate.require(not os.getenv("DOCKER_HOST") and gate.read(
        "docker", "context", "inspect", "--format", "{{.Endpoints.docker.Host}}").startswith("unix://"),
        "只允许本机 Docker")
    require_idle()
    sha = gate.read("git", "rev-parse", "HEAD")
    clean(sha)
    batch = uuid.uuid4().hex
    root = Path("build/stability") / batch
    root.mkdir(parents=True, mode=0o700)
    print("V07", root, flush=True)
    limits = resources()
    gate.require(bool(memory()), "无法采集换页信息")
    record(root / "execution.jsonl", dict(sha=sha, version=version, resources=limits))
    gradle = ["./gradlew", "--offline", "--console=plain", "--no-parallel", "--max-workers=2",
              "-PeagleVersion=" + version]
    if os.getenv("EAGLE_SMOKE_MINIO_IMAGE"):
        gradle.append("-PeagleSmokeMinioImage=" + os.environ["EAGLE_SMOKE_MINIO_IMAGE"])
    gate.run(*gradle, "stageBootJar", ":eagle-services:eagle-smoke-test:check")
    require_idle()
    registry = "127.0.0.1:" + str(port)
    cid = gate.read("docker", "run", "--rm", "-d", "--network", "host",
                    "-e", "REGISTRY_HTTP_ADDR=" + registry, "registry:2")
    try:
        images = {name: gate.build_image(name, registry + "/eagle-" + name + "-service", version, sha, batch)
                  for name in gate.PORTS}
        record(root / "execution.jsonl", dict(images=images))
        for phase in ("cold", "warm1", "warm2"):
            clean(sha)
            gate.require(resources() == limits, "复验资源发生变化")
            nonce = uuid.uuid4().hex
            folder = root / phase
            folder.mkdir()
            gate.OUTPUT = folder
            manifest = dict(sha=sha, version=version, build="local", run=nonce, started=int(time.time()),
                            migrations=gate.migrations(), images=images)
            gate.write("manifest.json", manifest)
            env = dict(os.environ, EAGLE_CANDIDATE_RUN=nonce, EAGLE_STABILITY_RUN=nonce,
                       EAGLE_CANDIDATE_SHA=sha, EAGLE_RELIABILITY="false")
            for name, image in images.items():
                env["EAGLE_IMAGE_" + name.upper()] = image["ref"]
                env["EAGLE_ID_" + name.upper()] = image["id"]
            reports = {}
            stop = threading.Event()
            sampler = threading.Thread(target=sample, args=(folder / "resources.jsonl", stop), daemon=True)
            sampler.start()
            try:
                for task in gate.SUITES:
                    print(phase, task, flush=True)
                    command = gradle + [":eagle-services:eagle-smoke-test:" + task]
                    task_run(folder, command, env, task)
                    reports[task] = gate.report(task, gate.RESULTS / task, manifest)
                    gate.write(task + ".json", reports[task])
            finally:
                stop.set()
                sampler.join()
            gate.require(resources() == limits, "执行期间资源发生变化")
            samples = [json.loads(row) for row in (folder / "resources.jsonl").read_text().splitlines()]
            gate.require(samples and all("paging" in row for row in samples), "缺少资源采样")
            for image in images.values():
                gate.require(gate.check_image(image["ref"], sha, version) == image["id"], "镜像发生变化")
            clean(sha)
            gate.finish(manifest, reports, False)
            record(root / "execution.jsonl", dict(phase=phase, run=nonce, verified=True))
    finally:
        gate.run("docker", "stop", cid)


if __name__ == "__main__":
    cli = argparse.ArgumentParser()
    cli.add_argument("version", type=gate.validate_version)
    cli.add_argument("--port", type=int, default=55473)
    args = cli.parse_args()
    run(args.version, args.port)
