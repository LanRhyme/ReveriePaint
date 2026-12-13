// 真机自检: 逐个调用新增 Host API, 结果写进诊断日志 (logcat tag ReveriePlugin)
function log(line) {
  host.log("[selftest] " + line);
}

function call(method, args) {
  try {
    var raw = host.invoke(method, args || {});
    // host.invoke 返回的是 JSON 信封字符串
    var r = typeof raw === "string" ? JSON.parse(raw) : raw;
    if (r && r.ok) {
      var v = JSON.stringify(r.value);
      log(method + " => OK " + (v.length > 400 ? v.slice(0, 400) + "..." : v));
    } else {
      log(method + " => ERR " + (r && r.error ? r.error : "unknown"));
    }
    return r;
  } catch (e) {
    log(method + " => THROW " + e);
    return null;
  }
}

function selftest() {
  log("=== selftest start ===");
  call("document.list");
  call("document.info");
  call("layers.list");
  call("filters.list");
  call("brush.presets.list");
  call("stylus.settings.get");
  call("animation.info");
  call("stroke.latest");
  var sp = call("stroke.poll", { since: 0, max: 64 });
  if (sp && sp.ok && sp.value && sp.value.events) {
    var ev = sp.value.events;
    var types = {};
    for (var i = 0; i < ev.length; i++) {
      types[ev[i].type] = (types[ev[i].type] || 0) + 1;
    }
    var first = ev.length ? ev[0].type + "@" + ev[0].seq : "-";
    var last = ev.length ? ev[ev.length - 1].type + "@" + ev[ev.length - 1].seq : "-";
    var pmin = 9, pmax = -1;
    for (var j = 0; j < ev.length; j++) {
      if (ev[j].pressure < pmin) pmin = ev[j].pressure;
      if (ev[j].pressure > pmax) pmax = ev[j].pressure;
    }
    log("stroke summary: n=" + ev.length + " " + JSON.stringify(types) +
        " first=" + first + " last=" + last +
        " pressure=" + (ev.length ? pmin.toFixed(3) + ".." + pmax.toFixed(3) : "-"));
  }
  // 尾部拉取: 确认抬笔 end 事件与 start→move→end 顺序
  var lt = call("stroke.latest");
  if (lt && lt.ok && lt.value) {
    var since = Math.max(0, lt.value.seq - 24);
    var tail = call("stroke.poll", { since: since, max: 64 });
    if (tail && tail.ok && tail.value && tail.value.events) {
      var te = tail.value.events;
      var seq = [];
      for (var k = 0; k < te.length; k++) seq.push(te[k].type + "@" + te[k].seq);
      log("stroke tail: n=" + te.length + " " + seq.join(" "));
    }
  }
  call("palettes.list");
  call("colors.current");
  call("selection.info");
  call("overlay.set", {
    commands: [
      { type: "rect", x: 20, y: 20, w: 240, h: 160, color: "#FF3366" },
      { type: "line", x1: 0, y1: 0, x2: 200, y2: 200, color: "#33AAFF", strokeWidth: 2 }
    ]
  });
  call("overlay.get");
  // 不清空: 留给真机截图验证叠加层确实画在画布上
  call("net.fetch", { url: "http://127.0.0.1:8765/ping", timeoutMs: 3000 });
  call("jobs.after", { delayMs: 800, method: "document.info" });
  call("adjust.create", { name: "自检调整层", type: 0, p1: 10, p2: 1, p3: 1, p4: 1 });
  call("adjust.get", { index: 0 });
  call("filter.applyType", { type: 6, p1: 50 });
  // 最后再铺一层醒目的叠加层, 便于截图核对
  call("overlay.set", {
    commands: [
      { type: "rect", x: 60, y: 60, w: 600, h: 400, color: "#40FF8800" },
      { type: "line", x1: 60, y1: 60, x2: 660, y2: 460, color: "#FF00AA", strokeWidth: 4 }
    ]
  });
  // ---- 写路径自检 (只动当前测试文档, 临时笔刷测完即删; 不碰手写笔设置) ----
  var created = call("brush.presets.create", { name: "自检笔刷" });
  if (created && created.ok && created.value && created.value.id) {
    var pid = created.value.id;
    call("brush.presets.get", { id: pid });
    call("brush.presets.update", { id: pid, name: "自检笔刷2" });
    call("brush.presets.duplicate", { id: pid, name: "自检副本" });
    call("brush.presets.delete", { id: pid });
  }
  call("selection.color.contiguous", { x: 100, y: 100, tolerance: 20 });
  call("selection.info");
  call("selection.clear");
  call("animation.keyframe.add", {});
  call("animation.keyframes.list", {});
  call("animation.keyframe.remove", {});
  call("transform.warp", {
    index: 0,
    mesh: {
      orig: [[0, 0], [200, 0], [0, 200], [200, 200]],
      next: [[0, 0], [220, 0], [0, 220], [220, 220]]
    }
  });
  call("layers.list");

  // ---- 手写笔写入往返: 改 → 回读校验 → 立即还原 ----
  var st0 = call("stylus.settings.get");
  if (st0 && st0.ok && st0.value) {
    var cur = st0.value;
    log("stylus before: curve=" + JSON.stringify(cur.pressure) +
        " feedback=" + JSON.stringify(cur.feedback) + " penMode=" + JSON.stringify(cur.penMode));
    call("stylus.setPressureCurve", { preset: 1 });
    call("stylus.setFeedback", { audio: true, audioVolume: 0.5 });
    call("stylus.setPenMode", { penOnly: true });
    var st1 = call("stylus.settings.get");
    if (st1 && st1.ok && st1.value) {
      log("stylus after: curve=" + JSON.stringify(st1.value.pressure) +
          " feedback=" + JSON.stringify(st1.value.feedback) + " penMode=" + JSON.stringify(st1.value.penMode));
    }
    // 还原: 传 points 会把曲线归成"自定义"preset, 所以非自定义时只传 preset
    if (cur.pressure.preset === 4) {
      call("stylus.setPressureCurve", { points: cur.pressure.points });
    } else {
      call("stylus.setPressureCurve", { preset: cur.pressure.preset });
    }
    call("stylus.setFeedback", {
      haptics: cur.feedback.haptics,
      hapticsIntensity: cur.feedback.hapticsIntensity,
      audio: cur.feedback.audio,
      audioVolume: cur.feedback.audioVolume
    });
    call("stylus.setPenMode", {
      penOnly: cur.penMode.penOnly,
      singleFingerPan: cur.penMode.singleFingerPan
    });
    var st2 = call("stylus.settings.get");
    if (st2 && st2.ok && st2.value) {
      log("stylus restored: curve=" + JSON.stringify(st2.value.pressure) +
          " feedback=" + JSON.stringify(st2.value.feedback) + " penMode=" + JSON.stringify(st2.value.penMode));
    }
  }

  // ---- 导出 (会弹 SAF, 需要人点) ----
  call("export.encode", { format: "png" });

  // ---- 对话框 ----
  call("dialog.open", { id: "selftestDialog" });

  // 清理自检残留: 把名字以「自检」开头的用户笔刷全部删掉
  var pl = call("brush.presets.list");
  if (pl && pl.ok && pl.value && pl.value.presets) {
    for (var i = 0; i < pl.value.presets.length; i++) {
      var pr = pl.value.presets[i];
      if (pr.name && pr.name.indexOf("自检") === 0) {
        call("brush.presets.delete", { id: pr.id });
      }
    }
  }
  log("=== selftest end ===");
  return { ok: true };
}

// 管理页「运行」走主入口 main
function restoreStylus() {
  log("=== restore stylus start ===");
  call("stylus.setPressureCurve", { preset: 0 });
  call("stylus.setFeedback", { haptics: true, hapticsIntensity: 0.5, audio: false, audioVolume: 0.6 });
  call("stylus.setPenMode", { penOnly: false, singleFingerPan: true });
  var st = call("stylus.settings.get");
  if (st && st.ok && st.value) {
    log("restore result: curve=" + JSON.stringify(st.value.pressure) +
        " feedback=" + JSON.stringify(st.value.feedback) +
        " penMode=" + JSON.stringify(st.value.penMode));
  }
  log("=== restore stylus end ===");
  return { ok: true };
}

function main() {
  return selftest();
}


// ---- A1: 落笔期回调 (工具声明 stroke 后, 宿主在落笔开始/进行/结束时回调) ----
function strokeToolMain() {
  log("strokeToolMain (macro entry)");
  return { ok: true };
}

function onStrokeStart(ctx) {
  var pts = ctx.points || [];
  var s = ctx.snapshot || {};
  log("stroke start seq=" + ctx.strokeSeq + " layer=" + ctx.layerIndex +
      " stylus=" + ctx.isStylus + " pts=" + pts.length);
  log("snapshot keys=" + Object.keys(s).join(",") +
      " doc=" + JSON.stringify(s.doc || null) +
      " view=" + JSON.stringify(s.view || null) +
      " brush=" + JSON.stringify(s.brush || null) +
      " sel=" + JSON.stringify(s.selection || null));
  return { size: 40, overlay: { clear: true, commands: [
    { type: "rect", x: 40, y: 40, w: 240, h: 160, color: "#FF3366", fill: false, strokeWidth: 2 }
  ] } };
}

function onStrokeMove(ctx) {
  var pts = ctx.points || [];
  var p = pts.length ? pts[pts.length - 1].pressure : 1;
  log("stroke move n=" + pts.length + " lastPressure=" + p.toFixed(3));
  var last = pts.length ? pts[pts.length - 1] : null;
  var cmds = [];
  if (last) {
    cmds.push({ type: "line", x1: last.x - 40, y1: last.y - 40, x2: last.x + 40, y2: last.y + 40, color: "#33AAFF", strokeWidth: 2 });
  }
  // 压感越大笔越粗越实: 验证补丁确实被宿主施加; overlay 验证回调图形输出
  return { size: 10 + p * 120, opacity: 0.4 + p * 0.6, overlay: { clear: true, commands: cmds } };
}

function onStrokeEnd(ctx) {
  log("stroke end seq=" + ctx.strokeSeq);
  // 不返回 = 不改参数
}


// ---- B1: 插件驱动 dab 级笔迹 (插件给每个墨点坐标, 宿主笔刷引擎逐点落墨) ----
function selftestDraw() {
  log("=== draw start ===");
  var pts = [];
  for (var i = 0; i < 40; i++) {
    pts.push(400 + i * 8);
    pts.push(400 + Math.sin(i / 4) * 60);
    pts.push(0.6);
  }
  // 参数非法必须报错而不是夹取
  call("stroke.draw.path", { points: [1, 2], stride: 3 });
  var r = call("stroke.draw.path", { points: pts, stride: 3 });
  if (r && r.ok) {
    log("draw ok " + JSON.stringify(r.value));
    call("undo");
  }
  log("=== draw end ===");
  return { ok: true };
}


// ---- 画布操控: 视图保持态 + 视图态快照 + 平移写入口 ----
function selftestView() {
  log("=== view start ===");
  var before = call("view.get", {});
  call("view.holdRotate", { active: true });
  call("view.holdRotate", { active: false });
  call("view.holdPan", { active: true });
  call("view.holdPan", { active: false });
  call("view.holdRotate", {});
  // 非法参数必须报错
  call("canvas.setPan", { x: "abc", y: 1 });
  var info = call("document.info", {});
  if (info && info.ok && info.value) {
    // 把视口中心放回文档中心 (与默认适配一致), 不留可见位移
    call("canvas.setPan", { x: info.value.width / 2, y: info.value.height / 2 });
  }
  call("view.get", {});
  log("=== view end ===");
  return { ok: true };
}


// ---- 第一组 Host API (蒙版 / 图层补充 / 资产 / 渐变填充 / 笔刷引擎 / 文本 / 协同 / 动画补全) ----
// 写操作全部带回滚: 只在对应写调用返回 ok 时才 undo, 避免误撤用户已有历史
function selftestGroup1() {
  log("=== group1 start ===");

  // ---- 只读 ----
  call("mask.status", {});
  call("layers.extras.struct", {});
  call("text.get", {});
  call("collab.state", {});
  call("collab.layers", {});
  call("collab.cursors", {});
  call("collab.events", { since: 0, max: 16 });
  call("animation.tracks.list", {});
  call("animation.exposure.list", {});
  call("animation.storyboard.get", {});
  call("animation.audio.list", {});
  call("animation.camera.list", {});
  call("animation.cycles.list", {});
  call("fill.patterns", {});
  call("asset.list", {});
  var before = call("brush.engine.get", {});
  call("brush.engine.outline", {});

  // ---- 资产写读往返 ----
  var w = call("asset.write", { name: "selftest.bin", data: "aGVsbG8gd29ybGQ=", overwrite: true });
  if (w && w.ok) {
    call("asset.read", { name: "selftest.bin" });
    call("asset.list", {});
  }

  // ---- 笔刷引擎写 + 还原 ----
  var size0 = before && before.ok && before.value ? before.value.size : null;
  var set = call("brush.engine.set", { size: 12 });
  if (set && set.ok) {
    call("brush.engine.get", {});
    if (typeof size0 === "number") call("brush.engine.set", { size: size0 });
  }
  call("brush.engine.secondaryColor", { color: "#224466" });

  // ---- 渐变填充 + 撤销 ----
  var g = call("fill.gradient", {
    x1: 0, y1: 0, x2: 200, y2: 200,
    stops: [{ pos: 0, color: "#FF0000" }, { pos: 1, color: "#0000FF" }]
  });
  if (g && g.ok) call("undo");

  // ---- 蒙版往返 + 撤销 ----
  var m = call("mask.add", { type: "transparency" });
  if (m && m.ok) {
    call("mask.status", {});
    var inv = call("mask.invert", {});
    call("undo");
    if (inv && inv.ok) call("undo");
  }
  var m2 = call("mask.add", { type: "transparency" });
  if (m2 && m2.ok) {
    var rm = call("mask.remove", {});
    // 移除与新增是两个撤销步, 都要撤回才回到初始状态
    if (rm && rm.ok) { call("undo"); call("undo"); }
  }

  // ---- 图层补充写 + 撤销 ----
  var ai = call("layers.extras.setAlphaInherited", { value: true });
  if (ai && ai.ok) call("undo");
  var pt = call("layers.extras.setPassThrough", { value: true });
  if (pt && pt.ok) call("undo");

  log("=== group1 end ===");
  return { ok: true };
}


// ---- 面板 / 对话框: 无状态重入协议, 返回 {tree, state} ----
function surfaceTree(ctx, title) {
  var st = ctx.state || {};
  var hits = st.hits || 0;
  if (ctx.action === "ping") hits = hits + 1;
  if (ctx.action === "flag") st.flag = !!ctx.value;
  log("surface " + ctx.surface + "/" + ctx.id + " action=" + ctx.action + " value=" + JSON.stringify(ctx.value) + " hits=" + hits);
  return {
    tree: {
      title: title,
      items: [
        { type: "text", label: "交互次数", value: String(hits) },
        { type: "button", id: "ping", label: "点我 +1" },
        { type: "toggle", id: "flag", label: "开关", value: !!st.flag },
        { type: "slider", id: "amt", label: "数值", value: typeof st.amt === "number" ? st.amt : 0.5, min: 0.0, max: 1.0, step: 0.05 },
        { type: "image", id: "probe", height: 48, fit: "contain", src: { kind: "inline", data: "iVBORw0KGgoAAAANSUhEUgAAAAgAAAAICAIAAABLbSncAAAAEUlEQVR4nGP4b5yGFTEMLQkAAWBmAaog36kAAAAASUVORK5CYII=" } },
        { type: "list", id: "probeList", height: 120, items: [
            { key: "a", nodes: [{ type: "text", label: "列表项 A", value: "A" }] },
            { key: "b", nodes: [{ type: "text", label: "列表项 B", value: "B" }] },
            { key: "c", nodes: [{ type: "text", label: "列表项 C", value: "C" }] }
        ] }
      ]
    },
    state: { hits: hits, flag: st.flag, amt: st.amt }
  };
}

function panelSelftest(ctx) {
  return surfaceTree(ctx, "自检面板");
}

function dialogSelftest(ctx) {
  return surfaceTree(ctx, "自检对话框");
}


// 故意阻塞 ~6 秒: 用来验证面板"加载超时 + 重试"宿主兜底
function panelSlow(ctx) {
  var t0 = Date.now();
  while (Date.now() - t0 < 9000) { /* busy wait */ }
  return surfaceTree(ctx, "慢面板");
}


// 全新 key 的慢面板: 首次打开没有旧树, 用来验证"加载超时 + 重试"
function panelSlow2(ctx) {
  var t0 = Date.now();
  while (Date.now() - t0 < 9000) { /* busy wait */ }
  return surfaceTree(ctx, "慢面板2");
}


// ---- O1: 模型接口 (只读; 不下载、不写文档) ----
function selftestModel() {
  log("=== model start ===");
  // 插件没带 models.json: 必须明确报"未声明清单", 而不是回落内置模型
  call("model.list", {});
  // 未知模型名必须报错, 不会触发任何下载
  call("model.fetch", { model: "nope" });
  call("model.infer", { model: "nope", alpha: "keep" });
  call("model.result", { jobId: "nope" });
  log("=== model end ===");
  return { ok: true };
}


// ---- 按工具屏蔽宿主手势 (gesture.suppress) ----
// 屏蔽后保持生效, 用来手动验证"橡皮/液化长按不再吸色"; 停用或卸载插件时宿主会自动清掉。
function selftestGesture() {
  log("=== gesture start ===");
  call("tool.current", {});
  // 未知 action / 未知工具 / 空数组都必须报错
  call("gesture.suppress", { action: "nope", tools: ["eraser"] });
  call("gesture.suppress", { action: "eyedropper", tools: ["nope"] });
  call("gesture.suppress", { action: "eyedropper", tools: [] });
  call("gesture.suppress", { action: "eyedropper", tools: ["eraser", "liquify"] });
  call("gesture.suppressed", {});
  log("=== gesture end (suppression left active) ===");
  return { ok: true };
}

function selftestGestureOff() {
  log("=== gesture off ===");
  call("gesture.unsuppress", { action: "eyedropper" });
  call("gesture.suppressed", {});
  log("=== gesture off end ===");
  return { ok: true };
}


// ---- 图层只读查询 (tree / thumbnail / bounds) 与批量属性 (setProps / moveIntoGroup) ----
function selftestLayers() {
  log("=== layers start ===");
  var t = call("layers.tree", {});
  var target = null;
  if (t && t.ok && t.value && t.value.layers) {
    var L = t.value.layers;
    log("tree n=" + L.length);
    for (var i = 0; i < L.length && i < 3; i++) {
      var e = L[i];
      log("  [" + e.index + "] " + e.name + " type=" + e.nodeType + " depth=" + e.depth +
          " parent=" + e.parentIndex + " children=" + JSON.stringify(e.childIndices) +
          " vis=" + e.visible + " mask=" + e.hasMask + " text=" + e.isText +
          " adj=" + e.isAdjustment + " group=" + e.isGroup);
    }
    target = L.length > 1 ? L[L.length - 1] : L[0];
  }

  // 包围盒: 缺省当前层; 空数组必须报错
  call("layers.bounds", {});
  call("layers.bounds", { indices: [] });

  // 缩略图: 只记尺寸与数据长度, 不刷日志
  var th = call("layers.thumbnail", { index: 1, maxSize: 64 });
  if (th && th.ok && th.value) {
    log("thumb " + th.value.width + "x" + th.value.height + " bytes=" + (th.value.data ? th.value.data.length : 0));
  }
  call("layers.thumbnail", { index: 999 });
  call("layers.thumbnail", { index: 1, maxSize: 9999 });

  // 批量属性: 硬失败必须发生在任何写入之前 (不碰文档)
  call("layers.setProps", { index: 1, props: { nope: 1 } });
  call("layers.setProps", { index: 1, props: { opacity: 2 } });
  call("layers.setProps", { index: 999, props: { opacity: 0.5 } });
  // 背景层只允许改 visible, 其它属性应被预检挡掉且不写
  call("layers.setProps", { index: 0, props: { locked: true } });
  // 目标不是组必须报错
  call("layers.moveIntoGroup", { indices: [1], groupIndex: 1 });

  // 真写一次并回读: 选一个一定不同的值, 成功才撤销还原 (不动用户笔画)
  if (target && typeof target.opacity === "number") {
    var next = target.opacity > 0.5 ? 0.25 : 0.75;
    var sp = call("layers.setProps", { index: target.index, props: { opacity: next } });
    if (sp && sp.ok && sp.value && sp.value.applied && sp.value.applied.length > 0) {
      log("setProps applied=" + JSON.stringify(sp.value.applied) + " rejected=" + JSON.stringify(sp.value.rejected));
      call("undo");
    } else {
      log("setProps no write: " + JSON.stringify(sp && sp.value));
    }
  }
  log("=== layers end ===");
  return { ok: true };
}


// ---- 通用原语: 工作区 blob / 笔刷资源与预设字节 ----
// 不主动弹文件选择器 (会打断用户); file.* 的 SAF 状态机留作手动验证。
function selftestPrimitives() {
  log("=== primitives start ===");

  // ---- 工作区往返 ----
  var payload = "hello-workspace-1234567890";
  var b64 = "aGVsbG8td29ya3NwYWNlLTEyMzQ1Njc4OTA=";
  var put = call("workspace.put", { key: "selftest/probe.bin", data: b64 });
  if (put && put.ok) {
    var g = call("workspace.get", { key: "selftest/probe.bin", maxBytes: 64 });
    if (g && g.ok && g.value) {
      log("workspace roundtrip bytes=" + (g.value.data ? g.value.data.length : 0) +
          " eof=" + g.value.eof + " total=" + g.value.totalBytes);
    }
    call("workspace.list", {});
    call("workspace.delete", { key: "selftest/probe.bin" });
  }
  // 非法 key 必须报错 (路径穿越 / 隐藏文件 / 超长)
  call("workspace.put", { key: "../escape", data: b64 });
  call("workspace.put", { key: ".hidden", data: b64 });
  call("workspace.get", { key: "nope.bin" });
  call("workspace.get", { key: "selftest/probe.bin", offset: -1 });

  // ---- 笔刷资源: 只经内容寻址 ref ----
  var reg = call("brush.resource.register", { kind: "brushes", name: "selftest_probe.png", data: b64 });
  if (reg && reg.ok && reg.value) {
    log("resource ref=" + reg.value.ref + " md5=" + reg.value.md5 + " size=" + reg.value.sizeBytes);
  }
  call("brush.resource.list", { kind: "brushes" });
  call("brush.resource.register", { kind: "nope", name: "x", data: b64 });

  // ---- 预设导入: 畸形 kpp 必须被拒 (引擎本身不校验内容, 畸形会静默退化成 1px 废笔) ----
  call("brush.preset.import", { items: [{ name: "selftest_bad", ext: "kpp", data: b64 }] });
  call("brush.preset.import", { items: [{ name: "selftest_bad2", ext: "kpp", data: b64, resources: ["brushes:deadbeef"] }] });
  // 未知 ref 必须让该条失败
  call("brush.preset.import", { items: [] });

  // ---- 导出: 内置预设必须被拒 ----
  var lst = call("brush.presets.list", {});
  if (lst && lst.ok && lst.value && lst.value.presets) {
    var builtin = null;
    for (var i = 0; i < lst.value.presets.length; i++) {
      if (lst.value.presets[i].isBuiltIn) { builtin = lst.value.presets[i]; break; }
    }
    if (builtin) call("brush.preset.export", { id: builtin.id });
  }
  // ---- 跨插件总线: 未声明主题必须被拒 ----
  call("bus.emit", { topic: "selftest.ping", data: "hello-bus" });
  call("bus.poll", {});
  call("bus.emit", { topic: "undeclared.topic", data: "x" });
  call("bus.poll", { topic: "undeclared.topic" });

  // ---- 定时重入脚本入口: 未声明入口必须被拒 ----
  call("jobs.afterScript", { delayMs: 600, entry: "selftestModel" });
  call("jobs.afterScript", { delayMs: 600, entry: "notDeclaredEntry" });

  log("=== primitives end ===");
  return { ok: true };
}
