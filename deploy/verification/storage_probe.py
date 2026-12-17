"""提取当前 System 可执行包中的生产类与依赖，显式演练 MinIO 读超时。"""
from pathlib import Path
import argparse
import subprocess
import tempfile
from zipfile import ZipFile


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--jar", type=Path, default=Path("eagle-services/eagle-system-service/build/docker/application.jar"))
    jar = parser.parse_args().jar
    with tempfile.TemporaryDirectory() as directory, ZipFile(jar) as archive:
        for entry in archive.namelist():
            if entry.startswith(("BOOT-INF/lib/", "BOOT-INF/classes/")) and entry.endswith((".class", ".jar")):
                archive.extract(entry, directory)
        classes = f"{directory}/BOOT-INF/classes:{directory}/BOOT-INF/lib/*"
        subprocess.run(["javac", "-proc:none", "-cp", classes, "-d", directory,
                        str(Path(__file__).with_name("StorageProbe.java"))], check=True)
        subprocess.run(["java", "-cp", f"{directory}:{classes}",
                        "com.eagle.system.file.infrastructure.storage.StorageProbe"], timeout=35, check=True)


if __name__ == "__main__":
    main()
