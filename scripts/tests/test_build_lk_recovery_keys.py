"""Exercise host image boundaries without distributing the OEM LK binary."""
from pathlib import Path
import hashlib
import json
import struct
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import build_lk_recovery_keys as lk


def source_fixture():
    image = bytearray(lk.PARTITION_BYTES)
    struct.pack_into("<II", image, 0, 0x58881688, lk.PAYLOAD_BYTES)
    image[8:11] = b"lk\0"
    struct.pack_into("<III", image, 48, 0x58891689, lk.HEADER_BYTES, 1)
    image[lk.HEADER_BYTES:lk.HEADER_BYTES + lk.PAYLOAD_BYTES] = bytes(
        index % 251 for index in range(lk.PAYLOAD_BYTES))
    start = lk.HEADER_BYTES + lk.PATCH_START
    image[start:start + len(lk.ORIGINAL_BYTES)] = lk.ORIGINAL_BYTES
    return bytes(image)


class LkImageBuilderTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.source = self.root / "original.img"
        self.original = source_fixture()
        self.source.write_bytes(self.original)

    def test_unknown_input_is_rejected_before_creating_output(self):
        output = self.root / "output"
        with self.assertRaises(ValueError):
            lk.build(self.source, output)
        self.assertFalse(output.exists())

    def test_every_byte_outside_patch_and_the_rollback_are_preserved(self):
        output = self.root / "output"
        with mock.patch.object(lk, "EXPECTED_SHA", hashlib.sha256(self.original).hexdigest()):
            manifest = lk.build(self.source, output)
        patched = (output / lk.PATCHED_NAME).read_bytes()
        start, end = lk.HEADER_BYTES + lk.PATCH_START, lk.HEADER_BYTES + lk.PATCH_END
        self.assertEqual(self.original[:start], patched[:start])
        self.assertEqual(self.original[end:], patched[end:])
        self.assertEqual(self.original, (output / lk.ROLLBACK_NAME).read_bytes())
        for entry in manifest["images"].values():
            data = (output / entry["name"]).read_bytes()
            self.assertEqual(entry["sha256"], hashlib.sha256(data).hexdigest())
            self.assertEqual(entry["bytes"], len(data))

    def test_existing_output_and_its_contents_are_never_replaced(self):
        output = self.root / "output"
        output.mkdir()
        sentinel = output / "user-backup.img"
        sentinel.write_bytes(b"preserve me")
        with mock.patch.object(lk, "EXPECTED_SHA", hashlib.sha256(self.original).hexdigest()):
            with self.assertRaises(FileExistsError):
                lk.build(self.source, output)
        self.assertEqual(b"preserve me", sentinel.read_bytes())
        self.assertEqual([sentinel], list(output.iterdir()))

    def test_nonzero_trailer_is_rejected_instead_of_discarded(self):
        image = bytearray(self.original)
        image[-1] = 1
        with mock.patch.object(lk, "EXPECTED_SHA", hashlib.sha256(image).hexdigest()):
            with self.assertRaisesRegex(ValueError, "trailer"):
                lk.patched_lk(bytes(image))


if __name__ == "__main__":
    unittest.main()
