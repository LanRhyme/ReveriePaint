/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import androidx.annotation.MainThread

/** 主线程负责挂载和卸载。跨线程读取时一次取得同一代宿主及其服务。 */
internal class HostSlot<O : Any, S : Any> {
    class Binding<O, S>(val owner: O, val service: S)

    @Volatile
    var current: Binding<O, S>? = null
        private set

    @MainThread
    fun attach(owner: O, service: S) {
        current = Binding(owner, service)
    }

    /** 旧宿主的延迟卸载不能清掉后来者的服务和回调。 */
    @MainThread
    fun detach(owner: O): Boolean {
        if (current?.owner !== owner) return false
        current = null
        return true
    }
}
