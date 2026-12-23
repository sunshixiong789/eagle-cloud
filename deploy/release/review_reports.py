"""从独立渠道取得受信清单摘要，仅凭下载的制品复核 JUnit。"""
import argparse
import hashlib
import json
from pathlib import Path

if __package__:
    from .candidate import parse_manifest, require, verify_reports
else:
    from candidate import parse_manifest, require, verify_reports


def review(directory, expected):
    path = directory / "verified.json"
    require(path.is_file() and not path.is_symlink(), "缺少候选清单")
    raw = path.read_bytes()
    require(hashlib.sha256(raw).hexdigest() == expected, "候选清单与指定摘要不符")
    manifest = parse_manifest(raw)
    verify_reports(directory, manifest)
    return {k: manifest[k] for k in ("sha", "run", "version", "promoted", "junit")}


if __name__ == "__main__":
    cli = argparse.ArgumentParser()
    cli.add_argument("directory", type=Path)
    cli.add_argument("--sha256", required=True, help="受保护渠道提供的 verified.json 字节摘要")
    args = cli.parse_args()
    print(json.dumps(review(args.directory, args.sha256), indent=2, sort_keys=True))
