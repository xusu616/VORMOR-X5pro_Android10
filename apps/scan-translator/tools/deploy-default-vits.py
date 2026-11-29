"""Deploy only app-model://default-vits; never replace or delete an existing model.

Requires an explicitly selected, already authorised ADB device and root. No app
preferences, app installation, SD partitioning or reboot commands are issued.
Python 3.12+. --verify-only performs local validation without invoking ADB.
"""
from pathlib import Path
import argparse
import json
import re
import shlex
import subprocess
import sys
import uuid

from model_bundle import PACKAGE, TARGET_URI, load_manifest, verify_directory


def inventory_function(manifest):
    checks = []
    for entry in manifest["files"]:
        name = entry["name"]
        checks += [f'  p="$d/{name}"',
            '  [ ! -L "$p" ] && [ -f "$p" ] || fail "Non-regular model file: $p"',
            f'  [ "$(stat -c %s "$p")" = "{entry["bytes"]}" ] || fail "Wrong file size: $p"',
            '  h=$(sha256sum "$p"); h=${h%% *}',
            f'  [ "$h" = "{entry["sha256"]}" ] || fail "SHA-256 mismatch: $p"']
    return '''verify_dir() {
  d=$1
  [ ! -L "$d" ] && [ -d "$d" ] || fail "Not a real model directory: $d"
  count=0
  for p in "$d"/* "$d"/.[!.]* "$d"/..?*; do
    if [ -e "$p" ] || [ -L "$p" ]; then count=$((count + 1)); fi
  done
  [ "$count" = 9 ] || fail "Missing or extra model entries: $d"
''' + "\n".join(checks) + '\n}\n'


def root_prologue():
    return '''set -eu
umask 077
fail() { echo "ERROR: $*" >&2; exit 1; }
[ "$(id -u)" = 0 ] || fail "Root shell was not granted"
'''


def ownership_function(manifest):
    names = " ".join(shlex.quote(entry["name"]) for entry in manifest["files"])
    return f'''verify_owner() {{
  owned=$1
  [ "$(stat -c %u "$owned")" = "$owner" ] && [ "$(stat -c %g "$owned")" = "$group" ] || fail "Existing default-vits directory ownership differs"
  [ "$(stat -c %a "$owned")" = 700 ] || fail "Existing default-vits directory permissions differ"
  for name in {names}; do
    [ "$(stat -c %u "$owned/$name")" = "$owner" ] && [ "$(stat -c %g "$owned/$name")" = "$group" ] || fail "Existing default-vits file ownership differs: $name"
    [ "$(stat -c %a "$owned/$name")" = 600 ] || fail "Existing default-vits file permissions differ: $name"
  done
}}
'''


def preflight_script(manifest):
    return root_prologue() + inventory_function(manifest) + ownership_function(manifest) + f'''
logical=/data/user/0/{PACKAGE}/files
[ -d "$logical" ] || fail "Application filesDir is unavailable; open the installed app first"
files=$(readlink -f "$logical")
[ -n "$files" ] && [ -d "$files" ] || fail "Cannot resolve the application's filesDir"
case "$files" in /*) ;; *) fail "filesDir is not absolute";; esac
owner=$(stat -c %u "$files")
group=$(stat -c %g "$files")
package_line=$(cmd package list packages -U --user 0 {PACKAGE})
mode=$(getenforce)
context=$(ls -Zd "$files"); context=${{context%% *}}
echo "FILES=$files"
echo "UID=$owner"
echo "GID=$group"
echo "PACKAGE_LINE=$package_line"
echo "SELINUX=$mode"
echo "CONTEXT=$context"
parent="$files/tts-models"
target="$parent/default-vits"
if [ -L "$parent" ]; then fail "tts-models itself must not be a link"; fi
if [ -e "$parent" ]; then
  [ -d "$parent" ] && [ "$(stat -c %u "$parent")" = "$owner" ] || fail "Existing tts-models owner/type differs"
fi
if [ -e "$target" ] || [ -L "$target" ]; then
  verify_dir "$target"
  verify_owner "$target"
  echo "STATUS=unchanged"
else
  echo "STATUS=absent"
fi
'''


def deployment_script(manifest, state, upload, nonce):
    assignments = {"files": state["FILES"], "owner": state["UID"], "group": state["GID"],
        "context": state["CONTEXT"], "mode": state["SELINUX"], "upload": upload}
    header = "\n".join(name + "=" + shlex.quote(value) for name, value in assignments.items())
    files = " ".join(shlex.quote(entry["name"]) for entry in manifest["files"])
    return root_prologue() + inventory_function(manifest) + ownership_function(manifest) + header + f'''
logical=/data/user/0/{PACKAGE}/files
[ "$(readlink -f "$logical")" = "$files" ] || fail "filesDir mapping changed; no model was published"
[ "$(stat -c %u "$files")" = "$owner" ] && [ "$(stat -c %g "$files")" = "$group" ] || fail "Application ownership changed"
package_line=$(cmd package list packages -U --user 0 {PACKAGE})
[ "$package_line" = "package:{PACKAGE} uid:$owner" ] || fail "PackageManager ownership changed"
parent="$files/tts-models"
target="$parent/default-vits"
stage="$parent/.default-vits-stage-{nonce}"
lock="$parent/.default-vits-deploy-lock"
label_new() {{
  if ! chcon "$context" "$1"; then
    [ "$mode" = Permissive ] && [ "$(getenforce)" = Permissive ] || fail "Cannot assign the app SELinux label: $1"
    echo "WARNING: label unavailable on this Permissive filesystem: $1" >&2
  fi
}}
verify_dir "$upload"
[ ! -L "$parent" ] || fail "tts-models itself must not be a link"
if [ ! -e "$parent" ]; then
  mkdir -m 700 "$parent" || fail "tts-models appeared concurrently; stop without replacing it"
  chown "$owner:$group" "$parent"
  label_new "$parent"
fi
[ -d "$parent" ] && [ "$(stat -c %u "$parent")" = "$owner" ] || fail "Existing tts-models owner/type differs"
if [ -e "$target" ] || [ -L "$target" ]; then
  verify_dir "$target"
  verify_owner "$target"
  echo "STATUS=unchanged"
  exit 0
fi
mkdir -m 700 "$lock" || fail "Another deployment or its retained lock exists: $lock"
printf '%s\n' {shlex.quote(nonce)} > "$lock/owner"
mkdir -m 700 "$stage"
echo "STAGING=$stage"
for name in {files}; do
  cp "$upload/$name" "$stage/$name"
done
verify_dir "$stage"
for name in {files}; do
  chown "$owner:$group" "$stage/$name"
  chmod 600 "$stage/$name"
  label_new "$stage/$name"
done
# mkdir is exclusive. The new target stays root-owned and mode 000 until all
# hard links are verified. App readers cannot observe a partially loaded model.
# Stage and target are siblings on the resolved SD filesystem, so ln cannot
# cross filesystems and never replaces any existing entry.
mkdir -m 000 "$target" || fail "default-vits appeared concurrently; no existing target was changed"
label_new "$target"
for name in {files}; do
  ln "$stage/$name" "$target/$name"
done
verify_dir "$target"
[ "$(readlink -f "$logical")" = "$files" ] || fail "filesDir mapping changed before publication"
chown "$owner:$group" "$target"
chmod 700 "$target"
verify_owner "$target"
echo "STATUS=installed"
echo "TARGET=$target"
# Only explicitly named files created by this invocation are removed. On any
# preceding failure, retain the staging/upload/lock paths for manual inspection.
for name in {files}; do rm "$stage/$name"; done
rmdir "$stage"
[ "$(cat "$lock/owner")" = {shlex.quote(nonce)} ] || fail "Deployment lock identity changed"
rm "$lock/owner"
rmdir "$lock"
for name in {files}; do rm "$upload/$name"; done
rmdir "$upload"
'''


class Adb:
    def __init__(self, executable, serial):
        self.base = [executable, "-s", serial]

    def run(self, arguments, script=None, timeout=180):
        # Binary stdin preserves LF on Windows; text=True would translate the
        # generated script to CRLF and violate the Android shell input format.
        payload = script.encode("utf-8") if script is not None else None
        result = subprocess.run(self.base + arguments, input=payload,
            capture_output=True, timeout=timeout)
        output = result.stdout.decode("utf-8", errors="replace")
        errors = result.stderr.decode("utf-8", errors="replace")
        if result.returncode:
            raise RuntimeError((output + errors).strip() or f"ADB exit {result.returncode}")
        if errors.strip():
            print(errors.rstrip(), file=sys.stderr)
        return output

    def root(self, script):
        return self.run(["shell", "-T", "su -c " + shlex.quote("sh -s")], script=script)


def parse_state(output):
    state = dict(line.split("=", 1) for line in output.splitlines() if "=" in line)
    for key in ("UID", "GID"):
        if not re.fullmatch(r"[0-9]+", state.get(key, "")):
            raise ValueError("Cannot establish app UID/GID")
    expected = f"package:{PACKAGE} uid:{state['UID']}"
    if state.get("PACKAGE_LINE") != expected or not 10000 <= int(state["UID"]) < 100000:
        raise ValueError("PackageManager UID does not match user 0 filesDir owner")
    if not state.get("FILES", "").startswith("/") or any(ord(c) < 32 for c in state["FILES"]):
        raise ValueError("Invalid resolved filesDir")
    if state.get("SELINUX") not in ("Permissive", "Enforcing"):
        raise ValueError("Cannot establish SELinux mode")
    if not re.fullmatch(r"[A-Za-z0-9_:,.]+", state.get("CONTEXT", "")) or ":" not in state["CONTEXT"]:
        raise ValueError("Cannot establish app filesDir SELinux context")
    if state.get("STATUS") not in ("absent", "unchanged"):
        raise ValueError("Cannot establish target state")
    return state


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bundle", type=Path, required=True, help="Verified nine-file int8 bundle")
    parser.add_argument("--adb", default="adb", help="ADB executable")
    parser.add_argument("--serial", help="Explicit ADB serial; required unless --verify-only")
    parser.add_argument("--verify-only", action="store_true", help="Local hashes only; never invoke ADB")
    args = parser.parse_args()
    manifest = load_manifest()
    bundle = verify_directory(args.bundle, manifest)
    print(f"Verified {len(manifest['files'])} files / {manifest['deployment_bytes']} bytes")
    if args.verify_only:
        return
    if not args.serial or args.serial.startswith("-") or any(c.isspace() for c in args.serial):
        parser.error("Supply one explicit valid --serial")
    adb = Adb(args.adb, args.serial)
    if adb.run(["get-state"]).strip() != "device":
        raise RuntimeError("Selected serial is not an authorised Android system device")
    state = parse_state(adb.root(preflight_script(manifest)))
    print(json.dumps({"target_uri": TARGET_URI, "resolved_files_dir": state["FILES"],
        "uid": int(state["UID"]), "selinux": state["SELINUX"], "status": state["STATUS"]}))
    if state["STATUS"] == "unchanged":
        print("Existing default-vits matches every hash; no device files were changed.")
        return
    nonce = uuid.uuid4().hex
    upload = "/data/local/tmp/vormor-default-vits-upload-" + nonce
    print("Temporary upload (retained on failure): " + upload)
    adb.run(["shell", "umask 077; mkdir " + shlex.quote(upload)])
    for entry in manifest["files"]:
        adb.run(["push", str(bundle / entry["name"]), upload + "/" + entry["name"]])
    print(adb.root(deployment_script(manifest, state, upload, nonce)).rstrip())
    print("Choose 本地模型 / 应用内默认模型 in the app; speaker 0. Preferences were not changed.")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, RuntimeError, OSError, subprocess.SubprocessError) as error:
        print("Stopped without replacing an existing model: " + str(error), file=sys.stderr)
        sys.exit(1)
