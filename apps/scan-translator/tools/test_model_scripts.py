"""Isolated filesystem/transport tests. Never starts ADB or connects to a device."""
from pathlib import Path
import hashlib
import importlib.util
import io
import json
import tempfile
import unittest
from unittest.mock import patch

from model_bundle import FILE_NAMES, PACKAGE, TARGET_URI, load_manifest, verify_directory
import model_bundle


def module(name):
    spec = importlib.util.spec_from_file_location(name.replace("-", "_"), Path(__file__).with_name(name + ".py"))
    result = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(result)
    return result


fetcher = module("fetch-default-vits-model")
deployer = module("deploy-default-vits")


class ModelScriptsTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(prefix="vormor-model-script-tests-")
        self.root = Path(self.temporary.name)
        self.bundle = self.root / "bundle"
        self.bundle.mkdir()
        entries = []
        for name in sorted(FILE_NAMES):
            content = ("isolated fixture " + name).encode()
            (self.bundle / name).write_bytes(content)
            entries.append({"name": name, "bytes": len(content), "sha256": hashlib.sha256(content).hexdigest()})
        self.manifest = {"target_uri": TARGET_URI, "package": PACKAGE, "files": entries,
            "deployment_bytes": sum(entry["bytes"] for entry in entries)}

    def tearDown(self):
        self.temporary.cleanup()  # Only the test-created temporary tree.

    def test_exact_inventory_and_hashes_pass(self):
        self.assertEqual(self.bundle, verify_directory(self.bundle, self.manifest))

    def test_changed_file_is_not_repaired(self):
        target = self.bundle / "tokens.txt"
        target.write_bytes(b"user changed")
        with self.assertRaises(ValueError):
            verify_directory(self.bundle, self.manifest)
        self.assertEqual(b"user changed", target.read_bytes())

    def test_missing_file_is_not_created(self):
        target = self.bundle / "lexicon.txt"
        target.unlink()
        with self.assertRaises(ValueError):
            verify_directory(self.bundle, self.manifest)
        self.assertFalse(target.exists())

    def test_extra_file_is_preserved(self):
        target = self.bundle / "user-notes.txt"
        target.write_bytes(b"keep")
        with self.assertRaises(ValueError):
            verify_directory(self.bundle, self.manifest)
        self.assertEqual(b"keep", target.read_bytes())

    def test_path_traversal_manifest_is_rejected(self):
        self.manifest["files"][0]["name"] = "../LICENSE"
        path = self.root / "manifest.json"
        path.write_text(json.dumps(self.manifest), encoding="utf8")
        with self.assertRaises(ValueError):
            load_manifest(path)

    def test_duplicate_manifest_is_rejected(self):
        self.manifest["files"][0] = self.manifest["files"][1]
        path = self.root / "manifest.json"
        path.write_text(json.dumps(self.manifest), encoding="utf8")
        with self.assertRaises(ValueError):
            load_manifest(path)

    def test_symlink_inventory_is_rejected_before_hash(self):
        # Windows junction/symlink privilege varies; simulate only the real I/O
        # link classifier, retaining normal disk hashes for all other checks.
        real = model_bundle.is_link
        with patch.object(model_bundle, "is_link", side_effect=lambda p: Path(p).name == "tokens.txt" or real(p)):
            with self.assertRaisesRegex(ValueError, "link"):
                verify_directory(self.bundle, self.manifest)

    def test_fetch_existing_different_stops_before_network(self):
        target = self.root / "download"
        target.write_bytes(b"user existing")
        with patch.object(fetcher.urllib.request, "urlopen") as network:
            with self.assertRaises(ValueError):
                fetcher.fetch("https://unused.invalid", target, 3, hashlib.sha256(b"new").hexdigest())
            network.assert_not_called()
        self.assertEqual(b"user existing", target.read_bytes())

    def test_fetch_existing_same_is_idempotent(self):
        target = self.root / "download"
        target.write_bytes(b"same")
        with patch.object(fetcher.urllib.request, "urlopen") as network:
            fetcher.fetch("https://unused.invalid", target, 4, hashlib.sha256(b"same").hexdigest())
            network.assert_not_called()

    def test_bad_download_never_publishes(self):
        target = self.root / "download"
        with patch.object(fetcher.urllib.request, "urlopen", return_value=io.BytesIO(b"wrong")):
            with self.assertRaises(ValueError):
                fetcher.fetch("https://unused.invalid", target, 5, hashlib.sha256(b"right").hexdigest())
        self.assertFalse(target.exists())
        self.assertEqual(1, len(list(self.root.glob(".download-*"))))

    def test_publish_race_cannot_replace_existing_file(self):
        source = self.root / "stage"
        target = self.root / "target"
        source.write_bytes(b"new")
        target.write_bytes(b"existing")
        with self.assertRaises(FileExistsError):
            target.hardlink_to(source)
        self.assertEqual(b"existing", target.read_bytes())
        self.assertEqual(b"new", source.read_bytes())

    def test_preflight_uid_mismatch_stops(self):
        output = "\n".join(("FILES=/data/sdext2/data/app/files", "UID=10117", "GID=10117",
            f"PACKAGE_LINE=package:{PACKAGE} uid:10118", "SELINUX=Permissive",
            "CONTEXT=u:object_r:app_data_file:s0:c117,c256", "STATUS=absent"))
        with self.assertRaisesRegex(ValueError, "UID"):
            deployer.parse_state(output)

    def test_preflight_accepts_apps2sd_mapping(self):
        output = "\n".join(("FILES=/data/sdext2/data/app/files", "UID=10117", "GID=10117",
            f"PACKAGE_LINE=package:{PACKAGE} uid:10117", "SELINUX=Permissive",
            "CONTEXT=u:object_r:app_data_file:s0:c117,c256", "STATUS=absent"))
        self.assertEqual("/data/sdext2/data/app/files", deployer.parse_state(output)["FILES"])

    def test_adb_sends_lf_binary_without_a_real_device(self):
        response = type("Result", (), {"stdout": b"ok\n", "stderr": b"", "returncode": 0})()
        with patch.object(deployer.subprocess, "run", return_value=response) as transport:
            self.assertEqual("ok\n", deployer.Adb("unused-adb", "fixture").root("set -e\necho ok\n"))
            call = transport.call_args
            self.assertEqual(b"set -e\necho ok\n", call.kwargs["input"])
            self.assertNotIn("text", call.kwargs)
            self.assertIn("-T", call.args[0])


if __name__ == "__main__":
    unittest.main()
