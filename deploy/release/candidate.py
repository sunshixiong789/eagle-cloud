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
import sys
import time
import uuid
from zipfile import ZipFile
import xml.etree.ElementTree as ET

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from release import quality
from verification import cache_evidence, dependency_evidence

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


def parse_manifest(raw):
    # JSON 默认保留最后一个同名字段，会让前面越界的耗时在验收前消失。
    def unique(pairs):
        result = dict(pairs)
        require(len(result) == len(pairs), "候选清单包含重复字段")
        return result

    return json.loads(raw, object_pairs_hook=unique)


def read(*args):
    return subprocess.check_output(args, text=True).strip()


def run(*args, **kwargs):
    subprocess.run(args, check=True, **kwargs)


def validate_version(version):
    require(re.fullmatch(r"(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)(?:-[A-Za-z0-9][A-Za-z0-9.-]*)?", version)
            and not version.upper().endswith("-SNAPSHOT") and len(version) <= 100, "候选版本无效")
    return version


def write(name, data):
    temporary = OUTPUT / (name + ".tmp")
    temporary.write_text(json.dumps(data, indent=2, ensure_ascii=False, sort_keys=True) + "\n")
    temporary.replace(OUTPUT / name)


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
        staged = Path(tmp) / "app.jar"
        shutil.copyfile(jar, staged)
        jar_hash = hashlib.sha256(staged.read_bytes()).hexdigest()
        shutil.copyfile("eagle-services/Dockerfile", Path(tmp) / "Dockerfile")
        run("docker", "build", "--build-arg", "JAR_FILE=app.jar", "--build-arg",
            f"SERVER_PORT={PORTS[name]}", "--label", f"org.opencontainers.image.revision={sha}",
            "--label", f"org.opencontainers.image.version={version}", "-t", f"{repo}:{tag}", tmp)
    ref = push(repo, tag)
    return {"ref": ref, "id": check_image(ref, sha, version),
            "jar_sha256": jar_hash}


def report(task, folder, manifest):
    required = SUITES[task]
    counts, images, files, rollback = {}, set(), {}, {}
    samples = []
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
        for line in root.findtext("system-out", "").splitlines():
            if line.startswith(cache_evidence.PREFIX):
                require(any(c.attrib["classname"].split(".")[-1] == MULTI for c in cases),
                        "缓存样本不属于多租户套件")
                samples.append(cache_evidence.parse(line))
        files[file.name] = hashlib.sha256(content).hexdigest()
        probe = False
        launched = {}
        for line in root.itertext():
            for entry in line.splitlines():
                if entry == "EAGLE_PROBE {} {}".format(manifest["sha"], manifest["run"]):
                    probe = True
                if entry.startswith("EAGLE_ROLLBACK "):
                    require("previous" in manifest, "缺少回退清单")
                    _, nonce, mode, name, ref, image_id = entry.split()
                    require(task == mode and nonce == manifest["run"] and name not in rollback,
                            "回退证据批次或规格不符")
                    rollback[name] = {"ref": ref, "id": image_id}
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
    evidence = {}
    if task != "failureSmokeTest":
        cache_evidence.verify(samples)
        evidence["cache"] = samples
    if task == "failureSmokeTest" or "previous" in manifest:
        from verification.evidence import collect
        evidence = collect(task, folder.parent)
        verify_metrics(task, evidence)
    if "previous" in manifest:
        required_previous = expected - {"gateway"}
        require(rollback == {name: manifest["previous"]["images"][name] for name in required_previous},
                "缺少实跑的回退镜像或与清单不符")
    return {"task": task, "performance": evidence, "rollback": rollback, "sha": manifest["sha"], "version": manifest["version"], "run": manifest["run"],
            "images": {name: manifest["images"][name] for name in sorted(images)}, "files": files,
            "cases": {name: sorted(cases) for name, cases in counts.items()}}


def gate(manifest, reports):
    require(set(reports) == set(SUITES), "缺少部署规格报告")
    require(set(manifest["images"]) == set(PORTS), "候选镜像不全")
    for name, data in manifest["images"].items():
        require(re.fullmatch(r".+/eagle-" + name + r"-service@" + DIGEST, data["ref"])
                and re.fullmatch(DIGEST, data["id"]), "候选摘要无效")
    verify_metrics("failureSmokeTest", reports["failureSmokeTest"]["performance"])
    for task in SUITES:
        require(reports[task] == report(task, RESULTS / task, manifest), "报告与原始证据不一致")


MAX_AGE = 24 * 3600


def verify_metrics(task, metrics):
    def single(key):
        require(len(metrics.get(key, [])) == 1, f"{task} 缺少或重复指标 {key}")
        return metrics[key][0]

    if task == "failureSmokeTest":
        dependency_evidence.verify(metrics.get("rest"))
        require(single("nested") ==
                {"outer": 8, "inner": 8, "active": 16, "max": 20, "waiting": 0, "committed": 8, "rolledBack": 8},
                "故障恢复证据不完整")
        return
    cache_evidence.verify(metrics.get("cache"))
    instances = {"monolithSmokeTest": 1, "monolithHaSmokeTest": 2, "smokeTest": 6}[task]
    pools = single("pools")
    require(pools["count"] == min(4, instances) and pools["maximum"] == 20 * pools["count"]
            and pools["dbMaximum"] - pools["maximum"] >= 20, "连接池容量不符")
    require(single("probes") == {"instances": instances, "histogram": True, "isolated": True,
                                  "ready": "200,503,200", "live": 200}, "健康探针缺少故障恢复证据")
    require(single("correlation") == {"requestToEvent": True, "eventToConsumer": True}, "请求事件关联缺失")
    for phase, count, p95, p99 in (("read", 60, 300, 800), ("write", 20, 500, 1500), ("remaining", 30, 300, 800)):
        data = single(phase)
        require(data["n"] == count and 0 <= data["p95Ms"] <= min(data["p99Ms"], p95)
                and data["p99Ms"] <= p99, f"{task} {phase} 样本或耗时不达标")
    require(single("mixed") == {"quotaRejected": 80, "success": 80, "errors": 0}, "租户混合负载不达标")
    require(single("recovery") == {"claims": 3, "published": 2, "tenants": 2}, "文件恢复证据缺失")
    require(single("rollback") == {"previousWrite": 1, "currentRead": 200}, "回退读写不达标")
    outage = single("exit")
    require(outage["confirmed"] == 20 and outage["lost"] == 0 and outage["newWrites"] == 1
            and 0 <= outage["elapsedMs"] <= 300000, "实例退出丢写或超时")
    if task == "smokeTest":
        require(all(500 <= row["status"] < 600 and row["elapsedMs"] < 5000 and
                    1 <= row["attempts"] <= (1 if row["method"] == "POST" else 3) for row in metrics["gateway"])
                and sorted(row["method"] for row in metrics["gateway"]) == ["GET", "POST"], "网关超时预算不符")
        require({d["replicasPerService"] for d in metrics["discovery"]} == {1, 2}, "缺少三服务退出证据")


def migrations():
    root = Path(__file__).resolve().parents[2]
    paths = [*(root / "eagle-services").glob("*/src/main/resources/db/migration/**/*.sql"),
             *(root / "eagle-starter").glob("*/src/main/resources/db/**/V*.sql")]
    require(paths, "缺少迁移清单")
    return {p.relative_to(root).as_posix(): hashlib.sha256(p.read_bytes()).hexdigest() for p in sorted(paths)}


def validate_previous(raw, sha, version, registry, trusted_checksum):
    require(re.fullmatch(r"[a-z0-9][a-z0-9.-]*(?::[0-9]+)?(?:/[a-z0-9._-]+)*", registry)
            and ".." not in registry, "回退仓库无效")
    checksum = hashlib.sha256(raw).hexdigest()
    require(checksum == trusted_checksum, "回退清单与受保护的摘要不符")
    previous = parse_manifest(raw)
    require(previous["promoted"] is True and previous["sha"] != sha and previous["version"] != version
            and re.fullmatch("[0-9a-f]{40}", previous["sha"]) and set(previous["images"]) == set(PORTS),
            "回退目标必须是完整的历史推广版本")
    result = {"sha": previous["sha"], "version": validate_version(previous["version"]),
              "manifest_sha256": checksum, "images": {}}
    for name in PORTS:
        image = previous["images"][name]
        ref = image["ref"]
        require(re.fullmatch(re.escape(f"{registry}/eagle-{name}-service@") + DIGEST, ref)
                and re.fullmatch(DIGEST, image["id"]), "上版镜像引用无效")
        result["images"][name] = {"ref": ref, "id": image["id"]}
    for image in result["images"].values():
        require(check_image(image["ref"], previous["sha"], previous["version"]) == image["id"], "上版镜像不符")
    return result


def load_previous(path, sha, version, registry):
    return validate_previous(path.read_bytes(), sha, version, registry, os.environ.get("EAGLE_PREVIOUS_SHA256"))


def validate_release(manifest, reports, now):
    require(0 <= now - manifest["started"] <= MAX_AGE, "候选验收已过期")
    require(manifest["migrations"] == migrations(), "迁移文件与候选不一致")
    require(re.fullmatch(r"[a-f0-9]{40}", manifest["sha"]) and re.fullmatch(r"[a-f0-9]{32}", manifest["run"]),
            "提交或运行标识不完整")
    quality.validate(manifest)
    validate_version(manifest["version"])
    old = manifest["previous"]
    require(set(old["images"]) == set(PORTS) and old["sha"] != manifest["sha"]
            and old["version"] != manifest["version"] and re.fullmatch("[a-f0-9]{64}", old["manifest_sha256"]),
            "回退目标缺失或不独立")
    require(set(reports) == set(SUITES) and set(manifest["images"]) == set(PORTS), "缺少完整候选")
    for name, image in manifest["images"].items():
        require(re.fullmatch(r"[a-z0-9./:_-]+/eagle-" + name + "-service@" + DIGEST, old["images"][name]["ref"])
                and re.fullmatch(DIGEST, old["images"][name]["id"]), "上版镜像信息不完整")
        require(re.fullmatch(r"[a-z0-9./:_-]+/eagle-" + name + "-service@" + DIGEST, image["ref"])
                and re.fullmatch(DIGEST, image["id"]) and image["ref"] != old["images"][name]["ref"],
                "镜像摘要无效或回退目标等于候选")
    for task, result in reports.items():
        names = ({"gateway", "auth", "system"} if task == "smokeTest" else
                 set() if task == "failureSmokeTest" else {"monolith"})
        require(result["task"] == task and all(result[key] == manifest[key] for key in ("sha", "run", "version"))
                and result["files"] and all(re.fullmatch("[a-f0-9]{64}", v) for v in result["files"].values())
                and result["images"] == {name: manifest["images"][name] for name in names}
                and result["rollback"] == {name: old["images"][name] for name in names - {"gateway"}}
                and all(len(set(result["cases"][name])) >= n for name, n in SUITES[task].items()),
                "报告批次、摘要或覆盖范围不一致")
        verify_metrics(task, result["performance"])


def archive_reports(destination, results, manifest, reports):
    """只复制通过的用例结构与已核对的运行标记，剔除任意输出、属性和容器日志。"""
    digests = {}
    for task, data in reports.items():
        samples = []
        folder = destination / task
        folder.mkdir(parents=True)
        digests[task] = {}
        for name, source_sha in data["files"].items():
            raw = (results / task / name).read_bytes()
            require(hashlib.sha256(raw).hexdigest() == source_sha, "归档期间原报告已变化")
            source = ET.fromstring(raw)
            root = ET.Element("testsuite", {k: source.attrib[k] for k in ("tests", "errors", "skipped", "failures")},
                              source_sha256=source_sha, run=manifest["run"], sha=manifest["sha"], task=task)
            for case in source.findall("testcase"):
                entry = ET.SubElement(root, "testcase", classname=case.attrib["classname"], name=case.attrib["name"])
                if "time" in case.attrib:
                    require(re.fullmatch(r"[0-9]+(?:\.[0-9]+)?", case.get("time")), "报告用例时间无效")
                    entry.set("time", case.get("time"))
            markers = []
            for line in source.findtext("system-out", "").splitlines():
                if line == f"EAGLE_PROBE {manifest['sha']} {manifest['run']}":
                    markers.append(line)
                elif line.startswith("EAGLE_CANDIDATE ") or (
                        "previous" in manifest and line.startswith("EAGLE_ROLLBACK ")):
                    # report 已逐字段比对当前及上版清单，规范化空白后再留存。
                    markers.append(" ".join(line.split()))
                elif line.startswith(cache_evidence.PREFIX):
                    row = cache_evidence.parse(line)
                    samples.append(row)
                    markers.append(cache_evidence.PREFIX + " ".join(f"{k}={v}" for k, v in row.items()))
                elif (task == "failureSmokeTest" or "previous" in manifest) and line.startswith("P1_EVIDENCE "):
                    # 已经由 collect 按场景、字段和取值白名单检查。
                    markers.append(line)
            ET.SubElement(root, "system-out").text = "\n".join(markers)
            content = ET.tostring(root, encoding="utf-8", xml_declaration=True)
            (folder / name).write_bytes(content)
            digests[task][name] = hashlib.sha256(content).hexdigest()
        if task == "failureSmokeTest":
            verify_metrics(task, data["performance"])
            require(report(task, folder, manifest)["performance"] == data["performance"], "归档依赖样本与采集结果不一致")
        else:
            cache_evidence.verify(samples)
            require(samples == data["performance"].get("cache"), "归档缓存样本与采集结果不一致")
    return digests


def verify_reports(directory, manifest):
    """仅使用候选制品，独立复算四组 JUnit 的实际字节、运行身份和门禁结论。"""
    require(set(manifest.get("reports", {})) == set(SUITES), "签收报告规格不符")
    root = directory / "junit"
    require(root.is_dir() and not root.is_symlink() and set(manifest.get("junit", {})) == set(SUITES)
            and {f.name for f in root.iterdir()} == set(SUITES), "缺少完整的脱敏报告目录")
    for task in SUITES:
        folder = root / task
        expected = manifest["reports"][task]
        require(folder.is_dir() and not folder.is_symlink()
                and {f.name for f in folder.iterdir()} == set(expected["files"]), "报告文件集合不符")
        for file in folder.iterdir():
            require(file.is_file() and not file.is_symlink(), "报告必须为普通文件")
            content = file.read_bytes()
            require(hashlib.sha256(content).hexdigest() == manifest["junit"][task].get(file.name),
                    "归档报告字节与签收清单不符")
            xml = ET.fromstring(content)
            require(xml.get("source_sha256") == expected["files"][file.name] and xml.get("task") == task
                    and all(xml.get(k) == manifest[k] for k in ("run", "sha")), "报告来源、规格或批次不符")
        if task == "failureSmokeTest":
            verify_metrics(task, expected["performance"])
        require(report(task, folder, manifest) == dict(expected, files=manifest["junit"][task]),
                "归档报告与候选结论不符")


def finish(manifest, reports, promote):
    gate(manifest, reports)
    if promote:
        require("previous" in manifest, "正式推广需要受信任的回退目标")
        validate_release(manifest, reports, int(time.time()))
        quality.validate(manifest, OUTPUT / "quality")
    digests = archive_reports(OUTPUT / "junit", RESULTS, manifest, reports)
    manifest = dict(manifest, junit=digests)
    verify_reports(OUTPUT, dict(manifest, reports=reports))
    if promote:
        for image in manifest["images"].values():
            repo = image["ref"].split("@")[0]
            run("docker", "tag", image["ref"], f"{repo}:{manifest['version']}")
            require(push(repo, manifest["version"]) == image["ref"], "推广摘要不一致")
    write("verified.json", dict(manifest, reports=reports, promoted=promote, finished=int(time.time())))


def main():
    cli = argparse.ArgumentParser()
    cli.add_argument("version", type=validate_version)
    cli.add_argument("registry")
    cli.add_argument("--promote", action="store_true")
    cli.add_argument("--previous", type=Path, help="受保护摘要所绑定的历史推广清单")
    cli.add_argument("--offline", action="store_true")
    args = cli.parse_args()
    registry = args.registry.lower()
    require(re.fullmatch(r"(127\.0\.0\.1:[0-9]+|ghcr\.io/[a-z0-9-]+)", registry), "候选仓库无效")
    sha = read("git", "rev-parse", "HEAD")
    require(not read("git", "status", "--porcelain"), "候选构建要求已提交的干净工作区")
    require(sha == os.environ.get("GITHUB_SHA", sha), "签出版本不一致")
    require(not args.promote or args.previous, "推广必须提供 --previous")
    previous = load_previous(args.previous, sha, args.version, registry) if args.previous else None
    nonce = uuid.uuid4().hex
    gradle = ["./gradlew", "--max-workers=2", "-PeagleVersion=" + args.version]
    if os.environ.get("JAVA_HOME"):
        gradle.append("-Dorg.gradle.java.home=" + os.environ["JAVA_HOME"])
    if args.offline:
        gradle.append("--offline")
    if os.environ.get("EAGLE_SMOKE_MINIO_IMAGE"):
        gradle.append("-PeagleSmokeMinioImage=" + os.environ["EAGLE_SMOKE_MINIO_IMAGE"])
    shared = args.promote or os.environ.get("GITHUB_ACTIONS") == "true"
    if shared:
        run(*gradle, "build", "jacocoTestCoverageVerification")
    run(*gradle, "stageBootJar", ":eagle-services:eagle-smoke-test:check")
    global OUTPUT
    OUTPUT = OUTPUT / nonce
    OUTPUT.mkdir(parents=True, exist_ok=False)
    manifest = {"version": args.version, "sha": sha, "run": nonce, "images": {},
                "build": os.environ.get("GITHUB_RUN_ID", "local"),
                "started": int(time.time()), "migrations": migrations()}
    if shared:
        proof = quality.execute(quality.LINT | quality.CHECKS, sha, nonce, OUTPUT / "quality")
        manifest.update(quality=proof, quality_sha256=quality.digest(proof))
    env = dict(os.environ, EAGLE_CANDIDATE_SHA=sha, EAGLE_CANDIDATE_RUN=nonce)
    env["EAGLE_RELIABILITY"] = "true" if previous else "false"
    if previous:
        manifest["previous"] = previous
        for name, image in previous["images"].items():
            env["EAGLE_PREVIOUS_" + name.upper()] = image["ref"]
            env["EAGLE_PREVIOUS_ID_" + name.upper()] = image["id"]
    for name in PORTS:
        repo = f"{registry}/eagle-{name}-service"
        image = build_image(name, repo, args.version, sha, nonce)
        manifest["images"][name] = image
        env["EAGLE_IMAGE_" + name.upper()] = image["ref"]
        env["EAGLE_ID_" + name.upper()] = image["id"]
        write("manifest.json", manifest)
    if shared:
        quality.validate(manifest, OUTPUT / "quality")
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
    finish(manifest, reports, args.promote)


if __name__ == "__main__":
    main()
