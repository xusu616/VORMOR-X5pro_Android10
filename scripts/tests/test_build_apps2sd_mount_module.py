import importlib.util
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile

PATH = Path(__file__).resolve().parents[1] / "build_apps2sd_mount_module.py"
SPEC = importlib.util.spec_from_file_location("build_apps2sd_mount_module", PATH)
MODULE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MODULE)


class MountModuleTests(unittest.TestCase):
    def test_rom_storage_gate_precedes_package_scanning_and_preserves_failure(self):
        ramdisk = PATH.parents[1] / "configs/ramdisk"
        prepare = (ramdisk / "android10-prepare-test.sh").read_text()
        mount_call = '/system/bin/sh /android10-apps2sd-mount.sh "$apps2sd_config" || fail'
        self.assertIn(mount_call, prepare)
        self.assertLess(prepare.index(mount_call), prepare.index('setprop sys.android10.test_storage_ready 1'))
        self.assertIn('apps2sd_config=/data/adb/vormor-storage', prepare)
        self.assertNotIn('/data/adb/modules/', prepare)
        rom_script = (ramdisk / "android10-apps2sd-mount.sh").read_text()
        self.assertIn('[ "$(mount_source /data)" = /dev/block/loop7 ] || fail', rom_script)
        identity_check = '[ "$(/system/bin/cat /sys/block/mmcblk1/device/cid)"'
        self.assertEqual(MODULE.POST_FS_DATA.split(identity_check, 1)[1],
                         rom_script.split(identity_check, 1)[1])

    def test_optional_module_does_not_mount_over_ready_rom_storage(self):
        script = MODULE.POST_FS_DATA
        branch = script.index('getprop sys.apps2sd.mount_owner')
        self.assertGreater(branch, script.index('p3 UUID mismatch'))
        self.assertLess(branch, script.index('Mountpoint already has another mount owner'))
        self.assertIn('ROM storage owner has an unexpected mount source', script)
        self.assertIn('ROM storage owner is not ready', script)

    def identity(self):
        return MODULE.validate_identity("a" * 32, 2048, 4096, 8192,
                                        "f27ff45d-55dc-4b37-93bd-b8efdb35f7e1")

    def test_external_identity_rejects_shell_injection_and_invalid_geometry(self):
        with self.assertRaises(ValueError):
            MODULE.validate_identity("a" * 31 + ";", 1, 1, 8,
                                     "f27ff45d-55dc-4b37-93bd-b8efdb35f7e1")
        with self.assertRaises(ValueError):
            MODULE.validate_identity("a" * 32, 2048, 8192, 8192,
                                     "f27ff45d-55dc-4b37-93bd-b8efdb35f7e1")
        with self.assertRaises(ValueError):
            MODULE.validate_identity("a" * 32, 1, 1, 8,
                                     "00000000-0000-0000-0000-000000000000")

    def test_all_identity_checks_precede_the_only_setrw_and_mount(self):
        script = MODULE.POST_FS_DATA
        change = script.index('/system/bin/blockdev --setrw "$PARTITION"')
        for required in ("SD CID mismatch", "SD capacity mismatch", "p3 start sector mismatch",
                         "p3 length mismatch", "p3 UUID mismatch", "p3 is not ext4",
                         "p3 is already mounted elsewhere", "Expected Android 10 userdata on loop7 or internal p23"):
            self.assertLess(script.index(required), change)
        self.assertEqual(script.count("--setrw"), 1)
        self.assertIn("PARTITION=/dev/block/mmcblk1p3", script)
        for forbidden in ("mkfs", "mke2fs", "fsck", "reboot", "--setrw /dev/block/mmcblk0",
                          "while true", "sleep ", "cp /data", "pm clear", "uninstall"):
            self.assertNotIn(forbidden, script)

    def test_internal_userdata_can_boot_without_an_approved_card(self):
        script = MODULE.POST_FS_DATA
        self.assertIn('/dev/block/loop7|/dev/block/mmcblk0p23)', script)
        load_identity = script.index('. "$MODDIR/identity.conf"')
        for message in ('no SD p3 is available', 'no approved SD identity is configured'):
            start = script.index(message)
            self.assertLess(script.index('exit 0', start), load_identity)

    def test_uuid_mismatch_does_not_silently_accept_old_media(self):
        self.assertIn('[ "$actual_uuid" = "$EXPECTED_UUID" ] || fail', MODULE.POST_FS_DATA)
        self.assertIn("sys.apps2sd.mount_state blocked", MODULE.POST_FS_DATA)
        self.assertIn("--setro", MODULE.POST_FS_DATA)

    def test_fresh_ext4_root_is_labeled_after_mount_before_ready(self):
        script = MODULE.POST_FS_DATA
        mounted = script.index('mount_owned=1')
        label = script.index('/system/bin/restorecon "$MOUNTPOINT"', mounted)
        ready = script.index('/system/bin/setprop sys.apps2sd.mount_state ready')
        self.assertLess(mounted, label)
        self.assertLess(label, ready)
        self.assertNotIn('restorecon -R', script)

    def test_generated_archive_preserves_executable_modes_and_explicit_identity(self):
        with tempfile.TemporaryDirectory() as temp:
            output = Path(temp) / "module"
            archive = MODULE.generate(output, self.identity())
            self.assertEqual(archive.name, "M19X6-Apps2SD-identity-mount-v1.1.zip")
            with zipfile.ZipFile(archive) as z:
                self.assertIn(b"version=1.1\n", z.read("module.prop"))
                self.assertIn("post-fs-data.sh", z.namelist())
                self.assertNotIn("service.sh", z.namelist())
                self.assertEqual((z.getinfo("post-fs-data.sh").external_attr >> 16) & 0o777,
                                 0o755)
                self.assertIn(self.identity()["uuid"].encode(), z.read("identity.conf"))
                self.assertEqual(z.testzip(), None)
            with self.assertRaises(FileExistsError):
                MODULE.generate(output, self.identity())

    def test_invalid_installer_stops_before_creating_outputs(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            installer = root / "installer"
            installer.write_text("unexpected")
            output = root / "module"
            with self.assertRaises(ValueError):
                MODULE.generate(output, self.identity(), installer)
            self.assertFalse(output.exists())


if __name__ == "__main__":
    unittest.main()
