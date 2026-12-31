#!/usr/bin/env python3
"""Package the M19_X6 Android 10 public SD Magisk module."""

import argparse
from pathlib import Path
import zipfile

from package_release import REPO, add_file, digest


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()

    module = REPO / "modules/m19x6-public-sd"
    installer_dir = REPO / "modules/m19x6-magisk-only"
    meta = Path("META-INF/com/google/android")
    installer = installer_dir / meta / "update-binary"
    expected = "bcf4b1d9913f3af17755569c853e0b5a75b8005f6a18eb3f86dadcc0e968c29d"
    if digest(installer) != expected:
        raise ValueError("Unexpected Magisk installer hash")

    members = (
        (module / "module.prop", "module.prop", False),
        (module / "customize.sh", "customize.sh", True),
        (module / "service.sh", "service.sh", True),
        (installer, (meta / "update-binary").as_posix(), True),
        (installer_dir / meta / "updater-script", (meta / "updater-script").as_posix(), False),
    )
    for source, name, _ in members:
        if name.endswith(".sh") and b"\r" in source.read_bytes():
            raise ValueError(f"Use LF line endings in {name}")

    with zipfile.ZipFile(args.output, "x") as archive:
        for source, name, executable in members:
            add_file(archive, source, name, executable)
    print(f"{digest(args.output)}  {args.output}")


if __name__ == "__main__":
    main()
