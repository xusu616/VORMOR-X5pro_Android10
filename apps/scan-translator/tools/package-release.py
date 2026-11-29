"""Package an already-built, signed APK and the pinned model for both releases.

Python stdlib only. Does not build, sign, install, publish or replace existing files.
"""
from pathlib import Path
import argparse
import hashlib
import json
import re
import shutil
import subprocess
import zipfile

from model_bundle import load_manifest, sha256, verify_directory


PROJECT = Path(__file__).resolve().parent.parent
PACKAGE = "xusu616.vormor.scantranslate"


def command(*arguments):
    return subprocess.run([str(value) for value in arguments], check=True,
                          capture_output=True, encoding="utf-8").stdout


def apk_identity(apk, build_tools):
    certificates = re.findall(r"Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]{64})",
                             command(build_tools / "apksigner.bat", "verify", "--print-certs", apk))
    if not certificates:
        raise ValueError("APK signature verification did not return a certificate")
    badging = command(build_tools / "aapt2.exe", "dump", "badging", apk)
    if "application-debuggable" in badging:
        raise ValueError("Refusing to publish a debuggable APK with test entry points")
    match = re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", badging)
    if not match or match[1] != PACKAGE or not re.fullmatch(r"\d+\.\d+\.\d+(?:-[A-Za-z0-9][A-Za-z0-9.-]*)?", match[3]):
        raise ValueError("APK package/version does not identify a translator release")
    return int(match[2]), match[3], sorted(set(value.lower() for value in certificates))


def write_zip(target, files):
    with zipfile.ZipFile(target, "x", compression=zipfile.ZIP_DEFLATED) as archive:
        for source, name in files:
            archive.write(source, name)
    with zipfile.ZipFile(target) as archive:
        if archive.testzip() is not None:
            raise ValueError("ZIP verification failed")


def package(apk, build_tools, model_directory, output, expected_certificate):
    input_sha256 = sha256(apk)
    version_code, version_name, certificates = apk_identity(apk, build_tools)
    if certificates != [expected_certificate.lower()]:
        raise ValueError("APK certificate differs from the expected installed release certificate")
    model_manifest = load_manifest()
    verify_directory(model_directory, model_manifest)
    output.mkdir(parents=True)  # Exclusive; never merge with or overwrite an older release.
    apk_name = f"VORMOR-ScanTranslator-{version_name}.apk"
    packaged_apk = output / apk_name
    shutil.copyfile(apk, packaged_apk)
    if input_sha256 != sha256(packaged_apk) or apk_identity(packaged_apk, build_tools) != (version_code, version_name, certificates):
        raise ValueError("APK changed while packaging")
    manifest = {
        "schemaVersion": 1,
        "packageName": PACKAGE,
        "versionCode": version_code,
        "versionName": version_name,
        "apkName": apk_name,
        "sha256": sha256(packaged_apk),
        "bytes": packaged_apk.stat().st_size,
        "signingCertificateSha256": certificates,
    }
    (output / "update-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    shutil.copyfile(PROJECT / "docs/releases" / (version_name + ".md"), output / "RELEASE-NOTES.md")
    model_zip = output / "default-vits-zh-en-int8.zip"
    write_zip(model_zip, [
        (model_directory / entry["name"], "vits-melo-tts-zh_en-int8/" + entry["name"])
        for entry in model_manifest["files"]
    ])
    with zipfile.ZipFile(model_zip) as archive:
        for entry in model_manifest["files"]:
            digest = hashlib.sha256()
            received = 0
            with archive.open("vits-melo-tts-zh_en-int8/" + entry["name"]) as source:
                for block in iter(lambda: source.read(1024 * 1024), b""):
                    received += len(block)
                    digest.update(block)
            if received != entry["bytes"] or digest.hexdigest() != entry["sha256"]:
                raise ValueError("Packaged model changed from the pinned manifest")
    support = ["README.md", "docs/SPEECH.md", "docs/LOCAL-TTS-MODEL.md", "docs/UPDATES.md",
               "docs/VOCABULARY-IMPORT.md", "docs/VOCABULARY-SOURCES.md", "tools/fetch-vocabulary-packs.py",
               "tools/test_vocabulary_packs.py", "docs/releases/" + version_name + ".md",
               "docs/models/default-vits.manifest.json", "tools/deploy-default-vits.py",
               "tools/fetch-default-vits-model.py", "tools/model_bundle.py", "tools/fetch-sherpa-tts.ps1",
               "tools/package-release.py", "tools/inspect_onnx.py", "tools/test_model_scripts.py",
               "docs/models/default-vits-host-result.json", "scripts/fetch_ocr_dependency.py",
               "app/src/main/java/xusu616/vormor/scantranslate/backend/BACKEND-SOURCES.md"]
    write_zip(output / f"ScanTranslator-tools-{version_name}.zip", [(PROJECT / name, name) for name in support])
    checksum = "".join(f"{sha256(path)}  {path.name}\n" for path in sorted(output.iterdir()) if path.is_file())
    (output / "SHA256SUMS.txt").write_text(checksum, encoding="utf-8")
    print(json.dumps({"tag": "scan-translator-v" + version_name, "output": str(output),
                      "apk_bytes": manifest["bytes"], "apk_sha256": manifest["sha256"],
                      "certificates": certificates}, indent=2))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--build-tools", type=Path, required=True)
    parser.add_argument("--model-dir", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--expected-certificate", required=True)
    args = parser.parse_args()
    if not re.fullmatch(r"[0-9a-fA-F]{64}", args.expected_certificate):
        parser.error("--expected-certificate must be a SHA-256 hex digest")
    package(args.apk, args.build_tools, args.model_dir, args.output, args.expected_certificate)


if __name__ == "__main__":
    main()
