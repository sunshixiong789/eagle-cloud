"""一次构建四个镜像，按不可变引用验收，通过全部门禁后才允许推广。"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import uuid
from zipfile import ZipFile
import xml.etree.ElementTree as ET

PORTS = {"gateway": 8080, "auth": 9090, "system": 8082, "monolith": 8080}
MULTI = "MultiTenancySmokeTest"
SUITES = {
    "failureSmokeTest": {"RedisFailureSmokeTest": 1, "DependencyBudgetSmokeTest": 2},
    "monolithSmokeTest": {MULTI: 4},
    "monolithHaSmokeTest": {MULTI: 4},
    "smokeTest": {MULTI: 4, "ProductionSmokeTest": 16, "OutboxDatabaseSmokeTest": 2,
                  "FlywayUpgradeSmokeTest": 4, "GatewayBudgetSmokeTest": 1},
}
RESULTS = Path("eagle-services/eagle-smoke-test/build/test-results")
OUTPUT = Path("build/candidate")
DIGEST = r"sha256:[a-f0-9]{64}"


def require(valid, message):
    if not valid:
        raise ValueError(message)


def read(*args):
    return subprocess.check_output(args, text=True).strip()


def run(*args, **kwargs):
    subprocess.run(args, check=True, **kwargs)


def validate_version(version):
    require(re.fullmatch(r"(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)(?:-[A-Za-z0-9][A-Za-z0-9.-]*)?", version)
            and not version.upper().endswith("-SNAPSHOT") and len(version) <= 100, "候选版本无效")
    return version


def write(name, data):
    (OUTPUT / name).write_text(json.dumps(data, indent=2, ensure_ascii=False, sort_keys=True) + "\n")


def push(repo, tag):
    output = read("docker", "push", f"{repo}:{tag}")
    matches = re.findall(r"digest: (" + DIGEST + r")", output)
    require(len(matches) == 1, "镜像摘要无法确认")
    return repo + "@" + matches[0]


def check_image(ref, sha, version):
    run("docker", "pull", ref)
    meta = json.loads(read("docker", "image", "inspect", ref))[0]
    labels = meta["Config"]["Labels"]
    require(ref in meta["RepoDigests"] and labels["org.opencontainers.image.revision"] == sha
            and labels["org.opencontainers.image.version"] == version, f"候选身份不符 {ref}")
    return meta["Id"]


def build_image(name, repo, version, sha, nonce):
    jar = Path("eagle-services") / f"eagle-{name}-service/build/docker/application.jar"
    require(jar.is_file(), f"未生成 {jar}")
    with ZipFile(jar) as archive:
        lines = archive.read("META-INF/MANIFEST.MF").decode().replace("\r\n ", "").splitlines()
        require("Implementation-Version: " + version in lines, f"{name} 包版本不符")
        require("Implementation-Title: eagle-" + name + "-service" in lines, f"{name} 服务不符")
    tag = "candidate-" + nonce
    # 上下文只包含当前服务的可执行包，避免携带其他模块与本地配置。
    with tempfile.TemporaryDirectory() as tmp:
        shutil.copyfile(jar, Path(tmp) / "app.jar")
        shutil.copyfile("eagle-services/Dockerfile", Path(tmp) / "Dockerfile")
        run("docker", "build", "--build-arg", "JAR_FILE=app.jar", "--build-arg",
            f"SERVER_PORT={PORTS[name]}", "--label", f"org.opencontainers.image.revision={sha}",
            "--label", f"org.opencontainers.image.version={version}", "-t", f"{repo}:{tag}", tmp)
    ref = push(repo, tag)
    return {"ref": ref, "id": check_image(ref, sha, version),
            "jar_sha256": hashlib.sha256(jar.read_bytes()).hexdigest()}


def report(task, folder, manifest):
    required = SUITES[task]
    counts, images, files = {}, set(), {}
    for file in sorted(folder.glob("TEST-*.xml")):
        content = file.read_bytes()
        root = ET.fromstring(content)
        cases = root.findall("testcase")
        require(cases and int(root.attrib["tests"]) == len(cases) and
                all(root.get(k) == "0" for k in ("skipped", "errors", "failures")), "测试未全部通过")
        for case in cases:
            require(not list(case.iter("skipped")) and not list(case.iter("failure"))
                    and not list(case.iter("error")), "报告包含未通过的用例")
            name = case.attrib["classname"].split(".")[-1]
            counts.setdefault(name, set()).add(case.attrib["name"])
        files[file.name] = hashlib.sha256(content).hexdigest()
        probe = False
        launched = {}
        for line in root.itertext():
            for entry in line.splitlines():
                if entry == "EAGLE_PROBE {} {}".format(manifest["sha"], manifest["run"]):
                    probe = True
                if entry.startswith("EAGLE_CANDIDATE "):
                    _, sha, name, ref, image_id, nonce, mode = entry.split()
                    require(sha == manifest["sha"] and nonce == manifest["run"] and task == mode,
                            "验证报告属于不同提交、运行或规格")
                    image = manifest["images"][name]
                    require(ref == image["ref"] and image_id == image["id"], "运行镜像被替换")
                    images.add(name)
                    launched[name] = launched.get(name, 0) + 1
        for klass in {case.attrib["classname"].split(".")[-1] for case in cases}:
            if klass in (MULTI, "ProductionSmokeTest"):
                services = ("auth", "gateway", "system") if task == "smokeTest" else ("monolith",)
                require(all(launched.get(s, 0) >= 2 for s in services), f"{klass} 缺少双实例或重建记录")
            elif klass == "GatewayBudgetSmokeTest":
                require(launched.get("gateway", 0) >= 1, "缺少网关超时演练镜像记录")
            else:
                require(probe, f"{klass} 没有本次执行记录")
    for name, minimum in required.items():
        require(len(counts.get(name, ())) >= minimum, f"{task} 缺少完整的 {name}")
    expected = {"system", "gateway", "auth"} if task == "smokeTest" else {"monolith"}
    if task == "failureSmokeTest":
        expected = set()
    require(images == expected, f"{task} 缺镜像运行证据")
    return {"task": task, "sha": manifest["sha"], "version": manifest["version"], "run": manifest["run"],
            "images": {name: manifest["images"][name] for name in sorted(images)}, "files": files,
            "cases": {name: sorted(cases) for name, cases in counts.items()}}


def gate(manifest, reports):
    require(set(reports) == set(SUITES), "缺少部署规格报告")
    require(set(manifest["images"]) == set(PORTS), "候选镜像不全")
    for name, data in manifest["images"].items():
        require(re.fullmatch(r".+/eagle-" + name + r"-service@" + DIGEST, data["ref"])
                and re.fullmatch(DIGEST, data["id"]), "候选摘要无效")
    for task in SUITES:
        require(reports[task] == report(task, RESULTS / task, manifest), "报告与原始证据不一致")


def main():
    cli = argparse.ArgumentParser()
    cli.add_argument("version", type=validate_version)
    cli.add_argument("registry")
    cli.add_argument("--promote", action="store_true")
    cli.add_argument("--offline", action="store_true")
    args = cli.parse_args()
    registry = args.registry.lower()
    require(re.fullmatch(r"(127\.0\.0\.1:[0-9]+|ghcr\.io/[a-z0-9-]+)", registry), "候选仓库无效")
    sha = read("git", "rev-parse", "HEAD")
    require(not read("git", "status", "--porcelain"), "候选构建要求已提交的干净工作区")
    require(sha == os.environ.get("GITHUB_SHA", sha), "签出版本不一致")
    nonce = uuid.uuid4().hex
    gradle = ["./gradlew", "--max-workers=2", "-PeagleVersion=" + args.version]
    if os.environ.get("JAVA_HOME"):
        gradle.append("-Dorg.gradle.java.home=" + os.environ["JAVA_HOME"])
    if args.offline:
        gradle.append("--offline")
    if os.environ.get("EAGLE_SMOKE_MINIO_IMAGE"):
        gradle.append("-PeagleSmokeMinioImage=" + os.environ["EAGLE_SMOKE_MINIO_IMAGE"])
    run(*gradle, "stageBootJar", ":eagle-services:eagle-smoke-test:check")
    global OUTPUT
    OUTPUT = OUTPUT / nonce
    OUTPUT.mkdir(parents=True, exist_ok=False)
    manifest = {"version": args.version, "sha": sha, "run": nonce, "images": {},
                "build": os.environ.get("GITHUB_RUN_ID", "local"),
                "migrations": sorted(str(p) for p in Path("eagle-services").glob(
                    "*/src/main/resources/db/migration/**/*.sql"))}
    env = dict(os.environ, EAGLE_CANDIDATE_SHA=sha, EAGLE_CANDIDATE_RUN=nonce)
    for name in PORTS:
        repo = f"{registry}/eagle-{name}-service"
        image = build_image(name, repo, args.version, sha, nonce)
        manifest["images"][name] = image
        env["EAGLE_IMAGE_" + name.upper()] = image["ref"]
        env["EAGLE_ID_" + name.upper()] = image["id"]
        write("manifest.json", manifest)
    # 仅生产本次运行的报告，任何失败均退出，不能复用磁盘上已有的绿灯。
    reports = {}
    for task in SUITES:
        run(*gradle, ":eagle-services:eagle-smoke-test:" + task, env=env)
        reports[task] = report(task, RESULTS / task, manifest)
        write(task + ".json", reports[task])
    gate(manifest, reports)
    for data in manifest["images"].values():
        require(check_image(data["ref"], sha, args.version) == data["id"], "候选 ID 变更")
    require(read("git", "rev-parse", "HEAD") == sha and not read("git", "status", "--porcelain"),
            "验收期间工作区发生变更")
    if args.promote:
        for image in manifest["images"].values():
            repo = image["ref"].split("@")[0]
            run("docker", "tag", image["ref"], f"{repo}:{args.version}")
            require(push(repo, args.version) == image["ref"], "推广摘要不一致")
    write("verified.json", dict(manifest, reports=reports, promoted=args.promote))


if __name__ == "__main__":
    main()
