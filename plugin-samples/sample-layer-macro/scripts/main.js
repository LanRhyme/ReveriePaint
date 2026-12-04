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