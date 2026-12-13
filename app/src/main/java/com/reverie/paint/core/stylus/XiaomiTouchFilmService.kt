/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core.stylus

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.provider.Settings
import android.util.Log

/**
 * 通过同一连接注册 HyperOS 笔身姿态和触控手势。
 * IPencilEngine 的线协议及版本差异见 docs/stylus/XIAOMI-STYLUS.md。
 * 服务注册后系统向当前应用投递姿态 MOVE 和手势键码 194–197。
 * 所有连接状态只在主线程读写，笔画 MotionEvent 路径不会调用这里。
 */
internal class XiaomiTouchFilmService(context: Context, private val onPostureChanged: (Boolean) -> Unit) {
    companion object {
        private const val TAG = "ReverieXiaomiTouchFilm"
        private const val PACKAGE = "com.xiaomi.touchservice"
        private const val SERVICE = "$PACKAGE.pencilengine.PencilEngineManagerService"
        private const val DESCRIPTOR = "$PACKAGE.pencilengine.IPencilEngine"
        private const val CALLBACK_DESCRIPTOR = "$PACKAGE.pencilengine.IPencilEngineCallback"
        private const val REGISTER = IBinder.FIRST_CALL_TRANSACTION
        private const val UNREGISTER = IBinder.FIRST_CALL_TRANSACTION + 1
        private const val COMMAND = IBinder.FIRST_CALL_TRANSACTION + 2
        private const val REGISTER_WITH_PACKAGE = IBinder.FIRST_CALL_TRANSACTION + 3
    }

    // 指令 0 会打开系统取色器。注册时只切换侧旋和触控手势。
    private enum class Feature(val code: Int) {
        POSTURE(1),
        TOUCH_FILM(2),
    }

    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private var active = false
    private var postureRequested = false
    private var connection: ServiceConnection? = null
    private var remote: IBinder? = null
    private var registered = false
    private var enabled = false
    private var postureEnabled = false
    private val reconnect = Runnable { if (active) bind() }

    // 该回调仅用于服务登记；取色回调不属于本适配器，不修改画布或 UI。
    private val callback = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == IBinder.INTERFACE_TRANSACTION) {
                reply?.writeString(CALLBACK_DESCRIPTOR)
                return true
            }
            if (code == IBinder.FIRST_CALL_TRANSACTION) {
                data.enforceInterface(CALLBACK_DESCRIPTOR)
                data.readInt()
                data.readInt()
                data.readInt()
                reply?.writeNoException()
                return true
            }
            return super.onTransact(code, data, reply, flags)
        }
    }

    fun start(enablePosture: Boolean) {
        if (postureRequested != enablePosture) {
            stop()
            postureRequested = enablePosture
        }
        active = true
        if (connection == null) bind()
    }

    fun stop() {
        active = false
        handler.removeCallbacks(reconnect)
        unbind()
    }

    private fun bind() {
        if (!active || connection != null) return
        val newConnection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                if (!active || connection !== this) return
                remote = service
                try {
                    check(service.interfaceDescriptor == DESCRIPTOR) { "Unexpected service interface" }
                    val version = Settings.System.getString(
                        appContext.contentResolver, "stylus_pencil_engine_version",
                    )
                    // 侧旋协议先发起无参数握手。仅支持手势的旧版服务在事务 1 接收回调，沿用原注册方式。
                    val postureProtocol = postureRequested && try {
                        transact(REGISTER) {}
                        registerCallback(withPackage = true)
                        true
                    } catch (error: Exception) {
                        if (error is SecurityException) throw error
                        false
                    }
                    if (!postureProtocol) registerCallback(withPackage = version == "0.3.2")
                    registered = true
                    postureEnabled = postureProtocol &&
                        runCatching { setFeatureEnabled(Feature.POSTURE, true) == 0 }.getOrDefault(false)
                    val result = setFeatureEnabled(Feature.TOUCH_FILM, true)
                    check(result == 0) { "Enable touch-film returned $result" }
                    enabled = true
                    onPostureChanged(postureEnabled)
                    Log.i(TAG, "Touch-film service ready, engineVersion=$version posture=$postureEnabled")
                } catch (error: Exception) {
                    Log.w(TAG, "Cannot register touch-film service", error)
                    unbind()
                }
            }

            override fun onServiceDisconnected(name: ComponentName) {
                if (connection !== this) return
                remote = null
                registered = false
                enabled = false
                postureEnabled = false
                onPostureChanged(false)
                // 绑定仍有效，系统服务重启后会再次回调 onServiceConnected。
                Log.w(TAG, "Touch-film service disconnected")
            }

            override fun onBindingDied(name: ComponentName) {
                if (connection !== this) return
                unbind()
                if (active) handler.postDelayed(reconnect, 500L)
            }

            override fun onNullBinding(name: ComponentName) {
                if (connection !== this) return
                Log.w(TAG, "Touch-film service returned a null binding")
                unbind()
            }
        }
        connection = newConnection
        try {
            val intent = Intent().setComponent(ComponentName(PACKAGE, SERVICE))
            if (!appContext.bindService(intent, newConnection, Context.BIND_AUTO_CREATE)) {
                connection = null
                Log.w(TAG, "Touch-film service unavailable on this system")
            }
        } catch (error: Exception) {
            connection = null
            Log.w(TAG, "Cannot bind touch-film service", error)
        }
    }

    private fun unbind() {
        val oldConnection = connection
        connection = null
        onPostureChanged(false)
        if (postureEnabled) {
            runCatching { setFeatureEnabled(Feature.POSTURE, false) }
                .onFailure { Log.w(TAG, "Cannot disable posture", it) }
        }
        if (enabled) {
            runCatching { setFeatureEnabled(Feature.TOUCH_FILM, false) }
                .onFailure { Log.w(TAG, "Cannot disable touch-film", it) }
        }
        if (registered) {
            runCatching { transact(UNREGISTER) {} }.onFailure { Log.w(TAG, "Cannot unregister touch-film", it) }
        }
        remote = null
        registered = false
        enabled = false
        postureEnabled = false
        if (oldConnection != null) {
            runCatching { appContext.unbindService(oldConnection) }
                .onFailure { Log.w(TAG, "Cannot unbind touch-film service", it) }
        }
    }

    private fun registerCallback(withPackage: Boolean) {
        transact(if (withPackage) REGISTER_WITH_PACKAGE else REGISTER) {
            writeStrongBinder(callback)
            if (withPackage) writeString(appContext.packageName)
        }
    }

    private fun setFeatureEnabled(feature: Feature, enable: Boolean): Int = transact(COMMAND, readResult = true) {
        writeInt(feature.code)
        writeInt(if (enable) 1 else 0)
    }

    private fun transact(code: Int, readResult: Boolean = false, writeArguments: Parcel.() -> Unit): Int {
        val service = checkNotNull(remote)
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeArguments()
            check(service.transact(code, data, reply, 0)) { "Unsupported touch-film transaction $code" }
            reply.readException()
            return if (readResult) reply.readInt() else 0
        } finally {
            reply.recycle()
            data.recycle()
        }
    }
}
