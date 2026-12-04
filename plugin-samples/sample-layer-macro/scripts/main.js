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
// ---- 控件树面板 (manifest.panels, 未声明 params → 由脚本渲染控件树) ----
// 无状态重入协议: 宿主每次打开/交互都以 {surface, id, action, value, state} 调用本入口,
// 脚本返回 {tree, state}; 控件树格式见 docs/PLUGIN-SYSTEM.md
function panelQuickLayer(p) {
    const state = p.state || {};
    if (p.action === "create") {
        const created = JSON.parse(host.invoke("layers.create", { name: state.name || "Sketch" }));
        if (created.ok) {
            host.log("panel created layer", created.value.index);
            state.created = (state.created || 0) + 1;
        } else {
            host.log("panel layers.create failed:", created.error);
        }
    } else if (p.action === "name") {
        state.name = String(p.value || "");
    } else if (p.action === "clearName") {
        state.name = "";
    }
    return {
        tree: {
            title: "快速建层",
            items: [
                { type: "text", label: "已创建", value: String(state.created || 0) + " 个图层" },
                { type: "text", label: "图层名", value: state.name || "(默认 Sketch)" },
                { type: "button", id: "create", label: "新建图层" },
                { type: "button", id: "clearName", label: "清空名称" },
            ],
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
