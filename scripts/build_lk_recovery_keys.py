#!/usr/bin/env python3
"""Build the fixed-source M19_X6 LK volume-up Recovery patch on the host only.

No ADB, USB, partition writes or device reboots. Output directories must be new.
"""
import argparse
import hashlib
import json
from pathlib import Path
import struct


EXPECTED_SHA = "202e84b307faf6712b70e7d5bb3c4fee7bd1410439f4cd7b324a94dcf3b59f71"
PARTITION_BYTES = 393216
HEADER_BYTES = 512
PAYLOAD_BYTES = 296456
PATCH_START = 0x1CC4
PATCH_END = 0x1CE2
ORIGINAL_BYTES = bytes.fromhex("2448214678441cf007f82348012178441cf002f82148012178441bf0fdff")
PATCH_BYTES = bytes.fromhex("012001f05ffd50b1024b7b441b6802221a6010bd2a68040000bf00bf00bf")
PATCHED_NAME = "LK-M19X6-volup-recovery-r1.img"
ROLLBACK_NAME = "LK-M19X6-stock-rollback.img"


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def validate_source(image):
    if len(image) != PARTITION_BYTES or sha256(image) != EXPECTED_SHA:
        raise ValueError("Input must be the complete, unmodified M19_X6 LK partition with the pinned SHA-256")
    if struct.unpack_from("<II", image) != (0x58881688, PAYLOAD_BYTES):
        raise ValueError("Unexpected MTK image header or payload length")
    if image[8:40].split(b"\0", 1)[0] != b"lk":
        raise ValueError("MTK header does not identify an LK image")
    if struct.unpack_from("<III", image, 48) != (0x58891689, HEADER_BYTES, 1):
        raise ValueError("Unsupported MTK extended header")
    start, end = HEADER_BYTES + PATCH_START, HEADER_BYTES + PATCH_END
    if image[start:end] != ORIGINAL_BYTES:
        raise ValueError("The target region is not the original three diagnostic calls")
    if any(image[HEADER_BYTES + PAYLOAD_BYTES:]):
        raise ValueError("Unexpected nonzero data after the LK payload; no trailer is discarded")


def patched_lk(image):
    validate_source(image)
    start, end = HEADER_BYTES + PATCH_START, HEADER_BYTES + PATCH_END
    if len(ORIGINAL_BYTES) != end - start or len(PATCH_BYTES) != end - start:
        raise ValueError("Patch width differs from the diagnostic region")
    patched = image[:start] + PATCH_BYTES + image[end:]
    assert len(patched) == len(image)
    assert patched[:start] == image[:start] and patched[end:] == image[end:]
    return patched


def build(source, output):
    original = source.read_bytes()
    patched = patched_lk(original)
    output.mkdir(parents=True)  # Never replace an existing build or rollback backup.
    (output / PATCHED_NAME).write_bytes(patched)
    (output / ROLLBACK_NAME).write_bytes(original)
    start, end = HEADER_BYTES + PATCH_START, HEADER_BYTES + PATCH_END
    manifest = {
        "format": "vormor-m19x6-lk-volup-r1",
        "originalSha256": EXPECTED_SHA,
        "images": {
            "patched": {"name": PATCHED_NAME, "bytes": len(patched), "sha256": sha256(patched)},
            "rollback": {"name": ROLLBACK_NAME, "bytes": len(original), "sha256": sha256(original)},
        },
        "patch": {
            "payloadOffset": hex(PATCH_START), "fileOffset": hex(start), "spanBytes": end - start,
            "differingBytes": sum(a != b for a, b in zip(original, patched)),
            "beforeHex": ORIGINAL_BYTES.hex(), "afterHex": PATCH_BYTES.hex(),
            "allOtherBytesIdentical": True, "mtkHeaderIdentical": True, "partitionPaddingIdentical": True,
        },
        "behavior": "At ordinary LK startup, held hardware key 1 (volume up) selects Recovery mode 2",
        "preserved": ["earlier RTC/BCB/preloader boot requests", "normal boot without volume up",
                      "charger-only boot without volume up", "existing TWRP partition"],
        "deployment": {
            "initialTarget": "lk", "partitionNumber": 6, "emmcUserOffset": "0x1cc0000",
            "partitionBytes": PARTITION_BYTES, "keepLk2Unmodified": True,
            "lk2AutomaticFallbackVerified": False,
        },
        "validationStatus": "Host candidate; real-device validation is recorded separately",
        "noDeviceAccessPerformedByBuilder": True,
    }
    (output / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    checksums = "".join(sha256(path.read_bytes()) + "  " + path.name + "\n"
                        for path in sorted(output.iterdir()) if path.is_file())
    (output / "SHA256SUMS.txt").write_text(checksums, encoding="ascii")
    return manifest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source-lk", type=Path, required=True)
    parser.add_argument("--output-dir", type=Path, required=True)
    args = parser.parse_args()
    manifest = build(args.source_lk, args.output_dir)
    print(json.dumps({"output": str(args.output_dir), "images": manifest["images"],
                      "patch": manifest["patch"]}, indent=2))


if __name__ == "__main__":
    main()
