// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import com.reverie.paint.model.ToolIconPack
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource

/** A cancelled file chooser never calls read, leaving the current preview intact. */
class PaintingIconImport<T : Any> internal constructor(
    private val scope: CoroutineScope,
    private val readFailure: StringResource,
) {
    internal var preview by mutableStateOf<T?>(null)
        private set
    internal var error by mutableStateOf<StringResource?>(null)
        private set
    internal var loading by mutableStateOf(false)
        private set
    internal var saving by mutableStateOf(false)
        private set

    fun pickerFailed() {
        error = readFailure
    }

    fun read(decode: suspend () -> T) {
        if (saving || loading) return
        loading = true
        error = null
        preview = null
        scope.launch {
            try {
                preview = decode()
            } catch (ex: CancellationException) {
                throw ex
            } catch (_: ToolIconPack.TooLarge) {
                error = Res.string.tool_icon_pack_limit
            } catch (_: Exception) {
                error = readFailure
            } finally {
                loading = false
            }
        }
    }

    internal fun save(complete: () -> Unit, write: suspend () -> Unit) {
        if (saving || loading) return
        saving = true
        error = null
        scope.launch {
            try {
                write()
            } catch (ex: CancellationException) {
                throw ex
            } catch (_: Exception) {
                error = Res.string.tool_icon_pack_write_failed
                return@launch
            } finally {
                saving = false
            }
            complete()
        }
    }
}

@Composable
fun <T : Any> rememberPaintingIconImport(
    readFailure: StringResource = Res.string.tool_icon_pack_read_failed,
): PaintingIconImport<T> {
    val scope = rememberCoroutineScope()
    return remember(scope, readFailure) { PaintingIconImport(scope, readFailure) }
}
