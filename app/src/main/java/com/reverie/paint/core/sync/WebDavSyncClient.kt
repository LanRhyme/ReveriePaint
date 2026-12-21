/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.sync

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

internal class WebDavSyncClient(
    serverUrl: String,
    private val username: String,
    private val password: String,
    private val client: OkHttpClient = OkHttpClient(),
) : SyncClient {
    private val baseUrl: HttpUrl =
        serverUrl.trim().toHttpUrlOrNull()
            ?: throw SyncException(SyncException.Kind.PROTOCOL, "Invalid server URL: $serverUrl")

    /** Only an explicit connection can create folders. Never fall back to the parent on failure. */
    fun inFolder(folder: String, create: Boolean = false): WebDavSyncClient {
        val path = SyncFolder.normalize(folder)
            ?: throw SyncException(SyncException.Kind.PROTOCOL, "Invalid sync folder")
        val target = if (path.isEmpty()) this else WebDavSyncClient(urlFor(path).toString(), username, password, client)
        var root = target.stat("")
        if (root == null && create && path.isNotEmpty()) {
            requireDirectory(stat(""))
            var current = ""
            for (segment in path.split('/')) {
                current = if (current.isEmpty()) segment else "$current/$segment"
                val entry = stat(current)
                if (entry == null) mkdir(current) else requireDirectory(entry)
            }
            // MKCOL can return 405 for an existing file or an unsupported operation.
            root = target.stat("")
        }
        requireDirectory(root)
        return target
    }

    private fun requireDirectory(entry: RemoteEntry?) {
        if (entry == null) throw SyncException(SyncException.Kind.NOT_FOUND, "Sync folder missing")
        if (!entry.isDirectory) throw SyncException(SyncException.Kind.PROTOCOL, "Expected a DAV collection")
    }

    override fun list(remotePath: String): List<RemoteEntry> {
        val xml = propfind(remotePath, depth = "1", trailingSlash = true)
        val basePath = baseUrl.encodedPath
        return WebDavMultistatus
            .parse(xml)
            .mapNotNull { res ->
                val rel = WebDavMultistatus.relativePathFromHref(res.href, basePath) ?: return@mapNotNull null
                if (rel.isEmpty() || rel == remotePath.trim('/')) return@mapNotNull null
                RemoteEntry(
                    path = rel,
                    isDirectory = res.isDirectory,
                    size = res.size,
                    lastModifiedMs = res.lastModifiedMs,
                    etag = res.etag,
                )
            }
    }

    override fun stat(remotePath: String): RemoteEntry? {
        val xml =
            try {
                propfind(remotePath, depth = "0")
            } catch (e: SyncException) {
                if (e.kind == SyncException.Kind.NOT_FOUND) return null
                throw e
            }
        val basePath = baseUrl.encodedPath
        val res =
            WebDavMultistatus.parse(xml).firstOrNull { r ->
                WebDavMultistatus.relativePathFromHref(r.href, basePath)?.trim('/') == remotePath.trim('/')
            } ?: return null
        return RemoteEntry(
            path = remotePath.trim('/'),
            isDirectory = res.isDirectory,
            size = res.size,
            lastModifiedMs = res.lastModifiedMs,
            etag = res.etag,
        )
    }

    override fun mkdir(remotePath: String) {
        val request = auth(Request.Builder().url(urlFor(remotePath)).method("MKCOL", null)).build()
        executeFollowingRedirects(request).use { response ->
            if (response.code != 201 && response.code != 405) {
                throw mapError(response.code, "MKCOL $remotePath")
            }
        }
    }

    private fun <T> executeWithRetry(
        actionName: String,
        maxAttempts: Int = 3,
        initialDelayMs: Long = 1000L,
        block: () -> T,
    ): T {
        var delayMs = initialDelayMs
        var lastException: Exception? = null
        for (attempt in 1..maxAttempts) {
            try {
                return block()
            } catch (e: Exception) {
                lastException = e
                val isRetryable = when (e) {
                    is SyncException -> e.kind == SyncException.Kind.NETWORK || (e.message?.contains(" 50") == true)
                    is IOException -> true
                    else -> false
                }
                if (!isRetryable || attempt == maxAttempts) {
                    throw e
                }
                try {
                    Thread.sleep(delayMs)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw e
                }
                delayMs *= 2
            }
        }
        throw lastException ?: SyncException(SyncException.Kind.NETWORK, "$actionName retries exhausted")
    }

    override fun putFile(
        remotePath: String,
        file: File,
    ) {
        executeWithRetry("PUT $remotePath") {
            val request =
                auth(Request.Builder().url(urlFor(remotePath)).put(file.asRequestBody(OCTET_STREAM))).build()
            executeFollowingRedirects(request).use { response ->
                if (response.code !in 200..299) throw mapError(response.code, "PUT $remotePath")
            }
        }
    }

    override fun getToFile(
        remotePath: String,
        target: File,
    ) {
        target.parentFile?.mkdirs()
        executeWithRetry("GET $remotePath") {
            val existingBytes = if (target.exists()) target.length() else 0L
            val requestBuilder = Request.Builder().url(urlFor(remotePath))
            if (existingBytes > 0L) {
                requestBuilder.header("Range", "bytes=$existingBytes-")
            }
            val request = auth(requestBuilder.get()).build()
            try {
                executeFollowingRedirects(request).use { response ->
                    if (response.code == 404) throw SyncException(SyncException.Kind.NOT_FOUND, "GET $remotePath")
                    if (response.code == 416) {
                        target.delete()
                        throw SyncException(SyncException.Kind.NETWORK, "GET $remotePath invalid range; resetting retry")
                    }
                    if (response.code !in 200..299) throw mapError(response.code, "GET $remotePath")
                    val body = response.body ?: throw SyncException(SyncException.Kind.PROTOCOL, "GET $remotePath empty response")
                    val append = response.code == 206
                    FileOutputStream(target, append).use { output ->
                        body.byteStream().use { input -> input.copyTo(output, 64 * 1024) }
                        output.flush()
                        output.fd.sync()
                    }
                }
            } catch (e: SyncException) {
                throw e
            } catch (e: IOException) {
                throw SyncException(SyncException.Kind.NETWORK, "GET $remotePath failed", e)
            }
        }
    }

    override fun getText(remotePath: String): String {
        return executeWithRetry("GET $remotePath") {
            val request = auth(Request.Builder().url(urlFor(remotePath)).get()).build()
            try {
                executeFollowingRedirects(request).use { response ->
                    if (response.code == 404) throw SyncException(SyncException.Kind.NOT_FOUND, "GET $remotePath")
                    if (response.code !in 200..299) throw mapError(response.code, "GET $remotePath")
                    response.body?.string().orEmpty()
                }
            } catch (e: SyncException) {
                throw e
            } catch (e: IOException) {
                throw SyncException(SyncException.Kind.NETWORK, "GET $remotePath failed", e)
            }
        }
    }

    override fun putText(
        remotePath: String,
        text: String,
    ) {
        executeWithRetry("PUT $remotePath") {
            val request = auth(Request.Builder().url(urlFor(remotePath)).put(text.toRequestBody(TEXT))).build()
            executeFollowingRedirects(request).use { response ->
                if (response.code !in 200..299) throw mapError(response.code, "PUT $remotePath")
            }
        }
    }

    override fun delete(remotePath: String) {
        val request = auth(Request.Builder().url(urlFor(remotePath)).delete()).build()
        executeFollowingRedirects(request).use { response ->
            if (response.code != 404 && response.code !in 200..299) {
                throw mapError(response.code, "DELETE $remotePath")
            }
        }
    }

    override fun conflictRename(
        remotePath: String,
        suffix: String,
    ): String {
        val path = remotePath.trim('/')
        val slash = path.lastIndexOf('/')
        val dir = if (slash >= 0) path.substring(0, slash + 1) else ""
        val name = if (slash >= 0) path.substring(slash + 1) else path
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        return "$dir$stem$suffix$ext"
    }

    private fun propfind(
        remotePath: String,
        depth: String,
        trailingSlash: Boolean = false,
    ): String {
        val request = propfindRequest(remotePath, depth, trailingSlash)
        return try {
            executeFollowingRedirects(request).use { response ->
                if (response.code == 404) throw SyncException(SyncException.Kind.NOT_FOUND, "PROPFIND $remotePath")
                if (response.code != 207 && response.code !in 200..299) {
                    throw mapError(response.code, "PROPFIND $remotePath")
                }
                response.body?.string().orEmpty()
            }
        } catch (e: SyncException) {
            throw e
        } catch (e: IOException) {
            throw SyncException(SyncException.Kind.NETWORK, "PROPFIND $remotePath failed", e)
        }
    }

    private fun propfindRequest(
        remotePath: String,
        depth: String,
        trailingSlash: Boolean,
    ): Request =
        auth(
            Request
                .Builder()
                .url(urlFor(remotePath, trailingSlash))
                .method("PROPFIND", PROPFIND_BODY.toRequestBody(XML))
                .header("Depth", depth),
        ).build()

    private fun executeFollowingRedirects(request: Request): Response {
        var current = request
        var redirects = 0
        while (true) {
            val response =
                try {
                    client.newCall(current).execute()
                } catch (e: IOException) {
                    throw SyncException(SyncException.Kind.NETWORK, "Request failed: ${current.method}", e)
                }
            if (redirects >= MAX_REDIRECTS || response.code !in REDIRECT_CODES) {
                return response
            }
            val location = response.header("Location")
            response.close()
            if (location.isNullOrBlank()) {
                throw SyncException(SyncException.Kind.PROTOCOL, "Redirect missing Location")
            }
            val next =
                current.url.resolve(location)
                    ?: throw SyncException(SyncException.Kind.PROTOCOL, "Cannot parse redirect URL: $location")
            current = auth(current.newBuilder().url(next)).build()
            redirects++
        }
    }

    private fun urlFor(
        remotePath: String,
        trailingSlash: Boolean = false,
    ): HttpUrl {
        val builder = baseUrl.newBuilder()
        remotePath.trim('/').split('/').forEach { segment ->
            if (segment.isNotEmpty()) builder.addPathSegment(segment)
        }
        if (trailingSlash) builder.addPathSegment("")
        return builder.build()
    }

    private fun auth(builder: Request.Builder): Request.Builder =
        builder.header("Authorization", Credentials.basic(username, password))

    private fun mapError(
        code: Int,
        what: String,
    ): SyncException =
        when (code) {
            401, 403 -> SyncException(SyncException.Kind.AUTH, "$what authentication failed ($code)")
            404 -> SyncException(SyncException.Kind.NOT_FOUND, "$what target not found")
            else -> SyncException(SyncException.Kind.PROTOCOL, "$what failed, HTTP $code")
        }

    private companion object {
        private const val MAX_REDIRECTS = 5
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private val XML = "application/xml; charset=utf-8".toMediaType()
        private val TEXT = "text/plain; charset=utf-8".toMediaType()
        private val OCTET_STREAM = "application/octet-stream".toMediaType()

        private val PROPFIND_BODY =
            """
            <?xml version="1.0" encoding="utf-8"?>
            <D:propfind xmlns:D="DAV:">
              <D:prop>
                <D:resourcetype/>
                <D:getcontentlength/>
                <D:getlastmodified/>
                <D:getetag/>
              </D:prop>
            </D:propfind>
            """.trimIndent()
    }
}
