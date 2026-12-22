"""在临时工程验证建档生产监听器缺失反例，不改动源工程或借用已有报告。"""
from pathlib import Path
import shutil
import subprocess
from tempfile import TemporaryDirectory
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
SERVICE = "eagle-system-service"
TEST = "ProductionMessageRoutesTest"


def run(project, target, missing=None):
    report = target / "build/test-results/test"
    for xml in report.glob("TEST-*." + TEST + ".xml"):
        xml.unlink()
    cmd = ["./gradlew", "--offline", "--no-parallel", "--max-workers=2", "--console=plain",
           ":eagle-services:" + SERVICE + ":test", "--tests", "*" + TEST]
    result = subprocess.run(cmd, cwd=project, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    files = list(report.glob("TEST-*." + TEST + ".xml"))
    if len(files) != 1:
        raise RuntimeError("未取得上下文报告\n" + result.stdout[-2000:])
    suite = ET.parse(files[0]).getroot()
    if (suite.get("tests"), suite.get("skipped"), suite.get("errors")) != ("1", "0", "0"):
        raise RuntimeError("上下文用例缺失、跳过或异常")
    if missing is None:
        if result.returncode or suite.get("failures") != "0":
            raise RuntimeError("正常装配失败\n" + result.stdout[-2000:])
    else:
        failure = suite.find("testcase/failure")
        if (not result.returncode or failure is None or "AssertionError" not in failure.get("type", "")
                or missing not in failure.get("message", "")):
            raise RuntimeError("未按预期识别缺失监听器 " + missing)


def main():
    with TemporaryDirectory(prefix="prod-routes-") as temp:
        project = Path(temp)
        # build-logic 中存在名为 build 的源码包，仅排除构建产物。
        ignore = shutil.ignore_patterns(".gradle", ".git", ".idea", ".env*", "gradle.properties",
                                     "*.jks", "*.p12", "*.pem", "__pycache__")

        def skip(folder, names):
            omitted = set(ignore(folder, names))
            if "src" not in Path(folder).relative_to(ROOT).parts:
                omitted.add("build")
            return omitted

        for name in ("gradlew", "build.gradle", "settings.gradle"):
            shutil.copy2(ROOT / name, project)
        for name in ("gradle", "build-logic", "config", "eagle-bom", "eagle-starter", "eagle-services"):
            shutil.copytree(ROOT / name, project / name, ignore=skip)
        target = project / "eagle-services" / SERVICE
        run(project, target)
        for suffix in ("Consumer", "DlqListener"):
            name = "ProfileRegistration" + suffix
            source, = (target / "src/main/java").rglob(name + ".java")
            initial = source.read_text()
            for kind, replacement in (("comment", "// @Component"),
                                      ("profile", '@Component\n@org.springframework.context.annotation.Profile("local")')):
                source.write_text(initial.replace("@Component", replacement))
                run(project, target, name)
                print(SERVICE, name, kind, "rejected", flush=True)
            source.write_text(initial)
        run(project, target)
        print(SERVICE, "prod routes restored", flush=True)


if __name__ == "__main__":
    main()
