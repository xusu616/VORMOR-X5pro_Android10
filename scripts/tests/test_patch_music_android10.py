import importlib.util
from pathlib import Path
import unittest


PATCH = Path(__file__).resolve().parents[1] / "patch_music_android10.py"
SPEC = importlib.util.spec_from_file_location("patch_music_android10", PATCH)
music_patch = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(music_patch)


class MusicBrowserTabsTest(unittest.TestCase):
    def test_only_embedded_tabs_are_scoped_to_current_package(self):
        constructor = "    invoke-direct {v0, v2}, Landroid/content/Intent;-><init>(Ljava/lang/String;)V"
        outside = ".method public externalPicker()V\n" + constructor + "\n.end method\n"
        tabs = (".method private getView(I)Landroid/view/View;\n    .locals 5\n"
                + constructor + "\n    return-object v0\n.end method\n")
        patched = music_patch.scope_browser_tabs(outside + tabs + outside)
        self.assertTrue(patched.startswith(outside))
        self.assertTrue(patched.endswith(outside))
        self.assertEqual(1, patched.count("->setPackage(Ljava/lang/String;)"))
        self.assertIn("getPackageName()Ljava/lang/String;", patched)

    def test_unexpected_tab_constructor_fails_instead_of_building_unfixed_apk(self):
        with self.assertRaises(ValueError):
            music_patch.scope_browser_tabs(".method private getView(I)Landroid/view/View;\n.end method")

    def test_scan_status_reads_the_nullable_volume_instead_of_assuming_a_row_means_busy(self):
        method = (".method public static isMediaScannerScanning(Landroid/content/Context;)Z\n"
                  "    if-lez v0, :idle\n    const/4 v7, 0x1\n"
                  "    :idle\n    return v7\n.end method\n")
        outside = ".method public unrelated()V\n    const/4 v7, 0x1\n.end method\n"
        fixed = music_patch.fix_media_scan_status(outside + method + outside)
        self.assertTrue(fixed.startswith(outside))
        self.assertTrue(fixed.endswith(outside))
        self.assertIn("Cursor;->moveToFirst()Z", fixed)
        self.assertIn("Cursor;->isNull(I)Z", fixed)
        self.assertIn("xor-int/lit8 v7, v0, 0x1", fixed)


if __name__ == "__main__":
    unittest.main()
