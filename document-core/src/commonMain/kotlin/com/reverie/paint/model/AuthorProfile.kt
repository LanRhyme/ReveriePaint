// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.uuid.Uuid

/** Local identity used when signing exports. Never install the author of an opened file as a preset. */
data class AuthorProfile(
    val enabled: Boolean = true,
    val name: String = "",
    val nickname: String = "",
    val organization: String = "",
    val email: String = "",
    val website: String = "",
    val copyright: String = "",
) {
    val artist get() = name.trim().ifEmpty { nickname.trim() }

    fun isEmpty() = name.isBlank() && nickname.isBlank() && organization.isBlank() &&
        email.isBlank() && website.isBlank() && copyright.isBlank()

    fun isNotEmpty() = !isEmpty()

    fun forExport() = takeIf { enabled && isNotEmpty() }

    fun toJson(): String = encodeAuthor(this)

    companion object {
        fun fromJson(json: String?) = decodeAuthor(json) ?: AuthorProfile()
    }
}

data class AuthorProfilePreset(
    val id: String = Uuid.random().toString(),
    val name: String = "",
    val profile: AuthorProfile = AuthorProfile(),
) {
    fun toJson(): String = encodeAuthorPreset(this)

    companion object {
        fun fromJson(json: String?) = decodeAuthorPreset(json)
        fun listToJson(presets: List<AuthorProfilePreset>) = encodeAuthorPresets(presets)
        fun listFromJson(json: String?) = decodeAuthorPresets(json)
    }
}

internal expect fun encodeAuthor(profile: AuthorProfile): String
internal expect fun decodeAuthor(json: String?): AuthorProfile?
internal expect fun encodeAuthorPreset(preset: AuthorProfilePreset): String
internal expect fun decodeAuthorPreset(json: String?): AuthorProfilePreset?
internal expect fun encodeAuthorPresets(presets: List<AuthorProfilePreset>): String
internal expect fun decodeAuthorPresets(json: String?): List<AuthorProfilePreset>

/** Immutable, nonempty selection. An empty name on the initial preset uses the current locale's default. */
@ConsistentCopyVisibility
data class AuthorProfiles private constructor(
    val presets: List<AuthorProfilePreset>,
    val activeId: String,
) {
    val active: AuthorProfilePreset = presets.first { it.id == activeId }

    fun update(profile: AuthorProfile) = copy(
        presets = presets.map { if (it.id == activeId) it.copy(profile = profile) else it },
    )

    fun select(id: String) = if (presets.any { it.id == id }) copy(activeId = id) else this

    fun create(name: String): AuthorProfiles {
        val preset = AuthorProfilePreset(name = name.trim(), profile = active.profile)
        return copy(presets = presets + preset, activeId = preset.id)
    }

    fun duplicate(id: String, name: String): AuthorProfiles {
        val source = presets.find { it.id == id } ?: return this
        return copy(presets = presets + AuthorProfilePreset(name = name, profile = source.profile))
    }

    fun rename(id: String, name: String): AuthorProfiles {
        if (name.isBlank()) return this
        return copy(presets = presets.map { if (it.id == id) it.copy(name = name.trim()) else it })
    }

    fun delete(id: String): AuthorProfiles {
        if (presets.size <= 1) return this
        val remaining = presets.filterNot { it.id == id }
        return copy(presets = remaining, activeId = if (activeId == id) remaining.first().id else activeId)
    }

    companion object {
        fun restore(
            presets: List<AuthorProfilePreset> = emptyList(),
            activeId: String? = null,
            defaultName: String = "",
            legacy: AuthorProfile = AuthorProfile(),
        ): AuthorProfiles {
            val valid = presets.filter { it.id.isNotBlank() }.distinctBy { it.id }.ifEmpty {
                listOf(AuthorProfilePreset("default", defaultName, legacy))
            }
            return AuthorProfiles(valid, valid.find { it.id == activeId }?.id ?: valid.first().id)
        }
    }
}
