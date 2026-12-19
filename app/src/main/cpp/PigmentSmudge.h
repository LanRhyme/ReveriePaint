// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "PigmentMix.h"
#include <KoColorSpaceMaths.h>
#include <KoCompositeOp.h>
#include <KoMixColorsOp.h>
#include <cstring>

extern "C" void krita_colorsmudge_set_pigment_sampler(KoMixColorsOp::Mixer *(*)());

namespace reverie::pigment {

// The precise Krita overlay uses straight BGRA16, even on RGBA8 documents.
// Preserve all 16 bits between dabs, including near-transparent washes.
constexpr float u16Scale = 1.f / 65535.f;
inline RgbVec readPrecise(const quint16 *p)
{
    return RgbVec{float(p[2]), float(p[1]), float(p[0])} * u16Scale;
}

inline quint16 preciseChannel(float x)
{
    return quint16(std::clamp(x * 65535.f + .5f, 0.f, 65535.f));
}

// Smearing moves paint between two positions. Copy also transports alpha,
// whereas over deposits paint. The final mask is applied by the same ops.
template<bool copy>
class SmudgeComposite final : public KoCompositeOp
{
public:
    explicit SmudgeComposite(const KoColorSpace *cs)
        : KoCompositeOp(cs, copy ? QStringLiteral("reverie_pigment_copy") : QStringLiteral("reverie_pigment"),
                        KoCompositeOp::categoryMix()) {}

    void composite(const ParameterInfo &p) const override
    {
        using Math = KoColorSpaceMaths<quint16>;
        const quint16 opacity = KoColorSpaceMaths<float, quint16>::scaleToA(p.opacity);
        if (!opacity) return;
        const bool all = p.channelFlags.isEmpty();
        const bool locked = !all && !p.channelFlags.testBit(3);
        const int advance = p.srcRowStride ? 4 : 0;
        // One pair per blit. Uniform washes hit even with a changing dab mask.
        quint64 lastS = 0, lastD = 0, lastOut = 0;
        quint16 lastAmount = 0;
        RgbVec curve{};
        constexpr quint64 rgbMask = 0x0000ffffffffffffULL;
        quint64 curveS = ~rgbMask, curveD = ~rgbMask;
        for (int y = 0; y < p.rows; ++y) {
            const auto *src = reinterpret_cast<const quint16 *>(p.srcRowStart + y * p.srcRowStride);
            auto *dst = reinterpret_cast<quint16 *>(p.dstRowStart + y * p.dstRowStride);
            const quint8 *mask = p.maskRowStart ? p.maskRowStart + y * p.maskRowStride : nullptr;
            for (int x = 0; x < p.cols; ++x, src += advance, dst += 4) {
                if (mask && !mask[x]) continue;
                const quint16 amount = mask ? Math::multiply(opacity, mask[x] * 257u) : opacity;
                const quint16 sa = src[3], da = dst[3];
                if (!amount || (!sa && (!copy || locked))) continue;
                quint64 s, d;
                std::memcpy(&s, src, 8);
                std::memcpy(&d, dst, 8);
                if (s == d) {
                    if (!copy && !locked && da < 65535)
                        dst[3] += Math::multiply(65535 - da, Math::multiply(sa, amount));
                    continue;
                }
                if (all && amount == 65535 && (copy || sa == 65535)) {
                    std::memcpy(dst, &s, 8);
                    continue;
                }
                if (s == lastS && d == lastD && amount == lastAmount) {
                    std::memcpy(dst, &lastOut, 8);
                    continue;
                }
                lastS = s;
                lastD = d;
                lastAmount = amount;
                const quint16 a = Math::multiply(sa, amount);
                const quint16 outAlpha = copy ? Math::blend(sa, da, amount)
                                              : da + Math::multiply(65535 - da, a);
                if (!locked) dst[3] = outAlpha;
                if (sa && (s & rgbMask) != (d & rgbMask)) {
                    const float t = (!copy && locked) ? a * u16Scale :
                        (!da || (copy && amount == 65535)) ? 1.f :
                        (sa == 65535 && da == 65535) ? amount * u16Scale :
                        copy ? (float(sa) * amount) / (float(sa) * amount + float(da) * (65535 - amount)) :
                        std::min(1.f, float(a) / outAlpha);
                    const RgbVec u = readPrecise(dst), v = readPrecise(src);
                    RgbVec result = v;
                    if (t < 1.f) {
                        if ((s & rgbMask) != curveS || (d & rgbMask) != curveD) {
                            curveS = s & rgbMask;
                            curveD = d & rgbMask;
                            curve = bend(encode(u), encode(v));
                        }
                        result = mix(u, v, t, curve);
                    }
                    if (all || p.channelFlags.testBit(0)) dst[0] = preciseChannel(result[2]);
                    if (all || p.channelFlags.testBit(1)) dst[1] = preciseChannel(result[1]);
                    if (all || p.channelFlags.testBit(2)) dst[2] = preciseChannel(result[0]);
                }
                std::memcpy(&lastOut, dst, 8);
            }
        }
    }
};

// Dulling samples many pixels per dab. Mix their pigment weights and residuals
// once, independent of traversal order. Preserve Krita's alpha and mask weights.
class DullingMixer final : public KoMixColorsOp::Mixer
{
public:
    void accumulate(const quint8 *data, const qint16 *weights, int sum, int count) override
    {
        m_weight += sum;
        const auto *src = reinterpret_cast<const quint16 *>(data);
        for (int i = 0; i < count; ++i, src += 4) {
            const qint64 coverage = qint64(src[3]) * (weights ? weights[i] : 1);
            if (!coverage) continue;
            m_coverage += coverage;
            const RgbVec rgb = readPrecise(src);
            const Weights w = encode(rgb);
            const float a = float(coverage);
            m_low += RgbVec{w.k, w.w, w.r, w.y} * a;
            m_high += RgbVec{w.g, w.c, w.b, w.m} * a;
            m_residual += (rgb + 4.f * bend(w, {})) * a;
        }
    }

    void accumulateAverage(const quint8 *data, int count) override { accumulate(data, nullptr, count, count); }
    qint64 currentWeightsSum() const override { return m_weight; }

    void computeMixedColor(quint8 *data) override
    {
        if (m_coverage <= 0 || m_weight <= 0) {
            std::memset(data, 0, 8);
            return;
        }
        const float inv = 1.f / float(m_coverage);
        const RgbVec lo = m_low * inv, hi = m_high * inv;
        const Weights w{lo[0], lo[1], lo[2], lo[3], hi[0], hi[1], hi[2], hi[3]};
        const RgbVec rgb = m_residual * inv - 4.f * bend(w, {});
        const quint16 pixel[] = {preciseChannel(rgb[2]), preciseChannel(rgb[1]), preciseChannel(rgb[0]),
                                 quint16((m_coverage + m_weight / 2) / m_weight)};
        std::memcpy(data, pixel, sizeof(pixel));
    }

private:
    qint64 m_weight = 0, m_coverage = 0;
    RgbVec m_low{}, m_high{}, m_residual{};
};

} // namespace reverie::pigment
