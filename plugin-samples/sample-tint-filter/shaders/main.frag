// Sample Tint - ReveriePaint 插件 Shader 滤镜示例
// Uniform 约定见 docs/PLUGIN-SYSTEM.md: uInput 直通 RGBA, vTexCoord 顶向下归一化
precision mediump float;
varying vec2 vTexCoord;
uniform sampler2D uInput;
uniform vec2 uResolution;
uniform float uTime;
uniform float uSeed;

uniform vec4 uTint;
uniform float uAmount;
uniform float uBrightness;
uniform float uContrast;
uniform float uVignette;
uniform float uPreserveAlpha;
uniform float uBlendMode;
uniform vec2 uCenter;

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
    vec3 c = (src.rgb - 0.5) * uContrast + 0.5 + uBrightness;
    vec3 t = blendMode(c, uTint.rgb, uBlendMode);
    c = mix(c, t, uAmount * uTint.a);

    vec2 d = vTexCoord - uCenter;
    d.x *= uResolution.x / max(uResolution.y, 1.0);
    float vig = 1.0 - smoothstep(0.2, 0.9, length(d));
    c *= mix(1.0, vig, uVignette / 100.0);

    c = clamp(c, 0.0, 1.0);
    float a = mix(1.0, src.a, uPreserveAlpha);
    gl_FragColor = vec4(c, a);
}