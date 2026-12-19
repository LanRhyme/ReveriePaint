// SPDX-License-Identifier: GPL-3.0-or-later
#include "ReverieCoreInternal.h"
#include "PigmentMix.h"
#include <cstring>
#include <KoBgrColorSpaceTraits.h>
#include <compositeops/KoCompositeOpAlphaBase.h>

namespace {
using namespace reverie::pigment;

// Keep the precise MyPaint surface in float, including low-flow edges.
void mixMyPaint(float r, float g, float b, float t, float *dr, float *dg, float *db)
{
    const RgbVec src{r, g, b}, dst{*dr, *dg, *db};
    const RgbVec color = mix(dst, src, t, bend(encode(dst), encode(src)));
    *dr = std::clamp(color[0], 0.f, 1.f);
    *dg = std::clamp(color[1], 0.f, 1.f);
    *db = std::clamp(color[2], 0.f, 1.f);
}

// Use Krita's source-over rules, including selection masks and alpha lock.
// The unmasked path below specialises the same arithmetic for packed BGRA8.
class PigmentOver final : public KoCompositeOpAlphaBase<KoBgrU8Traits, PigmentOver, false>
{
public:
    explicit PigmentOver(const KoColorSpace *cs)
        : KoCompositeOpAlphaBase(cs, QStringLiteral("reverie_pigment"), KoCompositeOp::categoryMix()) {}

    // Wash merges often cover thousands of identical pixels. Cache the last
    // complete input pair per blit, including both alphas. Never share state
    // across tiles or workers. Keep masked and channel-locked blits generic.
    void composite(const ParameterInfo &p) const override
    {
        if (p.maskRowStart || !p.channelFlags.isEmpty() || !p.srcRowStride) {
            KoCompositeOpAlphaBase::composite(p);
            return;
        }
        using Math = KoColorSpaceMaths<quint8>;
        const quint8 opacity = KoColorSpaceMaths<float, quint8>::scaleToA(p.opacity);
        if (!opacity) return;
        quint32 lastSrc = 0, lastDst = 0, lastOut = 0;
        // A soft dab also repeats its base colours with varying coverage.
        // Both Android ABIs are little-endian, so the low 24 bits are BGR.
        constexpr quint32 rgbMask = 0x00ffffff;
        quint32 curveSrc = ~rgbMask, curveDst = ~rgbMask;
        RgbVec curve{};
        for (int y = 0; y < p.rows; ++y) {
            const quint8 *src = p.srcRowStart + y * p.srcRowStride;
            quint8 *dst = p.dstRowStart + y * p.dstRowStride;
            for (int x = 0; x < p.cols; ++x, src += 4, dst += 4) {
                if (!src[3]) continue;
                quint32 s, d;
                std::memcpy(&s, src, 4);
                std::memcpy(&d, dst, 4);
                if (s == lastSrc && d == lastDst) {
                    std::memcpy(dst, &lastOut, 4);
                    continue;
                }
                const quint8 alpha = Math::multiply(src[3], opacity);
                if (!alpha) continue;
                lastSrc = s;
                lastDst = d;
                if (!dst[3] || alpha == 255) {
                    std::memcpy(dst, &s, 3);
                    dst[3] = alpha;
                } else {
                    quint8 weight = alpha;
                    if (dst[3] != 255) {
                        dst[3] += Math::multiply(255 - dst[3], alpha);
                        weight = Math::divide(alpha, dst[3]);
                    }
                    if ((s & rgbMask) != (d & rgbMask)) {
                        const RgbVec a = fromBgra(dst), b = fromBgra(src);
                        if ((s & rgbMask) != curveSrc || (d & rgbMask) != curveDst) {
                            curveSrc = s & rgbMask;
                            curveDst = d & rgbMask;
                            curve = bend(encode(a), encode(b));
                        }
                        writeColor(mix(a, b, weight * (1.f / 255.f), curve), dst, true, p.channelFlags);
                    }
                }
                std::memcpy(&lastOut, dst, 4);
            }
        }
    }

    static quint8 selectAlpha(quint8 src, quint8) { return src; }

    static void composeColorChannels(quint8 weight, const quint8 *src, quint8 *dst,
                                     bool all, const QBitArray &flags)
    {
        if (!weight || (src[0] == dst[0] && src[1] == dst[1] && src[2] == dst[2])) return;
        if (weight == 255) {
            for (int i = 0; i < 3; ++i) {
                if (all || flags.testBit(i)) dst[i] = src[i];
            }
            return;
        }
        const RgbVec a = fromBgra(dst), b = fromBgra(src);
        writeColor(mix(a, b, weight * (1.f / 255.f), bend(encode(a), encode(b))), dst, all, flags);
    }

    static void writeColor(RgbVec color, quint8 *dst, bool all, const QBitArray &flags)
    {
        if (all || flags.testBit(0)) dst[0] = channel(color[2]);
        if (all || flags.testBit(1)) dst[1] = channel(color[1]);
        if (all || flags.testBit(2)) dst[2] = channel(color[0]);
    }
};
} // namespace

void registerPigmentMixing()
{
    auto *cs = const_cast<KoColorSpace *>(KoColorSpaceRegistry::instance()->rgb8());
    if (cs && !cs->hasCompositeOp(QStringLiteral("reverie_pigment"))) {
        cs->addCompositeOp(new PigmentOver(cs));
        krita_mypaint_set_pigment_mixer(mixMyPaint);
    }
}

void applyPigmentComposite(QString &op, const KisPaintDeviceSP &device)
{
    if (op == COMPOSITE_OVER && device && device->colorSpace()->hasCompositeOp(QStringLiteral("reverie_pigment"))) {
        op = QStringLiteral("reverie_pigment");
    }
}

bool ReverieCore::setPigmentMixing(bool enabled)
{
    if (!m_document || (enabled && !m_document->colorSpace()->hasCompositeOp(QStringLiteral("reverie_pigment")))) {
        return false;
    }
    m_pigmentMixing = enabled;
    return true;
}
