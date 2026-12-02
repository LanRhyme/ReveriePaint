/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

#ifndef PUPPET_WARP_ENGINE_H
#define PUPPET_WARP_ENGINE_H

#include <QColor>
#include <QImage>
#include <QPointF>
#include <QRect>
#include <QVector>

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <queue>
#include <unordered_map>
#include <vector>

/**
 * PuppetWarpEngine - Silhouette-conforming triangulated mesh builder and
 * 2D As-Rigid-As-Possible (ARAP) deformation solver with Z-depth occlusion.
 */
class PuppetWarpEngine {
public:
    struct Pin {
        float restX = 0.0f;
        float restY = 0.0f;
        float curX = 0.0f;
        float curY = 0.0f;
        float rotRad = 0.0f;
        bool rotLocked = false;
        int depth = 0;
    };

    struct Tri {
        int v[3] = {0, 0, 0};
        int compId = 0;
    };

    bool buildMeshFromRgbaBounds(const uint8_t *bgra, int strideBytes, const QRect &srcBounds,
                                 int density, float expansionDocPx)
    {
        clear();
        if (!bgra || srcBounds.width() <= 0 || srcBounds.height() <= 0) {
            return false;
        }
        m_srcBounds = srcBounds;

        const int clampedDensity = std::max(0, std::min(2, density));
        const int maxGrid = (clampedDensity == 0) ? 200 : (clampedDensity == 1 ? 280 : 360);
        const int maxSpan = std::max(srcBounds.width(), srcBounds.height());
        const double maskScale = (maxSpan <= maxGrid) ? 1.0 : (double(maxGrid) / double(maxSpan));

        const int rawW = std::max(2, int(std::ceil(srcBounds.width() * maskScale)));
        const int rawH = std::max(2, int(std::ceil(srcBounds.height() * maskScale)));
        const double clampedExp = std::max(0.0, std::min(64.0, double(expansionDocPx)));
        const int expandMask = std::max(1, std::min(24, int(std::ceil(clampedExp * maskScale))));
        const int pad = expandMask + 2;
        const int mw = rawW + 2 * pad;
        const int mh = rawH + 2 * pad;

        std::vector<uint8_t> occ(size_t(mw) * mh, 0);
        for (int my = 0; my < rawH; ++my) {
            const int sy0 = std::max(0, int(std::floor(my / maskScale)));
            const int sy1 = std::min(srcBounds.height(), std::max(sy0 + 1, int(std::ceil((my + 1) / maskScale))));
            for (int mx = 0; mx < rawW; ++mx) {
                const int sx0 = std::max(0, int(std::floor(mx / maskScale)));
                const int sx1 = std::min(srcBounds.width(), std::max(sx0 + 1, int(std::ceil((mx + 1) / maskScale))));
                uint8_t maxA = 0;
                for (int sy = sy0; sy < sy1; ++sy) {
                    const uint8_t *row = bgra + size_t(sy) * strideBytes;
                    for (int sx = sx0; sx < sx1; ++sx) {
                        const uint8_t a = row[sx * 4 + 3];
                        if (a > maxA) {
                            maxA = a;
                            if (maxA > 8) break;
                        }
                    }
                    if (maxA > 8) break;
                }
                if (maxA > 8) {
                    occ[size_t(my + pad) * mw + (mx + pad)] = 1;
                }
            }
        }

        // Exact Euclidean dilation via 2-pass squared distance transform
        dilateBinaryMask(occ, mw, mh, expandMask);

        // Adaptive mesh edge spacing in mask coordinates
        const int maxMaskDim = std::max(rawW, rawH);
        const double denom = (clampedDensity == 0) ? 8.5 : (clampedDensity == 1 ? 14.0 : 21.0);
        const double targetSpacing = std::max(4.5, double(maxMaskDim) / denom);

        std::vector<std::vector<Vec2>> loops;
        extractMarchingSquaresContours(occ, mw, mh, loops);

        std::vector<Vec2> maskVerts;
        std::vector<int> maskTris;
        std::vector<int> maskTriComps;

        if (!triangulateContours(loops, targetSpacing, mw, mh, maskVerts, maskTris, maskTriComps) ||
            maskVerts.empty() || maskTris.empty()) {
            // Fallback: cover srcBounds with a regular triangulated grid
            buildFallbackGrid(srcBounds, clampedDensity);
        } else {
            m_restVerts.resize(maskVerts.size() * 2);
            for (size_t i = 0; i < maskVerts.size(); ++i) {
                const double docX = srcBounds.x() + (maskVerts[i].x - pad) / maskScale;
                const double docY = srcBounds.y() + (maskVerts[i].y - pad) / maskScale;
                m_restVerts[i * 2] = float(docX);
                m_restVerts[i * 2 + 1] = float(docY);
            }
            const int nTris = int(maskTris.size()) / 3;
            m_tris.resize(nTris);
            for (int t = 0; t < nTris; ++t) {
                m_tris[t].v[0] = maskTris[t * 3];
                m_tris[t].v[1] = maskTris[t * 3 + 1];
                m_tris[t].v[2] = maskTris[t * 3 + 2];
                m_tris[t].compId = maskTriComps[t];
            }
            m_deformedVerts = m_restVerts;
            m_triOrder.resize(nTris);
            for (int t = 0; t < nTris; ++t) {
                m_triOrder[t] = t;
            }
        }

        // Verify all non-transparent regions in srcBounds are covered; if any pixel lies
        // completely outside all triangles (e.g. tiny speckle dropped by contour filter),
        // append a small quad covering its bounding box so no pixels disappear on commit.
        ensureFullPixelCoverage(bgra, strideBytes, srcBounds, clampedExp);

        buildSolverStructure();
        return !m_tris.empty() && !m_restVerts.empty();
    }

    int numVerts() const { return int(m_restVerts.size()) / 2; }
    int numTris() const { return int(m_tris.size()); }
    const std::vector<float> &restVerts() const { return m_restVerts; }
    const std::vector<float> &deformedVerts() const { return m_deformedVerts; }
    const std::vector<Tri> &tris() const { return m_tris; }
    const std::vector<int> &triOrder() const { return m_triOrder; }
    const QRect &srcBounds() const { return m_srcBounds; }

    void clear()
    {
        m_srcBounds = QRect();
        m_restVerts.clear();
        m_deformedVerts.clear();
        m_tris.clear();
        m_triOrder.clear();
        m_components.clear();
        m_cachedPinSig.clear();
        m_cachedBindings.clear();
    }

    bool solve(const std::vector<Pin> &pins, int iterations)
    {
        const int nv = numVerts();
        const int nt = numTris();
        if (nv <= 0 || nt <= 0) {
            return false;
        }
        if (pins.empty()) {
            m_deformedVerts = m_restVerts;
            for (int t = 0; t < nt; ++t) {
                m_triOrder[t] = t;
            }
            return true;
        }

        // Check if pin bindings & structural matrix changed (pin positions/rotLocked changed, or first solve)
        std::vector<BoundPin> bindings;
        bindings.reserve(pins.size());
        for (size_t i = 0; i < pins.size(); ++i) {
            bindings.push_back(bindPin(pins[i]));
        }

        const bool sameStructure = isSameStructure(pins, bindings);
        if (!sameStructure) {
            m_cachedBindings = bindings;
            updatePinSignature(pins);
            refactorComponents(pins, bindings);
            // Warm start from rest when topology changes
            m_deformedVerts = m_restVerts;
        }

        const int iters = std::max(1, iterations);
        for (Component &comp : m_components) {
            solveComponent(comp, pins, m_cachedBindings, iters);
        }

        // Solve depth diffusion and back-to-front triangle order
        bool anyNonZeroDepth = false;
        for (const Pin &p : pins) {
            if (p.depth != 0) {
                anyNonZeroDepth = true;
                break;
            }
        }
        if (!anyNonZeroDepth) {
            for (int t = 0; t < nt; ++t) {
                m_triOrder[t] = t;
            }
        } else {
            std::vector<float> vertDepth(size_t(nv), 0.0f);
            for (Component &comp : m_components) {
                solveComponentDepth(comp, pins, m_cachedBindings, vertDepth);
            }
            std::vector<std::pair<float, int>> keyed{size_t(nt)};
            for (int t = 0; t < nt; ++t) {
                const Tri &tr = m_tris[t];
                const float avgZ = (vertDepth[tr.v[0]] + vertDepth[tr.v[1]] + vertDepth[tr.v[2]]) * (1.0f / 3.0f);
                keyed[t] = {avgZ, t};
            }
            std::stable_sort(keyed.begin(), keyed.end(),
                             [](const std::pair<float, int> &a, const std::pair<float, int> &b) {
                                 return a.first < b.first;
                             });
            for (int t = 0; t < nt; ++t) {
                m_triOrder[t] = keyed[t].second;
            }
        }
        return true;
    }

    /**
     * Rasterize deformed triangle mesh into target BGRA buffer (size dstW x dstH, covering dstRect)
     * in sorted back-to-front order using bilinear premultiplied sampling + SOURCE_OVER blending.
     */
    void rasterizeToBgra(const uint8_t *srcBgra, int srcStride, const QRect &srcRect,
                         uint8_t *dstBgra, int dstStride, const QRect &dstRect) const
    {
        if (!srcBgra || !dstBgra || m_tris.empty() || m_restVerts.empty()) {
            return;
        }
        const int dw = dstRect.width();
        const int dh = dstRect.height();
        if (dw <= 0 || dh <= 0) {
            return;
        }

        for (int oi = 0; oi < int(m_triOrder.size()); ++oi) {
            const int ti = m_triOrder[oi];
            const Tri &tr = m_tris[ti];
            const int i0 = tr.v[0];
            const int i1 = tr.v[1];
            const int i2 = tr.v[2];

            double dx0 = m_deformedVerts[i0 * 2] - dstRect.x();
            double dy0 = m_deformedVerts[i0 * 2 + 1] - dstRect.y();
            double dx1 = m_deformedVerts[i1 * 2] - dstRect.x();
            double dy1 = m_deformedVerts[i1 * 2 + 1] - dstRect.y();
            double dx2 = m_deformedVerts[i2 * 2] - dstRect.x();
            double dy2 = m_deformedVerts[i2 * 2 + 1] - dstRect.y();

            double rx0 = m_restVerts[i0 * 2] - srcRect.x();
            double ry0 = m_restVerts[i0 * 2 + 1] - srcRect.y();
            double rx1 = m_restVerts[i1 * 2] - srcRect.x();
            double ry1 = m_restVerts[i1 * 2 + 1] - srcRect.y();
            double rx2 = m_restVerts[i2 * 2] - srcRect.x();
            double ry2 = m_restVerts[i2 * 2 + 1] - srcRect.y();

            double area = (dx1 - dx0) * (dy2 - dy0) - (dy1 - dy0) * (dx2 - dx0);
            if (std::abs(area) < 1e-5) {
                continue;
            }
            if (area < 0.0) {
                std::swap(dx1, dx2);
                std::swap(dy1, dy2);
                std::swap(rx1, rx2);
                std::swap(ry1, ry2);
                area = -area;
            }
            const double invArea = 1.0 / area;

            const int minX = std::max(0, int(std::floor(std::min({dx0, dx1, dx2}))));
            const int maxX = std::min(dw - 1, int(std::ceil(std::max({dx0, dx1, dx2}))));
            const int minY = std::max(0, int(std::floor(std::min({dy0, dy1, dy2}))));
            const int maxY = std::min(dh - 1, int(std::ceil(std::max({dy0, dy1, dy2}))));
            if (minX > maxX || minY > maxY) {
                continue;
            }

            // Top-left fill rule offsets for zero seams
            auto isTopLeft = [](double ax, double ay, double bx, double by) {
                const double ey = by - ay;
                const double ex = bx - ax;
                return (ey > 0.0) || (ey == 0.0 && ex < 0.0);
            };
            const double bias0 = isTopLeft(dx1, dy1, dx2, dy2) ? 0.0 : -1e-6;
            const double bias1 = isTopLeft(dx2, dy2, dx0, dy0) ? 0.0 : -1e-6;
            const double bias2 = isTopLeft(dx0, dy0, dx1, dy1) ? 0.0 : -1e-6;

            for (int py = minY; py <= maxY; ++py) {
                const double cy = py + 0.5;
                uint8_t *dstRow = dstBgra + size_t(py) * dstStride;
                for (int px = minX; px <= maxX; ++px) {
                    const double cx = px + 0.5;
                    const double w0 = (dx1 - cx) * (dy2 - cy) - (dy1 - cy) * (dx2 - cx);
                    const double w1 = (dx2 - cx) * (dy0 - cy) - (dy2 - cy) * (dx0 - cx);
                    const double w2 = (dx0 - cx) * (dy1 - cy) - (dy0 - cy) * (dx1 - cx);
                    if (w0 < bias0 || w1 < bias1 || w2 < bias2) {
                        continue;
                    }
                    const double b0 = w0 * invArea;
                    const double b1 = w1 * invArea;
                    const double b2 = w2 * invArea;
                    const double su = b0 * rx0 + b1 * rx1 + b2 * rx2 - 0.5;
                    const double sv = b0 * ry0 + b1 * ry1 + b2 * ry2 - 0.5;

                    uint8_t sb = 0, sg = 0, sr = 0, sa = 0;
                    sampleBgraBilinearPremul(srcBgra, srcStride, srcRect.width(), srcRect.height(),
                                             su, sv, sb, sg, sr, sa);
                    if (sa == 0) {
                        continue;
                    }

                    uint8_t *out = dstRow + px * 4;
                    if (sa == 255 || out[3] == 0) {
                        out[0] = sb;
                        out[1] = sg;
                        out[2] = sr;
                        out[3] = sa;
                    } else {
                        // Straight-alpha BGRA SOURCE_OVER composite
                        const double saF = sa / 255.0;
                        const double daF = out[3] / 255.0;
                        const double outAF = saF + daF * (1.0 - saF);
                        if (outAF > 1e-6) {
                            const double pmR = sr * saF + out[2] * daF * (1.0 - saF);
                            const double pmG = sg * saF + out[1] * daF * (1.0 - saF);
                            const double pmB = sb * saF + out[0] * daF * (1.0 - saF);
                            out[0] = uint8_t(std::max(0, std::min(255, int(std::lround(pmB / outAF)))));
                            out[1] = uint8_t(std::max(0, std::min(255, int(std::lround(pmG / outAF)))));
                            out[2] = uint8_t(std::max(0, std::min(255, int(std::lround(pmR / outAF)))));
                            out[3] = uint8_t(std::max(0, std::min(255, int(std::lround(outAF * 255.0)))));
                        }
                    }
                }
            }
        }
    }

    /** Rasterize 1-channel alpha8 selection mask cleanly using the same triangle mesh. */
    void rasterizeToAlpha8(const uint8_t *srcAlpha, int srcStride, const QRect &srcRect,
                           uint8_t *dstAlpha, int dstStride, const QRect &dstRect) const
    {
        if (!srcAlpha || !dstAlpha || m_tris.empty() || m_restVerts.empty()) {
            return;
        }
        const int dw = dstRect.width();
        const int dh = dstRect.height();
        if (dw <= 0 || dh <= 0) {
            return;
        }

        for (int oi = 0; oi < int(m_triOrder.size()); ++oi) {
            const int ti = m_triOrder[oi];
            const Tri &tr = m_tris[ti];
            const int i0 = tr.v[0], i1 = tr.v[1], i2 = tr.v[2];

            double dx0 = m_deformedVerts[i0 * 2] - dstRect.x();
            double dy0 = m_deformedVerts[i0 * 2 + 1] - dstRect.y();
            double dx1 = m_deformedVerts[i1 * 2] - dstRect.x();
            double dy1 = m_deformedVerts[i1 * 2 + 1] - dstRect.y();
            double dx2 = m_deformedVerts[i2 * 2] - dstRect.x();
            double dy2 = m_deformedVerts[i2 * 2 + 1] - dstRect.y();

            double rx0 = m_restVerts[i0 * 2] - srcRect.x();
            double ry0 = m_restVerts[i0 * 2 + 1] - srcRect.y();
            double rx1 = m_restVerts[i1 * 2] - srcRect.x();
            double ry1 = m_restVerts[i1 * 2 + 1] - srcRect.y();
            double rx2 = m_restVerts[i2 * 2] - srcRect.x();
            double ry2 = m_restVerts[i2 * 2 + 1] - srcRect.y();

            double area = (dx1 - dx0) * (dy2 - dy0) - (dy1 - dy0) * (dx2 - dx0);
            if (std::abs(area) < 1e-5) continue;
            if (area < 0.0) {
                std::swap(dx1, dx2); std::swap(dy1, dy2);
                std::swap(rx1, rx2); std::swap(ry1, ry2);
                area = -area;
            }
            const double invArea = 1.0 / area;

            const int minX = std::max(0, int(std::floor(std::min({dx0, dx1, dx2}))));
            const int maxX = std::min(dw - 1, int(std::ceil(std::max({dx0, dx1, dx2}))));
            const int minY = std::max(0, int(std::floor(std::min({dy0, dy1, dy2}))));
            const int maxY = std::min(dh - 1, int(std::ceil(std::max({dy0, dy1, dy2}))));
            if (minX > maxX || minY > maxY) continue;

            for (int py = minY; py <= maxY; ++py) {
                const double cy = py + 0.5;
                uint8_t *dstRow = dstAlpha + size_t(py) * dstStride;
                for (int px = minX; px <= maxX; ++px) {
                    const double cx = px + 0.5;
                    const double w0 = (dx1 - cx) * (dy2 - cy) - (dy1 - cy) * (dx2 - cx);
                    const double w1 = (dx2 - cx) * (dy0 - cy) - (dy2 - cy) * (dx0 - cx);
                    const double w2 = (dx0 - cx) * (dy1 - cy) - (dy0 - cy) * (dx1 - cx);
                    if (w0 < -1e-6 || w1 < -1e-6 || w2 < -1e-6) continue;

                    const double b0 = w0 * invArea;
                    const double b1 = w1 * invArea;
                    const double b2 = w2 * invArea;
                    const double su = b0 * rx0 + b1 * rx1 + b2 * rx2 - 0.5;
                    const double sv = b0 * ry0 + b1 * ry1 + b2 * ry2 - 0.5;

                    const int x0 = int(std::floor(su));
                    const int y0 = int(std::floor(sv));
                    const double fx = su - x0;
                    const double fy = sv - y0;
                    auto getA = [&](int x, int y) -> double {
                        if (x < 0 || y < 0 || x >= srcRect.width() || y >= srcRect.height()) return 0.0;
                        return srcAlpha[size_t(y) * srcStride + x];
                    };
                    const double a00 = getA(x0, y0);
                    const double a10 = getA(x0 + 1, y0);
                    const double a01 = getA(x0, y0 + 1);
                    const double a11 = getA(x0 + 1, y0 + 1);
                    const double a = (a00 * (1.0 - fx) + a10 * fx) * (1.0 - fy) +
                                     (a01 * (1.0 - fx) + a11 * fx) * fy;
                    const uint8_t av = uint8_t(std::max(0, std::min(255, int(std::lround(a)))));
                    if (av > dstRow[px]) {
                        dstRow[px] = av;
                    }
                }
            }
        }
    }

    QRect computeDeformedBounds() const
    {
        if (m_deformedVerts.empty()) return QRect();
        double minX = 1e18, minY = 1e18, maxX = -1e18, maxY = -1e18;
        for (size_t i = 0; i < m_deformedVerts.size(); i += 2) {
            const double x = m_deformedVerts[i];
            const double y = m_deformedVerts[i + 1];
            minX = std::min(minX, x);
            minY = std::min(minY, y);
            maxX = std::max(maxX, x);
            maxY = std::max(maxY, y);
        }
        return QRect(int(std::floor(minX)) - 1, int(std::floor(minY)) - 1,
                     int(std::ceil(maxX - minX)) + 3, int(std::ceil(maxY - minY)) + 3);
    }

private:
    struct Vec2 {
        double x = 0.0;
        double y = 0.0;
    };

    struct EdgeWeight {
        int to = 0;
        double w = 0.0;
    };

    struct BoundPin {
        int triIdx = 0;
        int compId = 0;
        int v[3] = {0, 0, 0};
        double b[3] = {1.0, 0.0, 0.0};
    };

    struct PinSig {
        float restX = 0.0f;
        float restY = 0.0f;
        bool rotLocked = false;
    };

    struct Component {
        int compId = 0;
        std::vector<int> globalVerts;              // localIdx -> globalVertIdx
        std::unordered_map<int, int> globalToLocal;
        std::vector<std::vector<EdgeWeight>> adj;  // local neighbors + weights
        std::vector<int> perm;                     // localIdx -> orderedIdx
        std::vector<int> invPerm;                  // orderedIdx -> localIdx
        // Skyline symmetric Cholesky L (lower triangle stored by row)
        std::vector<int> colStart;                 // first nonzero col in each ordered row
        std::vector<size_t> rowOffset;             // offset into skylData for row i
        std::vector<double> skylData;              // L lower entries + diagonal
        std::vector<double> diagInv;               // cached 1 / L_ii
        std::vector<int> compPinIndices;           // indices into pins[]
        bool factorValid = false;
    };

    QRect m_srcBounds;
    std::vector<float> m_restVerts;
    std::vector<float> m_deformedVerts;
    std::vector<Tri> m_tris;
    std::vector<int> m_triOrder;
    std::vector<Component> m_components;
    std::vector<PinSig> m_cachedPinSig;
    std::vector<BoundPin> m_cachedBindings;

    static void sampleBgraBilinearPremul(const uint8_t *bgra, int stride, int w, int h,
                                         double u, double v,
                                         uint8_t &outB, uint8_t &outG, uint8_t &outR, uint8_t &outA)
    {
        const int x0 = int(std::floor(u));
        const int y0 = int(std::floor(v));
        const double fx = u - x0;
        const double fy = v - y0;

        auto fetch = [&](int x, int y, double weight,
                         double &pmB, double &pmG, double &pmR, double &accA) {
            if (x < 0 || y < 0 || x >= w || y >= h) return;
            const uint8_t *p = bgra + size_t(y) * stride + x * 4;
            const double a = p[3];
            if (a <= 0.0) return;
            const double wa = weight * (a / 255.0);
            pmB += p[0] * wa;
            pmG += p[1] * wa;
            pmR += p[2] * wa;
            accA += weight * a;
        };

        double pmB = 0.0, pmG = 0.0, pmR = 0.0, accA = 0.0;
        fetch(x0, y0, (1.0 - fx) * (1.0 - fy), pmB, pmG, pmR, accA);
        fetch(x0 + 1, y0, fx * (1.0 - fy), pmB, pmG, pmR, accA);
        fetch(x0, y0 + 1, (1.0 - fx) * fy, pmB, pmG, pmR, accA);
        fetch(x0 + 1, y0 + 1, fx * fy, pmB, pmG, pmR, accA);

        const int ia = std::max(0, std::min(255, int(std::lround(accA))));
        if (ia == 0) {
            outB = outG = outR = outA = 0;
            return;
        }
        const double norm = 255.0 / accA;
        outB = uint8_t(std::max(0, std::min(255, int(std::lround(pmB * norm)))));
        outG = uint8_t(std::max(0, std::min(255, int(std::lround(pmG * norm)))));
        outR = uint8_t(std::max(0, std::min(255, int(std::lround(pmR * norm)))));
        outA = uint8_t(ia);
    }

    // ------------------------------------------------------------
    // Binary mask dilation via exact 1D parabolic envelope EDT
    // ------------------------------------------------------------
    static void edt1d(const std::vector<double> &f, int n, std::vector<double> &d,
                      std::vector<int> &v, std::vector<double> &z)
    {
        int k = 0;
        v[0] = 0;
        z[0] = -1e18;
        z[1] = 1e18;
        for (int q = 1; q < n; ++q) {
            double s = 0.0;
            while (true) {
                const int vk = v[k];
                s = ((f[q] + double(q) * q) - (f[vk] + double(vk) * vk)) / (2.0 * (q - vk));
                if (s > z[k]) break;
                --k;
            }
            ++k;
            v[k] = q;
            z[k] = s;
            z[k + 1] = 1e18;
        }
        k = 0;
        for (int q = 0; q < n; ++q) {
            while (z[k + 1] < q) ++k;
            const double diff = double(q - v[k]);
            d[q] = diff * diff + f[v[k]];
        }
    }

    static void dilateBinaryMask(std::vector<uint8_t> &occ, int mw, int mh, int radius)
    {
        if (radius <= 0) return;
        const double INF = 1e12;
        std::vector<double> dist(size_t(mw) * mh, INF);
        for (size_t i = 0; i < dist.size(); ++i) {
            if (occ[i]) dist[i] = 0.0;
        }
        const int maxD = std::max(mw, mh);
        std::vector<double> f(maxD), d(maxD), z(maxD + 1);
        std::vector<int> v(maxD);

        for (int x = 0; x < mw; ++x) {
            for (int y = 0; y < mh; ++y) f[y] = dist[size_t(y) * mw + x];
            edt1d(f, mh, d, v, z);
            for (int y = 0; y < mh; ++y) dist[size_t(y) * mw + x] = d[y];
        }
        for (int y = 0; y < mh; ++y) {
            const size_t row = size_t(y) * mw;
            for (int x = 0; x < mw; ++x) f[x] = dist[row + x];
            edt1d(f, mw, d, v, z);
            for (int x = 0; x < mw; ++x) dist[row + x] = d[x];
        }
        const double r2 = double(radius) * radius + 0.5;
        for (size_t i = 0; i < occ.size(); ++i) {
            occ[i] = (dist[i] <= r2) ? 1 : 0;
        }
    }

    // ------------------------------------------------------------
    // Mid-edge Marching Squares contour tracing (zero self-intersections)
    // ------------------------------------------------------------
    static void extractMarchingSquaresContours(const std::vector<uint8_t> &occ, int mw, int mh,
                                               std::vector<std::vector<Vec2>> &outLoops)
    {
        outLoops.clear();
        struct Seg {
            int sx, sy, ex, ey;
            bool used = false;
        };
        std::vector<Seg> segs;
        segs.reserve(size_t(mw + mh) * 4);

        auto midKey = [&](int cx, int cy, int edge, int &kx, int &ky) {
            // Double-resolution integer grid so every mid-edge has exact integer coords
            switch (edge) {
            case 0: kx = 2 * cx + 1; ky = 2 * cy;     break; // Top
            case 1: kx = 2 * cx + 2; ky = 2 * cy + 1; break; // Right
            case 2: kx = 2 * cx + 1; ky = 2 * cy + 2; break; // Bottom
            default: kx = 2 * cx;    ky = 2 * cy + 1; break; // Left
            }
        };
        auto addSeg = [&](int cx, int cy, int e0, int e1) {
            Seg s;
            midKey(cx, cy, e0, s.sx, s.sy);
            midKey(cx, cy, e1, s.ex, s.ey);
            segs.push_back(s);
        };

        for (int cy = 0; cy < mh - 1; ++cy) {
            const int r0 = cy * mw;
            const int r1 = (cy + 1) * mw;
            for (int cx = 0; cx < mw - 1; ++cx) {
                const int code = (occ[r0 + cx] ? 1 : 0) |
                                 (occ[r0 + cx + 1] ? 2 : 0) |
                                 (occ[r1 + cx + 1] ? 4 : 0) |
                                 (occ[r1 + cx] ? 8 : 0);
                if (code == 0 || code == 15) continue;
                switch (code) {
                case 1:  addSeg(cx, cy, 0, 3); break;
                case 2:  addSeg(cx, cy, 1, 0); break;
                case 3:  addSeg(cx, cy, 1, 3); break;
                case 4:  addSeg(cx, cy, 2, 1); break;
                case 5:  addSeg(cx, cy, 0, 3); addSeg(cx, cy, 2, 1); break;
                case 6:  addSeg(cx, cy, 2, 0); break;
                case 7:  addSeg(cx, cy, 2, 3); break;
                case 8:  addSeg(cx, cy, 3, 2); break;
                case 9:  addSeg(cx, cy, 0, 2); break;
                case 10: addSeg(cx, cy, 1, 0); addSeg(cx, cy, 3, 2); break;
                case 11: addSeg(cx, cy, 1, 2); break;
                case 12: addSeg(cx, cy, 3, 1); break;
                case 13: addSeg(cx, cy, 0, 1); break;
                case 14: addSeg(cx, cy, 3, 0); break;
                default: break;
                }
            }
        }
        if (segs.empty()) return;

        auto pack = [](int x, int y) -> uint64_t {
            return (uint64_t(uint32_t(x)) << 32) | uint32_t(y);
        };
        std::unordered_multimap<uint64_t, int> startMap;
        startMap.reserve(segs.size());
        for (int i = 0; i < int(segs.size()); ++i) {
            startMap.emplace(pack(segs[i].sx, segs[i].sy), i);
        }

        for (int i = 0; i < int(segs.size()); ++i) {
            if (segs[i].used) continue;
            std::vector<Vec2> loop;
            int cur = i;
            const int startX = segs[i].sx;
            const int startY = segs[i].sy;
            while (cur >= 0 && !segs[cur].used) {
                segs[cur].used = true;
                loop.push_back({segs[cur].sx * 0.5, segs[cur].sy * 0.5});
                const int nx = segs[cur].ex;
                const int ny = segs[cur].ey;
                if (nx == startX && ny == startY) break;
                int nextIdx = -1;
                auto range = startMap.equal_range(pack(nx, ny));
                for (auto it = range.first; it != range.second; ++it) {
                    if (!segs[it->second].used) {
                        nextIdx = it->second;
                        break;
                    }
                }
                cur = nextIdx;
            }
            if (loop.size() >= 3) {
                outLoops.push_back(std::move(loop));
            }
        }
    }

    // ------------------------------------------------------------
    // Polygon geometry helpers
    // ------------------------------------------------------------
    static double signedArea(const std::vector<Vec2> &poly)
    {
        double a = 0.0;
        const size_t n = poly.size();
        for (size_t i = 0; i < n; ++i) {
            const Vec2 &p = poly[i];
            const Vec2 &q = poly[(i + 1) % n];
            a += p.x * q.y - q.x * p.y;
        }
        return 0.5 * a;
    }

    static double cross2(const Vec2 &o, const Vec2 &a, const Vec2 &b)
    {
        return (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x);
    }

    static double distPtSegSq(const Vec2 &p, const Vec2 &a, const Vec2 &b)
    {
        const double vx = b.x - a.x;
        const double vy = b.y - a.y;
        const double l2 = vx * vx + vy * vy;
        if (l2 <= 1e-12) {
            const double dx = p.x - a.x;
            const double dy = p.y - a.y;
            return dx * dx + dy * dy;
        }
        const double t = std::max(0.0, std::min(1.0, ((p.x - a.x) * vx + (p.y - a.y) * vy) / l2));
        const double px = a.x + t * vx;
        const double py = a.y + t * vy;
        const double dx = p.x - px;
        const double dy = p.y - py;
        return dx * dx + dy * dy;
    }

    static bool pointInPoly(const Vec2 &p, const std::vector<Vec2> &poly)
    {
        bool inside = false;
        const size_t n = poly.size();
        for (size_t i = 0, j = n - 1; i < n; j = i++) {
            const Vec2 &pi = poly[i];
            const Vec2 &pj = poly[j];
            if (((pi.y > p.y) != (pj.y > p.y)) &&
                (p.x < (pj.x - pi.x) * (p.y - pi.y) / (pj.y - pi.y) + pi.x)) {
                inside = !inside;
            }
        }
        return inside;
    }

    static void dpRange(const std::vector<Vec2> &pts, int a, int b, double epsSq, std::vector<uint8_t> &keep)
    {
        if (b <= a + 1) return;
        double maxD = -1.0;
        int idx = -1;
        for (int i = a + 1; i < b; ++i) {
            const double d = distPtSegSq(pts[i], pts[a], pts[b]);
            if (d > maxD) {
                maxD = d;
                idx = i;
            }
        }
        if (idx >= 0 && maxD > epsSq) {
            keep[idx] = 1;
            dpRange(pts, a, idx, epsSq, keep);
            dpRange(pts, idx, b, epsSq, keep);
        }
    }

    static std::vector<Vec2> simplifyAndResampleLoop(const std::vector<Vec2> &loop, double targetSpacing)
    {
        const int n = int(loop.size());
        if (n <= 4) return loop;

        // Find farthest pair to split closed loop safely for Douglas-Peucker
        int aIdx = 0;
        int bIdx = n / 2;
        double bestD = -1.0;
        for (int i = 1; i < n; ++i) {
            const double dx = loop[i].x - loop[0].x;
            const double dy = loop[i].y - loop[0].y;
            const double d2 = dx * dx + dy * dy;
            if (d2 > bestD) {
                bestD = d2;
                bIdx = i;
            }
        }
        // Build open chain rotated at aIdx
        std::vector<Vec2> chain;
        chain.reserve(n + 1);
        for (int i = 0; i <= n; ++i) chain.push_back(loop[(aIdx + i) % n]);

        std::vector<uint8_t> keep(chain.size(), 0);
        keep[0] = 1;
        keep[bIdx] = 1;
        keep[n] = 1;
        const double epsSq = 0.75 * 0.75;
        dpRange(chain, 0, bIdx, epsSq, keep);
        dpRange(chain, bIdx, n, epsSq, keep);

        std::vector<Vec2> simplified;
        simplified.reserve(chain.size());
        for (int i = 0; i < n; ++i) {
            if (keep[i]) simplified.push_back(chain[i]);
        }
        if (simplified.size() < 3) {
            simplified = loop;
        }

        // Remove nearly zero-length edges and subdivide long edges
        std::vector<Vec2> resampled;
        resampled.reserve(simplified.size() * 2);
        const size_t sn = simplified.size();
        for (size_t i = 0; i < sn; ++i) {
            const Vec2 &p0 = simplified[i];
            const Vec2 &p1 = simplified[(i + 1) % sn];
            const double len = std::hypot(p1.x - p0.x, p1.y - p0.y);
            if (len < 0.5) continue;
            const int steps = std::max(1, int(std::round(len / targetSpacing)));
            for (int s = 0; s < steps; ++s) {
                const double t = double(s) / double(steps);
                resampled.push_back({p0.x + (p1.x - p0.x) * t, p0.y + (p1.y - p0.y) * t});
            }
        }
        return (resampled.size() >= 3) ? resampled : simplified;
    }

    // Bridge a negative-area hole into positive-area outer loop using Eberly's mutually visible vertex algorithm
    static bool bridgeHoleIntoOuter(std::vector<Vec2> &outer, const std::vector<Vec2> &hole)
    {
        if (outer.size() < 3 || hole.size() < 3) return false;

        // Find rightmost hole vertex M
        size_t hIdx = 0;
        for (size_t i = 1; i < hole.size(); ++i) {
            if (hole[i].x > hole[hIdx].x || (hole[i].x == hole[hIdx].x && hole[i].y < hole[hIdx].y)) {
                hIdx = i;
            }
        }
        const Vec2 &M = hole[hIdx];

        // Ray (+1, 0) from M to find closest intersection with outer edges
        double bestT = 1e18;
        size_t bestEdge = SIZE_MAX;
        Vec2 I{M.x, M.y};
        const size_t on = outer.size();
        for (size_t i = 0; i < on; ++i) {
            const Vec2 &a = outer[i];
            const Vec2 &b = outer[(i + 1) % on];
            // Only edges crossing horizontal ray y = M.y with downward/upward separation
            if ((a.y <= M.y && b.y > M.y) || (b.y <= M.y && a.y > M.y)) {
                const double t = (M.y - a.y) / (b.y - a.y);
                const double ix = a.x + t * (b.x - a.x);
                if (ix >= M.x - 1e-6 && (ix - M.x) < bestT) {
                    bestT = ix - M.x;
                    bestEdge = i;
                    I = {ix, M.y};
                }
            }
        }
        if (bestEdge == SIZE_MAX) return false;

        // Candidate endpoint P on bestEdge with larger x
        const Vec2 &ea = outer[bestEdge];
        const Vec2 &eb = outer[(bestEdge + 1) % on];
        size_t pIdx = (ea.x >= eb.x) ? bestEdge : ((bestEdge + 1) % on);
        Vec2 P = outer[pIdx];

        // Check if any reflex vertex of outer lies inside triangle (M, I, P); pick smallest angle to M->I
        auto pointInTri = [](const Vec2 &pt, const Vec2 &a, const Vec2 &b, const Vec2 &c) {
            const double c1 = cross2(a, b, pt);
            const double c2 = cross2(b, c, pt);
            const double c3 = cross2(c, a, pt);
            const bool hasNeg = (c1 < -1e-9) || (c2 < -1e-9) || (c3 < -1e-9);
            const bool hasPos = (c1 > 1e-9) || (c2 > 1e-9) || (c3 > 1e-9);
            return !(hasNeg && hasPos);
        };

        double minCos = -1.0;
        for (size_t i = 0; i < on; ++i) {
            if (i == pIdx) continue;
            const Vec2 &v = outer[i];
            if (v.x < M.x - 1e-9) continue;
            if (pointInTri(v, M, I, P)) {
                const double dx = v.x - M.x;
                const double dy = v.y - M.y;
                const double len = std::hypot(dx, dy);
                if (len > 1e-9) {
                    const double cosA = dx / len;
                    if (cosA > minCos) {
                        minCos = cosA;
                        pIdx = i;
                    }
                }
            }
        }

        // Splice: outer[0..pIdx], hole[hIdx..end..hIdx], outer[pIdx..end]
        // Give duplicate bridge endpoints a tiny sub-epsilon offset or duplicate vertices;
        // duplicate indices share vertex id after vertex compaction or keep exact position!
        // Keeping exact position lets edge-flip avoid zero-area issues and merge duplicate verts later cleanly.
        std::vector<Vec2> merged;
        merged.reserve(on + hole.size() + 2);
        for (size_t i = 0; i <= pIdx; ++i) merged.push_back(outer[i]);
        const size_t hn = hole.size();
        for (size_t k = 0; k <= hn; ++k) merged.push_back(hole[(hIdx + k) % hn]);
        for (size_t i = pIdx; i < on; ++i) merged.push_back(outer[i]);
        outer = std::move(merged);
        return true;
    }

    static bool earClipPolygon(const std::vector<Vec2> &poly, std::vector<int> &outTris)
    {
        outTris.clear();
        const int n = int(poly.size());
        if (n < 3) return false;
        std::vector<int> idx(n);
        for (int i = 0; i < n; ++i) idx[i] = i;

        auto inTriStrict = [](const Vec2 &p, const Vec2 &a, const Vec2 &b, const Vec2 &c) {
            const double c1 = cross2(a, b, p);
            const double c2 = cross2(b, c, p);
            const double c3 = cross2(c, a, p);
            return c1 > 1e-9 && c2 > 1e-9 && c3 > 1e-9;
        };

        int guard = n * 4;
        while (int(idx.size()) > 3 && guard-- > 0) {
            const int m = int(idx.size());
            bool clipped = false;
            for (int i = 0; i < m; ++i) {
                const int prev = idx[(i + m - 1) % m];
                const int curr = idx[i];
                const int next = idx[(i + 1) % m];
                const Vec2 &A = poly[prev];
                const Vec2 &B = poly[curr];
                const Vec2 &C = poly[next];
                const double c = cross2(A, B, C);
                if (c <= 1e-7) continue; // reflex or collinear in positive-area Y-down poly

                bool containsAny = false;
                for (int j = 0; j < m; ++j) {
                    const int v = idx[j];
                    if (v == prev || v == curr || v == next) continue;
                    const Vec2 &P = poly[v];
                    // Ignore duplicate bridge endpoints at exact vertex position
                    if ((std::abs(P.x - A.x) < 1e-7 && std::abs(P.y - A.y) < 1e-7) ||
                        (std::abs(P.x - B.x) < 1e-7 && std::abs(P.y - B.y) < 1e-7) ||
                        (std::abs(P.x - C.x) < 1e-7 && std::abs(P.y - C.y) < 1e-7)) {
                        continue;
                    }
                    if (inTriStrict(P, A, B, C)) {
                        containsAny = true;
                        break;
                    }
                }
                if (!containsAny) {
                    outTris.push_back(prev);
                    outTris.push_back(curr);
                    outTris.push_back(next);
                    idx.erase(idx.begin() + i);
                    clipped = true;
                    break;
                }
            }
            if (!clipped) break;
        }
        if (idx.size() == 3) {
            if (std::abs(cross2(poly[idx[0]], poly[idx[1]], poly[idx[2]])) > 1e-7) {
                outTris.push_back(idx[0]);
                outTris.push_back(idx[1]);
                outTris.push_back(idx[2]);
            }
            return !outTris.empty();
        }
        return false;
    }

    static bool inCircleCCW(const Vec2 &a, const Vec2 &b, const Vec2 &c, const Vec2 &d)
    {
        // Positive when d is strictly inside circumcircle of positively oriented (a, b, c)
        const double ax = a.x - d.x, ay = a.y - d.y;
        const double bx = b.x - d.x, by = b.y - d.y;
        const double cx = c.x - d.x, cy = c.y - d.y;
        const double a2 = ax * ax + ay * ay;
        const double b2 = bx * bx + by * by;
        const double c2 = cx * cx + cy * cy;
        const double det = a2 * (bx * cy - by * cx) -
                           b2 * (ax * cy - ay * cx) +
                           c2 * (ax * by - ay * bx);
        return det > 1e-7;
    }

    bool triangulateContours(const std::vector<std::vector<Vec2>> &rawLoops, double targetSpacing,
                             int mw, int mh,
                             std::vector<Vec2> &outVerts,
                             std::vector<int> &outTris,
                             std::vector<int> &outTriComps)
    {
        outVerts.clear();
        outTris.clear();
        outTriComps.clear();
        if (rawLoops.empty()) return false;

        struct LoopInfo {
            std::vector<Vec2> pts;
            double area = 0.0;
            bool isHole = false;
            int parentOuter = -1;
        };
        std::vector<LoopInfo> outers;
        std::vector<LoopInfo> holes;
        for (const auto &raw : rawLoops) {
            double rawArea = signedArea(raw);
            if (std::abs(rawArea) < 4.0) continue;
            LoopInfo info;
            info.pts = simplifyAndResampleLoop(raw, targetSpacing);
            info.area = signedArea(info.pts);
            if (std::abs(info.area) < 4.0 || info.pts.size() < 3) continue;
            if (info.area > 0.0) {
                outers.push_back(std::move(info));
            } else {
                info.isHole = true;
                holes.push_back(std::move(info));
            }
        }
        if (outers.empty()) return false;

        // Assign each hole to smallest enclosing outer contour
        for (auto &h : holes) {
            const Vec2 probe = h.pts[0];
            double bestArea = 1e18;
            int bestOuter = -1;
            for (int oi = 0; oi < int(outers.size()); ++oi) {
                if (outers[oi].area < bestArea && pointInPoly(probe, outers[oi].pts)) {
                    bestArea = outers[oi].area;
                    bestOuter = oi;
                }
            }
            h.parentOuter = bestOuter;
        }

        int nextCompId = 0;
        for (int oi = 0; oi < int(outers.size()); ++oi) {
            std::vector<Vec2> mergedPoly = outers[oi].pts;
            std::vector<std::vector<Vec2>> compBoundaries;
            compBoundaries.push_back(outers[oi].pts);

            std::vector<int> compHoles;
            for (int hi = 0; hi < int(holes.size()); ++hi) {
                if (holes[hi].parentOuter == oi) {
                    compHoles.push_back(hi);
                    compBoundaries.push_back(holes[hi].pts);
                }
            }
            // Bridge holes sorted by rightmost X descending
            std::sort(compHoles.begin(), compHoles.end(), [&](int a, int b) {
                auto maxX = [](const std::vector<Vec2> &p) {
                    double mx = -1e18;
                    for (const auto &v : p) mx = std::max(mx, v.x);
                    return mx;
                };
                return maxX(holes[a].pts) > maxX(holes[b].pts);
            });
            for (int hi : compHoles) {
                bridgeHoleIntoOuter(mergedPoly, holes[hi].pts);
            }

            std::vector<int> localTris;
            if (!earClipPolygon(mergedPoly, localTris) || localTris.empty()) {
                // Component bbox grid fallback
                double minX = 1e18, minY = 1e18, maxX = -1e18, maxY = -1e18;
                for (const Vec2 &p : outers[oi].pts) {
                    minX = std::min(minX, p.x); minY = std::min(minY, p.y);
                    maxX = std::max(maxX, p.x); maxY = std::max(maxY, p.y);
                }
                const int gx = std::max(1, int(std::ceil((maxX - minX) / targetSpacing)));
                const int gy = std::max(1, int(std::ceil((maxY - minY) / targetSpacing)));
                const int baseV = int(outVerts.size());
                for (int j = 0; j <= gy; ++j) {
                    for (int i = 0; i <= gx; ++i) {
                        outVerts.push_back({minX + (maxX - minX) * double(i) / gx,
                                            minY + (maxY - minY) * double(j) / gy});
                    }
                }
                const int cId = nextCompId++;
                for (int j = 0; j < gy; ++j) {
                    for (int i = 0; i < gx; ++i) {
                        const int a = baseV + j * (gx + 1) + i;
                        const int b = a + 1;
                        const int c = a + gx + 1;
                        const int d = c + 1;
                        outTris.insert(outTris.end(), {a, b, d, a, d, c});
                        outTriComps.push_back(cId);
                        outTriComps.push_back(cId);
                    }
                }
                continue;
            }

            // Deduplicate identical bridge vertices inside this component
            std::vector<Vec2> compVerts;
            std::vector<int> remap(mergedPoly.size(), -1);
            for (size_t i = 0; i < mergedPoly.size(); ++i) {
                int found = -1;
                for (size_t j = 0; j < compVerts.size(); ++j) {
                    if (std::abs(compVerts[j].x - mergedPoly[i].x) < 1e-5 &&
                        std::abs(compVerts[j].y - mergedPoly[i].y) < 1e-5) {
                        found = int(j);
                        break;
                    }
                }
                if (found < 0) {
                    found = int(compVerts.size());
                    compVerts.push_back(mergedPoly[i]);
                }
                remap[i] = found;
            }

            // Normalize winding & filter zero-area tris
            struct LocalTri { int v[3]; };
            std::vector<LocalTri> cTris;
            cTris.reserve(localTris.size() / 3 + 64);
            for (size_t t = 0; t + 2 < localTris.size(); t += 3) {
                int v0 = remap[localTris[t]];
                int v1 = remap[localTris[t + 1]];
                int v2 = remap[localTris[t + 2]];
                if (v0 == v1 || v1 == v2 || v2 == v0) continue;
                double area = cross2(compVerts[v0], compVerts[v1], compVerts[v2]);
                if (std::abs(area) < 1e-5) continue;
                if (area < 0.0) std::swap(v1, v2);
                cTris.push_back({v0, v1, v2});
            }
            if (cTris.empty()) continue;

            // Mark true boundary edges (constrained edges that must never be flipped)
            auto edgeKey = [](int a, int b) -> uint64_t {
                const int lo = std::min(a, b);
                const int hi = std::max(a, b);
                return (uint64_t(uint32_t(lo)) << 32) | uint32_t(hi);
            };
            std::unordered_map<uint64_t, bool> isConstrained;
            for (const auto &loopPts : compBoundaries) {
                std::vector<int> bVerts;
                bVerts.reserve(loopPts.size());
                for (const Vec2 &p : loopPts) {
                    int found = -1;
                    for (size_t j = 0; j < compVerts.size(); ++j) {
                        if (std::abs(compVerts[j].x - p.x) < 1e-4 &&
                            std::abs(compVerts[j].y - p.y) < 1e-4) {
                            found = int(j);
                            break;
                        }
                    }
                    bVerts.push_back(found);
                }
                for (size_t i = 0; i < bVerts.size(); ++i) {
                    const int a = bVerts[i];
                    const int b = bVerts[(i + 1) % bVerts.size()];
                    if (a >= 0 && b >= 0 && a != b) {
                        isConstrained[edgeKey(a, b)] = true;
                    }
                }
            }

            // Generate staggered interior Steiner points inside component silhouette
            double minX = 1e18, minY = 1e18, maxX = -1e18, maxY = -1e18;
            for (const Vec2 &p : outers[oi].pts) {
                minX = std::min(minX, p.x); minY = std::min(minY, p.y);
                maxX = std::max(maxX, p.x); maxY = std::max(maxY, p.y);
            }
            const double minBndDistSq = (0.42 * targetSpacing) * (0.42 * targetSpacing);
            const double stepY = targetSpacing * 0.8660254;
            int rowIdx = 0;
            for (double y = minY + stepY * 0.5; y < maxY - 0.1; y += stepY, ++rowIdx) {
                const double xOff = (rowIdx & 1) ? (targetSpacing * 0.5) : 0.0;
                for (double x = minX + targetSpacing * 0.5 + xOff; x < maxX - 0.1; x += targetSpacing) {
                    if (x < 0.0 || y < 0.0 || x >= mw || y >= mh) continue;
                    const Vec2 pt{x, y};
                    if (!pointInPoly(pt, outers[oi].pts)) continue;
                    bool inHole = false;
                    for (int hi : compHoles) {
                        if (pointInPoly(pt, holes[hi].pts)) { inHole = true; break; }
                    }
                    if (inHole) continue;
                    bool tooClose = false;
                    for (const auto &bnd : compBoundaries) {
                        for (size_t k = 0; k < bnd.size(); ++k) {
                            if (distPtSegSq(pt, bnd[k], bnd[(k + 1) % bnd.size()]) < minBndDistSq) {
                                tooClose = true;
                                break;
                            }
                        }
                        if (tooClose) break;
                    }
                    if (tooClose) continue;

                    // Locate containing triangle strictly inside
                    for (int ti = 0; ti < int(cTris.size()); ++ti) {
                        const int a = cTris[ti].v[0], b = cTris[ti].v[1], c = cTris[ti].v[2];
                        if (cross2(compVerts[a], compVerts[b], pt) > 1e-4 &&
                            cross2(compVerts[b], compVerts[c], pt) > 1e-4 &&
                            cross2(compVerts[c], compVerts[a], pt) > 1e-4) {
                            const int pIdx = int(compVerts.size());
                            compVerts.push_back(pt);
                            cTris[ti] = {a, b, pIdx};
                            cTris.push_back({b, c, pIdx});
                            cTris.push_back({c, a, pIdx});
                            break;
                        }
                    }
                }
            }

            // Constrained Delaunay edge flips on non-boundary interior edges
            for (int sweep = 0; sweep < 6; ++sweep) {
                bool anyFlipped = false;
                struct EdgeTri { int t0 = -1, opp0 = -1, t1 = -1, opp1 = -1; };
                std::unordered_map<uint64_t, EdgeTri> edgeAdj;
                edgeAdj.reserve(cTris.size() * 2);
                for (int ti = 0; ti < int(cTris.size()); ++ti) {
                    const LocalTri &tr = cTris[ti];
                    for (int e = 0; e < 3; ++e) {
                        const int u = tr.v[e];
                        const int w = tr.v[(e + 1) % 3];
                        const int opp = tr.v[(e + 2) % 3];
                        const uint64_t k = edgeKey(u, w);
                        auto &et = edgeAdj[k];
                        if (et.t0 < 0) { et.t0 = ti; et.opp0 = opp; }
                        else if (et.t1 < 0) { et.t1 = ti; et.opp1 = opp; }
                    }
                }
                for (const auto &kv : edgeAdj) {
                    if (isConstrained.count(kv.first)) continue;
                    const EdgeTri &et = kv.second;
                    if (et.t0 < 0 || et.t1 < 0) continue;
                    const int u = int(kv.first >> 32);
                    const int w = int(kv.first & 0xFFFFFFFFULL);
                    // Order (p, q) matching triangle t0 CCW orientation around edge
                    const LocalTri &tr0 = cTris[et.t0];
                    int p = u, q = w;
                    for (int e = 0; e < 3; ++e) {
                        if (tr0.v[(e + 2) % 3] == et.opp0) {
                            p = tr0.v[e];
                            q = tr0.v[(e + 1) % 3];
                            break;
                        }
                    }
                    const int r = et.opp0;
                    const int s = et.opp1;
                    if (r == s) continue;
                    // Quad (p, s, q, r) must be strictly convex in CCW order
                    if (cross2(compVerts[r], compVerts[p], compVerts[s]) <= 1e-6 ||
                        cross2(compVerts[p], compVerts[s], compVerts[q]) <= 1e-6 ||
                        cross2(compVerts[s], compVerts[q], compVerts[r]) <= 1e-6 ||
                        cross2(compVerts[q], compVerts[r], compVerts[p]) <= 1e-6) {
                        continue;
                    }
                    if (inCircleCCW(compVerts[p], compVerts[q], compVerts[r], compVerts[s])) {
                        cTris[et.t0] = {r, p, s};
                        cTris[et.t1] = {s, q, r};
                        anyFlipped = true;
                        break; // rebuild adjacency cleanly next pass/sweep or continue safely
                    }
                }
                if (!anyFlipped) break;
            }

            const int baseV = int(outVerts.size());
            outVerts.insert(outVerts.end(), compVerts.begin(), compVerts.end());
            const int cId = nextCompId++;
            for (const LocalTri &tr : cTris) {
                outTris.push_back(baseV + tr.v[0]);
                outTris.push_back(baseV + tr.v[1]);
                outTris.push_back(baseV + tr.v[2]);
                outTriComps.push_back(cId);
            }
        }

        return !outVerts.empty() && !outTris.empty();
    }

    void buildFallbackGrid(const QRect &srcBounds, int density)
    {
        const int subdiv = (density == 0) ? 4 : (density == 1 ? 7 : 10);
        m_restVerts.reserve(size_t(subdiv + 1) * (subdiv + 1) * 2);
        for (int j = 0; j <= subdiv; ++j) {
            const float y = float(srcBounds.y() + srcBounds.height() * (double(j) / subdiv));
            for (int i = 0; i <= subdiv; ++i) {
                const float x = float(srcBounds.x() + srcBounds.width() * (double(i) / subdiv));
                m_restVerts.push_back(x);
                m_restVerts.push_back(y);
            }
        }
        for (int j = 0; j < subdiv; ++j) {
            for (int i = 0; i < subdiv; ++i) {
                const int a = j * (subdiv + 1) + i;
                const int b = a + 1;
                const int c = a + subdiv + 1;
                const int d = c + 1;
                m_tris.push_back({{a, b, d}, 0});
                m_tris.push_back({{a, d, c}, 0});
            }
        }
        m_deformedVerts = m_restVerts;
        m_triOrder.resize(m_tris.size());
        for (int t = 0; t < int(m_tris.size()); ++t) m_triOrder[t] = t;
    }

    void ensureFullPixelCoverage(const uint8_t *bgra, int strideBytes, const QRect &srcBounds, double padDoc)
    {
        if (m_tris.empty() || m_restVerts.empty()) return;
        // Sample sparsely (every ~8 px) to check if any visible pixel fell outside all triangles
        const int step = std::max(1, std::max(srcBounds.width(), srcBounds.height()) / 128);
        int missMinX = INT_MAX, missMinY = INT_MAX, missMaxX = INT_MIN, missMaxY = INT_MIN;
        for (int y = 0; y < srcBounds.height(); y += step) {
            const uint8_t *row = bgra + size_t(y) * strideBytes;
            for (int x = 0; x < srcBounds.width(); x += step) {
                if (row[x * 4 + 3] <= 8) continue;
                const double px = srcBounds.x() + x + 0.5;
                const double py = srcBounds.y() + y + 0.5;
                bool covered = false;
                for (const Tri &tr : m_tris) {
                    const Vec2 a{m_restVerts[tr.v[0] * 2], m_restVerts[tr.v[0] * 2 + 1]};
                    const Vec2 b{m_restVerts[tr.v[1] * 2], m_restVerts[tr.v[1] * 2 + 1]};
                    const Vec2 c{m_restVerts[tr.v[2] * 2], m_restVerts[tr.v[2] * 2 + 1]};
                    const Vec2 p{px, py};
                    const double c1 = cross2(a, b, p);
                    const double c2 = cross2(b, c, p);
                    const double c3 = cross2(c, a, p);
                    const bool neg = (c1 < -1e-4) || (c2 < -1e-4) || (c3 < -1e-4);
                    const bool pos = (c1 > 1e-4) || (c2 > 1e-4) || (c3 > 1e-4);
                    if (!(neg && pos)) {
                        covered = true;
                        break;
                    }
                }
                if (!covered) {
                    missMinX = std::min(missMinX, x);
                    missMinY = std::min(missMinY, y);
                    missMaxX = std::max(missMaxX, x + step);
                    missMaxY = std::max(missMaxY, y + step);
                }
            }
        }
        if (missMaxX >= missMinX) {
            const float x0 = float(srcBounds.x() + missMinX - padDoc);
            const float y0 = float(srcBounds.y() + missMinY - padDoc);
            const float x1 = float(srcBounds.x() + missMaxX + padDoc);
            const float y1 = float(srcBounds.y() + missMaxY + padDoc);
            const int baseV = numVerts();
            int maxComp = 0;
            for (const Tri &tr : m_tris) maxComp = std::max(maxComp, tr.compId + 1);
            m_restVerts.insert(m_restVerts.end(), {x0, y0, x1, y0, x1, y1, x0, y1});
            m_deformedVerts = m_restVerts;
            m_tris.push_back({{baseV, baseV + 1, baseV + 2}, maxComp});
            m_tris.push_back({{baseV, baseV + 2, baseV + 3}, maxComp});
            const int nt = numTris();
            m_triOrder.resize(nt);
            for (int t = 0; t < nt; ++t) m_triOrder[t] = t;
        }
    }

    // ------------------------------------------------------------
    // Component graph, cotangent weights, RCM ordering, Skyline Cholesky
    // ------------------------------------------------------------
    void buildSolverStructure()
    {
        m_components.clear();
        const int nv = numVerts();
        const int nt = numTris();
        if (nv <= 0 || nt <= 0) return;

        // Discover connected components via triangle adjacency (exact graph components)
        int maxCompId = 0;
        for (const Tri &tr : m_tris) maxCompId = std::max(maxCompId, tr.compId);
        std::vector<int> vertComp(nv, -1);
        for (const Tri &tr : m_tris) {
            for (int k = 0; k < 3; ++k) vertComp[tr.v[k]] = tr.compId;
        }

        m_components.resize(maxCompId + 1);
        for (int c = 0; c <= maxCompId; ++c) {
            m_components[c].compId = c;
        }
        for (int v = 0; v < nv; ++v) {
            const int c = vertComp[v];
            if (c < 0) continue;
            Component &comp = m_components[c];
            comp.globalToLocal[v] = int(comp.globalVerts.size());
            comp.globalVerts.push_back(v);
        }

        // Accumulate cotangent edge weights per component
        std::vector<std::unordered_map<uint64_t, double>> compEdgeW(maxCompId + 1);
        for (const Tri &tr : m_tris) {
            const int c = tr.compId;
            auto &ewMap = compEdgeW[c];
            for (int e = 0; e < 3; ++e) {
                const int i = tr.v[e];
                const int j = tr.v[(e + 1) % 3];
                const int k = tr.v[(e + 2) % 3];
                const double ux = m_restVerts[i * 2] - m_restVerts[k * 2];
                const double uy = m_restVerts[i * 2 + 1] - m_restVerts[k * 2 + 1];
                const double vx = m_restVerts[j * 2] - m_restVerts[k * 2];
                const double vy = m_restVerts[j * 2 + 1] - m_restVerts[k * 2 + 1];
                const double dot = ux * vx + uy * vy;
                const double cr = std::abs(ux * vy - uy * vx);
                const double cot = (cr > 1e-6) ? (dot / cr) : 0.5;
                const double w = std::max(0.1, 0.5 * cot);
                const int li = m_components[c].globalToLocal[i];
                const int lj = m_components[c].globalToLocal[j];
                const int lo = std::min(li, lj);
                const int hi = std::max(li, lj);
                const uint64_t key = (uint64_t(uint32_t(lo)) << 32) | uint32_t(hi);
                ewMap[key] += w;
            }
        }

        for (int c = 0; c <= maxCompId; ++c) {
            Component &comp = m_components[c];
            const int n = int(comp.globalVerts.size());
            comp.adj.resize(n);
            for (const auto &kv : compEdgeW[c]) {
                const int u = int(kv.first >> 32);
                const int v = int(kv.first & 0xFFFFFFFFULL);
                const double w = kv.second;
                comp.adj[u].push_back({v, w});
                comp.adj[v].push_back({u, w});
            }
            computeRcmOrdering(comp);
        }
    }

    static void computeRcmOrdering(Component &comp)
    {
        const int n = int(comp.adj.size());
        comp.perm.assign(n, 0);
        comp.invPerm.assign(n, 0);
        if (n <= 1) return;

        std::vector<uint8_t> visited(n, 0);
        std::vector<int> order;
        order.reserve(n);

        for (int start = 0; start < n; ++start) {
            if (visited[start]) continue;
            // Pick lowest-degree unvisited node in this subgraph
            int minDegVert = start;
            size_t minDeg = comp.adj[start].size();
            for (int v = start + 1; v < n; ++v) {
                if (!visited[v] && comp.adj[v].size() < minDeg) {
                    minDeg = comp.adj[v].size();
                    minDegVert = v;
                }
            }
            std::queue<int> q;
            visited[minDegVert] = 1;
            q.push(minDegVert);
            std::vector<int> subOrder;
            while (!q.empty()) {
                const int u = q.front();
                q.pop();
                subOrder.push_back(u);
                std::vector<int> nbrs;
                nbrs.reserve(comp.adj[u].size());
                for (const EdgeWeight &ew : comp.adj[u]) {
                    if (!visited[ew.to]) nbrs.push_back(ew.to);
                }
                std::sort(nbrs.begin(), nbrs.end(), [&](int a, int b) {
                    return comp.adj[a].size() < comp.adj[b].size();
                });
                for (int nb : nbrs) {
                    if (!visited[nb]) {
                        visited[nb] = 1;
                        q.push(nb);
                    }
                }
            }
            std::reverse(subOrder.begin(), subOrder.end());
            order.insert(order.end(), subOrder.begin(), subOrder.end());
        }

        for (int i = 0; i < n; ++i) {
            comp.invPerm[i] = order[i];
            comp.perm[order[i]] = i;
        }
    }

    BoundPin bindPin(const Pin &pin) const
    {
        BoundPin bp;
        const Vec2 p{pin.restX, pin.restY};
        // 1. Check strict/inclusive triangle hit
        for (int ti = 0; ti < int(m_tris.size()); ++ti) {
            const Tri &tr = m_tris[ti];
            const Vec2 a{m_restVerts[tr.v[0] * 2], m_restVerts[tr.v[0] * 2 + 1]};
            const Vec2 b{m_restVerts[tr.v[1] * 2], m_restVerts[tr.v[1] * 2 + 1]};
            const Vec2 c{m_restVerts[tr.v[2] * 2], m_restVerts[tr.v[2] * 2 + 1]};
            const double area = cross2(a, b, c);
            if (std::abs(area) < 1e-6) continue;
            const double b0 = cross2(b, c, p) / area;
            const double b1 = cross2(c, a, p) / area;
            const double b2 = cross2(a, b, p) / area;
            if (b0 >= -1e-4 && b1 >= -1e-4 && b2 >= -1e-4) {
                bp.triIdx = ti;
                bp.compId = tr.compId;
                bp.v[0] = tr.v[0]; bp.v[1] = tr.v[1]; bp.v[2] = tr.v[2];
                const double sum = std::max(1e-9, std::max(0.0, b0) + std::max(0.0, b1) + std::max(0.0, b2));
                bp.b[0] = std::max(0.0, b0) / sum;
                bp.b[1] = std::max(0.0, b1) / sum;
                bp.b[2] = std::max(0.0, b2) / sum;
                return bp;
            }
        }
        // 2. Nearest vertex fallback (clamped to closest triangle containing that vertex)
        int bestVert = 0;
        double bestD2 = 1e18;
        for (int v = 0; v < numVerts(); ++v) {
            const double dx = m_restVerts[v * 2] - pin.restX;
            const double dy = m_restVerts[v * 2 + 1] - pin.restY;
            const double d2 = dx * dx + dy * dy;
            if (d2 < bestD2) {
                bestD2 = d2;
                bestVert = v;
            }
        }
        for (int ti = 0; ti < int(m_tris.size()); ++ti) {
            const Tri &tr = m_tris[ti];
            for (int k = 0; k < 3; ++k) {
                if (tr.v[k] == bestVert) {
                    bp.triIdx = ti;
                    bp.compId = tr.compId;
                    bp.v[0] = tr.v[0]; bp.v[1] = tr.v[1]; bp.v[2] = tr.v[2];
                    bp.b[0] = (k == 0) ? 1.0 : 0.0;
                    bp.b[1] = (k == 1) ? 1.0 : 0.0;
                    bp.b[2] = (k == 2) ? 1.0 : 0.0;
                    return bp;
                }
            }
        }
        return bp;
    }

    bool isSameStructure(const std::vector<Pin> &pins, const std::vector<BoundPin> &bindings) const
    {
        if (pins.size() != m_cachedPinSig.size() || bindings.size() != m_cachedBindings.size()) {
            return false;
        }
        for (size_t i = 0; i < pins.size(); ++i) {
            if (pins[i].restX != m_cachedPinSig[i].restX ||
                pins[i].restY != m_cachedPinSig[i].restY ||
                pins[i].rotLocked != m_cachedPinSig[i].rotLocked) {
                return false;
            }
        }
        return true;
    }

    void updatePinSignature(const std::vector<Pin> &pins)
    {
        m_cachedPinSig.resize(pins.size());
        for (size_t i = 0; i < pins.size(); ++i) {
            m_cachedPinSig[i] = {pins[i].restX, pins[i].restY, pins[i].rotLocked};
        }
    }

    void refactorComponents(const std::vector<Pin> &pins, const std::vector<BoundPin> &bindings)
    {
        for (Component &comp : m_components) {
            comp.compPinIndices.clear();
            comp.factorValid = false;
        }
        for (int pi = 0; pi < int(pins.size()); ++pi) {
            const int cid = bindings[pi].compId;
            if (cid >= 0 && cid < int(m_components.size())) {
                m_components[cid].compPinIndices.push_back(pi);
            }
        }
        for (Component &comp : m_components) {
            if (comp.compPinIndices.size() >= 2 && !comp.globalVerts.empty()) {
                factorComponentSkyline(comp, pins, bindings);
            }
        }
    }

    static constexpr double PIN_POS_WEIGHT = 120.0;
    static constexpr double PIN_ROT_WEIGHT = 80.0;

    void factorComponentSkyline(Component &comp, const std::vector<Pin> &pins,
                                const std::vector<BoundPin> &bindings)
    {
        const int n = int(comp.globalVerts.size());
        comp.colStart.resize(n);
        for (int i = 0; i < n; ++i) comp.colStart[i] = i;

        for (int u = 0; u < n; ++u) {
            const int oi = comp.perm[u];
            for (const EdgeWeight &ew : comp.adj[u]) {
                const int oj = comp.perm[ew.to];
                if (oj < oi) {
                    comp.colStart[oi] = std::min(comp.colStart[oi], oj);
                }
            }
        }
        // Any rotated or barycentric pin only connects vertices within one triangle,
        // which are already neighbors in comp.adj!
        comp.rowOffset.resize(n + 1);
        comp.rowOffset[0] = 0;
        for (int i = 0; i < n; ++i) {
            comp.rowOffset[i + 1] = comp.rowOffset[i] + size_t(i - comp.colStart[i] + 1);
        }
        comp.skylData.assign(comp.rowOffset[n], 0.0);

        auto entry = [&](int oi, int oj) -> double & {
            // Assumes oi >= oj >= comp.colStart[oi]
            return comp.skylData[comp.rowOffset[oi] + size_t(oj - comp.colStart[oi])];
        };

        // 1. Graph Laplacian L = D - W
        for (int u = 0; u < n; ++u) {
            const int oi = comp.perm[u];
            double diagSum = 1e-6;
            for (const EdgeWeight &ew : comp.adj[u]) {
                const int oj = comp.perm[ew.to];
                diagSum += ew.w;
                if (oj < oi) {
                    entry(oi, oj) -= ew.w;
                }
            }
            entry(oi, oi) += diagSum;
        }

        // 2. Pin constraints (barycentric position + optional rotated triangle frame)
        for (int pi : comp.compPinIndices) {
            const BoundPin &bp = bindings[pi];
            int lo[3];
            for (int k = 0; k < 3; ++k) {
                lo[k] = comp.perm[comp.globalToLocal[bp.v[k]]];
            }
            for (int a = 0; a < 3; ++a) {
                for (int b = 0; b < 3; ++b) {
                    const double contrib = PIN_POS_WEIGHT * bp.b[a] * bp.b[b];
                    if (lo[a] >= lo[b]) {
                        entry(lo[a], lo[b]) += contrib;
                    }
                }
                if (pins[pi].rotLocked) {
                    entry(lo[a], lo[a]) += PIN_ROT_WEIGHT;
                }
            }
        }

        // 3. In-place Skyline Cholesky factorization A = L * L^T
        comp.diagInv.resize(n);
        for (int i = 0; i < n; ++i) {
            const int csI = comp.colStart[i];
            for (int j = csI; j < i; ++j) {
                double sum = entry(i, j);
                const int kStart = std::max(csI, comp.colStart[j]);
                for (int k = kStart; k < j; ++k) {
                    sum -= entry(i, k) * entry(j, k);
                }
                entry(i, j) = sum * comp.diagInv[j];
            }
            double diag = entry(i, i);
            for (int k = csI; k < i; ++k) {
                const double lik = entry(i, k);
                diag -= lik * lik;
            }
            if (diag < 1e-10) diag = 1e-10;
            const double d = std::sqrt(diag);
            entry(i, i) = d;
            comp.diagInv[i] = 1.0 / d;
        }
        comp.factorValid = true;
    }

    static void skylineSolveInPlace(const Component &comp, std::vector<double> &x)
    {
        const int n = int(comp.globalVerts.size());
        // Forward substitution: L * y = b
        for (int i = 0; i < n; ++i) {
            double sum = x[i];
            const int cs = comp.colStart[i];
            const double *row = comp.skylData.data() + comp.rowOffset[i];
            for (int j = cs; j < i; ++j) {
                sum -= row[j - cs] * x[j];
            }
            x[i] = sum * comp.diagInv[i];
        }
        // Backward substitution: L^T * z = y
        for (int i = n - 1; i >= 0; --i) {
            const double zi = x[i] * comp.diagInv[i];
            x[i] = zi;
            const int cs = comp.colStart[i];
            const double *row = comp.skylData.data() + comp.rowOffset[i];
            for (int j = cs; j < i; ++j) {
                x[j] -= row[j - cs] * zi;
            }
        }
    }

    void solveComponent(Component &comp, const std::vector<Pin> &pins,
                        const std::vector<BoundPin> &bindings, int iterations)
    {
        const int n = int(comp.globalVerts.size());
        if (n <= 0) return;

        // 0 pins: keep rest pose
        if (comp.compPinIndices.empty()) {
            for (int gv : comp.globalVerts) {
                m_deformedVerts[gv * 2] = m_restVerts[gv * 2];
                m_deformedVerts[gv * 2 + 1] = m_restVerts[gv * 2 + 1];
            }
            return;
        }

        // 1 pin: exact closed-form rigid transform (translation + optional rotation around pin)
        if (comp.compPinIndices.size() == 1) {
            const Pin &p = pins[comp.compPinIndices[0]];
            const double ang = p.rotLocked ? double(p.rotRad) : 0.0;
            const double c = std::cos(ang);
            const double s = std::sin(ang);
            for (int gv : comp.globalVerts) {
                const double dx = m_restVerts[gv * 2] - p.restX;
                const double dy = m_restVerts[gv * 2 + 1] - p.restY;
                m_deformedVerts[gv * 2] = float(p.curX + (dx * c - dy * s));
                m_deformedVerts[gv * 2 + 1] = float(p.curY + (dx * s + dy * c));
            }
            return;
        }

        if (!comp.factorValid) return;

        std::vector<double> rotC(n, 1.0), rotS(n, 0.0);
        std::vector<double> rhsX(n, 0.0), rhsY(n, 0.0);

        for (int iter = 0; iter < iterations; ++iter) {
            // Local step: closed-form proper 2D rotation per vertex
            for (int u = 0; u < n; ++u) {
                const int gu = comp.globalVerts[u];
                const double ux = m_restVerts[gu * 2];
                const double uy = m_restVerts[gu * 2 + 1];
                const double px = m_deformedVerts[gu * 2];
                const double py = m_deformedVerts[gu * 2 + 1];
                double cSum = 0.0, sSum = 0.0;
                for (const EdgeWeight &ew : comp.adj[u]) {
                    const int gv = comp.globalVerts[ew.to];
                    const double ex = ux - m_restVerts[gv * 2];
                    const double ey = uy - m_restVerts[gv * 2 + 1];
                    const double exP = px - m_deformedVerts[gv * 2];
                    const double eyP = py - m_deformedVerts[gv * 2 + 1];
                    cSum += ew.w * (ex * exP + ey * eyP);
                    sSum += ew.w * (ex * eyP - ey * exP);
                }
                const double norm = std::hypot(cSum, sSum);
                if (norm > 1e-9) {
                    rotC[u] = cSum / norm;
                    rotS[u] = sSum / norm;
                } else {
                    rotC[u] = 1.0;
                    rotS[u] = 0.0;
                }
            }

            // Global step: assemble RHS in ordered indices
            std::fill(rhsX.begin(), rhsX.end(), 0.0);
            std::fill(rhsY.begin(), rhsY.end(), 0.0);
            for (int u = 0; u < n; ++u) {
                const int oi = comp.perm[u];
                const int gu = comp.globalVerts[u];
                const double ux = m_restVerts[gu * 2];
                const double uy = m_restVerts[gu * 2 + 1];
                double bx = 0.0, by = 0.0;
                for (const EdgeWeight &ew : comp.adj[u]) {
                    const int v = ew.to;
                    const int gv = comp.globalVerts[v];
                    const double ex = ux - m_restVerts[gv * 2];
                    const double ey = uy - m_restVerts[gv * 2 + 1];
                    const double avgC = 0.5 * (rotC[u] + rotC[v]);
                    const double avgS = 0.5 * (rotS[u] + rotS[v]);
                    bx += ew.w * (avgC * ex - avgS * ey);
                    by += ew.w * (avgS * ex + avgC * ey);
                }
                rhsX[oi] = bx;
                rhsY[oi] = by;
            }

            for (int pi : comp.compPinIndices) {
                const Pin &p = pins[pi];
                const BoundPin &bp = bindings[pi];
                const double c = p.rotLocked ? std::cos(double(p.rotRad)) : 1.0;
                const double s = p.rotLocked ? std::sin(double(p.rotRad)) : 0.0;
                for (int k = 0; k < 3; ++k) {
                    const int gv = bp.v[k];
                    const int oi = comp.perm[comp.globalToLocal[gv]];
                    rhsX[oi] += PIN_POS_WEIGHT * bp.b[k] * p.curX;
                    rhsY[oi] += PIN_POS_WEIGHT * bp.b[k] * p.curY;
                    if (p.rotLocked) {
                        const double dx = m_restVerts[gv * 2] - p.restX;
                        const double dy = m_restVerts[gv * 2 + 1] - p.restY;
                        const double tx = p.curX + (dx * c - dy * s);
                        const double ty = p.curY + (dx * s + dy * c);
                        rhsX[oi] += PIN_ROT_WEIGHT * tx;
                        rhsY[oi] += PIN_ROT_WEIGHT * ty;
                    }
                }
            }

            skylineSolveInPlace(comp, rhsX);
            skylineSolveInPlace(comp, rhsY);

            for (int oi = 0; oi < n; ++oi) {
                const int gv = comp.globalVerts[comp.invPerm[oi]];
                m_deformedVerts[gv * 2] = float(rhsX[oi]);
                m_deformedVerts[gv * 2 + 1] = float(rhsY[oi]);
            }
        }
    }

    void solveComponentDepth(const Component &comp, const std::vector<Pin> &pins,
                             const std::vector<BoundPin> &bindings,
                             std::vector<float> &outVertDepth) const
    {
        const int n = int(comp.globalVerts.size());
        if (n <= 0 || comp.compPinIndices.empty()) return;
        if (comp.compPinIndices.size() == 1) {
            const float d = float(pins[comp.compPinIndices[0]].depth);
            for (int gv : comp.globalVerts) outVertDepth[gv] = d;
            return;
        }
        if (!comp.factorValid) return;
        std::vector<double> rhsZ(n, 0.0);
        for (int pi : comp.compPinIndices) {
            const Pin &p = pins[pi];
            const BoundPin &bp = bindings[pi];
            const double d = double(p.depth);
            for (int k = 0; k < 3; ++k) {
                const int gv = bp.v[k];
                const int oi = comp.perm[comp.globalToLocal.at(gv)];
                rhsZ[oi] += PIN_POS_WEIGHT * bp.b[k] * d;
                if (p.rotLocked) {
                    rhsZ[oi] += PIN_ROT_WEIGHT * d;
                }
            }
        }
        skylineSolveInPlace(comp, rhsZ);
        for (int oi = 0; oi < n; ++oi) {
            const int gv = comp.globalVerts[comp.invPerm[oi]];
            outVertDepth[gv] = float(rhsZ[oi]);
        }
    }
};

#endif // PUPPET_WARP_ENGINE_H
