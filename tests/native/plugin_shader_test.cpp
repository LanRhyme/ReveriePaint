/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * plugin_shader_test.cpp - 插件 Shader 约定 host 验证 (EGL surfaceless + GLESv2)
 *
 * 用与 PluginShaderRuntime 完全相同的顶点着色器/Uniform 约定/回读翻转逻辑,
 * 真实编译并渲染 plugin-samples/sample-tint-filter/shaders/main.frag, 校验像素数学正确;
 * 另验证坏 shader 编译失败可被隔离检测。跑法: ./scripts/test_plugin_sandbox.sh
 */
#include <EGL/egl.h>
#include <GLES2/gl2.h>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

static int g_failures = 0;
#define CHECK(cond, msg)                                                      \
    do {                                                                      \
        if (!(cond)) {                                                        \
            std::printf("FAIL: %s (%s:%d)\n", msg, __FILE__, __LINE__);       \
            ++g_failures;                                                     \
        }                                                                     \
    } while (0)

static const char *VS =
    "attribute vec2 aPos;\n"
    "varying vec2 vTexCoord;\n"
    "void main() {\n"
    "    vTexCoord = aPos * 0.5 + 0.5;\n"
    "    gl_Position = vec4(aPos, 0.0, 1.0);\n"
    "}\n";

static std::string readFile(const char *p)
{
    FILE *f = std::fopen(p, "rb");
    if (!f) {
        std::printf("cannot open %s\n", p);
        std::exit(2);
    }
    std::string s;
    char buf[4096];
    size_t n;
    while ((n = std::fread(buf, 1, sizeof(buf), f)) > 0) s.append(buf, n);
    std::fclose(f);
    return s;
}

static GLuint compile(GLenum type, const char *src, std::string &log)
{
    GLuint sh = glCreateShader(type);
    glShaderSource(sh, 1, &src, nullptr);
    glCompileShader(sh);
    GLint ok = 0;
    glGetShaderiv(sh, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        char buf[2048];
        glGetShaderInfoLog(sh, sizeof(buf), nullptr, buf);
        log = buf;
        glDeleteShader(sh);
        return 0;
    }
    return sh;
}

int main()
{
    EGLDisplay dpy = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    CHECK(dpy != EGL_NO_DISPLAY, "egl display");
    EGLint major = 0, minor = 0;
    CHECK(eglInitialize(dpy, &major, &minor), "egl init");
    const EGLint cfgAttribs[] = {
        EGL_SURFACE_TYPE, EGL_PBUFFER_BIT,
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
        EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
        EGL_NONE,
    };
    EGLConfig cfg;
    EGLint num = 0;
    CHECK(eglChooseConfig(dpy, cfgAttribs, &cfg, 1, &num) && num > 0, "egl config");
    const EGLint pbAttribs[] = {EGL_WIDTH, 64, EGL_HEIGHT, 64, EGL_NONE};
    EGLSurface surf = eglCreatePbufferSurface(dpy, cfg, pbAttribs);
    CHECK(surf != EGL_NO_SURFACE, "pbuffer");
    const EGLint ctxAttribs[] = {EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE};
    EGLContext ctx = eglCreateContext(dpy, cfg, EGL_NO_CONTEXT, ctxAttribs);
    CHECK(ctx != EGL_NO_CONTEXT, "egl context");
    CHECK(eglMakeCurrent(dpy, surf, surf, ctx), "make current");

    const std::string fs = readFile("plugin-samples/sample-tint-filter/shaders/main.frag");
    std::string log;
    GLuint vs = compile(GL_VERTEX_SHADER, VS, log);
    GLuint fsObj = compile(GL_FRAGMENT_SHADER, fs.c_str(), log);
    CHECK(vs != 0 && fsObj != 0, ("sample frag compiles: " + log).c_str());
    if (!vs || !fsObj) return 1;
    GLuint prog = glCreateProgram();
    glAttachShader(prog, vs);
    glAttachShader(prog, fsObj);
    glLinkProgram(prog);
    GLint linked = 0;
    glGetProgramiv(prog, GL_LINK_STATUS, &linked);
    CHECK(linked, "sample program links");
    glUseProgram(prog);

    // 源像素: 预乘 RGBA (与引擎 8bit 预乘 BGRA 只差通道序), R 通道垂直渐变 (用于锁定上下方向不被镜像)
    const int W = 64, H = 64;
    const float SRC_A = 128 / 255.f;
    std::vector<uint8_t> src(W * H * 4);
    for (int y = 0; y < H; ++y) {
        for (int x = 0; x < W; ++x) {
            const size_t i = (static_cast<size_t>(y) * W + x) * 4;
            src[i + 0] = static_cast<uint8_t>(y * 255 / (H - 1) * SRC_A + 0.5f); // 顶行 0 → 底行 255
            src[i + 1] = static_cast<uint8_t>(102 * SRC_A + 0.5f);
            src[i + 2] = static_cast<uint8_t>(153 * SRC_A + 0.5f);
            src[i + 3] = 128;
        }
    }
    GLuint tex = 0;
    glGenTextures(1, &tex);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, tex);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, W, H, 0, GL_RGBA, GL_UNSIGNED_BYTE, src.data());
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);

    glUniform1i(glGetUniformLocation(prog, "uInput"), 0);
    glUniform2f(glGetUniformLocation(prog, "uResolution"), (float)W, (float)H);
    glUniform1f(glGetUniformLocation(prog, "uTime"), 0.f);
    glUniform1f(glGetUniformLocation(prog, "uSeed"), 0.5f);
    // params 默认值: tint #FF8A65, amount 0.35, brightness 0, contrast 1, vignette 0,
    // preserveAlpha 1, blendMode normal(0), center (0.5,0.5)
    glUniform4f(glGetUniformLocation(prog, "utint"), 1.f, 0x8A / 255.f, 0x65 / 255.f, 1.f);
    glUniform1f(glGetUniformLocation(prog, "uamount"), 0.35f);
    glUniform1f(glGetUniformLocation(prog, "ubrightness"), 0.f);
    glUniform1f(glGetUniformLocation(prog, "ucontrast"), 1.f);
    glUniform1f(glGetUniformLocation(prog, "uvignette"), 0.f);
    glUniform1f(glGetUniformLocation(prog, "upreserveAlpha"), 1.f);
    glUniform1f(glGetUniformLocation(prog, "ublendMode"), 0.f);
    glUniform2f(glGetUniformLocation(prog, "ucenter"), 0.5f, 0.5f);

    const float quad[] = {-1, -1, 1, -1, -1, 1, 1, 1};
    GLint aPos = glGetAttribLocation(prog, "aPos");
    glEnableVertexAttribArray(aPos);
    glVertexAttribPointer(aPos, 2, GL_FLOAT, GL_FALSE, 0, quad);
    glViewport(0, 0, W, H);
    glDisable(GL_BLEND);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

    std::vector<uint8_t> out(W * H * 4);
    glReadPixels(0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, out.data());
    // 回读行 0 = 画布顶行 (不得镜像): 顶行直通 R 接近 mix(0,1,0.35)=0.37, 底行接近 0.98;
    // 输出已重新预乘, 因此再乘 SRC_A
    const size_t top = (static_cast<size_t>(2) * W + W / 2) * 4;
    const size_t bot = (static_cast<size_t>(H - 3) * W + W / 2) * 4;
    const float rTop = out[top + 0] / 255.f, rBot = out[bot + 0] / 255.f;
    std::printf("orientation rTop=%.3f rBot=%.3f (expect ~0.186 / ~0.492)\n", rTop, rBot);
    CHECK(rTop < 0.3f && rBot > 0.42f, "vertical orientation not mirrored");
    // 中心像素数学: 直通 src (0.5,0.4,0.6) → mix with tint(1,0.541,0.396) @0.35, 再按 alpha 预乘
    const size_t c = ((H / 2) * W + W / 2) * 4;
    const float r = out[c + 0] / 255.f, g = out[c + 1] / 255.f, b = out[c + 2] / 255.f, a = out[c + 3] / 255.f;
    const float er = (0.5f * 0.65f + 1.f * 0.35f) * SRC_A;
    const float eg = (0.4f * 0.65f + (0x8A / 255.f) * 0.35f) * SRC_A;
    const float eb = (0.6f * 0.65f + (0x65 / 255.f) * 0.35f) * SRC_A;
    std::printf("center rgba: %.3f %.3f %.3f %.3f (expect %.3f %.3f %.3f 0.502)\n", r, g, b, a, er, eg, eb);
    CHECK(std::abs(r - er) < 0.02f, "tint R math");
    CHECK(std::abs(g - eg) < 0.01f, "tint G math");
    CHECK(std::abs(b - eb) < 0.01f, "tint B math");
    CHECK(std::abs(a - 128 / 255.f) < 0.01f, "alpha preserved");
    // 预乘不变式: 输出每个颜色通道都不得超过 alpha (否则引擎合成会出现亮边)
    CHECK(out[c + 0] <= out[c + 3] && out[c + 1] <= out[c + 3] && out[c + 2] <= out[c + 3],
          "output stays premultiplied");

    // 坏 shader 必须编译失败 (隔离检测前提)
    std::string badLog;
    GLuint bad = compile(GL_FRAGMENT_SHADER, "precision mediump float; void main() { syntax error }", badLog);
    CHECK(bad == 0 && !badLog.empty(), "bad shader compile failure detected");

    if (g_failures == 0) {
        std::printf("plugin shader host tests: ALL PASS\n");
        return 0;
    }
    std::printf("plugin shader host tests: %d FAILURES\n", g_failures);
    return 1;
}