/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostGesture.kt - 插件按工具屏蔽宿主手势 (gesture.suppress / gesture.unsuppress / gesture.suppressed)
 *                        与当前工具只读快照 (tool.current)
 *
 * 背景: 宿主手势是**全局绑定**的 (GestureConfig: GestureAction <-> GestureTrigger), 吸色只在
 * 笔刷 / 橡皮 / 涂抹 / 液化 时武装。关键点是屏蔽必须落在**武装阶段**而不是派发阶段:
 * longPressRunnable 一旦 post 出去, 触发时就会 abortAndClearRealInk + touchCancel 打断在途笔画,
 * 用户看到的是"按久了笔画没了却也没吸色" —— 正是要避免的误触。所以长按类在武装判定里查屏蔽
 * (被屏蔽就根本不 post, 长按退化成普通笔画), 其它触发器在 dispatchGestureAction 派发前查屏蔽。
 *
 * 归属与可见性: 条目按 pluginId 记账, 插件只看得到/改得动自己的条目; 读路径取**所有插件的并集**
 * (任一插件屏蔽即不执行)。表为空时读路径零分配早退 —— 没有任何屏蔽条目时行为与改动前逐字等价。
 *
 * 生命周期: 插件停用 / 卸载 / 覆盖升级时仅清该插件自己的屏蔽条目 ([resetPluginGestureSuppressions(pluginId)])。
 * 列表刷新、授权纪元变化与文档切换**不清** —— 手势屏蔽是输入行为偏好, 清了会导致静默失效且无法自愈。
 * 工具切换**不清** —— 屏蔽本身就是按工具声明的, 清了等于立刻失效。
 *
 * 线程: 表是写时重建的不可变快照 + @Volatile 发布; 触摸分发 (主线程) 读它无锁无分配,
 * 写入在插件 JS 工作线程的锁内完成。tool.current 读 Compose 快照状态, 一律走 mainRead。
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.activePluginTool
import com.reverie.paint.core.activePluginToolId
import com.reverie.paint.core.activePluginToolKey
import com.reverie.paint.core.applyTool
import com.reverie.paint.core.isCurrentLayerText
import com.reverie.paint.core.isStylusTouching
import com.reverie.paint.core.mainRead
import com.reverie.paint.core.mainSync
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.core.pluginToolKey
import com.reverie.paint.core.pluginTools
import com.reverie.paint.core.refreshPluginStrokeCapability
import com.reverie.paint.core.selectPluginToolKey
import com.reverie.paint.core.setEraserModeInternal
import com.reverie.paint.model.GestureAction
import com.reverie.paint.model.Tool
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONArray
import org.json.JSONObject

/**
 * 插件手势屏蔽表 (pluginId -> actionId -> 工具 id 集合)。
 *
 * 读路径只查 [effective] (所有插件的并集), 写路径在锁内整体重建两张表并 @Volatile 发布,
 * 因此主线程触摸分发永远只碰不可变快照, 不会被写方半更新。
 */
internal object PluginGestureSuppressions {

    private val lock = Any()

    /** pluginId -> (actionId -> 工具 id 集合); 仅用于按插件归属的读回与删除 */
    @Volatile
    private var byPlugin: Map<String, Map<String, Set<String>>> = emptyMap()

    /** actionId -> 所有插件并集的工具 id 集合 (触摸分发的读路径只查这一张表) */
    @Volatile
    private var effective: Map<String, Set<String>> = emptyMap()

    /** 表里是否还有任何屏蔽条目 (热路径最先问的一句: 没有就直接按原逻辑走) */
    fun active(): Boolean = effective.isNotEmpty()

    /** (actionId, toolId) 是否被任一插件屏蔽; 表空时零分配早退 */
    fun blocks(actionId: String, toolId: String): Boolean {
        val snapshot = effective
        if (snapshot.isEmpty()) return false
        val tools = snapshot[actionId] ?: return false
        return tools.contains(toolId)
    }

    /** 某个插件自己的全部条目 (gesture.suppressed 只回自己的, 插件之间互相不可见) */
    fun entriesOf(pluginId: String): List<Pair<String, Set<String>>> {
        val mine = byPlugin[pluginId] ?: return emptyList()
        return mine.entries.map { it.key to it.value }
    }

    /** 覆盖写入该插件在某个动作上的工具集合 (同动作重复调用以最后一次为准) */
    fun put(pluginId: String, actionId: String, tools: Set<String>) {
        synchronized(lock) {
            val mine = LinkedHashMap(byPlugin[pluginId].orEmpty())
            mine[actionId] = tools
            publish(byPlugin + (pluginId to mine))
        }
    }

    /** 删掉该插件在某个动作上的条目; 返回是否真的删掉了东西 */
    fun remove(pluginId: String, actionId: String): Boolean {
        synchronized(lock) {
            val mine = byPlugin[pluginId] ?: return false
            if (!mine.containsKey(actionId)) return false
            val next = LinkedHashMap(mine)
            next.remove(actionId)
            publish(if (next.isEmpty()) byPlugin - pluginId else byPlugin + (pluginId to next))
            return true
        }
    }

    /** 整表清空 (授权纪元变化 / 文档切换): 旧插件的屏蔽不得漏到新一轮授权或下一个文档 */
    fun clearAll() {
        synchronized(lock) {
            if (byPlugin.isEmpty()) return
            publish(emptyMap())
        }
    }

    /** 只清某一个插件的屏蔽 (停用 / 卸载 / 覆盖升级); 其它插件的声明必须继续生效 */
    fun clearPlugin(pluginId: String) {
        synchronized(lock) {
            if (!byPlugin.containsKey(pluginId)) return
            publish(byPlugin - pluginId)
        }
    }

    /** 在锁内重建并发布两张表 (调用方已持锁) */
    private fun publish(next: Map<String, Map<String, Set<String>>>) {
        val merged = LinkedHashMap<String, MutableSet<String>>()
        for ((_, actions) in next) {
            for ((actionId, tools) in actions) {
                merged.getOrPut(actionId) { LinkedHashSet() }.addAll(tools)
            }
        }
        val frozen = LinkedHashMap<String, Set<String>>(merged.size)
        for ((actionId, tools) in merged) frozen[actionId] = tools.toSet()
        byPlugin = next
        effective = frozen
    }
}

/** 参数不合法: 由各 handler 捕获后转错误信封 (绝不静默忽略未知取值) */
private class GestureArgException(message: String) : Exception(message)

/** action 必须是宿主 GestureAction.id; 未知值报错 (GestureAction.fromId 会静默回落 NONE, 这里不能用) */
private fun parseGestureAction(args: JSONObject): GestureAction {
    val raw = args.opt("action") as? String ?: throw GestureArgException("action must be a string")
    val id = raw.trim()
    return GestureAction.entries.firstOrNull { it.id == id }
        ?: throw GestureArgException("unknown gesture action: $id")
}

/**
 * tools 必须是非空字符串数组, 每个元素都是宿主工具 id (Tool.id)。
 * 未知工具 id 报错; **空数组也报错** —— 空数组既可以读成"所有工具"也可以读成"不屏蔽", 歧义一律拒绝。
 */
private fun parseGestureTools(args: JSONObject): Set<String> {
    val raw = args.optJSONArray("tools") ?: throw GestureArgException("tools must be an array")
    if (raw.length() == 0) throw GestureArgException("tools must not be empty")
    val out = LinkedHashSet<String>(raw.length())
    for (i in 0 until raw.length()) {
        val id = (raw.opt(i) as? String)?.trim() ?: throw GestureArgException("tools[$i] must be a string")
        if (Tool.fromIdOrNull(id) == null) throw GestureArgException("unknown tool id: $id")
        out.add(id)
    }
    return out
}

/** 单条屏蔽条目的回执 / 列表项: {action, tools} */
private fun gestureEntryJson(actionId: String, tools: Set<String>): JSONObject =
    JSONObject().put("action", actionId).put("tools", JSONArray(tools.toList()))

/** 只能在主线程调用 (currentToolId / isEraserMode / activePluginToolKey 都是 Compose 快照状态) */
private fun buildToolSnapshot(vm: PaintViewModel): JSONObject {
    val toolId = vm.currentToolId
    val isPluginTool = toolId == Tool.PLUGIN.id
    val json = JSONObject()
        .put("tool", toolId)
        // 与 brush.engine.get 的口径一致: 橡皮工具与"笔刷 + 橡皮模式"都算橡皮
        .put("isEraser", vm.isEraserMode || toolId == Tool.ERASER.id)
        .put("isPluginTool", isPluginTool)
    if (isPluginTool) {
        // 具体是哪个插件工具由 activePluginToolKey 记录 (currentToolId 恒为 plugin), 取得到才带上
        vm.activePluginTool()?.let { json.put("pluginToolId", it.toolId) }
    }
    return json
}

internal val pluginGestureMethods: Map<String, PluginHostHandler> = mapOf(

    // 按工具屏蔽一个宿主手势动作: 之后该动作在这些工具上**不武装**(长按) / **不派发**(其它触发器)
    "gesture.suppress" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.STYLUS_WRITE)) return@to ctx.denied(PluginPermission.STYLUS_WRITE)
        val action = try {
            parseGestureAction(ctx.args)
        } catch (e: GestureArgException) {
            return@to PluginHostBridge.error(e.message ?: "invalid action")
        }
        val tools = try {
            parseGestureTools(ctx.args)
        } catch (e: GestureArgException) {
            return@to PluginHostBridge.error(e.message ?: "invalid tools")
        }
        PluginGestureSuppressions.put(ctx.pluginId, action.id, tools)
        PluginHostBridge.ok(gestureEntryJson(action.id, tools))
    },

    // 撤销本插件在某个动作上的屏蔽; removed=false 表示本来就没有 (不是错误)
    "gesture.unsuppress" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.STYLUS_WRITE)) return@to ctx.denied(PluginPermission.STYLUS_WRITE)
        val action = try {
            parseGestureAction(ctx.args)
        } catch (e: GestureArgException) {
            return@to PluginHostBridge.error(e.message ?: "invalid action")
        }
        val removed = PluginGestureSuppressions.remove(ctx.pluginId, action.id)
        PluginHostBridge.ok(JSONObject().put("removed", removed))
    },

    // 读回本插件自己登记的全部屏蔽条目 (别的插件的条目不可见)
    "gesture.suppressed" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.STYLUS_WRITE)) return@to ctx.denied(PluginPermission.STYLUS_WRITE)
        val entries = JSONArray()
        for ((actionId, tools) in PluginGestureSuppressions.entriesOf(ctx.pluginId)) {
            entries.put(gestureEntryJson(actionId, tools))
        }
        PluginHostBridge.ok(JSONObject().put("entries", entries))
    },

    // 当前工具只读快照 (主线程读取, 不得在 JS 工作线程直读 Compose 快照状态)
    "tool.current" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return@to ctx.denied(PluginPermission.DOCUMENT_META)
        val snapshot = ctx.vm.mainRead { buildToolSnapshot(ctx.vm) }
            ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        PluginHostBridge.ok(snapshot)
    },

    // 枚举可用内建工具与本插件自己声明的工具 + 当前工具快照
    "tool.list" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return@to ctx.denied(PluginPermission.DOCUMENT_META)
        val payload = ctx.vm.mainRead {
            val builtIn = JSONArray()
            for (t in Tool.switchableBuiltIn) {
                builtIn.put(
                    JSONObject()
                        .put("id", t.id)
                        .put("group", t.group.name.lowercase()),
                )
            }
            val ownTools = JSONArray()
            for (entry in ctx.vm.pluginTools) {
                if (entry.pluginId != ctx.pluginId) continue
                ownTools.put(
                    JSONObject()
                        .put("id", entry.toolId)
                        .put("name", entry.name)
                        .put("hasStroke", entry.stroke != null),
                )
            }
            JSONObject()
                .put("current", buildToolSnapshot(ctx.vm))
                .put("builtIn", builtIn)
                .put("pluginTools", ownTools)
        } ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        PluginHostBridge.ok(payload)
    },

    // 切换当前画布工具 / 切换本插件声明的工具 / 开关画笔橡皮模式
    "tool.select" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return@to ctx.denied(PluginPermission.DOCUMENT_META)
        handleToolSelect(ctx)
    },
)

private val switchableBuiltInIds: Set<String> by lazy {
    Tool.switchableBuiltIn.mapTo(HashSet()) { it.id }
}

private fun handleToolSelect(ctx: PluginHostContext): String {
    val args = ctx.args
    val rawTool = if (args.has("tool") && !args.isNull("tool")) {
        (args.opt("tool") as? String)?.trim()
            ?: return PluginHostBridge.error("tool must be a string")
    } else {
        null
    }
    if (rawTool != null && rawTool.isEmpty()) {
        return PluginHostBridge.error("tool must not be blank")
    }

    val pluginToolId = if (args.has("pluginToolId") && !args.isNull("pluginToolId")) {
        (args.opt("pluginToolId") as? String)?.trim()
            ?: return PluginHostBridge.error("pluginToolId must be a string")
    } else {
        null
    }
    if (pluginToolId != null && pluginToolId.isEmpty()) {
        return PluginHostBridge.error("pluginToolId must not be blank")
    }

    val hasEraserMode = args.has("eraserMode") && !args.isNull("eraserMode")
    val eraserMode: Boolean? = if (hasEraserMode) {
        args.opt("eraserMode") as? Boolean
            ?: return PluginHostBridge.error("eraserMode must be a boolean")
    } else {
        null
    }

    if (rawTool == null && pluginToolId == null && eraserMode == null) {
        return PluginHostBridge.error("tool, pluginToolId, or eraserMode required")
    }
    if (rawTool == Tool.PLUGIN.id && pluginToolId == null) {
        return PluginHostBridge.error("pluginToolId required when tool is plugin")
    }
    if (pluginToolId != null && rawTool != null && rawTool != Tool.PLUGIN.id) {
        return PluginHostBridge.error("pluginToolId requires tool=plugin or omitted tool")
    }
    if (rawTool != null && rawTool != Tool.PLUGIN.id && rawTool !in switchableBuiltInIds) {
        return PluginHostBridge.error("unsupported or unknown tool: $rawTool")
    }

    var reject: String? = null
    var result: JSONObject? = null
    val ok = ctx.vm.mainSync {
        val vm = ctx.vm
        when {
            vm.isQuickShapeEditing -> {
                reject = "quick shape editing in progress"
                return@mainSync
            }
            vm.isStrokeSessionActive || vm.isStylusTouching || vm.activeStrokeToolOverride != null -> {
                reject = "stroke in progress"
                return@mainSync
            }
        }
        val effectiveTargetTool = when {
            pluginToolId != null -> Tool.PLUGIN.id
            rawTool != null -> rawTool
            else -> vm.currentToolId
        }
        if (vm.isCurrentLayerText && effectiveTargetTool != Tool.TEXT.id) {
            reject = "text layer active"
            return@mainSync
        }
        if (eraserMode != null && effectiveTargetTool != Tool.BRUSH.id) {
            reject = "eraserMode only supported when brush tool is active"
            return@mainSync
        }

        if (pluginToolId != null) {
            val targetKey = pluginToolKey(ctx.pluginId, pluginToolId)
            if (vm.pluginTools.none { it.key == targetKey }) {
                reject = "unknown or disabled plugin tool: $pluginToolId"
                return@mainSync
            }
            vm.selectPluginToolKey(targetKey, toggleOffIfSelected = false)
            result = buildToolSnapshot(vm)
            return@mainSync
        }

        if (rawTool != null) {
            if (vm.currentToolId == Tool.PLUGIN.id) {
                vm.activePluginToolKey = null
                vm.activePluginToolId = null
                PluginStrokeSession.destroy()
                vm.refreshPluginStrokeCapability()
                resetPluginViewHolds()
            }
            vm.applyTool(rawTool)
        }
        if (eraserMode != null && vm.currentToolId == Tool.BRUSH.id) {
            vm.setEraserModeInternal(eraserMode, showToast = false)
        }
        result = buildToolSnapshot(vm)
    }
    if (!ok) return ctx.vm.pluginSyncFailure("main thread timeout")
    reject?.let { return PluginHostBridge.error(it) }
    return PluginHostBridge.ok(result ?: JSONObject())
}

// ---------------------------------------------------------------- 生命周期与事件

/**
 * 插件停用 / 卸载 / 覆盖升级 / 授权纪元变化 / 文档切换时整表清空。
 *
 * 挂接点与 PluginHostView.resetPluginViewHolds 一致: bumpPluginAuthEpoch() 与 pluginDocGeneration 的 setter
 * (插件脚本状态复位 resetPluginScriptState / 工具改选 **不**清: 屏蔽是按工具声明的, 工具一换就清等于立刻失效)。
 * 读路径无锁, 清空也只是把快照换成空表, 不会影响正在进行的触摸判定。
 */
internal fun resetPluginGestureSuppressions() {
    PluginGestureSuppressions.clearAll()
}

/** 只清某一个插件登记的手势屏蔽 (停用 / 卸载 / 覆盖升级时调用) */
internal fun resetPluginGestureSuppressions(pluginId: String) {
    PluginGestureSuppressions.clearPlugin(pluginId)
}

private val toolChangeLock = Any()
private var lastToolChangedId: String? = null

/**
 * 工具切换事件 (tool.changed): 由 currentToolId 的 setter 统一发出, 因此覆盖**全部**切工具路径
 * (工具栏 / 快捷键 / 工具键长按临时切换与回切 / 插件工具选中与退出 / 文本图层进入 / 粘贴后进变换 /
 * 文档载入恢复)。同一工具 id 重复切换不重复 post, 免得刷屏。
 *
 * 事件只进既有环形缓冲 (PluginEvents), 插件照旧用 events.poll 拉取; 不长驻 JS 线程, 不碰笔画热路径。
 */
internal fun notifyPluginToolChanged(toolId: String) {
    synchronized(toolChangeLock) {
        if (lastToolChangedId == toolId) return
        lastToolChangedId = toolId
    }
    PluginEvents.post("tool.changed", toolId)
}
