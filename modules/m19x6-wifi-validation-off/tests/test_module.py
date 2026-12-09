"""Exercise the module lifecycle with temporary settings and module directories."""
from pathlib import Path
import os
import shutil
import subprocess
import tempfile
import unittest
import zipfile
import sys


MODULE = Path(__file__).resolve().parents[1]
SOURCE = MODULE / "network-validation.sh"
GIT = shutil.which("git")
BASH = Path(GIT).resolve().parent.parent / "bin/bash.exe" if os.name == "nt" and GIT else shutil.which("bash")


@unittest.skipUnless(BASH and Path(BASH).is_file(), "A POSIX shell is required")
class WifiValidationModuleTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.state = self.root / "state"
        self.state.mkdir()
        self.module = self.root / "module"
        self.module.mkdir()
        self.settings = self.root / "setting"
        self.settings.write_text("1\n", encoding="ascii")
        self.commands = self.root / "commands"
        self.commands.mkdir()
        settings_mock = self.commands / "settings"
        settings_mock.write_text("""#!/bin/sh
test "$2" = global && test "$3" = captive_portal_mode || exit 2
case "$1" in
  get)
    if test ! -f "$MOCK_SETTING"; then echo null
    elif test -f "$MOCK_BAD_READBACK" && test "$(cat "$MOCK_SETTING")" = 0; then echo 2
    else cat "$MOCK_SETTING"; fi ;;
  put)
    test ! -f "$MOCK_FAILURE" || exit 1
    test ! -f "$MOCK_IGNORE_WRITES" || exit 0
    printf '%s\\n' "$4" > "$MOCK_SETTING" ;;
  delete) test ! -f "$MOCK_FAILURE" || exit 1; rm -f "$MOCK_SETTING" ;;
  *) exit 2 ;;
esac
""", encoding="ascii", newline="\n")
        getprop_mock = self.commands / "getprop"
        getprop_mock.write_text("""#!/bin/sh
case "$1" in
  ro.build.version.sdk) printf '%s\\n' "$MOCK_SDK" ;;
  sys.boot_completed) echo 1 ;;
  *) exit 2 ;;
esac
""", encoding="ascii", newline="\n")
        service_mock = self.commands / "service"
        service_mock.write_text("""#!/bin/sh
if test "$MOCK_SERVICE_PRESENT" = 1; then echo 'Service settings: found'
else echo 'Service settings: not found'; fi
""", encoding="ascii", newline="\n")
        busybox_mock = self.commands / "busybox"
        # Host tests simulate the applet boundary. Actual flock belongs to Magisk BusyBox.
        busybox_mock.write_text("""#!/bin/sh
case "$1" in
  --list) printf '%s\\n' "$MOCK_APPLETS" ;;
  flock) test ! -f "$MOCK_LOCK_FAILURE" ;;
  *) exit 2 ;;
esac
""", encoding="ascii", newline="\n")
        shell_mock = self.commands / "sh"
        shell_mock.write_text('#!/bin/sh\nexec /bin/sh "$@"\n', encoding="ascii", newline="\n")
        for command in (settings_mock, getprop_mock, service_mock, busybox_mock, shell_mock):
            command.chmod(0o755)
        self.helper = self.root / "helper.sh"
        self.replacements = (
            ("/data/adb/modules/m19x6_wifi_validation_off", self.module.as_posix()),
            ("/data/adb/m19x6_wifi_validation_off", self.state.as_posix()),
            ("/data/adb/service.d/m19x6-wifi-validation-off.sh", self.helper.as_posix()),
            ("/data/adb/magisk/busybox", busybox_mock.as_posix()),
            ("/data/adb/service.d", (self.root / "service.d").as_posix()),
            ("/system/bin/", self.commands.as_posix() + "/"),
        )
        source = self.rewrite_paths(SOURCE.read_text(encoding="utf-8"))
        self.helper.write_text(source, encoding="utf-8", newline="\n")
        self.environment = os.environ.copy()
        self.failure = self.root / "write-failure"
        self.environment.update(
            MOCK_SETTING=self.settings.as_posix(), MOCK_FAILURE=self.failure.as_posix(),
            MOCK_BAD_READBACK=(self.root / "bad-readback").as_posix(),
            MOCK_IGNORE_WRITES=(self.root / "ignore-writes").as_posix(),
            MOCK_LOCK_FAILURE=(self.root / "lock-failure").as_posix(),
            MOCK_SDK="29", MOCK_SERVICE_PRESENT="1", MOCK_APPLETS="flock",
        )

    def rewrite_paths(self, source):
        for original, replacement in self.replacements:
            source = source.replace(original, replacement)
        return source

    def run_helper(self, operation="boot", success=True):
        # Git Bash uses POSIX PATH entries, while Python supplies Windows paths.
        runner = 'PATH="$(cygpath -u "$1"):$PATH"; export PATH; sh "$2" "$3"' if os.name == "nt" else \
            'PATH="$1:$PATH"; export PATH; sh "$2" "$3"'
        result = subprocess.run([str(BASH), "--noprofile", "--norc", "-c", runner, "test-module",
                                 self.commands.as_posix(), self.helper.as_posix(), operation],
                                env=self.environment, text=True, capture_output=True)
        if success:
            self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        else:
            self.assertNotEqual(0, result.returncode)
        return result

    def run_installer(self, success=True):
        for name in ("network-validation.sh", "action.sh"):
            source = self.rewrite_paths((MODULE / name).read_text(encoding="utf-8"))
            (self.module / name).write_text(source, encoding="utf-8", newline="\n")
        source = self.rewrite_paths((MODULE / "customize.sh").read_text(encoding="utf-8"))
        installer = self.root / "installer.sh"
        installer.write_text(source, encoding="utf-8", newline="\n")
        self.environment.update(BOOTMODE="true", MODPATH=self.module.as_posix())
        runner = '''abort() { echo "$*" >&2; exit 1; }
ui_print() { echo "$*"; }
set_perm() { chmod "$4" "$1"; }
. "$1"
'''
        result = subprocess.run([str(BASH), "--noprofile", "--norc", "-c", runner,
                                 "test-installer", installer.as_posix()],
                                env=self.environment, text=True, capture_output=True)
        if success:
            self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        else:
            self.assertNotEqual(0, result.returncode)
        return result

    def test_missing_settings_path_refuses_before_creating_state(self):
        (self.commands / "settings").unlink()
        self.state.rmdir()
        self.run_installer(success=False)
        self.assertFalse(self.state.exists())
        self.assertEqual("1\n", self.settings.read_text())

    def test_missing_magisk_path_refuses_installation(self):
        (self.commands / "busybox").unlink()
        self.state.rmdir()
        self.run_installer(success=False)
        self.assertFalse(self.state.exists())

    def test_missing_settings_service_refuses_installation(self):
        self.environment["MOCK_SERVICE_PRESENT"] = "0"
        self.state.rmdir()
        self.run_installer(success=False)
        self.assertFalse(self.state.exists())

    def test_old_android_refuses_installation(self):
        self.environment["MOCK_SDK"] = "25"
        self.state.rmdir()
        self.run_installer(success=False)
        self.assertFalse(self.state.exists())

    def test_invalid_android_property_refuses_installation(self):
        self.environment["MOCK_SDK"] = ""
        self.run_helper("--check", success=False)
        self.assertEqual("1\n", self.settings.read_text())

    def test_missing_flock_applet_refuses_installation(self):
        self.environment["MOCK_APPLETS"] = "cat"
        self.state.rmdir()
        self.run_installer(success=False)
        self.assertFalse(self.state.exists())

    def test_android_eight_and_newer_interfaces_are_accepted(self):
        for sdk in ("26", "29", "36"):
            with self.subTest(sdk=sdk):
                self.environment["MOCK_SDK"] = sdk
                self.run_helper("--check")

    def test_installer_retains_version_one_original(self):
        (self.state / "original-mode").write_text("2\n")
        self.settings.write_text("0\n")
        self.run_installer()
        self.assertEqual("2\n", (self.state / "original-mode").read_text())
        self.run_helper("--restore")
        self.assertEqual("2\n", self.settings.read_text())

    def test_ignored_writes_refuse_installation(self):
        (self.root / "ignore-writes").touch()
        self.run_installer(success=False)
        self.assertEqual("1\n", self.settings.read_text())

    def test_failed_readback_rolls_back_actual_write(self):
        (self.root / "bad-readback").touch()
        self.run_helper("--enable", success=False)
        self.assertEqual("1\n", self.settings.read_text())

    def test_lock_failure_stops_before_creating_original_or_writing_setting(self):
        (self.root / "lock-failure").touch()
        self.run_helper("--enable", success=False)
        self.assertFalse((self.state / "original-mode").exists())
        self.assertEqual("1\n", self.settings.read_text())

    def test_removed_module_restores_even_after_android_downgrade(self):
        self.run_helper("--enable")
        self.environment["MOCK_SDK"] = "25"
        self.module.rmdir()
        self.run_helper()
        self.assertEqual("1\n", self.settings.read_text())

    def test_reinstall_retains_original_and_action_restore(self):
        self.run_helper("--enable")
        self.run_helper("--enable")
        self.assertEqual("0\n", self.settings.read_text())
        self.assertEqual("1\n", (self.state / "original-mode").read_text())
        self.run_helper("--restore")
        self.assertEqual("1\n", self.settings.read_text())
        self.assertFalse((self.state / "original-mode").exists())

    def test_unset_setting_restored_by_deleting_only_that_setting(self):
        self.settings.unlink()
        self.run_helper("--enable")
        self.run_helper("--restore")
        self.assertFalse(self.settings.exists())

    def test_disabled_then_reenabled_captures_new_baseline(self):
        self.run_helper("--enable")
        (self.module / "disable").touch()
        self.run_helper()
        self.assertEqual("1\n", self.settings.read_text())
        self.assertTrue(self.helper.is_file())
        (self.module / "disable").unlink()
        self.settings.write_text("2\n")
        self.run_helper()
        self.run_helper("--restore")
        self.assertEqual("2\n", self.settings.read_text())

    def test_removed_module_restores_and_removes_helper(self):
        self.run_helper("--enable")
        self.module.rmdir()
        self.run_helper()
        self.assertEqual("1\n", self.settings.read_text())
        self.assertFalse(self.helper.exists())

    def test_pending_removal_restores(self):
        self.run_helper("--enable")
        (self.module / "remove").touch()
        self.run_helper()
        self.assertEqual("1\n", self.settings.read_text())

    def test_newer_external_change_survives_restore(self):
        self.run_helper("--enable")
        self.settings.write_text("2\n")
        self.run_helper("--restore")
        self.assertEqual("2\n", self.settings.read_text())

    def test_failed_restore_preserves_recovery_state(self):
        self.run_helper("--enable")
        self.failure.touch()
        self.run_helper("--restore", success=False)
        self.assertEqual("1\n", (self.state / "original-mode").read_text())
        self.failure.unlink()
        self.run_helper("--restore")
        self.assertEqual("1\n", self.settings.read_text())

    def test_failed_enable_retains_original_without_changing_setting(self):
        self.failure.touch()
        self.run_helper("--enable", success=False)
        self.assertEqual("1\n", self.settings.read_text())
        self.assertEqual("1\n", (self.state / "original-mode").read_text())

    def test_invalid_saved_value_is_reported_without_writing(self):
        (self.state / "original-mode").write_text("invalid\n")
        self.run_helper("--enable", success=False)
        self.assertEqual("1\n", self.settings.read_text())


class ModuleArchiveTest(unittest.TestCase):
    def test_committed_archive_matches_current_source(self):
        with zipfile.ZipFile(MODULE / "AOSP-WiFi-Validation-Off-1.1.zip") as archive:
            self.assertIsNone(archive.testzip())
            self.assertEqual({"module.prop", "customize.sh", "network-validation.sh", "action.sh", "README.md", "LICENSE"},
                             set(archive.namelist()))
            for name in archive.namelist():
                expected = (MODULE / name).read_bytes().replace(b"\r\n", b"\n")
                self.assertEqual(expected, archive.read(name))

    def test_copied_directory_builds_reproducibly(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            copied = root / "copied-module"
            copied.mkdir()
            for name in ("build.py", "module.prop", "customize.sh", "network-validation.sh", "action.sh", "README.md", "LICENSE"):
                shutil.copyfile(MODULE / name, copied / name)
            for name in ("first.zip", "second.zip"):
                result = subprocess.run([sys.executable, str(copied / "build.py"), "--output", str(root / name)],
                                        text=True, capture_output=True)
                self.assertEqual(0, result.returncode, result.stdout + result.stderr)
            self.assertEqual((root / "first.zip").read_bytes(), (root / "second.zip").read_bytes())


if __name__ == "__main__":
    unittest.main()
