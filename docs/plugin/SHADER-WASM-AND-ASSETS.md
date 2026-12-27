# Shader、WASM、资源包与调试验证指南

> 对应实现与示例: [PluginShaderRuntime.kt](../../app/src/main/java/com/reverie/paint/core/plugin/PluginShaderRuntime.kt)、[PluginWasmRuntime.kt](../../app/src/main/java/com/reverie/paint/core/plugin/PluginWasmRuntime.kt)、[PluginPalettePack.kt](../../document-core/src/jvmSharedMain/kotlin/com/reverie/paint/model/plugin/PluginPalettePack.kt) / [PluginGradientPack.kt](../../document-core/src/jvmSharedMain/kotlin/com/reverie/paint/model/plugin/PluginGradientPack.kt) / `PluginPatternPack.kt` 及 [plugin-samples/](../../plugin-samples)

---

## 1. Shader 实时滤镜 (`filter_shader`)

宿主使用独立离屏 `EGL + GLES2 pbuffer` 线程执行，提供固定全屏四边形顶点着色器（`vTexCoord` 顶向下归一化），插件只需编写 Fragment Shader

### 1.1 Built-in 与参数 Uniform 约定

| Uniform | GLSL 类型 | 含义 |
|---|---|---|
| `uInput` | `sampler2D` | 源图层像素，**预乘 (premultiplied) RGBA** |
| `uResolution` | `vec2` | 文档像素尺寸 `(width, height)` |
| `uTime` | `float` | 会话时间（静态滤镜恒 `0.0`） |
| `uSeed` | `float` | 会话随机种子 (`0.0..1.0`) |
| `u<key>` | `float` | `params.json` 中的 `float` / `int` / `toggle` (`0.0` 或 `1.0`) / `select` (选项下标) |
| `u<key>` | `vec4` | `params.json` 中的 `color`（归一化直通 RGBA） |
| `u<key>` | `vec2` | `params.json` 中的 `point2d`（`y` 轴向下归一化坐标） |

### 1.2 预乘 Alpha 与方向铁律

1. **预乘颜色还原**: `uInput` 与输出 `gl_FragColor` 均为预乘 RGBA，半透明像素必满足 `rgb <= a`
   若在着色器内按直通色做调色/反相，必须先还原 `vec3 straight = src.rgb / max(src.a, 1e-5)`，计算完再乘回输出 Alpha `gl_FragColor = vec4(outRgb * src.a, src.a)`，否则算出的 `rgb > a` 会在 Krita 引擎合成时出现亮白边
2. **坐标方向**: 纹理 `t = 0` 与回读行 `0` 均为画布顶行（宿主按裸字节 `copyPixelsToBuffer -> glTexImage2D -> glReadPixels` 传递，不做镜像翻转）
3. **Uniform 回落**: 优先绑定原样 `u<key>`，找不到时尝试首字母大写 `u<Key>`；单次像素预算 `16M px`，源码上限 `256 KiB`；编译失败只隔离本插件，不影响内置滤镜

范式代码见 [sample-tint-filter/shaders/main.frag](../../plugin-samples/sample-tint-filter/shaders/main.frag)

---

## 2. WASM 像素处理插件 (`pixel_wasm`)

宿主内置 `wasm3` 纯解释器并在专用工作线程运行（或由 `script_js` 经 `wasm.run` 按需调用），模块必须导出 `memory` 与入口函数（默认 `process`）

### 2.1 内存布局与双协议签名契约

宿主支持以下两种内存协议（推荐优先采用非零指针协议）:

1. **非零指针协议（推荐，Rust `#![no_std]` / C++ UB 友好）**: 模块导出 `rv_alloc` 与 `process_buf`:

```c
int32_t rv_alloc(int32_t size);
int32_t process_buf(int32_t ptr, int32_t width, int32_t height, int32_t paramsPtr, int32_t paramsLen);
```

- 当入口为 `process` / `process_buf` 且模块导出合法 `rv_alloc(i32)->i32` 与 5 参数 `process_buf` 时，宿主自动调用 `rv_alloc(pixelBytes + paramsLen)` 申请线性内存块
- 返回指针 `ptr` 必须非零且不越界，宿主将预乘 RGBA 像素写入 `[ptr, ptr + pixelBytes)`、将参数 JSON UTF-8 写入 `[paramsPtr, paramsPtr + paramsLen)`，彻底规避地址 `0` 空指针未定义行为（UB）
- 模块原地修改 `[ptr, ptr + pixelBytes)` 后返回 `0` 表示成功，返回非零视为失败

2. **兼容协议（线性偏移 `0`）**: 仅导出 `process`（或自定义 4 参数入口函数）:

```c
int32_t process(int32_t width, int32_t height, int32_t paramsOffset, int32_t paramsLen);
```

- 宿主将整幅预乘 RGBA 像素（`width * height * 4` 字节）写到线性内存偏移 `0` 处，参数 JSON 紧随其后在 `[paramsOffset, paramsOffset + paramsLen)`
- 若模块初始 `memory` 不足，宿主自动调用 `ResizeMemory` 扩容（上限 `64 MiB`；模块文件上限 `16 MiB`；`pixel_wasm` 滤镜像素上限 `16M px`，脚本 `wasm.run` 像素上限 `4M px`）

### 2.2 预乘 RGBA、安全 `env` 导入与真实超时中断

- **预乘 RGBA 约定**: 线性内存中的像素均为**预乘 RGBA8**（半透明像素 `rgb <= a`），例如反色算子应按 `a - c`（如 `a > r ? a - r : 0`）计算并保留 `a`，不可直接 `255 - c` 导致半透明边缘溢色发白（详见 [sample-wasm-invert/wasm/main.c](../../plugin-samples/sample-wasm-invert/wasm/main.c)）
- **安全宿主导入 (`env` 模块，无 WASI / 文件系统 / 网络)**: 宿主按需静默链接以下可选导入（未导入的模块同样正常加载；WASI 等外部导入一律拒绝）:
  - 日志: `env.rv_log(ptr: i32, len: i32)`（单次最多读取 `4096` 字节，转发至宿主插件日志回调）
  - 单精度数学 (`f32`): `sinf`、`cosf`、`tanf`、`sqrtf`、`powf`、`expf`、`logf`、`atan2f`、`floorf`、`ceilf`
- **真实指令级超时中断**: 宿主在 `wasm3` 解释器循环内置轻量级原子 deadline 检查，超时即直接 trap 返回 `"wasm timed out"` 而不泄漏工作线程；`pixel_wasm` 滤镜默认超时 `4000 ms`（Kotlin `5000 ms` 看门狗仅作兜底），`wasm.run` 默认 `2000 ms`（可配置 `100..4000 ms`）

### 2.3 C/C++ 空指针陷阱与多语言脚手架 (`--lang c|rust|zig`)

> 仅使用兼容协议写入线性地址 `0` 时，因地址 `0` 在 C/Rust 语义中等价于空指针，`-O2` 会优化消除普通指针读写，**必须经 `volatile`（或 Rust `read_volatile`/`write_volatile`、Zig `allowzero volatile`）访问偏移 `0`**，或改用 `rv_alloc` + `process_buf` 协议

官方脚手架 `pack_plugin.py --init . --type pixel_wasm --lang <c|rust|zig>` 支持三种语言模板并自动生成对应 `pack.sh`（`rust/` 与 `zig/` 源码目录打包时自动跳过，仅将产物 `plugin/wasm/main.wasm` 打入 `.revplugin`）:

- **`c`（默认）**: 生成 `plugin/wasm/main.c`，使用 Clang `wasm32` 编译:

```bash
clang --target=wasm32 -O2 -nostdlib -Wl,--no-entry \
      -Wl,--export=process -Wl,--export-memory -o main.wasm main.c
```

- **`rust`**: 生成 `rust/Cargo.toml`（`#![no_std]`、`crate-type = ["cdylib"]`、`opt-level = "s"`、`lto = true`、`panic = "abort"`）与 `rust/src/lib.rs`，由 `cargo build --target wasm32-unknown-unknown --release` 产出
- **`zig`**: 生成 `zig/build.zig` 与 `zig/src/main.zig`，由 `zig build-exe -target wasm32-freestanding -O ReleaseFast -fno-entry -rdynamic` 产出

---

## 3. 资源包 (`resource_pack`)

`resource_pack` 类型在 `manifest.json` 中至少声明 `palette`、`gradient`、`pattern`、`brushes` 四者之一，并申请 `palette_write` 权限（启用后于管理页或插件快捷窗触发导入，清单读取上限均为 `64 KiB`）

| 资源类型 | 格式要求 | 数量与尺寸限制 | 宿主落盘行为 |
|---|---|---|---|
| `palette` | `reverie-palette` JSON（`{"palettes":[{"name","colors":["#RRGGBB"]}]}`）或 GIMP `.gpl` 文本 | 每包 `<= 16` 个色板、每板 `<= 256` 色、`name <= 100` 字符 | 写入用户色板库 |
| `gradient` | `{"format":"reverie-gradients","gradients":[{"name","stops":[{"pos":0.0,"color":"#RRGGBB"}]}]}` | `stops` `2..16` 个、`pos ∈ [0,1]` 严格递增、`<= 32` 条 | 写入 `GradientPresetManager` 用户自定义渐变 |
| `pattern` | `{"format":"reverie-patterns","patterns":[{"name","file":"patterns/a.png"}]}` | `file` 须为安全相对路径且 `.png` 结尾、`<= 32` 条、单图边长 `<= 2048px` / `<= 16MB` | 解码规范化并经图案库内容寻址去重落盘 |
| `brushes` | 字符串数组 `["brushes/ink.kpp", "brushes/s.abr"]` | `<= 32` 条、扩展名仅限 `.kpp` / `.abr`、单条 `<= 32 MiB` | 按插件名建立分组，撞名自动重命名，绝不覆盖内置笔刷 |

---

### 桌面端资源包

桌面端在「设置」→「插件管理」导入本地 `.revplugin`，支持上表中的色板和渐变。包必须声明
`palette_write`，可同时声明 `palette_read`。桌面端不执行脚本、着色器或 WASM，含笔刷、图案、
其他权限或可执行入口的包会被拒绝。[读取器](../../document-core/src/jvmSharedMain/kotlin/com/reverie/paint/model/plugin/ResourcePackArchive.kt)
只读取清单及声明的色板和渐变，不按 ZIP 路径解压。桌面渐变编辑器要求相邻色标间隔至少为 0.0002。

首次安装后需确认权限才能启用。打开详情可将色板复制到用户库，已启用包的渐变也可从渐变编辑器中选取。
卸载会移除包及其渐变目录，已复制的色板和当前已选用的渐变保持不变。桌面本地资源目录最多保留 32 个包，
保存的清单、颜色与授权信息合计不超过 4 MiB。

## 4. 官方示例与自测工具

仓库 [plugin-samples/](../../plugin-samples) 包含全类型参考实现与一键打包脚本:

| 目录 | 类型 | 覆盖知识点 |
|---|---|---|
| `sample-layer-macro` | `script_js` | 多动作 `actions[]`、图层增删改、Host API 读写 |
| `sample-pixel-macro` | `script_js` | `params.json` + `pixels.read` / `pixels.write` + `host.base64` |
| `sample-ui-studio` | `script_js` | 独立工具 `tools[]`、悬浮面板 `panels[]`（控件树/WebView）、快捷键与总线 |
| `sample-tint-filter` | `filter_shader` | 预乘 RGBA GLSL 着色器与 `params.json` Uniform 映射 |
| `sample-wasm-invert` | `pixel_wasm` | 预乘 RGBA 反色 (`a - px[...]`)、`volatile` 写地址 `0` 与 wasm3 导出 |
| `sample-palette` | `resource_pack` | 色板/资源导入示例 |
| `selftest` | `script_js` | 面向全量 Host API、控件树、落笔与边界异常的端到端自测插件（`selftest.revplugin`） |

### 打包与宿主自检命令

- 推荐在独立插件仓库中使用官方 Skill [reverie-plugin-dev](../../.agents/skills/reverie-plugin-dev/SKILL.md) 提供的 `./pack.sh` 或 `pack_plugin.py --pack .` 自动校验并打包 `plugin/` 至 `dist/<id>.revplugin`
- 手动打包标准 `.revplugin`（注意在 `plugin/` 根层执行，勿将符号链接、子模块或外层目录打进 ZIP）:
  `cd plugin && zip -r ../dist/my-plugin.revplugin . -x ".*" "__MACOSX/*"`
- 验证纯 Kotlin Manifest/Schema/Permission/Widget 模型单测:
  `./gradlew :app:testDebugUnitTest --tests "com.reverie.paint.model.Plugin*" --tests "com.reverie.paint.model.plugin.*"`
- 验证本机 C++ QuickJS 与 wasm3 沙盒宿主机测试:
  `./scripts/test_plugin_sandbox.sh`
- 管理页调试: 启用插件后可通过「脚本控制台」绑定插件直跑 `host.invoke` 验证返回值，并在「运行日志」查看 `PluginDiagnostics` 实时诊断输出
