// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import com.reverie.paint.model.HomeShaderPreset

/** These programs use the common AGSL / SkSL subset. Both renderers upload the same uniforms. */
val HomeShaderPreset.source: String get() = when (this) {
    HomeShaderPreset.WATERCOLOR_AURORA -> SHADER_WATERCOLOR_AURORA
    HomeShaderPreset.SILK_VEIL -> SHADER_SILK_VEIL
    HomeShaderPreset.PAPER_RIPPLE -> SHADER_PAPER_RIPPLE
}

private const val SHADER_COMMON = """
uniform float2 uResolution;
uniform float uTime;
uniform float3 uBaseBg;
uniform float3 uTint;
uniform float uIsDark;
uniform float uStrength;

float hash21(float2 p) {
    p = fract(p * float2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

float2 position(float2 frag) {
    return (frag - 0.5 * uResolution) / min(uResolution.x, uResolution.y);
}

half4 finishColor(float3 col, float2 frag, float grain) {
    float dither = fract(52.982 * fract(dot(frag, float2(0.06711, 0.00584)))) - 0.5;
    return half4(half3(clamp(mix(uBaseBg, col, uStrength) + grain * dither, 0.0, 1.0)), 1.0);
}
"""

private const val SHADER_WATERCOLOR_AURORA = SHADER_COMMON + """
float noise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    float2 u = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(hash21(i), hash21(i + float2(1.0, 0.0)), u.x),
        mix(hash21(i + float2(0.0, 1.0)), hash21(i + float2(1.0, 1.0)), u.x), u.y);
}

half4 main(float2 frag) {
    float2 p = position(frag);
    float t = uTime * 0.075;
    float a = noise(p * 2.2 + float2(t, -0.6 * t));
    float b = noise(p * 3.5 + float2(-0.7 * t, t) + a);
    float f = noise(p * 6.0 + float2(a, b) * 1.6 - t);
    float flow = 0.45 * a + 0.40 * b + 0.15 * f;
    float band = p.y + 0.44 * p.x + 0.72 * (flow - 0.5);
    float rim = 1.0 - smoothstep(0.0, 0.055, abs(band + 0.24));
    float bloom = 1.0 - smoothstep(0.0, 0.46, abs(band + 0.19));
    float density = 0.025 + 0.21 * bloom + 0.072 * rim + 0.12 * abs(flow - 0.5)
                  + 0.14 * smoothstep(0.14, 0.46, band);
    return finishColor(mix(uBaseBg, uTint, density * mix(0.72, 1.0, uIsDark)), frag, 0.008);
}
"""

private const val SHADER_SILK_VEIL = SHADER_COMMON + """
float veil(float d, float width) {
    float x = d / width;
    float edge = 1.0 / (1.0 + 575.0 * x * x);
    float body = 1.0 - smoothstep(-0.05, 1.0, x);
    float fade = smoothstep(-0.10, 0.10, x);
    return 0.51 * edge + 0.58 * body * fade;
}

half4 main(float2 frag) {
    float2 p = frag / uResolution - 0.5;
    float t = uTime * 0.16;
    float x = p.x + 0.17 * p.y;
    float a = sin(4.6 * x + t);
    float b = sin(3.4 * x - 0.76 * t);
    float y = p.y + 0.74 * x + 0.12 * a;
    float bend = 0.22 * b - 0.085;
    float silk = veil(y + bend, 0.34 + 0.1 * b);
    float lining = veil(y + 0.72 * bend + 0.045 * a, 0.107);
    float curl = veil(-y + 0.24 * a + 0.17, 0.28 - 0.09 * b);
    float haze = 1.0 / (1.0 + 12.0 * y * y);
    float light = 0.32 * silk + 0.17 * lining + 0.26 * curl + 0.07 * haze;
    return finishColor(mix(uBaseBg, uTint, light * mix(0.76, 1.0, uIsDark)), frag, 0.008);
}
"""

private const val SHADER_PAPER_RIPPLE = SHADER_COMMON + """
half4 main(float2 frag) {
    float2 p = position(frag);
    float t = uTime * 0.18;
    float arc = p.y + 0.36 * p.x + 0.16 * sin(4.5 * p.x + t);
    float wave = arc * 2.9 + 0.24 * sin(7.0 * arc - 2.2 * p.x - t) + t * 0.4;
    float fold = fract(wave);
    float crest = 1.0 - smoothstep(0.0, 0.045, min(fold, 1.0 - fold));
    float wash = smoothstep(0.0, 1.0, fold) * (1.0 - smoothstep(0.94, 1.0, fold));
    float density = 0.034 + wash * 0.185 + crest * 0.14;
    return finishColor(mix(uBaseBg, uTint, density * mix(0.68, 1.0, uIsDark)), frag, 0.026);
}
"""
