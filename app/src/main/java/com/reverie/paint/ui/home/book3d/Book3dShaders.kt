/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home.book3d

/**
 * 书页曲面 / 书脊体积 / 阴影贴图的 GLSL ES 3.00 源码。
 *
 * 几何与 Mangar 的 Metal 书籍预览同源: 纸面沿 x 弯成圆柱弧, 订口两侧有一道隆起的肩,
 * 光源固定而手势转动整本书; 阴影走一张正交深度图 + 3x3 PCF, 并用接收面深度梯度做偏移,
 * 避免曲面在订口处自阴影。
 */
internal object Book3dShaders {

    private const val COMMON = """
        const float PI = 3.14159265358979;
        const float PERSPECTIVE_DISTANCE = 4.2;
        uniform vec4 uPose;   // yaw, pitch, fit, aspect
        uniform vec4 uPaper;  // side, progress, paperAspect, height
        uniform vec4 uStack;  // offsetX, offsetY, tint, -
        uniform vec4 uShape;  // gutterCurvature, curlDirection, spineHalfWidth, spineDepth

        vec3 rotateBook(vec3 p, float yaw, float pitch) {
            p = vec3(p.x * cos(yaw) + p.z * sin(yaw), p.y, -p.x * sin(yaw) + p.z * cos(yaw));
            return vec3(p.x, p.y * cos(pitch) - p.z * sin(pitch), p.y * sin(pitch) + p.z * cos(pitch));
        }

        vec3 lightDirection() { return normalize(vec3(-0.65, 0.5, 1.0)); }

        vec3 lightPosition(vec3 p) {
            vec3 l = lightDirection();
            vec3 right = normalize(cross(vec3(0.0, 1.0, 0.0), l));
            vec3 up = cross(l, right);
            float span = max(2.0, uPaper.z) * 1.4;
            return vec3(dot(p, right) / span, dot(p, up) / span, 0.5 - dot(p, l) / (span * 4.0));
        }

        struct Surface { vec3 position; vec3 normal; vec2 uv; };

        Surface bookSurface(vec2 uv) {
            float t = uv.x;
            float angle = PI * uPaper.y;
            float bend = sin(angle) * 1.25 * uShape.y;
            float a = angle - bend * 0.5;
            float x = t * cos(angle);
            float z = t * sin(angle);
            if (abs(bend) > 0.0001) {
                x = (sin(a + bend * t) - sin(a)) / bend;
                z = (cos(a) - cos(a + bend * t)) / bend;
            }
            // 订口两侧隆起的肩: 解析导数同时驱动光照与变形后的法线
            float e = exp(-t / 0.085);
            float edge = 1.0 - t;
            float h = uShape.x * (1.0 - e) * edge * edge;
            float dh = uShape.x * (e / 0.085 * edge * edge - 2.0 * (1.0 - e) * edge);
            float theta = a + bend * t;
            float side = uPaper.x;
            float liftT = clamp(t / 0.12, 0.0, 1.0);
            float lift = uPaper.w * smoothstep(0.0, 0.12, t);
            float liftDerivative = t < 0.12 ? uPaper.w * 6.0 * liftT * (1.0 - liftT) / 0.12 : 0.0;
            vec3 p = vec3(side * x + uStack.x, (0.5 - uv.y) * uPaper.z + uStack.y, z + h + lift);
            vec3 n = normalize(vec3(-side * (sin(theta) + dh + liftDerivative), 0.0, cos(theta)));
            Surface s;
            s.position = rotateBook(p, uPose.x, uPose.y);
            s.normal = rotateBook(n, uPose.x, uPose.y);
            s.uv = uv;
            return s;
        }

        Surface spineSurface(vec3 pos, vec3 nrm) {
            float x = pos.x * uShape.z;
            float t = abs(x);
            float edge = 1.0 - t;
            float e = exp(-t / 0.085);
            float top = uShape.x * (1.0 - e) * edge * edge - 0.0007;
            float derivative = uShape.x * (e / 0.085 * edge * edge - 2.0 * (1.0 - e) * edge) * sign(x);
            float extension = uStack.y;
            vec3 p = vec3(x, pos.y * (uPaper.z + extension) - extension * 0.5, top - pos.z * uShape.w);
            vec3 n = nrm;
            if (n.z > 0.5) n = normalize(vec3(-derivative, 0.0, 1.0));
            Surface s;
            s.position = rotateBook(p, uPose.x, uPose.y);
            s.normal = rotateBook(n, uPose.x, uPose.y);
            s.uv = vec2(0.5);
            return s;
        }
    """

    private const val HEADER = "#version 300 es\nprecision highp float;\n"

    val SHEET_VS = HEADER + COMMON + """
        layout(location = 0) in vec2 aGrid;
        out vec2 vUv;
        out vec3 vNormal;
        out vec3 vLight;
        void main() {
            Surface s = bookSurface(aGrid);
            // 透视: 相机在 z = +D 处, 离得远的一侧会明显收窄; 深度仍按原口径, 只影响屏幕位置
            float perspective = (PERSPECTIVE_DISTANCE - s.position.z) / PERSPECTIVE_DISTANCE;
            gl_Position = vec4(
                s.position.x * uPose.z / uPose.w,
                s.position.y * uPose.z,
                (0.5 - s.position.z * 0.12) * perspective,
                perspective
            );
            vUv = s.uv;
            vNormal = s.normal;
            vLight = lightPosition(s.position);
        }
    """

    val SPINE_VS = HEADER + COMMON + """
        layout(location = 0) in vec3 aPos;
        layout(location = 1) in vec3 aNormal;
        out vec2 vUv;
        out vec3 vNormal;
        out vec3 vLight;
        void main() {
            Surface s = spineSurface(aPos, aNormal);
            float perspective = (PERSPECTIVE_DISTANCE - s.position.z) / PERSPECTIVE_DISTANCE;
            gl_Position = vec4(
                s.position.x * uPose.z / uPose.w,
                s.position.y * uPose.z,
                (0.5 - s.position.z * 0.12) * perspective,
                perspective
            );
            vUv = s.uv;
            vNormal = s.normal;
            vLight = lightPosition(s.position);
        }
    """

    val SHEET_SHADOW_VS = HEADER + COMMON + """
        layout(location = 0) in vec2 aGrid;
        void main() {
            vec3 lp = lightPosition(bookSurface(aGrid).position);
            gl_Position = vec4(lp.xy, lp.z * 2.0 - 1.0, 1.0);
        }
    """

    val SPINE_SHADOW_VS = HEADER + COMMON + """
        layout(location = 0) in vec3 aPos;
        layout(location = 1) in vec3 aNormal;
        void main() {
            vec3 lp = lightPosition(spineSurface(aPos, aNormal).position);
            gl_Position = vec4(lp.xy, lp.z * 2.0 - 1.0, 1.0);
        }
    """

    val SHEET_FS = HEADER + """
        uniform vec4 uPaper;
        uniform vec4 uStack;
        uniform float uGrain;
        uniform sampler2D uFront;
        uniform sampler2D uBack;
        uniform highp sampler2DShadow uShadow;
        in vec2 vUv;
        in vec3 vNormal;
        in vec3 vLight;
        out vec4 fragColor;

        vec3 lightDirection() { return normalize(vec3(-0.65, 0.5, 1.0)); }

        float hash21(vec2 p) {
            p = fract(p * vec2(123.34, 456.21));
            p += dot(p, p + 45.32);
            return fract(p.x * p.y);
        }

        float valueNoise(vec2 p) {
            vec2 i = floor(p);
            vec2 f = fract(p);
            f = f * f * (3.0 - 2.0 * f);
            return mix(
                mix(hash21(i), hash21(i + vec2(1.0, 0.0)), f.x),
                mix(hash21(i + vec2(0.0, 1.0)), hash21(i + vec2(1.0, 1.0)), f.x),
                f.y
            );
        }

        void main() {
            bool facing = vNormal.z >= 0.0;
            // 左侧的纸面从外向内铺, 右侧从内向外铺; 纸背取镜像, 翻过去后内容仍是正的
            float x = uPaper.x < 0.0 ? 1.0 - vUv.x : vUv.x;
            vec4 c = facing ? texture(uFront, vec2(x, vUv.y)) : texture(uBack, vec2(1.0 - x, vUv.y));
            vec3 n = normalize(facing ? vNormal : -vNormal);
            float diffuse = max(0.0, dot(n, lightDirection()));
            vec2 shadowUv = vLight.xy * 0.5 + 0.5;
            // 接收面深度梯度修正: 曲面不该因为深度图量化而自己遮自己, 订口处尤其明显
            vec2 dx = dFdx(shadowUv);
            vec2 dy = dFdy(shadowUv);
            float zx = dFdx(vLight.z);
            float zy = dFdy(vLight.z);
            float det = dx.x * dy.y - dx.y * dy.x;
            vec2 grad = abs(det) > 1e-10 ? vec2(zx * dy.y - zy * dx.y, zy * dx.x - zx * dy.x) / det : vec2(0.0);
            vec2 texel = 1.0 / vec2(textureSize(uShadow, 0));
            float bias = 0.00025 + min(0.006, dot(abs(grad), texel) * 0.85);
            float visibility = 0.0;
            for (int j = -1; j <= 1; j++) {
                for (int i = -1; i <= 1; i++) {
                    vec2 offset = vec2(float(i), float(j)) * texel;
                    // 硬件比较采样自带 2x2 双线性过滤, 叠上 3x3 核后阴影边缘不再是硬台阶
                    visibility += texture(uShadow, vec3(shadowUv + offset, vLight.z + dot(grad, offset) - bias));
                }
            }
            visibility /= 9.0;
            float light = 0.30 + 0.70 * diffuse * visibility;
            // 订口环境遮蔽: 纸页越靠近书脊越暗, 静置时也能看出这是一本摊开的书
            float occlusion = mix(0.72, 1.0, smoothstep(0.0, 0.34, vUv.x));
            // 纸纹: 细颗粒 + 横向纤维 + 大尺度起伏, 让纸面不是一整块塑料
            vec2 page = vUv * vec2(1.0, uPaper.z);
            float grain = valueNoise(page * 340.0) * 0.55 + valueNoise(page * 96.0) * 0.45;
            float fiber = valueNoise(page * vec2(26.0, 240.0));
            float mottle = valueNoise(page * 9.0);
            float paper = (grain - 0.5) * 0.75 + (fiber - 0.5) * 0.35;
            light *= 1.0 + paper * uGrain * 0.16;
            light *= 1.0 + (mottle - 0.5) * uGrain * 0.07;
            // 弯曲的纸面在翻动时会扫过一道柔和高光, 纸纹越重高光越散; 纸纹为 0 时高光必须完全干净
            vec3 halfVector = normalize(lightDirection() + vec3(0.0, 0.0, 1.0));
            float specular = pow(max(dot(n, halfVector), 0.0), 36.0) * 0.14 * visibility;
            specular *= (1.0 - uGrain * 0.55) * mix(1.0, 0.7 + grain * 0.6, uGrain);
            fragColor = vec4(c.rgb * (light * occlusion + specular) * uStack.z, 1.0);
        }
    """

    /** 阴影通道只有深度附件, 片元无需输出任何东西 */
    val SHADOW_FS = "#version 300 es\nprecision mediump float;\nout vec4 fragColor;\nvoid main() { fragColor = vec4(1.0); }\n"

    /** 全屏三角形: 背景渐变 + 书下方的柔和落影, 让书"落"在一个台面上而不是浮在纯色里 */
    val BACKDROP_VS = HEADER + """
        out vec2 vPos;
        void main() {
            vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
            vPos = p * 2.0 - 1.0;
            gl_Position = vec4(vPos, 0.0, 1.0);
        }
    """

    val BACKDROP_FS = HEADER + """
        uniform vec4 uBackdrop;     // rgb = 中心色, a = 边缘压暗系数
        uniform vec4 uShadowRect;   // 落影中心 xy + 半宽半高 (裁剪空间)
        uniform vec4 uShadowParams; // x = 落影强度
        in vec2 vPos;
        out vec4 fragColor;
        void main() {
            float d = length(vPos * vec2(0.85, 1.0));
            vec3 col = uBackdrop.rgb * mix(1.0, uBackdrop.a, smoothstep(0.10, 1.45, d));
            vec2 q = (vPos - uShadowRect.xy) / uShadowRect.zw;
            col *= 1.0 - uShadowParams.x * exp(-dot(q, q) * 2.4);
            fragColor = vec4(col, 1.0);
        }
    """
}
