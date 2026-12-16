# ARM64 工程保存失败与 Android 系统 zlib

2026-12-16 在 Android 36.1 x86_64 模拟器的 ARM64 兼容环境中复现。原生 ARM64 设备上的影响范围尚未确认。

## 现象与定位

新建 1200 × 900 画布后保存，日志显示 `saveRevp result=false, stage=open_entry, errno=0`，
首个压缩条目 `meta.json` 打开失败。Krita 的 KoQuaZipStore 先以无压缩方式写入 mimetype，
再以 DEFLATE 打开后续条目，因此成功创建归档无法证明压缩可用。

64 位预编译目录中的 libz.so 只有 13,600 字节。用 NDK llvm-objdump 查看可见
`deflateInit2_` 只有入口提示指令和 ret。这个链接桩能满足符号检查，却不执行压缩初始化。
32 位预编译目录没有该文件。

## 修复与验证

- 两个 ABI 统一使用 Android 系统 zlib。预编译门禁拒绝 libz.so，Gradle 打包也排除工作目录中的旧副本。
- 仅对 CMake 也会复制到 jniLibs 的两个 Reverie 库应用 pickFirst。原先的通配规则会使排除失效。
- 同一模拟器上对照两个 Debug APK，除签名元数据外仅移除 lib/arm64-v8a/libz.so。
  修改前稳定复现，修改后空白画布和填色画布均能保存、重新打开并另存为。
- 对四份工程校验 ZIP 全部条目，解析 meta.json。两组往返的图层、预览和缩略图 PNG 均逐字节相同。
- 复查时运行 scripts/check_native_symbols.sh 和 scripts/check_jni_symbols.sh，
  并用 unzip -l 检查最终 APK 中没有 libz.so。只看编译成功无法发现此类错误。
