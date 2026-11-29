"""Strict, read-only validation of the pinned default VITS bundle (stdlib only)."""
from pathlib import Path
import hashlib
import json
import re
import stat


MANIFEST_PATH = Path(__file__).resolve().parent.parent / "docs/models/default-vits.manifest.json"
TARGET_URI = "app-model://default-vits"
PACKAGE = "xusu616.vormor.scantranslate"
FILE_NAMES = frozenset(("model.int8.onnx", "tokens.txt", "lexicon.txt", "date.fst",
    "number.fst", "phone.fst", "new_heteronym.fst", "LICENSE", "README.md"))


def sha256(path):
    digest = hashlib.sha256()
    with Path(path).open("rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def is_link(path):
    path = Path(path)
    return path.is_symlink() or (hasattr(path, "is_junction") and path.is_junction())


def load_manifest(path=MANIFEST_PATH):
    manifest = json.loads(Path(path).read_text(encoding="utf-8"))
    if manifest.get("target_uri") != TARGET_URI or manifest.get("package") != PACKAGE:
        raise ValueError("Manifest does not identify the fixed default-vits application target")
    entries = manifest.get("files", [])
    names = [entry.get("name") for entry in entries]
    if len(names) != len(FILE_NAMES) or set(names) != FILE_NAMES:
        raise ValueError("Manifest must contain exactly the nine pinned file names")
    for entry in entries:
        if (type(entry.get("bytes")) is not int or entry["bytes"] <= 0 or
                not re.fullmatch(r"[0-9a-f]{64}", entry.get("sha256", ""))):
            raise ValueError("Invalid file size or SHA-256 in manifest")
    if sum(entry["bytes"] for entry in entries) != manifest.get("deployment_bytes"):
        raise ValueError("Manifest total size is inconsistent")
    return manifest


def verify_directory(directory, manifest):
    directory = Path(directory)
    if is_link(directory) or not directory.is_dir():
        raise ValueError(f"Bundle must be a real directory: {directory}")
    if {path.name for path in directory.iterdir()} != FILE_NAMES:
        raise ValueError(f"Bundle has missing or extra files: {directory}")
    for entry in manifest["files"]:
        path = directory / entry["name"]
        if is_link(path) or not stat.S_ISREG(path.lstat().st_mode):
            raise ValueError(f"Bundle contains a link or non-regular file: {path}")
        if path.stat().st_size != entry["bytes"] or sha256(path) != entry["sha256"]:
            raise ValueError(f"Size/SHA-256 mismatch; existing file was not changed: {path}")
    return directory
