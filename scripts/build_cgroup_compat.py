#!/usr/bin/env python3
"""Build the static ARMv7 early-boot cgroup registry helper and its AOSP template."""
from pathlib import Path
import argparse
import hashlib
import json
import struct
import subprocess

from build_port import reserve_output

ROOT = Path(__file__).resolve().parent.parent


def descriptor_template(config):
    controllers = {}
    for item in config["Cgroups"]:
        name = item["Controller"]
        if name in controllers:
            raise ValueError("Duplicate controller " + name)
        controllers[name] = (1, item["Path"])
    if "Cgroups2" in config:
        controllers["cgroup2"] = (2, config["Cgroups2"]["Path"])
    result = struct.pack("<II", 1, len(controllers))
    for name, (version, path) in sorted(controllers.items()):
        encoded_name, encoded_path = name.encode("ascii"), path.encode("ascii")
        if not encoded_name or len(encoded_name) >= 16 or len(encoded_path) >= 32 or not path.startswith("/"):
            raise ValueError("Descriptor exceeds the Android 10 cgroup format")
        result += struct.pack("<II16s32s", version, 0, encoded_name, encoded_path)
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ndk", type=Path, required=True)
    parser.add_argument("--output-dir", type=Path, required=True)
    args = parser.parse_args()
    output = reserve_output(args.output_dir)
    toolchain = args.ndk / "toolchains/llvm/prebuilt/windows-x86_64"
    source = ROOT / "tools/android10-cgroup-compat/cgroup_compat.c"
    config_file = ROOT / "configs/compat/cgroups.json"
    template = descriptor_template(json.loads(config_file.read_text(encoding="utf-8")))
    executable = output / "android10-cgroup-compat"
    command = [str(toolchain / "bin/clang.exe"), "--target=armv7a-linux-androideabi29",
               "--sysroot=" + str(toolchain / "sysroot"), "-std=c11", "-Wall", "-Wextra", "-Werror",
               "-Oz", "-static", "-Wl,--build-id=sha1", "-s", str(source), "-o", str(executable)]
    subprocess.run(command, check=True)
    template_file = output / "android10-cgroups.bin"
    template_file.write_bytes(template)
    files = [source, config_file, executable, template_file]
    manifest = {path.name: hashlib.sha256(path.read_bytes()).hexdigest() for path in files}
    (output / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(manifest, indent=2))


if __name__ == "__main__":
    main()
