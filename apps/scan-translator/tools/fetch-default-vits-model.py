"""Reproduce the pinned Chinese/English int8 bundle without replacing user files.

Python 3.12+ stdlib; no ADB, runtime downloads or app preference changes.
All downloads and final files are published using no-replace hard links.
"""
from pathlib import Path, PurePosixPath
import argparse
import shutil
import sys
import tarfile
import urllib.request
import uuid

from model_bundle import is_link, load_manifest, sha256, verify_directory


def verify_file(path, size, digest):
    if is_link(path) or not path.is_file() or path.stat().st_size != size or sha256(path) != digest:
        raise ValueError(f"Existing/source file differs; it was not replaced: {path}")


def fetch(url, target, size, digest):
    if target.exists() or is_link(target):
        verify_file(target, size, digest)
        return
    temporary = target.with_name(".download-" + uuid.uuid4().hex)
    print("Downloading " + url, flush=True)
    print("Temporary download (retained on failure): " + str(temporary), flush=True)
    with urllib.request.urlopen(url, timeout=60) as source, temporary.open("xb") as sink:
        received = 0
        while True:
            block = source.read(1024 * 1024)
            if not block:
                break
            received += len(block)
            if received > size:
                raise ValueError("Download exceeds the pinned size; not published")
            sink.write(block)
    verify_file(temporary, size, digest)
    # Unlike replace/rename, link cannot overwrite an existing destination.
    # hardlink_to direction is destination -> existing source.
    target.hardlink_to(temporary)
    temporary.unlink()


def build_bundle(output, manifest):
    destination = output / "vits-melo-tts-zh_en-int8"
    if destination.exists() or is_link(destination):
        verify_directory(destination, manifest)
        print("Existing deployment bundle matches every hash; unchanged.")
        return destination
    archive_path = output / "vits-melo-tts-zh_en.tar.bz2"
    quantized = output / "model.int8.official.onnx"
    fetch(manifest["archive_url"], archive_path, manifest["archive_bytes"], manifest["archive_sha256"])
    model = manifest["model"]
    fetch(manifest["int8_url"], quantized, model["bytes"], model["sha256"])
    staging = output / (".default-vits-stage-" + uuid.uuid4().hex)
    staging.mkdir(mode=0o700)
    print("Staging (retained on failure): " + str(staging), flush=True)
    with quantized.open("rb") as source, (staging / "model.int8.onnx").open("xb") as sink:
        shutil.copyfileobj(source, sink, 1024 * 1024)
    support = {entry["name"] for entry in manifest["files"]} - {"model.int8.onnx"}
    pointer_text = None
    # One sequential pass: repeatedly seeking in BZ2 would decompress the large
    # unused float model again for each support file.
    with tarfile.open(archive_path, "r|bz2") as archive:
        entries = set()
        for entry in archive:
            name = PurePosixPath(entry.name)
            if (name.is_absolute() or ".." in name.parts or not name.parts or
                    name.parts[0] != "vits-melo-tts-zh_en" or
                    not (entry.isfile() or entry.isdir()) or entry.name in entries):
                raise ValueError("Unexpected archive path/type: " + entry.name)
            entries.add(entry.name)
            if not entry.isfile() or len(name.parts) != 2:
                continue
            if name.name == "model.int8.onnx":
                pointer = archive.extractfile(entry)
                if pointer is None or entry.size != 133:
                    raise ValueError("Official archive has no expected int8 LFS pointer")
                with pointer:
                    pointer_text = pointer.read(1024).decode("utf-8").splitlines()
            elif name.name in support:
                member = archive.extractfile(entry)
                if member is None:
                    raise ValueError("Missing support file: " + name.name)
                with member, (staging / name.name).open("xb") as sink:
                    shutil.copyfileobj(member, sink, 1024 * 1024)
    if (pointer_text is None or f"oid sha256:{model['sha256']}" not in pointer_text or
            f"size {model['bytes']}" not in pointer_text):
        raise ValueError("Official archive no longer references the pinned int8 object")
    verify_directory(staging, manifest)
    destination.mkdir(mode=0o700)  # exclusive: no exist_ok, merge, replace or recursive delete
    for entry in manifest["files"]:
        (destination / entry["name"]).hardlink_to(staging / entry["name"])
    verify_directory(destination, manifest)
    for entry in manifest["files"]:
        (staging / entry["name"]).unlink()
    staging.rmdir()
    return destination


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True, help="Dedicated writable cache/output directory")
    args = parser.parse_args()
    output = args.output.absolute()
    if is_link(output):
        raise ValueError("Output directory must not be a symlink/junction")
    output.mkdir(parents=True, exist_ok=True)
    manifest = load_manifest()
    directory = build_bundle(output, manifest)
    print(f"Verified bundle: {directory}\n{len(manifest['files'])} files / {manifest['deployment_bytes']} bytes")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, tarfile.TarError) as error:
        print("Stopped without overwriting user files: " + str(error), file=sys.stderr)
        sys.exit(1)
