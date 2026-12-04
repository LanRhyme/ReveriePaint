// Sample Tint - ReveriePaint 插件 Shader 滤镜示例
// Uniform 约定见 docs/PLUGIN-SYSTEM.md: uInput / gl_FragColor 均为**预乘** RGBA, vTexCoord 顶向下归一化
// 自定义 uniform 名必须严格等于 "u" + params.json 的 key (GLSL 区分大小写, 宿主按 key 原样拼名;
// 宿主另兼容首字母大写的旧式命名, 但本示例一律用 key 原样小写开头)
precision mediump float;
varying vec2 vTexCoord;
uniform sampler2D uInput;
uniform vec2 uResolution;
uniform float uTime;
uniform float uSeed;

uniform vec4 utint;
uniform float uamount;
uniform float ubrightness;
uniform float ucontrast;
uniform float uvignette;
uniform float upreserveAlpha;
uniform float ublendMode;
uniform vec2 ucenter;

vec3 blendMode(vec3 base, vec3 tint, float mode) {
    if (mode < 0.5) return tint;
    if (mode < 1.5) return base * tint;
    if (mode < 2.5) return 1.0 - (1.0 - base) * (1.0 - tint);
    vec3 lo = 2.0 * base * tint;
    vec3 hi = 1.0 - 2.0 * (1.0 - base) * (1.0 - tint);
    return mix(lo, hi, step(0.5, base));
}

void main() {
    vec4 src = texture2D(uInput, vTexCoord);
    float a = src.a;
    // 输入是预乘 RGBA: 先还原直通色再调色, 否则半透明像素会算出 rgb > a 的非法预乘值
    vec3 c = a > 0.0 ? src.rgb / a : vec3(0.0);
    c = (c - 0.5) * ucontrast + 0.5 + ubrightness;
    vec3 t = blendMode(c, utint.rgb, ublendMode);
    c = mix(c, t, uamount * utint.a);

    vec2 d = vTexCoord - ucenter;
    d.x *= uResolution.x / max(uResolution.y, 1.0);
    float vig = 1.0 - smoothstep(0.2, 0.9, length(d));
    c *= mix(1.0, vig, uvignette / 100.0);

    c = clamp(c, 0.0, 1.0);
    float outA = mix(1.0, a, upreserveAlpha);
    // 输出必须重新预乘: 宿主按预乘写回引擎
    gl_FragColor = vec4(c * outA, outA);
}
