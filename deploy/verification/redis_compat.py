"""检查实际 Redis 依赖和受限 API，按需用两个可信的单体包对同一临时 Redis 做交替读写。"""
import argparse
import hashlib
from io import BytesIO
from pathlib import Path
import re
import subprocess
import tempfile
import time
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[2]
SERVICES = ("auth", "system", "gateway", "monolith")
DATA = "spring-data-redis-4.2.0.jar"
ADAPTER = "redisson-spring-data-41-4.8.0.jar"
REDIS = "redis:8.6.1-alpine"


def staged(name):
    return ROOT / "eagle-services" / f"eagle-{name}-service" / "build/docker/application.jar"


def check_classes(archive, prefix=""):
    # 常量池也包含方法引用和 lambda 的方法名，避免只检查 Java 源码的直接调用语法。
    for entry in archive.namelist():
        if entry.startswith(prefix) and entry.endswith(".class") and b"jsonCommands" in archive.read(entry):
            raise ValueError(f"{entry} 使用未适配的 jsonCommands")


def verify_jar(path, service):
    with ZipFile(path) as jar:
        libs = [p for p in jar.namelist() if p.startswith("BOOT-INF/lib/") and p.endswith(".jar")]
        actual = sorted(Path(p).name for p in libs
                        if re.match(r"(spring-data-redis-|redisson-spring-data-|redisson-\d)", Path(p).name))
        approved = [DATA] if service == "gateway" else sorted([DATA, ADAPTER, "redisson-4.8.0.jar"])
        if actual != approved:
            raise ValueError(f"{service} Redis 依赖未通过适配审核 {actual}")
        check_classes(jar, "BOOT-INF/classes/")
        for lib in libs:
            if Path(lib).name.startswith("eagle-"):
                with ZipFile(BytesIO(jar.read(lib))) as nested:
                    check_classes(nested)
    return actual


def run(*command):
    return subprocess.check_output(command, text=True, timeout=60).strip()


def compile_probe(jar, directory):
    with ZipFile(jar) as archive:
        for name in archive.namelist():
            if name == "BOOT-INF/classes/application.yml" or (
                    name.startswith(("BOOT-INF/lib/", "BOOT-INF/classes/")) and name.endswith((".class", ".jar"))):
                archive.extract(name, directory)
    cp = f"{directory}/BOOT-INF/classes:{directory}/BOOT-INF/lib/*"
    run("javac", "-proc:none", "-cp", cp, "-d", str(directory),
        str(Path(__file__).with_name("RedisCompatibilityProbe.java")))
    return f"{directory}:{cp}"


def wait_for(worker, status, state):
    deadline = time.monotonic() + 45
    while time.monotonic() < deadline:
        if worker.poll() is not None:
            raise RuntimeError(f"Redis 探针在 {state} 前退出")
        if status.exists() and status.read_text() == state:
            return
        time.sleep(.025)
    raise TimeoutError(f"Redis 探针超时 {state}")


def exercise(previous, candidate, mode):
    digests = []
    for jar in (previous, candidate):
        with jar.open("rb") as src:
            digests.append(hashlib.file_digest(src, "sha256").hexdigest())
    if digests[0] == digests[1]:
        raise ValueError("禁止用同一制品证明滚动兼容")
    # 隔离环境只允许本地 Docker，拒绝采用远端上下文或隐式切换引擎。
    context = run("docker", "context", "show")
    docker = ("docker", "--context", context)
    endpoint = run(*docker, "context", "inspect", context, "--format", "{{.Endpoints.docker.Host}}")
    if not endpoint.startswith("unix://"):
        raise ValueError("仅允许本机 Unix socket")
    with tempfile.TemporaryDirectory() as tmp:
        paths = [Path(tmp) / side for side in ("previous", "candidate")]
        classes = [compile_probe(j, p) for j, p in zip((previous, candidate), paths)]
        cid = run(*docker, "run", "--pull=never", "--rm", "-d", "-p", "127.0.0.1::6379", REDIS)
        workers = []
        try:
            port = run(*docker, "port", cid, "6379/tcp").split(":")[-1]
            for path, cp in zip(paths, classes):
                status = path / "status"
                worker = subprocess.Popen(["java", "-Xmx256m", "-XX:ActiveProcessorCount=2", "-cp", cp,
                                           "RedisCompatibilityProbe", port, str(status), mode],
                                          stdin=subprocess.PIPE, stdout=subprocess.DEVNULL, text=True)
                workers.append((worker, status))
                wait_for(worker, status, "ready")
            for step in range(4):
                worker, status = workers[step % 2]
                worker.stdin.write(f"{step}\n")
                worker.stdin.flush()
                wait_for(worker, status, str(step))
            print(f"{mode} previous={digests[0]} candidate={digests[1]} exchanges=4")
        finally:
            for worker, _ in workers:
                worker.stdin.close()
                try:
                    worker.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    worker.kill()
                    worker.wait()
            run(*docker, "stop", "-t", "1", cid)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--previous", type=Path, help="受信任的上版单体可执行包")
    parser.add_argument("--candidate", type=Path, default=staged("monolith"))
    parser.add_argument("--mode", choices=("rolling", "drained"), default="rolling")
    args = parser.parse_args()
    for service in SERVICES:
        print(service, verify_jar(args.candidate if service == "monolith" else staged(service), service))
    if args.previous:
        exercise(args.previous, args.candidate, args.mode)
    elif args.mode == "drained":
        parser.error("停写切换必须指定 --previous")


if __name__ == "__main__":
    main()
