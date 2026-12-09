#!/usr/bin/env python3
"""Package this directory using only Python's standard library."""
import argparse
from pathlib import Path
import stat
import tempfile
import zipfile


SOURCE = Path(__file__).resolve().parent
PAYLOAD = ("module.prop", "customize.sh", "network-validation.sh", "action.sh", "README.md", "LICENSE")


def build(output: Path) -> None:
    payload = {}
    for name in PAYLOAD:
        path = SOURCE / name
        if path.is_symlink() or not path.is_file():
            raise ValueError(f"Required module file is missing or is a symbolic link: {name}")
        payload[name] = path.read_bytes().replace(b"\r\n", b"\n")
    output.parent.mkdir(parents=True, exist_ok=True)
    # Build separately so an interrupted build preserves the previous installable ZIP.
    with tempfile.NamedTemporaryFile(dir=output.parent, suffix=".zip", delete=False) as stream:
        temporary = Path(stream.name)
    try:
        with zipfile.ZipFile(temporary, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
            for name, content in payload.items():
                info = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
                info.create_system = 3
                info.external_attr = (stat.S_IFREG | (0o755 if name.endswith(".sh") else 0o644)) << 16
                info.compress_type = zipfile.ZIP_DEFLATED
                archive.writestr(info, content)
        with zipfile.ZipFile(temporary) as archive:
            if set(archive.namelist()) != set(PAYLOAD) or archive.testzip() is not None:
                raise ValueError("Module ZIP structure or CRC verification failed")
            for name, content in payload.items():
                if archive.read(name) != content:
                    raise ValueError(f"Module ZIP content differs from source: {name}")
        temporary.replace(output)
    finally:
        temporary.unlink(missing_ok=True)
    print(output.resolve())


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", required=True, type=Path)
    build(parser.parse_args().output)
