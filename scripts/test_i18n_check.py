# SPDX-License-Identifier: GPL-3.0-or-later

import unittest

from i18n_check import persisted_key_findings


class PersistedKeyTest(unittest.TestCase):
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
