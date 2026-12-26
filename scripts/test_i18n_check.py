# SPDX-License-Identifier: GPL-3.0-or-later

import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from i18n_check import check_string_set, persisted_key_findings


class ComposeResourcesTest(unittest.TestCase):
    def test_multiple_files_share_one_namespace_per_locale(self):
        with tempfile.TemporaryDirectory() as tmp, patch("i18n_check.REPO_ROOT", Path(tmp)):
            en = Path(tmp) / "values"
            zh = Path(tmp) / "values-zh-rCN"
            en.mkdir()
            zh.mkdir()

            def write(path, key, value):
                path.write_text(f'<resources><string name="{key}">{value}</string></resources>', encoding="utf-8")

            write(en / "first.xml", "one", "Page %1$d")
            write(en / "second.xml", "two", "Close")
            write(zh / "other.xml", "one", "第 %1$d 页")
            write(zh / "second.xml", "two", "关闭")
            self.assertEqual([], check_string_set(en, zh))
            write(zh / "second.xml", "one", "%1$s")
            errors = [item.detail for item in check_string_set(en, zh)]
            self.assertIn("missing zh-rCN key: two", errors)
            self.assertIn("duplicate string key: one", errors)
            self.assertTrue(any("placeholder mismatch" in error for error in errors))


class PersistedKeyTest(unittest.TestCase):
    def test_check_desktop_preferences_but_not_system_properties(self):
        diff = """+++ b/desktop/DesktopPreferences.kt
+setProperty("badKey", "test")
+setProperty("good_key", "test")
+setProperty("recent_$i", file.path)
+++ b/other/Main.kt
+System.setProperty("file.encoding", "UTF-8")
"""
        result = persisted_key_findings(diff)
        self.assertEqual(1, len(result))
        self.assertIn("badKey", result[0].detail)

    def test_changing_the_value_keeps_the_existing_preference(self):
        diff = """+++ b/UiConfig.kt
@@ -191 +191 @@
-    .putString("floatingUi_topBarActions", actions.joinToString(",") { it.id })
+    .putString("floatingUi_topBarActions", ids.joinToString(","))
"""
        self.assertEqual([], persisted_key_findings(diff))

    def test_new_key_alongside_an_existing_key_is_checked(self):
        diff = """+++ b/Config.kt
-    .putInt("oldName", 0)
+    .putInt("oldName", 1).putInt("newName", 2).putInt("valid_name", 3)
"""
        findings = persisted_key_findings(diff)
        self.assertEqual(1, len(findings))
        self.assertIn("newName", findings[0].detail)

    def test_an_extra_write_cannot_reuse_an_existing_exemption(self):
        diff = """+++ b/Config.kt
+    .putString("oldName", first)
@@ -8 +9 @@
-    .putString("oldName", old)
+    .putString("oldName", second)
"""
        self.assertEqual(1, len(persisted_key_findings(diff)))

    def test_removed_keys_do_not_exempt_another_file(self):
        diff = """+++ b/A.kt
+    .putBoolean("badName", true)
diff --git a/B.kt b/B.kt
--- a/B.kt
+++ /dev/null
-    .putBoolean("badName", false)
"""
        self.assertEqual(["A.kt"], [f.file for f in persisted_key_findings(diff)])

    def test_trailing_underscore_only_allowed_for_prefixes(self):
        diff = """+++ b/Config.kt
+const val CACHE_KEY_PREFIX = "cache_"
+const val ITEM_KEY = "item_"
+const val OTHER_KEY_PREFIX = "bad__"
"""
        self.assertEqual(2, len(persisted_key_findings(diff)))


if __name__ == "__main__":
    unittest.main()
