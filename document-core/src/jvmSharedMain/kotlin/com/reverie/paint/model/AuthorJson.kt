// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Retain Android's existing JSON keys. JSON strings may contain escaped quotes, braces and newlines. */
internal fun AuthorProfile.jsonObject() = JSONObject().apply {
    put("enabled", enabled)
    put("name", name)
    put("nickname", nickname)
    put("organization", organization)
    put("email", email)
    put("website", website)
    put("copyright", copyright)
}

internal fun JSONObject.authorProfile() = AuthorProfile(
    enabled = opt("enabled") as? Boolean ?: true,
    name = opt("name") as? String ?: "",
    nickname = opt("nickname") as? String ?: "",
    organization = opt("organization") as? String ?: "",
    email = opt("email") as? String ?: "",
    website = opt("website") as? String ?: "",
    copyright = opt("copyright") as? String ?: "",
)

internal actual fun encodeAuthor(profile: AuthorProfile): String = profile.jsonObject().toString()

private fun decodeObject(json: String?): JSONObject? = try {
    if (json.isNullOrBlank()) null else JSONObject(json)
} catch (_: JSONException) {
    null
}

internal actual fun decodeAuthor(json: String?) = decodeObject(json)?.authorProfile()

private fun AuthorProfilePreset.jsonObject() = JSONObject().apply {
    put("id", id)
    put("name", name)
    put("profile", profile.jsonObject())
}

private fun JSONObject.authorPreset(): AuthorProfilePreset? {
    val name = opt("name") as? String ?: ""
    val profile = optJSONObject("profile")?.authorProfile() ?: AuthorProfile()
    val id = opt("id") as? String ?: ""
    return when {
        id.isNotBlank() -> AuthorProfilePreset(id, name, profile)
        name.isNotBlank() || profile.isNotEmpty() -> AuthorProfilePreset(name = name, profile = profile)
        else -> null
    }
}

internal actual fun encodeAuthorPreset(preset: AuthorProfilePreset): String = preset.jsonObject().toString()

internal actual fun decodeAuthorPreset(json: String?) = decodeObject(json)?.authorPreset()

internal actual fun encodeAuthorPresets(presets: List<AuthorProfilePreset>): String = JSONArray().apply {
    for (preset in presets) put(preset.jsonObject())
}.toString()

internal actual fun decodeAuthorPresets(json: String?): List<AuthorProfilePreset> {
    if (json.isNullOrBlank()) return emptyList()
    val array = try {
        JSONArray(json)
    } catch (_: JSONException) {
        return emptyList()
    }
    return (0 until array.length()).mapNotNull { array.optJSONObject(it)?.authorPreset() }
}
