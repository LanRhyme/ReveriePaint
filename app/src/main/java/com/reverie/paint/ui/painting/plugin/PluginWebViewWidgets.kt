/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginWebViewWidgets.kt - 插件 WebView 表单控件原生替换层与莫兰迪样式注入
 *
 * 将 HTML 插件中的浏览器原生弹窗/焦点残留控件自动统一为软件原生体验：
 * - <select>（含 <optgroup> 与 multiple）→ 原生 ReDropdownMenu（精确定位锚点、分组头、自动滚动选中项）
 * - <input type="color"> → 原生 FullColorPickerDialog
 * - <input type="range|checkbox|radio"> / <button> → 零优先级 :where(...) 莫兰迪样式 + 指针释放自动 blur 防焦点残留
 */
package com.reverie.paint.ui.painting.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.ui.components.ReDropdownMenu
import com.reverie.paint.ui.components.ReDropdownMenuItem
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.painting.panels.FullColorPickerDialog
import com.reverie.paint.ui.theme.Theme
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

private const val MAX_SELECT_ITEMS = 512
private const val MAX_LABEL_LEN = 200
private const val MAX_TITLE_LEN = 120
private val HEX_COLOR_REGEX = Regex("^#([0-9a-fA-F]{6}|[0-9a-fA-F]{3})$")

internal data class WebSelectAnchor(
    val xFraction: Float,
    val yFraction: Float,
    val wFraction: Float,
    val hFraction: Float,
)

internal sealed interface WebSelectItem {
    data class Group(
        val label: String,
        val disabled: Boolean,
    ) : WebSelectItem

    data class Option(
        val index: Int,
        val label: String,
        val selected: Boolean,
        val disabled: Boolean,
        val inGroup: Boolean,
    ) : WebSelectItem
}

internal data class WebSelectRequest(
    val requestId: Int,
    val multiple: Boolean,
    val title: String?,
    val anchor: WebSelectAnchor,
    val items: List<WebSelectItem>,
)

internal data class WebColorPickerRequest(
    val requestId: Int,
    val initialColor: Color,
    val title: String?,
)

internal fun parseWebSelectRequest(rawJson: String?): WebSelectRequest? {
    if (rawJson.isNullOrBlank()) return null
    val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
    val requestId = obj.optInt("requestId", -1)
    if (requestId <= 0) return null

    val multiple = obj.optBoolean("multiple", false)
    val title = obj.optString("title", "").trim().take(MAX_TITLE_LEN).ifEmpty { null }

    val anchorObj = obj.optJSONObject("anchor")
    val anchor = WebSelectAnchor(
        xFraction = clampFraction(anchorObj?.optDouble("x", 0.0) ?: 0.0),
        yFraction = clampFraction(anchorObj?.optDouble("y", 0.0) ?: 0.0),
        wFraction = clampFraction(anchorObj?.optDouble("w", 0.5) ?: 0.5),
        hFraction = clampFraction(anchorObj?.optDouble("h", 0.1) ?: 0.1),
    )

    val rawItems = obj.optJSONArray("items") ?: return null
    val count = minOf(rawItems.length(), MAX_SELECT_ITEMS)
    val items = ArrayList<WebSelectItem>(count)
    for (i in 0 until count) {
        val entry = rawItems.optJSONObject(i) ?: continue
        when (entry.optString("type")) {
            "group" -> {
                val label = entry.optString("label", "").trim().take(MAX_LABEL_LEN)
                val disabled = entry.optBoolean("disabled", false)
                if (label.isNotEmpty()) {
                    items.add(WebSelectItem.Group(label = label, disabled = disabled))
                }
            }
            "option" -> {
                val optIdx = entry.optInt("index", -1)
                if (optIdx < 0) continue
                val label = entry.optString("label", "").trim().take(MAX_LABEL_LEN)
                items.add(
                    WebSelectItem.Option(
                        index = optIdx,
                        label = label,
                        selected = entry.optBoolean("selected", false),
                        disabled = entry.optBoolean("disabled", false),
                        inGroup = entry.optBoolean("inGroup", false),
                    ),
                )
            }
        }
    }
    if (items.none { it is WebSelectItem.Option }) return null
    return WebSelectRequest(
        requestId = requestId,
        multiple = multiple,
        title = title,
        anchor = anchor,
        items = items,
    )
}

internal fun parseWebColorPickerRequest(rawJson: String?): WebColorPickerRequest? {
    if (rawJson.isNullOrBlank()) return null
    val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
    val requestId = obj.optInt("requestId", -1)
    if (requestId <= 0) return null
    val color = parseHtmlHexColor(obj.optString("value", "")) ?: Color.Black
    val title = obj.optString("title", "").trim().take(MAX_TITLE_LEN).ifEmpty { null }
    return WebColorPickerRequest(
        requestId = requestId,
        initialColor = color,
        title = title,
    )
}

internal fun colorToHtmlHex(color: Color): String {
    val argb = color.toArgb()
    return String.format(Locale.US, "#%06x", argb and 0xFFFFFF)
}

private fun parseHtmlHexColor(raw: String): Color? {
    val trimmed = raw.trim()
    val match = HEX_COLOR_REGEX.matchEntire(trimmed) ?: return null
    val hex = match.groupValues[1]
    val expanded = if (hex.length == 3) {
        buildString(6) {
            for (ch in hex) {
                append(ch).append(ch)
            }
        }
    } else {
        hex
    }
    val rgb = expanded.toIntOrNull(16) ?: return null
    return Color(0xFF000000.toInt() or rgb)
}

private fun clampFraction(v: Double): Float =
    if (v.isNaN() || v.isInfinite()) 0f else v.toFloat().coerceIn(0f, 1f)

@Composable
internal fun PluginWebSelectOverlay(
    request: WebSelectRequest?,
    expanded: Boolean,
    hostSizePx: IntSize,
    onSelectSingle: (requestId: Int, optionIndex: Int) -> Unit,
    onSelectMultiple: (requestId: Int, selectedIndices: List<Int>) -> Unit,
    onDismiss: (requestId: Int) -> Unit,
) {
    val req = request ?: return
    if (hostSizePx.width <= 0 || hostSizePx.height <= 0) return

    val colors = Theme.current
    val density = LocalDensity.current
    val screenHeightDp = LocalConfiguration.current.screenHeightDp
    val maxMenuHeight = (screenHeightDp * 0.55f).dp.coerceIn(180.dp, 360.dp)

    val anchorX = (req.anchor.xFraction * hostSizePx.width).roundToInt()
        .coerceIn(0, (hostSizePx.width - 1).coerceAtLeast(0))
    val anchorY = (req.anchor.yFraction * hostSizePx.height).roundToInt()
        .coerceIn(0, (hostSizePx.height - 1).coerceAtLeast(0))
    val anchorW = (req.anchor.wFraction * hostSizePx.width).roundToInt()
        .coerceIn(1, (hostSizePx.width - anchorX).coerceAtLeast(1))
    val anchorH = (req.anchor.hFraction * hostSizePx.height).roundToInt()
        .coerceIn(1, (hostSizePx.height - anchorY).coerceAtLeast(1))

    val anchorWidthDp = with(density) { anchorW.toDp() }
    val menuMinWidth = maxOf(160.dp, anchorWidthDp).coerceAtMost(320.dp)
    val scrollState = rememberScrollState()

    val multiSelected = remember(req.requestId) {
        mutableStateListOf<Int>().apply {
            if (req.multiple) {
                req.items.forEach { item ->
                    if (item is WebSelectItem.Option && item.selected) {
                        add(item.index)
                    }
                }
            }
        }
    }

    LaunchedEffect(expanded, req.requestId) {
        if (!expanded) return@LaunchedEffect
        val firstSelectedPos = req.items.indexOfFirst { it is WebSelectItem.Option && it.selected }
        if (firstSelectedPos <= 0) {
            scrollState.scrollTo(0)
            return@LaunchedEffect
        }
        val estimatedItemPx = with(density) { 44.dp.toPx() }
        val maxViewportPx = with(density) { maxMenuHeight.toPx() }
        val targetScrollPx = (firstSelectedPos * estimatedItemPx - maxViewportPx * 0.35f)
            .roundToInt()
            .coerceAtLeast(0)
        scrollState.scrollTo(targetScrollPx)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .offset { IntOffset(anchorX, anchorY) }
                .size(
                    width = with(density) { anchorW.toDp() },
                    height = with(density) { anchorH.toDp() },
                ),
        ) {
            val headerContent: (@Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit)? =
                if (req.multiple || !req.title.isNullOrBlank()) {
                    {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = req.title.orEmpty(),
                                color = colors.subText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (req.multiple) {
                                Spacer(Modifier.width(8.dp))
                                ReTextButton(
                                    text = stringResource(R.string.common_done),
                                    onClick = {
                                        if (!expanded) return@ReTextButton
                                        onSelectMultiple(req.requestId, multiSelected.toList())
                                    },
                                    primary = true,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }
                } else {
                    null
                }

            ReDropdownMenu(
                expanded = expanded,
                onDismissRequest = { onDismiss(req.requestId) },
                minWidth = menuMinWidth,
                maxWidth = 320.dp,
                scrollState = scrollState,
                header = headerContent,
                modifier = Modifier.heightIn(max = maxMenuHeight),
            ) {
                req.items.forEachIndexed { pos, item ->
                    when (item) {
                        is WebSelectItem.Group -> {
                            if (pos > 0) {
                                HorizontalDivider(
                                    thickness = 0.5.dp,
                                    color = colors.hairline,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                            Text(
                                text = item.label,
                                color = if (item.disabled) colors.subText.copy(alpha = 0.5f) else colors.subText,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                            )
                        }

                        is WebSelectItem.Option -> {
                            val isSelected = if (req.multiple) {
                                item.index in multiSelected
                            } else {
                                item.selected
                            }
                            ReDropdownMenuItem(
                                text = item.label,
                                selected = isSelected,
                                enabled = !item.disabled,
                                fontSize = 13.sp,
                                modifier = if (item.inGroup) Modifier.padding(start = 6.dp) else Modifier,
                                onClick = {
                                    if (!expanded || item.disabled) return@ReDropdownMenuItem
                                    if (req.multiple) {
                                        if (item.index in multiSelected) {
                                            multiSelected.remove(item.index)
                                        } else {
                                            multiSelected.add(item.index)
                                        }
                                    } else {
                                        onSelectSingle(req.requestId, item.index)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PluginWebColorPickerOverlay(
    vm: PaintViewModel,
    request: WebColorPickerRequest?,
    onSelectColor: (requestId: Int, color: Color) -> Unit,
    onDismiss: (requestId: Int) -> Unit,
) {
    val req = request ?: return
    val dialogTitle = req.title?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.layer_stroke_pick_color)
    FullColorPickerDialog(
        vm = vm,
        title = dialogTitle,
        initialColor = req.initialColor,
        onColorSelected = { color -> onSelectColor(req.requestId, color) },
        onDismiss = { onDismiss(req.requestId) },
        allowShadingSphere = false,
    )
}

/**
 * 零优先级 `:where(...)` 莫兰迪基础表单样式：
 * 插件未写自定义外观时自动呈现与软件一致的莫兰迪控件；若插件自行覆盖样式则无缝让位。
 */
internal fun buildWebViewWidgetStyleTag(): String = """
    <style id="__reverie_widget_styles">
    :where(button, select, input, textarea) {
      font-family: inherit;
      box-sizing: border-box;
      -webkit-tap-highlight-color: transparent;
    }
    :where(button, select, input, textarea, [tabindex]):focus {
      outline: none;
    }
    :where(button, select, input, textarea, [tabindex]):focus-visible {
      outline: 1.5px solid var(--rv-accent);
      outline-offset: 1px;
    }
    :where(button, select, input, textarea):disabled {
      opacity: 0.45;
      cursor: not-allowed;
    }
    :where(button, input[type="button"], input[type="submit"], input[type="reset"]) {
      min-height: 30px;
      padding: 5px 12px;
      border-radius: var(--rv-radius-card, 10px);
      border: 1px solid var(--rv-hairline);
      background: var(--rv-panel-hi);
      color: var(--rv-text);
      font-size: 12.5px;
      font-weight: 500;
      cursor: pointer;
      transition: transform 100ms ease, background-color 140ms ease, border-color 140ms ease;
    }
    :where(button, input[type="button"], input[type="submit"], input[type="reset"])[data-rv-pressing="1"] {
      transform: scale(0.97);
      border-color: var(--rv-accent);
    }
    :where(select:not([multiple]):not([size])) {
      -webkit-appearance: none;
      appearance: none;
      min-height: 32px;
      padding: 5px 28px 5px 10px;
      border-radius: var(--rv-radius-card, 10px);
      border: 1px solid var(--rv-hairline);
      background-color: var(--rv-panel-hi);
      color: var(--rv-text);
      font-size: 13px;
      line-height: 1.3;
      cursor: pointer;
      background-image: url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='12' height='12' viewBox='0 0 12 12'%3E%3Cpath fill='none' stroke='%23888888' stroke-width='1.6' stroke-linecap='round' stroke-linejoin='round' d='M2.5 4.5L6 8l3.5-3.5'/%3E%3C/svg%3E");
      background-repeat: no-repeat;
      background-position: right 9px center;
      background-size: 12px 12px;
      transition: border-color 140ms ease;
    }
    :where(select:not([multiple]):not([size]))[data-rv-pressing="1"] {
      border-color: var(--rv-accent);
    }
    :where(input[type="range"]) {
      -webkit-appearance: none;
      appearance: none;
      height: 22px;
      background: transparent;
      cursor: pointer;
      vertical-align: middle;
    }
    :where(input[type="range"])::-webkit-slider-runnable-track {
      height: 6px;
      border-radius: 999px;
      background: linear-gradient(
        to right,
        var(--rv-accent) 0%,
        var(--rv-accent) var(--rv-range-pct, 0%),
        var(--rv-hairline) var(--rv-range-pct, 0%),
        var(--rv-hairline) 100%
      );
    }
    :where(input[type="range"])::-webkit-slider-thumb {
      -webkit-appearance: none;
      appearance: none;
      width: 16px;
      height: 16px;
      margin-top: -5px;
      border-radius: 999px;
      background: var(--rv-on-accent);
      border: 2px solid var(--rv-accent);
      box-shadow: 0 1px 4px rgba(0, 0, 0, 0.22);
      transition: transform 120ms ease, box-shadow 120ms ease;
    }
    :where(input[type="range"][data-rv-pressing="1"])::-webkit-slider-thumb {
      transform: scale(1.16);
      box-shadow: 0 0 0 4px rgba(128, 128, 128, 0.18), 0 2px 6px rgba(0, 0, 0, 0.25);
    }
    :where(input[type="checkbox"]) {
      -webkit-appearance: none;
      appearance: none;
      position: relative;
      width: 38px;
      height: 22px;
      border-radius: 999px;
      background: var(--rv-panel-hi);
      border: 1px solid var(--rv-hairline);
      vertical-align: middle;
      cursor: pointer;
      flex-shrink: 0;
      transition: background-color 160ms ease, border-color 160ms ease;
    }
    :where(input[type="checkbox"])::after {
      content: "";
      position: absolute;
      top: 2px;
      left: 2px;
      width: 16px;
      height: 16px;
      border-radius: 999px;
      background: var(--rv-sub-text);
      transition: transform 160ms cubic-bezier(0.2, 0.9, 0.3, 1.1), background-color 160ms ease;
    }
    :where(input[type="checkbox"]:checked) {
      background: var(--rv-accent);
      border-color: var(--rv-accent);
    }
    :where(input[type="checkbox"]:checked)::after {
      transform: translateX(16px);
      background: var(--rv-on-accent);
    }
    :where(input[type="radio"]) {
      -webkit-appearance: none;
      appearance: none;
      width: 18px;
      height: 18px;
      border-radius: 999px;
      background: var(--rv-panel-hi);
      border: 1.5px solid var(--rv-hairline);
      vertical-align: middle;
      cursor: pointer;
      flex-shrink: 0;
      transition: border-color 140ms ease, border-width 140ms ease;
    }
    :where(input[type="radio"]:checked) {
      border-color: var(--rv-accent);
      border-width: 5px;
      background: var(--rv-on-accent);
    }
    :where(input[type="color"]) {
      -webkit-appearance: none;
      appearance: none;
      width: 34px;
      height: 24px;
      padding: 2px;
      border-radius: 8px;
      border: 1px solid var(--rv-hairline);
      background: var(--rv-panel-hi);
      cursor: pointer;
      vertical-align: middle;
    }
    :where(input[type="color"])::-webkit-color-swatch-wrapper {
      padding: 0;
    }
    :where(input[type="color"])::-webkit-color-swatch {
      border: none;
      border-radius: 5px;
    }
    :where(
      input[type="text"],
      input[type="number"],
      input[type="search"],
      input[type="url"],
      input[type="email"],
      input[type="password"],
      input:not([type]),
      textarea
    ) {
      padding: 6px 10px;
      border-radius: var(--rv-radius-card, 10px);
      border: 1px solid var(--rv-hairline);
      background: var(--rv-panel-hi);
      color: var(--rv-text);
      font-size: 13px;
      transition: border-color 140ms ease;
    }
    :where(
      input[type="text"],
      input[type="number"],
      input[type="search"],
      input[type="url"],
      input[type="email"],
      input[type="password"],
      input:not([type]),
      textarea
    ):focus {
      border-color: var(--rv-accent);
    }
    @media (hover: hover) and (pointer: fine) {
      :where(button, input[type="button"], input[type="submit"], input[type="reset"], select:not([multiple]):not([size]), input[type="color"]):hover:not(:disabled) {
        border-color: var(--rv-accent);
      }
    }
    </style>
""".trimIndent()

internal fun buildWebViewWidgetScriptTag(bridgeName: String): String = """
    <script>
    (function(){
      if (window.__reverieWidgetBridgeInstalled) return;
      window.__reverieWidgetBridgeInstalled = true;

      var __reqSeq = 1;
      var __pendingSelects = Object.create(null);
      var __pendingColors = Object.create(null);
      var __lastInputMode = "pointer";
      var __pressingEl = null;

      var TEXT_INPUT_TYPES = {
        text: 1, search: 1, url: 1, tel: 1, email: 1, password: 1,
        number: 1, date: 1, "datetime-local": 1, month: 1, time: 1, week: 1
      };

      function isTextEditable(el) {
        if (!el || el.nodeType !== 1) return false;
        if (el.tagName === "TEXTAREA") return true;
        var ce = el.getAttribute && el.getAttribute("contenteditable");
        if (ce !== null && ce !== "false") return true;
        if (el.tagName === "INPUT") {
          var t = (el.type || "text").toLowerCase();
          return !!TEXT_INPUT_TYPES[t];
        }
        return false;
      }

      function isNonTextControl(el) {
        if (!el || el.nodeType !== 1) return false;
        if (isTextEditable(el)) return false;
        var tag = el.tagName;
        if (tag === "BUTTON" || tag === "SELECT" || tag === "INPUT") return true;
        var role = el.getAttribute && el.getAttribute("role");
        return role === "button" || role === "slider" || role === "switch" ||
               role === "checkbox" || role === "radio" || role === "combobox";
      }

      function findPressTarget(target) {
        var cur = target;
        while (cur && cur.nodeType === 1) {
          if (isNonTextControl(cur)) return cur;
          cur = cur.parentElement;
        }
        return null;
      }

      function updateRangePct(el) {
        if (!el || el.tagName !== "INPUT" || (el.type || "").toLowerCase() !== "range") return;
        var min = parseFloat(el.min);
        var max = parseFloat(el.max);
        if (!isFinite(min)) min = 0;
        if (!isFinite(max)) max = 100;
        var val = parseFloat(el.value);
        if (!isFinite(val)) val = (min + max) * 0.5;
        var pct = (max > min) ? ((val - min) / (max - min)) * 100 : 0;
        if (pct < 0) pct = 0;
        if (pct > 100) pct = 100;
        el.style.setProperty("--rv-range-pct", pct.toFixed(2) + "%");
      }

      function syncAllRanges(root) {
        var scope = root && root.querySelectorAll ? root : document;
        if (!scope || !scope.querySelectorAll) return;
        if (root && root.tagName === "INPUT") updateRangePct(root);
        var list = scope.querySelectorAll('input[type="range"]');
        for (var i = 0; i < list.length; i++) updateRangePct(list[i]);
      }

      try {
        var proto = window.HTMLInputElement && window.HTMLInputElement.prototype;
        var desc = proto && Object.getOwnPropertyDescriptor(proto, "value");
        if (desc && desc.set && desc.get && desc.configurable) {
          Object.defineProperty(proto, "value", {
            configurable: true,
            enumerable: desc.enumerable,
            get: function() { return desc.get.call(this); },
            set: function(v) {
              desc.set.call(this, v);
              if ((this.type || "").toLowerCase() === "range") updateRangePct(this);
            }
          });
        }
      } catch (_) {}

      function clearPressState() {
        if (__pressingEl) {
          try { __pressingEl.removeAttribute("data-rv-pressing"); } catch (_) {}
          __pressingEl = null;
        }
      }

      function blurActiveControl() {
        if (__lastInputMode === "keyboard") return;
        var active = document.activeElement;
        if (isNonTextControl(active)) {
          try { active.blur(); } catch (_) {}
        }
      }

      function scheduleReleaseBlur() {
        clearPressState();
        blurActiveControl();
        setTimeout(blurActiveControl, 0);
      }

      function getFieldTitle(el) {
        if (!el) return "";
        var label = el.getAttribute("aria-label") || el.getAttribute("data-label") || "";
        if (label) return label.trim();
        if (el.id) {
          try {
            var lbl = document.querySelector('label[for="' + CSS.escape(el.id) + '"]');
            if (lbl && lbl.textContent) return lbl.textContent.trim();
          } catch (_) {}
        }
        return "";
      }

      function dispatchValueEvents(el) {
        try {
          el.dispatchEvent(new Event("input", { bubbles: true, cancelable: false }));
        } catch (_) {}
        try {
          el.dispatchEvent(new Event("change", { bubbles: true, cancelable: false }));
        } catch (_) {}
      }

      function shouldInterceptSelect(el) {
        if (!el || el.tagName !== "SELECT") return false;
        if (el.disabled) return false;
        if (el.getAttribute("data-rv-native") === "false") return false;
        if (el.size > 1) return false;
        return true;
      }

      function openNativeSelect(sel) {
        if (!shouldInterceptSelect(sel)) return;
        var bridge = window.$bridgeName;
        if (!bridge || typeof bridge.openSelect !== "function") return;

        var rect = sel.getBoundingClientRect();
        var vw = window.innerWidth || document.documentElement.clientWidth || 1;
        var vh = window.innerHeight || document.documentElement.clientHeight || 1;
        var items = [];
        var children = sel.children;
        for (var i = 0; i < children.length; i++) {
          var child = children[i];
          if (child.tagName === "OPTGROUP") {
            items.push({
              type: "group",
              label: child.label || "",
              disabled: !!child.disabled
            });
            var opts = child.children;
            for (var j = 0; j < opts.length; j++) {
              var opt = opts[j];
              if (opt.tagName !== "OPTION") continue;
              items.push({
                type: "option",
                index: opt.index,
                label: (opt.textContent || opt.label || "").trim(),
                selected: !!opt.selected,
                disabled: !!opt.disabled || !!child.disabled,
                inGroup: true
              });
            }
          } else if (child.tagName === "OPTION") {
            items.push({
              type: "option",
              index: child.index,
              label: (child.textContent || child.label || "").trim(),
              selected: !!child.selected,
              disabled: !!child.disabled,
              inGroup: false
            });
          }
        }
        if (items.length === 0) return;

        var reqId = __reqSeq++;
        if (__reqSeq > 2147483640) __reqSeq = 1;
        __pendingSelects[reqId] = sel;

        try {
          bridge.openSelect(JSON.stringify({
            requestId: reqId,
            multiple: !!sel.multiple,
            title: getFieldTitle(sel),
            anchor: {
              x: rect.left / vw,
              y: rect.top / vh,
              w: rect.width / vw,
              h: rect.height / vh
            },
            items: items
          }));
        } catch (_) {
          delete __pendingSelects[reqId];
        }
      }

      function shouldInterceptColor(el) {
        if (!el || el.tagName !== "INPUT") return false;
        if ((el.type || "").toLowerCase() !== "color") return false;
        if (el.disabled || el.readOnly) return false;
        if (el.getAttribute("data-rv-native") === "false") return false;
        return true;
      }

      function openNativeColor(el) {
        if (!shouldInterceptColor(el)) return;
        var bridge = window.$bridgeName;
        if (!bridge || typeof bridge.openColorPicker !== "function") return;
        var reqId = __reqSeq++;
        if (__reqSeq > 2147483640) __reqSeq = 1;
        __pendingColors[reqId] = el;
        try {
          bridge.openColorPicker(JSON.stringify({
            requestId: reqId,
            value: el.value || "#000000",
            title: getFieldTitle(el)
          }));
        } catch (_) {
          delete __pendingColors[reqId];
        }
      }

      window.__reverieCommitSelect = function(requestId, optionIndex) {
        var sel = __pendingSelects[requestId];
        delete __pendingSelects[requestId];
        if (!sel || !sel.isConnected || sel.disabled) return;
        var opt = sel.options && sel.options[optionIndex];
        if (!opt || opt.disabled) return;
        if (sel.selectedIndex !== optionIndex) {
          sel.selectedIndex = optionIndex;
          dispatchValueEvents(sel);
        }
        try { sel.blur(); } catch (_) {}
      };

      window.__reverieCommitMultiSelect = function(requestId, indices) {
        var sel = __pendingSelects[requestId];
        delete __pendingSelects[requestId];
        if (!sel || !sel.isConnected || sel.disabled) return;
        var map = Object.create(null);
        if (Array.isArray(indices)) {
          for (var i = 0; i < indices.length; i++) map[indices[i]] = true;
        }
        var changed = false;
        for (var j = 0; j < sel.options.length; j++) {
          var opt = sel.options[j];
          var next = !!map[j];
          if (opt.selected !== next) {
            opt.selected = next;
            changed = true;
          }
        }
        if (changed) dispatchValueEvents(sel);
        try { sel.blur(); } catch (_) {}
      };

      window.__reverieCancelSelect = function(requestId) {
        var sel = __pendingSelects[requestId];
        delete __pendingSelects[requestId];
        if (sel) { try { sel.blur(); } catch (_) {} }
      };

      window.__reverieCommitColor = function(requestId, hex) {
        var el = __pendingColors[requestId];
        delete __pendingColors[requestId];
        if (!el || !el.isConnected || el.disabled || el.readOnly) return;
        if (typeof hex === "string" && /^#[0-9a-fA-F]{6}$/.test(hex)) {
          var next = hex.toLowerCase();
          if (el.value !== next) {
            el.value = next;
            dispatchValueEvents(el);
          }
        }
        try { el.blur(); } catch (_) {}
      };

      window.__reverieCancelColor = function(requestId) {
        var el = __pendingColors[requestId];
        delete __pendingColors[requestId];
        if (el) { try { el.blur(); } catch (_) {} }
      };

      document.addEventListener("pointerdown", function(e) {
        __lastInputMode = "pointer";
        clearPressState();
        var t = findPressTarget(e.target);
        if (t) {
          __pressingEl = t;
          t.setAttribute("data-rv-pressing", "1");
        }
      }, true);

      document.addEventListener("touchstart", function() {
        __lastInputMode = "pointer";
      }, { capture: true, passive: true });

      document.addEventListener("mousedown", function(e) {
        __lastInputMode = "pointer";
        var sel = e.target && e.target.closest ? e.target.closest("select") : null;
        if (shouldInterceptSelect(sel)) {
          e.preventDefault();
        }
      }, true);

      document.addEventListener("pointerup", scheduleReleaseBlur, true);
      document.addEventListener("pointercancel", scheduleReleaseBlur, true);
      document.addEventListener("touchend", scheduleReleaseBlur, true);
      document.addEventListener("touchcancel", scheduleReleaseBlur, true);
      window.addEventListener("blur", scheduleReleaseBlur, true);

      document.addEventListener("click", function(e) {
        var sel = e.target && e.target.closest ? e.target.closest("select") : null;
        if (shouldInterceptSelect(sel)) {
          e.preventDefault();
          openNativeSelect(sel);
          return;
        }
        var colorEl = e.target && e.target.closest ? e.target.closest('input[type="color"]') : null;
        if (shouldInterceptColor(colorEl)) {
          e.preventDefault();
          openNativeColor(colorEl);
          return;
        }
        if (__lastInputMode !== "keyboard") {
          setTimeout(blurActiveControl, 0);
        }
      }, true);

      document.addEventListener("keydown", function(e) {
        __lastInputMode = "keyboard";
        var target = e.target;
        var sel = target && target.closest ? target.closest("select") : null;
        if (shouldInterceptSelect(sel)) {
          if (e.key === "Enter" || e.key === " " || e.key === "ArrowDown" || e.key === "ArrowUp" || e.key === "F4") {
            e.preventDefault();
            openNativeSelect(sel);
            return;
          }
        }
        var colorEl = target && target.closest ? target.closest('input[type="color"]') : null;
        if (shouldInterceptColor(colorEl)) {
          if (e.key === "Enter" || e.key === " ") {
            e.preventDefault();
            openNativeColor(colorEl);
          }
        }
      }, true);

      document.addEventListener("input", function(e) {
        updateRangePct(e.target);
      }, true);

      document.addEventListener("change", function(e) {
        updateRangePct(e.target);
        if (__lastInputMode !== "keyboard" && isNonTextControl(e.target)) {
          try { e.target.blur(); } catch (_) {}
          setTimeout(blurActiveControl, 0);
        }
      }, true);

      function startObserver() {
        syncAllRanges(document);
        if (typeof MutationObserver !== "function" || !document.documentElement) return;
        var obs = new MutationObserver(function(mutations) {
          for (var i = 0; i < mutations.length; i++) {
            var m = mutations[i];
            if (m.type === "attributes") {
              updateRangePct(m.target);
            } else if (m.addedNodes) {
              for (var j = 0; j < m.addedNodes.length; j++) {
                var n = m.addedNodes[j];
                if (n && n.nodeType === 1) syncAllRanges(n);
              }
            }
          }
        });
        obs.observe(document.documentElement, {
          childList: true,
          subtree: true,
          attributes: true,
          attributeFilter: ["value", "min", "max"]
        });
      }

      if (document.readyState === "loading") {
        document.addEventListener("DOMContentLoaded", startObserver, { once: true });
      } else {
        startObserver();
      }
    })();
    </script>
""".trimIndent()
