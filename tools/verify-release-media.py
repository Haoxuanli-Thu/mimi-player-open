"""Check the packaged ARM64 media libraries against MIMI's pinned, optimized AARs."""
import argparse
import hashlib
import json
from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]


def digest(stream):
    result = hashlib.sha256()
    for block in iter(lambda: stream.read(1024 * 1024), b""):
        result.update(block)
    return result.hexdigest()


def verify(apk_path, libs):
    manifest = json.loads((ROOT / "third-party/native-artifacts.json").read_text(encoding="utf-8"))
    with ZipFile(apk_path) as apk:
        for record in manifest:
            artifact = libs / record["file"]
            with artifact.open("rb") as binary:
                if digest(binary) != record["sha256"]:
                    raise ValueError(f"{artifact} differs from third-party/native-artifacts.json")
            with ZipFile(artifact) as aar:
                members = sorted(n for n in aar.namelist() if n.startswith("jni/arm64-v8a/") and n.endswith(".so"))
                if not members:
                    raise ValueError(f"No ARM64 libraries in {artifact}")
                for name in members:
                    target = "lib/" + name.removeprefix("jni/")
                    with aar.open(name) as original, apk.open(target) as packaged:
                        if digest(original) != digest(packaged):
                            raise ValueError(f"{target} differs from the verified AAR")
                print(f"{artifact.name}: {len(members)} packaged ARM64 libraries match")
    return manifest


def refresh_local_index(libs, records):
    # Older local preparation scripts wrote this ignored compatibility file.
    # It is derived only after both the archives and the APK have been verified.
    local_index = [
        dict(file=r["file"], sha256=r["sha256"], upstream_sha1=r["originalSha1"], changes=r["modifications"])
        for r in records
    ]
    index = libs / "provenance.json"
    temporary = index.with_suffix(".json.tmp")
    temporary.write_text(json.dumps(local_index, indent=2) + "\n", encoding="utf-8")
    temporary.replace(index)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--libs", type=Path, default=ROOT / "app/libs")
    parser.add_argument("--refresh-local-index", action="store_true", help="Refresh the ignored compatibility file in --libs after verification")
    args = parser.parse_args()
    records = verify(args.apk, args.libs)
    if args.refresh_local_index:
        refresh_local_index(args.libs, records)
