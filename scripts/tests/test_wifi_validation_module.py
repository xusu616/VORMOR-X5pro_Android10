"""Exercise the module lifecycle with temporary settings and module directories."""
from pathlib import Path
import os
import shutil
import subprocess
import tempfile
import unittest


REPO = Path(__file__).resolve().parents[2]
SOURCE = REPO / "modules/m19x6-wifi-validation-off/network-validation.sh"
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
  get) if test -f "$MOCK_SETTING"; then cat "$MOCK_SETTING"; else echo null; fi ;;
  put) test ! -f "$MOCK_FAILURE" || exit 1; printf '%s\\n' "$4" > "$MOCK_SETTING" ;;
  delete) test ! -f "$MOCK_FAILURE" || exit 1; rm -f "$MOCK_SETTING" ;;
  *) exit 2 ;;
esac
""", encoding="ascii")
        getprop_mock = self.commands / "getprop"
        getprop_mock.write_text("#!/bin/sh\necho 1\n", encoding="ascii")
        for command in (settings_mock, getprop_mock):
            command.chmod(0o755)
        self.helper = self.root / "helper.sh"
        source = SOURCE.read_text(encoding="utf-8")
        for original, replacement in (
            ("/data/adb/modules/m19x6_wifi_validation_off", self.module.as_posix()),
            ("/data/adb/m19x6_wifi_validation_off", self.state.as_posix()),
            ("/data/adb/service.d/m19x6-wifi-validation-off.sh", self.helper.as_posix()),
        ):
            source = source.replace(original, replacement)
        self.helper.write_text(source, encoding="utf-8", newline="\n")
        self.environment = os.environ.copy()
        self.failure = self.root / "write-failure"
        self.environment.update(MOCK_SETTING=self.settings.as_posix(), MOCK_FAILURE=self.failure.as_posix())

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


if __name__ == "__main__":
    unittest.main()
