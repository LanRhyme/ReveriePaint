#!/usr/bin/env bash
# 插件沙盒 host 单测: QuickJS + wasm3 纯解释器 (不依赖 Krita/Android/NDK)
# 验证 sample-wasm-invert 在 1080x1920 真实尺寸下内存自动扩容并通过
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build/plugin-sandbox-obj

QJS=third_party/quickjs-src
WASM=third_party/wasm3-src

for f in cutils libregexp libunicode quickjs xsum; do
    gcc -std=c11 -O2 -D_GNU_SOURCE -I"$QJS" -c "$QJS/$f.c" -o "build/plugin-sandbox-obj/qjs_$f.o"
done
for f in m3_bind m3_code m3_compile m3_core m3_emit m3_env m3_exec m3_function m3_info m3_module m3_parse; do
    gcc -std=c11 -O2 -I"$WASM" -c "$WASM/$f.c" -o "build/plugin-sandbox-obj/wasm_$f.o"
done

g++ -std=c++17 -O2 -Wall -Wextra -pthread \
    -Iapp/src/main/cpp -I"$QJS" -I"$WASM" \
    tests/native/plugin_sandbox_test.cpp \
    app/src/main/cpp/ReverieCorePluginJs.cpp \
    app/src/main/cpp/ReverieCorePluginWasm.cpp \
    build/plugin-sandbox-obj/*.o \
    -o build/plugin-sandbox-test

./build/plugin-sandbox-test

# Shader 约定 host 验证 (EGL surfaceless + GLESv2, 同 liquify host 测试先例)
g++ -std=c++17 -O2 -Wall -Wextra \
    tests/native/plugin_shader_test.cpp -lEGL -lGLESv2 \
    -o build/plugin-shader-test
EGL_PLATFORM=surfaceless LIBGL_ALWAYS_SOFTWARE=1 ./build/plugin-shader-test