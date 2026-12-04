// Sample Layer Macro - ReveriePaint 插件自动化脚本示例
// 宿主 API: host.invoke(method, argsObject) 返回 JSON 信封字符串 {ok, value|error}
// 入口约定: function main(params) — params 为 params.json 声明式表单的用户值
function main(params) {
    const info = JSON.parse(host.invoke("document.info", {}));
    if (!info.ok) {
        host.log("document.info failed:", info.error);
        return { ok: false, error: info.error };
    }
    host.log("canvas", info.value.width + "x" + info.value.height, info.value.name);

    const created = JSON.parse(host.invoke("layers.create", { name: params.layerName || "Sketch" }));
    if (!created.ok) {
        host.log("layers.create failed:", created.error);
        return { ok: false, error: created.error };
    }
    const index = created.value.index;

    const opacity = (params.opacity == null ? 100 : params.opacity) / 100;
    const setOp = JSON.parse(host.invoke("layers.setOpacity", { index: index, opacity: opacity }));
    if (!setOp.ok) {
        host.log("layers.setOpacity failed:", setOp.error);
    }

    host.log("created layer", index, "opacity", opacity);
    return { ok: true, layer: index };
}

// 第二个动作入口 (manifest.actions 里 entry = "secondary"):
// 建一个半透明备注层, 演示单插件多动作 (≈Krita Extension.createAction)
function secondary(params) {
    const name = (params.layerName || "Sketch") + " Notes";
    const created = JSON.parse(host.invoke("layers.create", { name: name }));
    if (!created.ok) {
        host.log("secondary: layers.create failed:", created.error);
        return { ok: false, error: created.error };
    }
    const index = created.value.index;

    const setOp = JSON.parse(host.invoke("layers.setOpacity", { index: index, opacity: 0.5 }));
    if (!setOp.ok) {
        host.log("secondary: layers.setOpacity failed:", setOp.error);
    }

    host.log("created notes layer", index);
    return { ok: true, layer: index, action: "secondary" };
}

// ---- Track A + Track B 演示: 常驻沙盒控件树面板 (tabs + input + row + swatches + badge + liveDrag canvas) ----
const SAMPLE_COLORS = ["#6E8594", "#A97D70", "#7D8B75", "#C7A66B", "#7A6F8E", "#5A626A"];

function panelQuickLayer(p) {
    const state = p.state || {};
    if (state.tab == null) state.tab = 0;
    if (state.opacity == null) state.opacity = 100;
    if (state.colorIdx == null) state.colorIdx = 0;
    if (state.px == null) state.px = 108;
    if (state.py == null) state.py = 55;

    if (p.action === "tab") {
        state.tab = Number(p.value) || 0;
    } else if (p.action === "name") {
        state.name = String(p.value || "");
    } else if (p.action === "opacity") {
        state.opacity = Number(p.value);
    } else if (p.action === "swatch") {
        state.colorIdx = Number(p.value) || 0;
    } else if (p.action === "clearName") {
        state.name = "";
    } else if (p.action === "create") {
        const created = JSON.parse(host.invoke("layers.create", { name: state.name || "Sketch" }));
        if (created.ok) {
            host.invoke("layers.setOpacity", {
                index: created.value.index,
                opacity: (state.opacity == null ? 100 : state.opacity) / 100,
            });
            state.created = (state.created || 0) + 1;
            host.log("panel created layer", created.value.index);
        } else {
            host.log("panel layers.create failed:", created.error);
        }
    } else if (p.action === "pad" && p.value && typeof p.value === "object") {
        state.px = Math.max(8, Math.min(208, Math.round(Number(p.value.x) || 108)));
        state.py = Math.max(8, Math.min(102, Math.round(Number(p.value.y) || 55)));
        state.opacity = Math.round(((state.px - 8) / 200) * 100);
    }

    const items = [
        { type: "tabs", id: "tab", options: ["建层", "自绘盘"], value: state.tab },
    ];

    if (state.tab === 0) {
        items.push(
            { type: "badge", label: "已建图层", value: String(state.created || 0), tone: "accent" },
            { type: "input", id: "name", label: "图层名称", value: state.name || "", placeholder: "默认 Sketch" },
            { type: "slider", id: "opacity", label: "不透明度", value: state.opacity, min: 0, max: 100, step: 5 },
            { type: "swatches", id: "swatch", label: "参考色标", colors: SAMPLE_COLORS, selected: state.colorIdx, columns: 6 },
            {
                type: "row",
                gap: 6,
                equal: true,
                items: [
                    { type: "button", id: "clearName", label: "清空", style: "danger" },
                    { type: "button", id: "create", label: "新建图层", style: "primary" },
                ],
            },
        );
    } else {
        const accent = SAMPLE_COLORS[state.colorIdx] || "#6E8594";
        items.push(
            {
                type: "canvas",
                id: "pad",
                label: "拖动调节不透明度 (" + state.opacity + "%)",
                height: 110,
                liveDrag: true,
                commands: [
                    { type: "gradientRect", x: 6, y: 6, w: 204, h: 98, colors: ["#2B3038", accent], angle: 0, radius: 8 },
                    { type: "line", x1: 8, y1: state.py, x2: 208, y2: state.py, color: "#FFFFFF55", strokeWidth: 1 },
                    { type: "line", x1: state.px, y1: 8, x2: state.px, y2: 102, color: "#FFFFFF55", strokeWidth: 1 },
                    { type: "circle", cx: state.px, cy: state.py, r: 7, color: "#FFFFFF", fill: false, strokeWidth: 2 },
                    { type: "circle", cx: state.px, cy: state.py, r: 4, color: accent, fill: true },
                    { type: "text", x: 14, y: 22, text: "Opacity " + state.opacity + "%", color: "#FFFFFFDD", size: 11 },
                ],
            },
            { type: "progress", label: "当前强度", value: state.opacity / 100, valueText: state.opacity + "%" },
        );
    }

    return {
        tree: {
            title: "快速建层",
            width: 236,
            items: items,
        },
        state: state,
    };
}

// ---- 对话框 (manifest.dialogs): 确定时以 action = "__confirm__" 回传 ----
function dialogSettings(p) {
    const state = p.state || {};
    if (p.action === "opacity") {
        state.opacity = Number(p.value);
    } else if (p.action === "__confirm__") {
        host.log("dialog confirmed, opacity =", state.opacity == null ? 100 : state.opacity);
        return {
            tree: {
                title: "宏设置",
                items: [
                    { type: "text", label: "已应用", value: "不透明度 " + (state.opacity == null ? 100 : state.opacity) + "%" },
                    { type: "button", id: "close", label: "关闭" },
                ],
            },
            state: state,
        };
    } else if (p.action === "close") {
        return { tree: { title: "宏设置", items: [{ type: "text", label: "已关闭", value: "" }] }, state: state };
    }
    return {
        tree: {
            title: "宏设置",
            items: [
                { type: "slider", id: "opacity", label: "不透明度", value: state.opacity == null ? 100 : state.opacity, min: 0, max: 100, step: 5 },
                { type: "text", label: "说明", value: "确定后写回脚本状态 (示例不做实际修改)" },
            ],
        },
        state: state,
    };
}
