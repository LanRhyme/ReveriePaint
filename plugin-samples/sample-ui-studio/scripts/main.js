function invokeJson(method, args) {
  return JSON.parse(host.invoke(method, args || {}));
}

function main() {
  return actionStampNote();
}

function actionStampNote() {
  var prefixRes = invokeJson("store.get", { key: "prefix" });
  var prefix = (prefixRes.ok && prefixRes.value && prefixRes.value.value) ? prefixRes.value.value : "Note";
  return invokeJson("layers.create", { name: prefix });
}

function toolCreateNote(params) {
  var res = invokeJson("layers.create", { name: "Tool Note" });
  if (res.ok && typeof params.opacity === "number") {
    var info = invokeJson("document.info", {});
    if (info.ok && info.value) {
      invokeJson("layers.setOpacity", { index: info.value.currentLayer, opacity: params.opacity / 100.0 });
    }
  }
  return res;
}

function dialogRunPrefs(params) {
  var count = Math.max(1, Math.min(4, Number(params.layerCount || 1)));
  var visible = params.visible !== false;
  var last = null;
  for (var i = 0; i < count; i++) {
    last = invokeJson("layers.create", { name: "Studio " + (i + 1) });
    if (last.ok) {
      var info = invokeJson("document.info", {});
      if (info.ok && info.value) {
        invokeJson("layers.setVisible", { index: info.value.currentLayer, visible: visible });
      }
    }
  }
  return last || { ok: true };
}

function panelWidgetStudio(ctx) {
  var state = ctx.state || {};
  if (typeof state.prefix !== "string") state.prefix = "Note";
  if (typeof state.opacity !== "number") state.opacity = 85;
  if (typeof state.swatch !== "number") state.swatch = 0;

  var palette = ["#6D8A96", "#A68A7B", "#8E9E82", "#B58D8D"];

  if (ctx.action === "prefixInput" && typeof ctx.value === "string") {
    state.prefix = ctx.value;
    invokeJson("store.set", { key: "prefix", value: state.prefix });
  } else if (ctx.action === "opacitySlider" && typeof ctx.value === "number") {
    state.opacity = Math.round(ctx.value);
  } else if (ctx.action === "swatchBar" && typeof ctx.value === "number") {
    state.swatch = ctx.value;
    invokeJson("brush.setColor", { color: palette[state.swatch] || "#6D8A96" });
  } else if (ctx.action === "createBtn") {
    var created = invokeJson("layers.create", { name: state.prefix || "Note" });
    if (created.ok) {
      var info = invokeJson("document.info", {});
      if (info.ok && info.value) {
        invokeJson("layers.setOpacity", { index: info.value.currentLayer, opacity: state.opacity / 100.0 });
      }
    }
  }

  return {
    state: state,
    tree: {
      width: 236,
      items: [
        { type: "input", id: "prefixInput", label: "Layer Prefix", value: state.prefix, placeholder: "Note" },
        { type: "slider", id: "opacitySlider", label: "Opacity %", min: 10, max: 100, step: 5, value: state.opacity },
        { type: "swatches", id: "swatchBar", label: "Brush Tint", colors: palette, selected: state.swatch, columns: 4 },
        { type: "button", id: "createBtn", label: "Create Layer", style: "primary" }
      ]
    }
  };
}

function homeWidgetStudio(ctx) {
  var state = ctx.state || {};
  if (typeof state.swatch !== "number") state.swatch = 0;
  var palette = ["#6D8A96", "#A68A7B", "#8E9E82", "#B58D8D"];
  if (ctx.action === "homeSwatches" && typeof ctx.value === "number") {
    state.swatch = ctx.value;
    invokeJson("brush.setColor", { color: palette[state.swatch] || palette[0] });
  }
  return {
    state: state,
    tree: {
      items: [
        { type: "text", label: "Brush tint", value: palette[state.swatch] || palette[0] },
        { type: "swatches", id: "homeSwatches", colors: palette, selected: state.swatch, columns: 4 },
        { type: "callout", text: "Tap a swatch to set the brush color", tone: "info" }
      ]
    }
  };
}
