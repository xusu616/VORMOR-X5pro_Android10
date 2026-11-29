#!/usr/bin/env python3
"""Fetch pinned Tesseract4Android artifacts into an external local Maven repository.

No Gradle files or Android devices are changed. Use this repository with
mavenPom()/artifact()/ignoreGradleMetadataRedirection(): the upstream Gradle
module metadata reports a different group than the documented JitPack GAV.
"""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import shutil
import urllib.request
import uuid
import xml.etree.ElementTree as ET

GROUP = "cz.adaptech.tesseract4android"
ARTIFACT = "tesseract4android"
VERSION = "4.9.0"
RELATIVE = Path(*GROUP.split(".")) / ARTIFACT / VERSION
BASE_URL = "https://jitpack.io/" + RELATIVE.as_posix() + "/"
FILES = {
    f"{ARTIFACT}-{VERSION}.pom": {
        "bytes": 720,
        "sha256": "be3268bbfdc6755b23e4edcf2395fa70a253820caad8f5af5dafd679961be1c2",
    },
    f"{ARTIFACT}-{VERSION}.aar": {
        "bytes": 12848454,
        "sha256": "bce5d6413a1a5ae3d7240033fbbc851ba3217d0a08d9769400e17a077f42cb2a",
    },
}


def digest(path: Path) -> str:
    result = hashlib.sha256()
    with path.open("rb") as reader:
        while block := reader.read(256 * 1024):
            result.update(block)
    return result.hexdigest()


def verify(path: Path, expected: dict) -> None:
    if not path.is_file() or path.is_symlink():
        raise ValueError(f"Not a regular dependency file: {path.name}")
    if path.stat().st_size != expected["bytes"] or digest(path) != expected["sha256"]:
        raise ValueError(f"Pinned dependency differs: {path.name}")


def fetch(repository: Path, source_directory: Path | None) -> dict:
    repository = repository.resolve()
    directory = repository / RELATIVE
    directory.mkdir(parents=True, exist_ok=True)
    records = []
    for name, expected in FILES.items():
        target = directory / name
        source_method = "existing_verified_file"
        if target.exists():
            verify(target, expected)
        else:
            staged = directory / (name + ".part-" + uuid.uuid4().hex)
            if source_directory is not None:
                source = source_directory / name
                verify(source, expected)
                shutil.copyfile(source, staged)
                source_method = "verified_local_copy"
            else:
                with urllib.request.urlopen(BASE_URL + name, timeout=45) as response:
                    with staged.open("xb") as writer:
                        count = 0
                        while block := response.read(256 * 1024):
                            count += len(block)
                            if count > expected["bytes"]:
                                raise ValueError(f"Dependency download exceeds the pinned size: {name}")
                            writer.write(block)
                source_method = "https_download"
            verify(staged, expected)
            staged.replace(target)
        (directory / (name + ".sha256")).write_text(expected["sha256"] + "\n", encoding="ascii")
        records.append({"name": name, "bytes": expected["bytes"], "sha256": expected["sha256"],
                        "upstream_url": BASE_URL + name, "source_method": source_method})
    namespace = {"m": "http://maven.apache.org/POM/4.0.0"}
    pom = ET.parse(directory / f"{ARTIFACT}-{VERSION}.pom").getroot()
    gav = tuple(pom.findtext("m:" + key, namespaces=namespace) for key in ("groupId", "artifactId", "version"))
    if gav != (GROUP, ARTIFACT, VERSION):
        raise ValueError("POM coordinates differ from the documented dependency")
    dependencies = [
        {key: item.findtext("m:" + key, namespaces=namespace)
         for key in ("groupId", "artifactId", "version", "scope")}
        for item in pom.findall("m:dependencies/m:dependency", namespace)
    ]
    result = {
        "format": "scan-translator-ocr-maven-v1",
        "repository": str(repository),
        "coordinates": ":".join(gav),
        "files": records,
        "runtime_dependencies": dependencies,
        "required_gradle_metadata_sources": ["mavenPom", "artifact", "ignoreGradleMetadataRedirection"],
        "upstream_module_metadata_not_used": {
            "reason": "Its component.group is cz.adaptech, unlike documented GAV cz.adaptech.tesseract4android",
            "sha256": "7ee10fa26c3682c9a63fc27e4574335a135004d771cf92215febde3fbdb6f78a",
        },
        "device_changes": False,
    }
    (repository / "ocr-dependency-manifest.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    return result


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--maven-repo", required=True, type=Path)
    parser.add_argument("--source-dir", type=Path,
                        help="Optional already downloaded files; they must match the same pinned hashes")
    args = parser.parse_args()
    print(json.dumps(fetch(args.maven_repo, args.source_dir), indent=2))


if __name__ == "__main__":
    main()

