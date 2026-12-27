// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** Only account names are accepted. Neither profiles nor images come from arbitrary response URLs. */
data class ProjectContributor(val login: String, val contributions: Int? = null, val avatarId: Long? = null) {
    init {
        require(validLogin.matches(login))
    }

    val profile: String get() = "https://github.com/$login"

    companion object {
        val validLogin = Regex("[a-zA-Z0-9][a-zA-Z0-9-]{0,38}")
        private val credit = Regex("""\(by @([a-zA-Z0-9-]{1,39}) in #\d+\)""")

        /** Credits identify people, not the total number of their commits. */
        fun fromCredits(markdown: String): List<ProjectContributor> = credit.findAll(markdown)
            .map { it.groupValues[1] }.filter(validLogin::matches)
            .distinctBy { it.lowercase() }.map { ProjectContributor(it) }.toList()
    }
}
