// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core.home

import com.reverie.paint.model.ProjectContributor
import com.reverie.paint.model.ReleaseNotesLocalizer
import java.io.IOException
import kotlin.test.*

class ProjectCommunityTest {
    @Test fun onlyOrdinaryAccountsCanSupplyProfileAndImageIdentifiers() {
        val list = ProjectCommunity.parse(
            """[
              {"login":"Alice-01","type":"User","id":42,"contributions":5,
               "html_url":"file:///tmp/untrusted","avatar_url":"https://example.invalid/picture.png"},
              {"login":"alice-01","type":"User","id":17,"contributions":4},
              {"login":"../invalid","type":"User"},
              {"login":"bot","type":"Bot"},
              {"login":"Guest","type":"User","id":-1,"contributions":-1}
            ]""",
        )
        assertEquals(listOf(ProjectContributor("Alice-01", 5, 42L), ProjectContributor("Guest")), list)
        assertEquals("https://github.com/Alice-01", list.first().profile)
        assertFailsWith<IllegalArgumentException> { ProjectContributor("alice?redirect") }
    }

    @Test fun offlineCreditsNeitherInventUsersNorClaimCommitCounts() {
        val source = "- (by @Alice-01 in #3) (by @alice-01 in #4) (by @test/path in #5) @mention (by @Bob in #6)"
        val list = ProjectContributor.fromCredits(source)
        assertEquals(listOf(ProjectContributor("Alice-01"), ProjectContributor("Bob")), list)
        assertTrue(ProjectContributor.fromCredits("# Releases").isEmpty())
    }

    @Test fun missingAndEmptyAssetsFallBackToTheOtherBundledLanguage() {
        val tried = mutableListOf<String>()
        val text = ReleaseNotesLocalizer.loadBundled(true) {
            tried += it
            if (it == "CHANGELOG_ZH.md") throw IOException("Unavailable")
            "# Changelog\r\n\r\n---\r\n## v3\r\n- Test".byteInputStream()
        }
        assertEquals(listOf("CHANGELOG_ZH.md", "CHANGELOG.md"), tried)
        assertEquals("## v3\n- Test", text)
        assertEquals("", ReleaseNotesLocalizer.loadBundled(false) { null })
        assertEquals("## v2", ReleaseNotesLocalizer.loadBundled(false) {
            (if (it == "CHANGELOG.md") "# Title" else "## v2").byteInputStream()
        })
    }
}
