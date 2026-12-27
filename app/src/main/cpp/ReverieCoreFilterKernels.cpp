/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

/* ============================================================
 * ReverieCoreFilterKernels.cpp - 滤镜像素内核实现 (纯 QImage 像素操作,
 * 与 KisPaintDevice/文档状态解耦，供预览与调整图层共用)
 * ============================================================ */
#include "ReverieCoreFilterKernels.h"
#include <QColor>
#include <QThread>
#include <QVector>
#include <algorithm>
#include <cmath>
#include <future>
#include <vector>

// Keep pixel kernels independent of the Android engine and the Krita document graph.
template <typename F>
static inline void filterParallelFor(int start, int end, F &&func) {
    const int numThreads = std::max(1, std::min(int(QThread::idealThreadCount()), 8));
    if (numThreads <= 1 || (end - start) < 64) {
        func(start, end);
        return;
    }
    std::vector<std::future<void>> futures;
    futures.reserve(numThreads);
    const int chunkSize = (end - start + numThreads - 1) / numThreads;
    for (int t = 0; t < numThreads; ++t) {
        int s = start + t * chunkSize;
        int e = qMin(end, s + chunkSize);
        if (s < e) {
            futures.push_back(std::async(std::launch::async, [s, e, &func]() {
                func(s, e);
            }));
        }
    }
    for (auto &f : futures) {
        f.get();
    }
}

static inline void boxBlurH(const quint32 *src, quint32 *dst, int w, int h, int r) {
    filterParallelFor(0, h, [&](int startY, int endY) {
        const float invCount = 1.0f / float(2 * r + 1);
        for (int y = startY; y < endY; ++y) {
            const quint32 *srcRow = src + y * w;
            quint32 *dstRow = dst + y * w;
            int sumA = 0, sumRA = 0, sumGA = 0, sumBA = 0;
            for (int i = -r; i <= r; ++i) {
                int ix = qBound(0, i, w - 1);
                quint32 c = srcRow[ix];
                int a = (c >> 24) & 0xFF;
                int red = (c >> 16) & 0xFF;
                int green = (c >> 8) & 0xFF;
                int blue = c & 0xFF;
                sumA += a;
                sumRA += red * a;
                sumGA += green * a;
                sumBA += blue * a;
            }
            for (int x = 0; x < w; ++x) {
                if (sumA > 0) {
                    int finalA = int(sumA * invCount);
                    int finalR = qBound(0, sumRA / sumA, 255);
                    int finalG = qBound(0, sumGA / sumA, 255);
                    int finalB = qBound(0, sumBA / sumA, 255);
                    dstRow[x] = (quint32(finalA) << 24) |
                                (quint32(finalR) << 16) |
                                (quint32(finalG) << 8) |
                                quint32(finalB);
                } else {
                    dstRow[x] = 0;
                }
                int nextX = qBound(0, x + r + 1, w - 1);
                int prevX = qBound(0, x - r, w - 1);
                quint32 cNext = srcRow[nextX];
                quint32 cPrev = srcRow[prevX];
                int an = (cNext >> 24) & 0xFF, ap = (cPrev >> 24) & 0xFF;
                int rn = (cNext >> 16) & 0xFF, rp = (cPrev >> 16) & 0xFF;
                int gn = (cNext >> 8) & 0xFF, gp = (cPrev >> 8) & 0xFF;
                int bn = cNext & 0xFF, bp = cPrev & 0xFF;
                sumA += an - ap;
                sumRA += rn * an - rp * ap;
                sumGA += gn * an - gp * ap;
                sumBA += bn * an - bp * ap;
            }
        }
    });
}

static inline void boxBlurV(const quint32 *src, quint32 *dst, int w, int h, int r) {
    filterParallelFor(0, w, [&](int startX, int endX) {
        const float invCount = 1.0f / float(2 * r + 1);
        for (int x = startX; x < endX; ++x) {
            int sumA = 0, sumRA = 0, sumGA = 0, sumBA = 0;
            for (int i = -r; i <= r; ++i) {
                int iy = qBound(0, i, h - 1);
                quint32 c = src[iy * w + x];
                int a = (c >> 24) & 0xFF;
                int red = (c >> 16) & 0xFF;
                int green = (c >> 8) & 0xFF;
                int blue = c & 0xFF;
                sumA += a;
                sumRA += red * a;
                sumGA += green * a;
                sumBA += blue * a;
            }
            for (int y = 0; y < h; ++y) {
                if (sumA > 0) {
                    int finalA = int(sumA * invCount);
                    int finalR = qBound(0, sumRA / sumA, 255);
                    int finalG = qBound(0, sumGA / sumA, 255);
                    int finalB = qBound(0, sumBA / sumA, 255);
                    dst[y * w + x] = (quint32(finalA) << 24) |
                                     (quint32(finalR) << 16) |
                                     (quint32(finalG) << 8) |
                                     quint32(finalB);
                } else {
                    dst[y * w + x] = 0;
                }
                int nextY = qBound(0, y + r + 1, h - 1);
                int prevY = qBound(0, y - r, h - 1);
                quint32 cNext = src[nextY * w + x];
                quint32 cPrev = src[prevY * w + x];
                int an = (cNext >> 24) & 0xFF, ap = (cPrev >> 24) & 0xFF;
                int rn = (cNext >> 16) & 0xFF, rp = (cPrev >> 16) & 0xFF;
                int gn = (cNext >> 8) & 0xFF, gp = (cPrev >> 8) & 0xFF;
                int bn = cNext & 0xFF, bp = cPrev & 0xFF;
                sumA += an - ap;
                sumRA += rn * an - rp * ap;
                sumGA += gn * an - gp * ap;
                sumBA += bn * an - bp * ap;
            }
        }
    });
}

void reverieApplyScalarKernel(QImage &img, int filterType, double p1, double p2, double p3, double p4)
{
    const int w = img.width();
    const int h = img.height();
    if (w <= 0 || h <= 0) return;
    img.bits();
    switch (filterType) {
    case 0: { // HSV variant: Hue (-180..180), Sat (0..2), Value (0..2), Contrast (0..2)
        const double hShift = p1;
        const double sScale = qMax(0.0, p2);
        const double vScale = qMax(0.0, p3);
        const double cScale = qMax(0.0, p4);

        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                quint8 *line = img.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    quint8 *px = line + x * 4;
                    const int a = px[3];
                    if (a == 0) continue; // Skip transparent
                    // 缓冲区由 readBytes 直接读入, 为非预乘直通 BGRA (p[0]=B, p[1]=G, p[2]=R, p[3]=A)
                    int r = px[2];
                    int g = px[1];
                    int b = px[0];
                    QColor col(r, g, b);
                    float qh = 0.0f, qs = 0.0f, qv = 0.0f;
                    col.getHsvF(&qh, &qs, &qv);
                    if (qh < 0.0f) qh = 0.0f; // 灰色没有色相
                    qh = fmodf(qh + float(hShift) / 360.0f + 1.0f, 1.0f);
                    // HSV 语义保持不变: 饱和度/明度都是乘算, 纯黑乘任何明度仍是黑
                    qs = qBound(0.0f, qs * float(sScale), 1.0f);
                    qv = qBound(0.0f, qv * float(vScale), 1.0f);
                    col.setHsvF(qh, qs, qv);
                    r = col.red(); g = col.green(); b = col.blue();
                    if (cScale != 1.0) {
                        r = qBound(0, int((r - 128) * cScale + 128), 255);
                        g = qBound(0, int((g - 128) * cScale + 128), 255);
                        b = qBound(0, int((b - 128) * cScale + 128), 255);
                    }
                    px[2] = quint8(r);
                    px[1] = quint8(g);
                    px[0] = quint8(b);
                }
            }
        });
        break;
    }
    case 35: { // HSL variant: Hue (-180..180), Sat (0..2), Lightness offset (0..2), Contrast (0..2)
        const double hShift = p1;
        const double sScale = qMax(0.0, p2);
        const double lOffset = qMax(0.0, p3) - 1.0;
        const double cScale = qMax(0.0, p4);

        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                quint8 *line = img.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    quint8 *px = line + x * 4;
                    const int a = px[3];
                    if (a == 0) continue;
                    // 缓冲区由 readBytes 直接读入, 为非预乘直通 BGRA
                    int r = px[2];
                    int g = px[1];
                    int b = px[0];
                    QColor col(r, g, b);
                    float qh = 0.0f, qs = 0.0f, ql = 0.0f;
                    col.getHslF(&qh, &qs, &ql);
                    if (qh < 0.0f) qh = 0.0f;
                    qh = fmodf(qh + float(hShift) / 360.0f + 1.0f, 1.0f);
                    // HSL 语义: 饱和度归零得到同亮度灰; 明度用加法偏移, 黑色可被提亮
                    qs = qBound(0.0f, qs * float(sScale), 1.0f);
                    ql = qBound(0.0f, ql + float(lOffset), 1.0f);
                    col.setHslF(qh, qs, ql);
                    r = col.red(); g = col.green(); b = col.blue();
                    if (cScale != 1.0) {
                        r = qBound(0, int((r - 128) * cScale + 128), 255);
                        g = qBound(0, int((g - 128) * cScale + 128), 255);
                        b = qBound(0, int((b - 128) * cScale + 128), 255);
                    }
                    px[2] = quint8(r);
                    px[1] = quint8(g);
                    px[0] = quint8(b);
                }
            }
        });
        break;
    }
    case 1: { // Color Balance: Cyan-Red (-100..100), Magenta-Green (-100..100), Yellow-Blue (-100..100)
        const int cr = int(p1 * 1.28);
        const int mg = int(p2 * 1.28);
        const int yb = int(p3 * 1.28);
        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                quint8 *line = img.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    quint8 *px = line + x * 4;
                    if (px[3] == 0) continue;
                    px[2] = quint8(qBound(0, px[2] + cr, 255));
                    px[1] = quint8(qBound(0, px[1] + mg, 255));
                    px[0] = quint8(qBound(0, px[0] + yb, 255));
                }
            }
        });
        break;
    }
    case 2: { // Gaussian Blur: radius (1..100) via 3-pass fast sliding-window Box Blur with alpha weighting
        const int rad = qBound(1, int(p1), 100);
        QVector<quint32> buffer(w * h);
        quint32 *imgData = reinterpret_cast<quint32 *>(img.bits());
        quint32 *tmpData = buffer.data();

        int r = qMax(1, int(rad * 0.577)); // equivalent sigma matching
        boxBlurH(imgData, tmpData, w, h, r);
        boxBlurV(tmpData, imgData, w, h, r);
        boxBlurH(imgData, tmpData, w, h, r);
        boxBlurV(tmpData, imgData, w, h, r);
        boxBlurH(imgData, tmpData, w, h, r);
        boxBlurV(tmpData, imgData, w, h, r);
        break;
    }
    case 3: { // Motion Blur: angle (0..360), distance (1..100) with alpha weighting
        const double angleRad = p1 * M_PI / 180.0;
        const int dist = qBound(1, int(p2), 100);
        const double dirX = cos(angleRad);
        const double dirY = sin(angleRad);

        QVector<quint32> buffer(w * h);
        memcpy(buffer.data(), img.constBits(), w * h * 4);
        const quint32 *srcData = buffer.constData();
        quint32 *dstData = reinterpret_cast<quint32 *>(img.bits());

        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                for (int x = 0; x < w; ++x) {
                    int sumA = 0, sumRA = 0, sumGA = 0, sumBA = 0;
                    int count = 0;
                    for (int s = -dist; s <= dist; ++s) {
                        int nx = qBound(0, int(std::lround(x + s * dirX)), w - 1);
                        int ny = qBound(0, int(std::lround(y + s * dirY)), h - 1);
                        quint32 c = srcData[ny * w + nx];
                        int a = (c >> 24) & 0xFF;
                        int r = (c >> 16) & 0xFF;
                        int g = (c >> 8) & 0xFF;
                        int b = c & 0xFF;
                        sumA += a;
                        sumRA += r * a;
                        sumGA += g * a;
                        sumBA += b * a;
                        count++;
                    }
                    if (sumA > 0 && count > 0) {
                        int finalA = sumA / count;
                        int finalR = qBound(0, sumRA / sumA, 255);
                        int finalG = qBound(0, sumGA / sumA, 255);
                        int finalB = qBound(0, sumBA / sumA, 255);
                        dstData[y * w + x] = (quint32(finalA) << 24) |
                                             (quint32(finalR) << 16) |
                                             (quint32(finalG) << 8) |
                                             quint32(finalB);
                    } else {
                        dstData[y * w + x] = 0;
                    }
                }
            }
        });
        break;
    }
    case 4: { // Sharpen: strength (0.1..5.0, matches the UI slider), RGB + alpha unsharp
        const double strength = qBound(0.1, p1, 5.0);
        const QImage tmp = img.copy();
        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                quint8 *dst = img.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    const quint8 *pC = tmp.constScanLine(y) + x * 4;
                    quint8 *px = dst + x * 4;
                    const int curA = pC[3];
                    if (curA == 0) {
                        px[0] = 0; px[1] = 0; px[2] = 0; px[3] = 0;
                        continue;
                    }
                    int sumA = 0, sumR = 0, sumG = 0, sumB = 0;
                    for (int dy = -1; dy <= 1; ++dy) {
                        int ny = qBound(0, y + dy, h - 1);
                        const quint8 *row = tmp.constScanLine(ny);
                        for (int dx = -1; dx <= 1; ++dx) {
                            int nx = qBound(0, x + dx, w - 1);
                            const quint8 *p = row + nx * 4;
                            const int pa = p[3];
                            sumA += pa;
                            if (pa > 0) {
                                sumR += qBound(0, p[2] * 255 / pa, 255) * pa;
                                sumG += qBound(0, p[1] * 255 / pa, 255) * pa;
                                sumB += qBound(0, p[0] * 255 / pa, 255) * pa;
                            }
                        }
                    }
                    const int blurA = sumA / 9;
                    const int curR = qBound(0, pC[2] * 255 / curA, 255);
                    const int curG = qBound(0, pC[1] * 255 / curA, 255);
                    const int curB = qBound(0, pC[0] * 255 / curA, 255);
                    const int blurR = sumA > 0 ? sumR / sumA : curR;
                    const int blurG = sumA > 0 ? sumG / sumA : curG;
                    const int blurB = sumA > 0 ? sumB / sumA : curB;

                    // RGB 与 alpha 同时做 unsharp: 纯黑线稿没有颜色梯度, 只有 alpha 边缘可锐化,
                    // 否则「锐化对线稿完全无效果」(#209)
                    const int nr = qBound(0, int(curR + (curR - blurR) * strength + 0.5), 255);
                    const int ng = qBound(0, int(curG + (curG - blurG) * strength + 0.5), 255);
                    const int nb = qBound(0, int(curB + (curB - blurB) * strength + 0.5), 255);
                    const int na = qBound(0, int(curA + (curA - blurA) * strength + 0.5), 255);
                    if (na == 0) {
                        px[0] = 0; px[1] = 0; px[2] = 0; px[3] = 0;
                        continue;
                    }
                    px[2] = quint8((nr * na + 127) / 255);
                    px[1] = quint8((ng * na + 127) / 255);
                    px[0] = quint8((nb * na + 127) / 255);
                    px[3] = quint8(na);
                }
            }
        });
        break;
    }
    case 5: { // Mosaic / Pixelate: blockSize (2..64)
        const int bs = qBound(2, int(p1), 64);
        for (int by = 0; by < h; by += bs) {
            for (int bx = 0; bx < w; bx += bs) {
                int r = 0, g = 0, b = 0, a = 0, count = 0;
                for (int dy = 0; dy < bs && by + dy < h; ++dy) {
                    for (int dx = 0; dx < bs && bx + dx < w; ++dx) {
                        const quint8 *p = img.constScanLine(by + dy) + (bx + dx) * 4;
                        r += p[2]; g += p[1]; b += p[0]; a += p[3];
                        count++;
                    }
                }
                if (count == 0) continue;
                quint8 ar = r / count, ag = g / count, ab = b / count, aa = a / count;
                for (int dy = 0; dy < bs && by + dy < h; ++dy) {
                    quint8 *line = img.scanLine(by + dy);
                    for (int dx = 0; dx < bs && bx + dx < w; ++dx) {
                        quint8 *px = line + (bx + dx) * 4;
                        px[2] = ar; px[1] = ag; px[0] = ab; px[3] = aa;
                    }
                }
            }
        }
        break;
    }
    case 6: { // Invert / 反相: p1 = amount (0..100)
        const double amt = (p1 > 0.0) ? qBound(0.0, p1 / 100.0, 1.0) : 1.0;
        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                quint8 *line = img.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    quint8 *px = line + x * 4;
                    if (px[3] == 0) continue;
                    int invR = 255 - px[2], invG = 255 - px[1], invB = 255 - px[0];
                    px[2] = quint8(qBound(0, int(px[2] * (1.0 - amt) + invR * amt), 255));
                    px[1] = quint8(qBound(0, int(px[1] * (1.0 - amt) + invG * amt), 255));
                    px[0] = quint8(qBound(0, int(px[0] * (1.0 - amt) + invB * amt), 255));
                }
            }
        });
        break;
    }
    case 7: { // Luminance to Alpha / 提取线稿: p1 = threshold (0..255), p2 = invertLineColor (0 or 1)
        const int thresh = (p1 > 0.0) ? qBound(0, int(p1), 255) : 255;
        const bool whiteLine = (p2 > 0.5);
        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                quint8 *line = img.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    quint8 *px = line + x * 4;
                    int lum = (px[2] * 299 + px[1] * 587 + px[0] * 114) / 1000;
                    int targetAlpha = (lum < thresh) ? ((thresh - lum) * 255) / qMax(1, thresh) : 0;
                    int newAlpha = (targetAlpha * px[3]) / 255;
                    px[3] = quint8(qBound(0, newAlpha, 255));
                    quint8 lineC = whiteLine ? 255 : 0;
                    px[2] = lineC; px[1] = lineC; px[0] = lineC;
                }
            }
        });
        break;
    }
    case 8: { // Find Edges (Anti-Aliased Scharr): p1 = strength (0.5..10), p2 = mode (0: 白底黑线线稿, 1: 黑底彩色边缘, 2: 透明线稿)
        const double strength = (p1 > 0.0) ? qBound(0.5, p1, 10.0) : 2.0;
        const int mode = int(p2 + 0.5);
        QImage tmp = img.copy();
        QImage sm(w, h, img.format());

        // 步骤 1: 预乘 Alpha 并执行水平抗锯齿平滑 [1, 2, 1] / 4
        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                const quint8 *src = tmp.constScanLine(y);
                quint8 *dst = sm.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    int x0 = (x > 0) ? (x - 1) : 0;
                    int x2 = (x < w - 1) ? (x + 1) : (w - 1);
                    const quint8 *p0 = src + x0 * 4;
                    const quint8 *p1 = src + x * 4;
                    const quint8 *p2 = src + x2 * 4;

                    int a0 = p0[3], a1 = p1[3], a2 = p2[3];
                    for (int c = 0; c < 3; ++c) {
                        int v0 = (p0[c] * a0) / 255;
                        int v1 = (p1[c] * a1) / 255;
                        int v2 = (p2[c] * a2) / 255;
                        dst[x * 4 + c] = quint8((v0 + 2 * v1 + v2 + 2) >> 2);
                    }
                    dst[x * 4 + 3] = quint8((a0 + 2 * a1 + a2 + 2) >> 2);
                }
            }
        });

        // 步骤 2: 垂直抗锯齿平滑 [1, 2, 1] / 4 回写 tmp
        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                int y0 = (y > 0) ? (y - 1) : 0;
                int y2 = (y < h - 1) ? (y + 1) : (h - 1);
                const quint8 *r0 = sm.constScanLine(y0);
                const quint8 *r1 = sm.constScanLine(y);
                const quint8 *r2 = sm.constScanLine(y2);
                quint8 *dst = tmp.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    int idx = x * 4;
                    dst[idx]     = quint8((r0[idx]     + 2 * r1[idx]     + r2[idx]     + 2) >> 2);
                    dst[idx + 1] = quint8((r0[idx + 1] + 2 * r1[idx + 1] + r2[idx + 1] + 2) >> 2);
                    dst[idx + 2] = quint8((r0[idx + 2] + 2 * r1[idx + 2] + r2[idx + 2] + 2) >> 2);
                    dst[idx + 3] = quint8((r0[idx + 3] + 2 * r1[idx + 3] + r2[idx + 3] + 2) >> 2);
                }
            }
        });

        // 步骤 3: 各向同性 Scharr 算子与归一化梯度提取 (消除对角线锯齿)
        const int kx[3][3] = {{-3, 0, 3}, {-10, 0, 10}, {-3, 0, 3}};
        const int ky[3][3] = {{-3, -10, -3}, {0, 0, 0}, {3, 10, 3}};
        const double invNormStrength = strength / 16.0;

        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                quint8 *dst = img.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    // 缓冲区字节序为 BGRA (p[0]=B, p[1]=G, p[2]=R, p[3]=A)
                    int gbx = 0, gby = 0, ggx = 0, ggy = 0, grx = 0, gry = 0, gax = 0, gay = 0;
                    for (int dy = -1; dy <= 1; ++dy) {
                        int ny = qBound(0, y + dy, h - 1);
                        const quint8 *row = tmp.constScanLine(ny);
                        for (int dx = -1; dx <= 1; ++dx) {
                            int nx = qBound(0, x + dx, w - 1);
                            const quint8 *p = row + nx * 4;
                            int k_x = kx[dy + 1][dx + 1];
                            int k_y = ky[dy + 1][dx + 1];
                            gbx += p[0] * k_x; gby += p[0] * k_y;
                            ggx += p[1] * k_x; ggy += p[1] * k_y;
                            grx += p[2] * k_x; gry += p[2] * k_y;
                            gax += p[3] * k_x; gay += p[3] * k_y;
                        }
                    }
                    int magB = qBound(0, int(sqrt(gbx * gbx + gby * gby) * invNormStrength + 0.5), 255);
                    int magG = qBound(0, int(sqrt(ggx * ggx + ggy * ggy) * invNormStrength + 0.5), 255);
                    int magR = qBound(0, int(sqrt(grx * grx + gry * gry) * invNormStrength + 0.5), 255);
                    int magA = qBound(0, int(sqrt(gax * gax + gay * gay) * invNormStrength + 0.5), 255);
                    int mag = (magR * 299 + magG * 587 + magB * 114) / 1000;
                    mag = qMax(mag, magA);

                    quint8 *px = dst + x * 4;
                    if (mode == 0) { // 白底黑线 (线稿)
                        int lineVal = qBound(0, 255 - mag, 255);
                        px[0] = quint8(lineVal);
                        px[1] = quint8(lineVal);
                        px[2] = quint8(lineVal);
                        px[3] = 255;
                    } else if (mode == 1) { // 黑底彩色边缘 (轮廓高亮)
                        px[0] = quint8(magB);
                        px[1] = quint8(magG);
                        px[2] = quint8(magR);
                        px[3] = 255;
                    } else { // 透明背景黑线 (提取透明线稿)
                        px[0] = 0;
                        px[1] = 0;
                        px[2] = 0;
                        px[3] = quint8(qBound(0, mag, 255));
                    }
                }
            }
        });
        break;
    }
    case 9: { // Emboss / 浮雕: p1 = depth (0.5..10.0), p2 = angle (0..360), p3 = preserveColor (0 or 1)
        const double depth = (p1 > 0.0) ? qBound(0.5, p1, 10.0) : 2.0;
        const double angleRad = p2 * M_PI / 180.0;
        const bool preserveColor = (p3 > 0.5);

        // Light vector in 3D: (cosA, sinA, 1.0)
        const double lx = cos(angleRad);
        const double ly = sin(angleRad);
        const double lz = 1.0 / qMax(0.2, depth * 0.4);
        const double lLen = sqrt(lx * lx + ly * ly + lz * lz);
        const double nlx = lx / lLen;
        const double nly = ly / lLen;
        const double nlz = lz / lLen;

        QImage tmp = img.copy();
        filterParallelFor(0, h, [&](int startY, int endY) {
            const int kx[3][3] = {{-1, 0, 1}, {-2, 0, 2}, {-1, 0, 1}};
            const int ky[3][3] = {{-1, -2, -1}, {0, 0, 0}, {1, 2, 1}};
            for (int y = startY; y < endY; ++y) {
                quint8 *dst = img.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    double gx = 0.0, gy = 0.0;
                    for (int dy = -1; dy <= 1; ++dy) {
                        int ny = qBound(0, y + dy, h - 1);
                        const quint8 *row = tmp.constScanLine(ny);
                        for (int dx = -1; dx <= 1; ++dx) {
                            int nx = qBound(0, x + dx, w - 1);
                            const quint8 *p = row + nx * 4;
                            double lum = (p[2] * 299 + p[1] * 587 + p[0] * 114) / 1000.0;
                            gx += lum * kx[dy + 1][dx + 1];
                            gy += lum * ky[dy + 1][dx + 1];
                        }
                    }
                    gx /= 8.0;
                    gy /= 8.0;

                    // Surface normal N = (-gx, -gy, 1.0)
                    double nx = -gx;
                    double ny = -gy;
                    double nz = 1.0;
                    double nLen = sqrt(nx * nx + ny * ny + nz * nz);
                    double dot = (nx * nlx + ny * nly + nz * nlz) / nLen;
                    double diffuse = qBound(0.0, (dot + 1.0) * 0.5, 1.0);

                    const quint8 *p0 = tmp.constScanLine(y) + x * 4;
                    quint8 *px = dst + x * 4;
                    if (p0[3] == 0) {
                        px[0] = 0; px[1] = 0; px[2] = 0; px[3] = 0;
                        continue;
                    }
                    if (preserveColor) {
                        double factor = 0.3 + diffuse * 0.9;
                        px[2] = quint8(qBound(0, int(p0[2] * factor), 255));
                        px[1] = quint8(qBound(0, int(p0[1] * factor), 255));
                        px[0] = quint8(qBound(0, int(p0[0] * factor), 255));
                    } else {
                        int grayVal = qBound(0, int(diffuse * 255.0), 255);
                        px[2] = quint8(grayVal);
                        px[1] = quint8(grayVal);
                        px[0] = quint8(grayVal);
                    }
                    px[3] = p0[3];
                }
            }
        });
        break;
    }
    case 10: { // Noise / 杂色
        const int amt = qBound(1, int(p1), 100);
        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                quint8 *line = img.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    quint8 *px = line + x * 4;
                    if (px[3] == 0) continue;
                    int noise = (rand() % (amt * 2 + 1)) - amt;
                    px[2] = quint8(qBound(0, px[2] + noise, 255));
                    px[1] = quint8(qBound(0, px[1] + noise, 255));
                    px[0] = quint8(qBound(0, px[0] + noise, 255));
                }
            }
        });
        break;
    }
    case 11: { // Glitch / 色散错位
        const int offset = qBound(1, int(p1), 40);
        QImage tmp = img.copy();
        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                quint8 *dst = img.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    int rx = qBound(0, x + offset, w - 1);
                    int bx = qBound(0, x - offset, w - 1);
                    const quint8 *pr = tmp.constScanLine(y) + rx * 4;
                    const quint8 *pb = tmp.constScanLine(y) + bx * 4;
                    quint8 *px = dst + x * 4;
                    px[2] = pr[2]; // Red
                    px[0] = pb[0]; // Blue
                }
            }
        });
        break;
    }
    case 12: { // Desaturate / 去色 (灰度化): p1 = amount (0..100)
        const double amt = (p1 > 0.0) ? qBound(0.0, p1 / 100.0, 1.0) : 1.0;
        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                quint8 *line = img.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    quint8 *px = line + x * 4;
                    if (px[3] == 0) continue;
                    int g = (px[2] * 299 + px[1] * 587 + px[0] * 114) / 1000;
                    px[2] = quint8(qBound(0, int(px[2] * (1.0 - amt) + g * amt), 255));
                    px[1] = quint8(qBound(0, int(px[1] * (1.0 - amt) + g * amt), 255));
                    px[0] = quint8(qBound(0, int(px[0] * (1.0 - amt) + g * amt), 255));
                }
            }
        });
        break;
    }
    case 13: { // Curves / 调色曲线: p1=shadow(0..255), p2=midtone(0..255), p3=highlight(0..255), p4=channel(0:RGB, 1:R, 2:G, 3:B)
        const double sVal = qBound(0.0, p1, 255.0);
        const double mVal = qBound(0.0, p2, 255.0);
        const double hVal = qBound(0.0, p3, 255.0);
        const int chan = int(p4);
        quint8 lut[256];
        for (int i = 0; i < 256; ++i) {
            double t = double(i) / 255.0;
            double v;
            if (t <= 0.25) {
                double u = t / 0.25;
                v = (1.0 - u) * 0.0 + u * sVal;
            } else if (t <= 0.5) {
                double u = (t - 0.25) / 0.25;
                v = (1.0 - u) * sVal + u * mVal;
            } else if (t <= 0.75) {
                double u = (t - 0.5) / 0.25;
                v = (1.0 - u) * mVal + u * hVal;
            } else {
                double u = (t - 0.75) / 0.25;
                v = (1.0 - u) * hVal + u * 255.0;
            }
            lut[i] = quint8(qBound(0.0, v, 255.0));
        }
        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                quint8 *line = img.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    quint8 *px = line + x * 4;
                    if (px[3] == 0) continue;
                    if (chan == 0) {
                        px[2] = lut[px[2]];
                        px[1] = lut[px[1]];
                        px[0] = lut[px[0]];
                    } else if (chan == 1) {
                        px[2] = lut[px[2]]; // Red
                    } else if (chan == 2) {
                        px[1] = lut[px[1]]; // Green
                    } else if (chan == 3) {
                        px[0] = lut[px[0]]; // Blue
                    }
                }
            }
        });
        break;
    }
    case 14: { // Levels / 色阶: p1=inBlack(0..254), p2=inWhite(1..255), p3=gamma(0.1..5.0)
        const double inB = qBound(0.0, p1, 254.0);
        const double inW = qBound(inB + 1.0, p2, 255.0);
        const double gamma = qMax(0.05, p3);
        const double invGamma = 1.0 / gamma;
        quint8 lut[256];
        for (int i = 0; i < 256; ++i) {
            double v = qBound(0.0, double(i - inB) / (inW - inB), 1.0);
            lut[i] = quint8(qBound(0.0, pow(v, invGamma) * 255.0, 255.0));
        }
        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                quint8 *line = img.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    quint8 *px = line + x * 4;
                    if (px[3] == 0) continue;
                    px[2] = lut[px[2]];
                    px[1] = lut[px[1]];
                    px[0] = lut[px[0]];
                }
            }
        });
        break;
    }
    case 15: { // Color Temperature & Tint / 色温与色调: p1=temp(-100..100), p2=tint(-100..100)
        const int temp = int(p1);
        const int tint = int(p2);
        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                quint8 *line = img.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    quint8 *px = line + x * 4;
                    if (px[3] == 0) continue;
                    int r = px[2] + temp + tint / 2;
                    int g = px[1] - tint;
                    int b = px[0] - temp + tint / 2;
                    px[2] = quint8(qBound(0, r, 255));
                    px[1] = quint8(qBound(0, g, 255));
                    px[0] = quint8(qBound(0, b, 255));
                }
            }
        });
        break;
    }
    case 16: { // Threshold / 阈值: p1=threshold(1..255)
        const int thresh = qBound(1, int(p1), 255);
        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                quint8 *line = img.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    quint8 *px = line + x * 4;
                    if (px[3] == 0) continue;
                    int lum = (px[2] * 299 + px[1] * 587 + px[0] * 114) / 1000;
                    quint8 val = (lum >= thresh) ? 255 : 0;
                    px[2] = val; px[1] = val; px[0] = val;
                }
            }
        });
        break;
    }
    case 17: { // Posterize / 色调分离: p1=levels(2..32)
        const int levels = qBound(2, int(p1), 32);
        const double step = 255.0 / double(levels - 1);
        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                quint8 *line = img.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    quint8 *px = line + x * 4;
                    if (px[3] == 0) continue;
                    px[2] = quint8(qBound(0, int(std::round(px[2] / step) * step), 255));
                    px[1] = quint8(qBound(0, int(std::round(px[1] / step) * step), 255));
                    px[0] = quint8(qBound(0, int(std::round(px[0] / step) * step), 255));
                }
            }
        });
        break;
    }
    case 18: { // Bloom / 辉光: p1=threshold(0..255), p2=radius(1..60), p3=intensity(0.1..3.0)
        const int thresh = qBound(0, int(p1), 255);
        const int rad = qBound(1, int(p2), 60);
        const double intensity = qBound(0.1, p3, 3.0);
        QVector<quint32> glow(w * h, 0);
        QVector<quint32> tmp(w * h, 0);
        const quint32 *srcData = reinterpret_cast<const quint32 *>(img.constBits());

        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                for (int x = 0; x < w; ++x) {
                    quint32 c = srcData[y * w + x];
                    int a = (c >> 24) & 0xFF;
                    if (a == 0) continue;
                    int r = (c >> 16) & 0xFF;
                    int g = (c >> 8) & 0xFF;
                    int b = c & 0xFF;
                    int lum = (r * 299 + g * 587 + b * 114) / 1000;
                    if (lum >= thresh) {
                        double weight = (thresh < 255) ? double(lum - thresh) / double(255 - thresh) : 1.0;
                        int ga = qBound(1, int(a * weight), 255);
                        int gr = int(r * weight);
                        int gg = int(g * weight);
                        int gb = int(b * weight);
                        glow[y * w + x] = (quint32(ga) << 24) | (quint32(gr) << 16) | (quint32(gg) << 8) | quint32(gb);
                    }
                }
            }
        });

        int rBox = qMax(1, int(rad * 0.577));
        boxBlurH(glow.constData(), tmp.data(), w, h, rBox);
        boxBlurV(tmp.constData(), glow.data(), w, h, rBox);
        boxBlurH(glow.constData(), tmp.data(), w, h, rBox);
        boxBlurV(tmp.constData(), glow.data(), w, h, rBox);
        boxBlurH(glow.constData(), tmp.data(), w, h, rBox);
        boxBlurV(tmp.constData(), glow.data(), w, h, rBox);

        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                quint8 *dst = img.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    quint32 gPix = glow[y * w + x];
                    int ga = (gPix >> 24) & 0xFF;
                    quint8 *px = dst + x * 4;
                    if (ga > 0) {
                        int gr = (gPix >> 16) & 0xFF;
                        int gg = (gPix >> 8) & 0xFF;
                        int gb = gPix & 0xFF;
                        double gFactor = (double(ga) / 255.0) * intensity;
                        int addR = int(gr * gFactor);
                        int addG = int(gg * gFactor);
                        int addB = int(gb * gFactor);

                        // Screen blend for organic luminous highlights
                        px[2] = quint8(qBound(0, 255 - ((255 - px[2]) * qMax(0, 255 - addR)) / 255, 255));
                        px[1] = quint8(qBound(0, 255 - ((255 - px[1]) * qMax(0, 255 - addG)) / 255, 255));
                        px[0] = quint8(qBound(0, 255 - ((255 - px[0]) * qMax(0, 255 - addB)) / 255, 255));
                        int newA = qMax(int(px[3]), qMin(255, int(ga * intensity)));
                        px[3] = quint8(qBound(0, newA, 255));
                    }
                }
            }
        });
        break;
    }
    case 19: { // Drop Shadow / 投影: p1=angle(0..360), p2=distance(0..50), p3=radius(1..40), p4=opacity(0.0..1.0)
        const double angleRad = p1 * M_PI / 180.0;
        const double dist = qBound(0.0, p2, 50.0);
        const int rad = qBound(1, int(p3), 40);
        const double opacity = qBound(0.0, p4, 1.0);
        const int offX = int(std::round(dist * cos(angleRad)));
        const int offY = int(std::round(dist * sin(angleRad)));

        QVector<quint32> shadow(w * h, 0);
        QVector<quint32> tmp(w * h, 0);
        QVector<quint32> orig(w * h);
        memcpy(orig.data(), img.constBits(), w * h * 4);
        const quint32 *srcData = orig.constData();

        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                for (int x = 0; x < w; ++x) {
                    int sx = x - offX;
                    int sy = y - offY;
                    if (sx >= 0 && sx < w && sy >= 0 && sy < h) {
                        int a = (srcData[sy * w + sx] >> 24) & 0xFF;
                        if (a > 0) {
                            int sa = int(a * opacity);
                            shadow[y * w + x] = (quint32(sa) << 24); // black shadow with alpha sa
                        }
                    }
                }
            }
        });
        int rBox = qMax(1, int(rad * 0.577));
        boxBlurH(shadow.constData(), tmp.data(), w, h, rBox);
        boxBlurV(tmp.constData(), shadow.data(), w, h, rBox);
        boxBlurH(shadow.constData(), tmp.data(), w, h, rBox);
        boxBlurV(tmp.constData(), shadow.data(), w, h, rBox);

        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                quint8 *dst = img.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    quint32 fgPix = srcData[y * w + x];
                    int fgA = (fgPix >> 24) & 0xFF;
                    int fgR = (fgPix >> 16) & 0xFF;
                    int fgG = (fgPix >> 8) & 0xFF;
                    int fgB = fgPix & 0xFF;

                    int shA = (shadow[y * w + x] >> 24) & 0xFF;
                    // Composite: Foreground over Black Shadow
                    int outA = fgA + (shA * (255 - fgA)) / 255;
                    quint8 *px = dst + x * 4;
                    if (outA > 0) {
                        px[2] = quint8(qBound(0, (fgR * fgA) / outA, 255));
                        px[1] = quint8(qBound(0, (fgG * fgA) / outA, 255));
                        px[0] = quint8(qBound(0, (fgB * fgA) / outA, 255));
                        px[3] = quint8(qBound(0, outA, 255));
                    } else {
                        px[0] = 0; px[1] = 0; px[2] = 0; px[3] = 0;
                    }
                }
            }
        });
        break;
    }
    case 20: { // Luminance to Opacity (亮度转不透明度): p1 = invert (0 or 1)
        const bool invert = (p1 > 0.5);
        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                quint8 *line = img.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    quint8 *px = line + x * 4;
                    if (px[3] == 0) continue;
                    int lum = (px[2] * 299 + px[1] * 587 + px[0] * 114) / 1000;
                    if (invert) lum = 255 - lum;
                    px[3] = quint8((px[3] * lum) / 255);
                }
            }
        });
        break;
    }
    case 21: { // Oil Paint / Kuwahara filter: p1 = radius (1..5)
        const int rad = qBound(1, int(p1), 5);
        QVector<quint32> buffer(w * h);
        memcpy(buffer.data(), img.constBits(), w * h * 4);
        const quint32 *src = buffer.constData();

        filterParallelFor(0, h, [&](int startY, int endY) {
            const int quadBounds[4][4] = {
                {-rad, 0, -rad, 0},
                {0, rad, -rad, 0},
                {-rad, 0, 0, rad},
                {0, rad, 0, rad}
            };
            for (int y = startY; y < endY; ++y) {
                quint8 *dst = img.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    quint8 *target = dst + x * 4;
                    if (target[3] == 0) continue;

                    int minVar = 0x7FFFFFFF;
                    int bestR = target[2], bestG = target[1], bestB = target[0];

                    for (int q = 0; q < 4; ++q) {
                        int qx0 = quadBounds[q][0], qx1 = quadBounds[q][1];
                        int qy0 = quadBounds[q][2], qy1 = quadBounds[q][3];
                        int sumR = 0, sumG = 0, sumB = 0, count = 0;
                        int sumSqR = 0, sumSqG = 0, sumSqB = 0;

                        for (int dy = qy0; dy <= qy1; ++dy) {
                            int ny = qBound(0, y + dy, h - 1);
                            int rowOff = ny * w;
                            for (int dx = qx0; dx <= qx1; ++dx) {
                                int nx = qBound(0, x + dx, w - 1);
                                quint32 c = src[rowOff + nx];
                                int r = (c >> 16) & 0xFF;
                                int g = (c >> 8) & 0xFF;
                                int b = c & 0xFF;
                                sumR += r; sumG += g; sumB += b;
                                sumSqR += r * r; sumSqG += g * g; sumSqB += b * b;
                                count++;
                            }
                        }
                        if (count > 0) {
                            int meanR = sumR / count, meanG = sumG / count, meanB = sumB / count;
                            int var = (sumSqR - meanR * sumR) + (sumSqG - meanG * sumG) + (sumSqB - meanB * sumB);
                            if (var < minVar) {
                                minVar = var;
                                bestR = meanR; bestG = meanG; bestB = meanB;
                            }
                        }
                    }
                    target[2] = quint8(bestR);
                    target[1] = quint8(bestG);
                    target[0] = quint8(bestB);
                }
            }
        });
        break;
    }
    case 22: { // Radial / Zoom Blur: p1 = amount (1..50), p2 = cx (0..1), p3 = cy (0..1)
        const int amount = qBound(1, int(p1), 50);
        const double cx = (p2 > 0.0) ? p2 * w : w * 0.5;
        const double cy = (p3 > 0.0) ? p3 * h : h * 0.5;
        QVector<quint32> buffer(w * h);
        memcpy(buffer.data(), img.constBits(), w * h * 4);
        const quint32 *srcData = buffer.constData();
        quint32 *dstData = reinterpret_cast<quint32 *>(img.bits());

        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                for (int x = 0; x < w; ++x) {
                    double dx = x - cx;
                    double dy = y - cy;
                    int sumA = 0, sumRA = 0, sumGA = 0, sumBA = 0;
                    int count = 0;
                    const int samples = 16;
                    for (int s = 0; s < samples; ++s) {
                        double scale = 1.0 - (double(s) / samples) * (double(amount) / 100.0);
                        int sx = qBound(0, int(std::lround(cx + dx * scale)), w - 1);
                        int sy = qBound(0, int(std::lround(cy + dy * scale)), h - 1);
                        quint32 c = srcData[sy * w + sx];
                        int a = (c >> 24) & 0xFF;
                        int r = (c >> 16) & 0xFF;
                        int g = (c >> 8) & 0xFF;
                        int b = c & 0xFF;
                        sumA += a;
                        sumRA += r * a;
                        sumGA += g * a;
                        sumBA += b * a;
                        count++;
                    }
                    if (sumA > 0 && count > 0) {
                        int finalA = sumA / count;
                        int finalR = qBound(0, sumRA / sumA, 255);
                        int finalG = qBound(0, sumGA / sumA, 255);
                        int finalB = qBound(0, sumBA / sumA, 255);
                        dstData[y * w + x] = (quint32(finalA) << 24) |
                                             (quint32(finalR) << 16) |
                                             (quint32(finalG) << 8) |
                                             quint32(finalB);
                    } else {
                        dstData[y * w + x] = 0;
                    }
                }
            }
        });
        break;
    }
    case 23: { // Halftone (半色调网点): p1 = dotSize (4..24)
        const int dotSize = qBound(4, int(p1), 24);
        const double halfDot = dotSize * 0.5;
        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                quint8 *line = img.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    quint8 *px = line + x * 4;
                    if (px[3] == 0) continue;
                    int lum = (px[2] * 299 + px[1] * 587 + px[0] * 114) / 1000;
                    int cellX = x % dotSize;
                    int cellY = y % dotSize;
                    double dist = sqrt((cellX - halfDot) * (cellX - halfDot) + (cellY - halfDot) * (cellY - halfDot));
                    double maxDist = halfDot * (1.0 - (lum / 255.0));
                    quint8 val = (dist <= maxDist) ? 0 : 255;
                    px[2] = val; px[1] = val; px[0] = val;
                }
            }
        });
        break;
    }
    case 24: { // Exposure & Gamma (曝光与伽马): p1 = exposure (-3..3), p2 = gamma (0.2..3.0)
        const double expScale = pow(2.0, p1);
        const double invGamma = 1.0 / qMax(0.1, p2);
        quint8 lut[256];
        for (int i = 0; i < 256; ++i) {
            double v = qBound(0.0, (double(i) / 255.0) * expScale, 1.0);
            lut[i] = quint8(qBound(0.0, pow(v, invGamma) * 255.0, 255.0));
        }
        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                quint8 *line = img.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    quint8 *px = line + x * 4;
                    if (px[3] == 0) continue;
                    px[2] = lut[px[2]];
                    px[1] = lut[px[1]];
                    px[0] = lut[px[0]];
                }
            }
        });
        break;
    }
    case 25: { // Edge Glow / Neon (边缘霓虹发光): p1 = strength (0.5..5.0), p2 = radius (1..30), p3 = hueMode (0: 原色, 1: 青蓝, 2: 粉紫, 3: 炫金)
        const double strength = (p1 > 0.0) ? qBound(0.5, p1, 5.0) : 2.5;
        const int rad = (p2 > 0.0) ? qBound(1, int(p2), 30) : 8;
        const int hueMode = int(p3 + 0.5);

        QImage tmp = img.copy();
        QVector<quint32> glow(w * h, 0);
        QVector<quint32> buf(w * h, 0);

        filterParallelFor(0, h, [&](int startY, int endY) {
            const int kx[3][3] = {{-1, 0, 1}, {-2, 0, 2}, {-1, 0, 1}};
            const int ky[3][3] = {{-1, -2, -1}, {0, 0, 0}, {1, 2, 1}};
            for (int y = startY; y < endY; ++y) {
                for (int x = 0; x < w; ++x) {
                    int gx = 0, gy = 0, gax = 0, gay = 0;
                    for (int dy = -1; dy <= 1; ++dy) {
                        int ny = qBound(0, y + dy, h - 1);
                        const quint8 *row = tmp.constScanLine(ny);
                        for (int dx = -1; dx <= 1; ++dx) {
                            int nx = qBound(0, x + dx, w - 1);
                            const quint8 *p = row + nx * 4;
                            int lum = (p[2] * 299 + p[1] * 587 + p[0] * 114) / 1000;
                            gx += lum * kx[dy + 1][dx + 1];
                            gy += lum * ky[dy + 1][dx + 1];
                            gax += p[3] * kx[dy + 1][dx + 1];
                            gay += p[3] * ky[dy + 1][dx + 1];
                        }
                    }
                    int magLum = int(sqrt(gx * gx + gy * gy) * strength);
                    int magA = int(sqrt(gax * gax + gay * gay) * strength);
                    int mag = qBound(0, qMax(magLum, magA), 255);
                    if (mag > 0) {
                        const quint8 *pOrig = tmp.constScanLine(y) + x * 4;
                        int nr, ng, nb;
                        if (hueMode == 1) { // 赛博青蓝 (Cyan #00F5FF)
                            nr = 0; ng = 245; nb = 255;
                        } else if (hueMode == 2) { // 霓虹粉紫 (Magenta #FF1493)
                            nr = 255; ng = 20; nb = 147;
                        } else if (hueMode == 3) { // 炫彩金黄 (Gold #FFD700)
                            nr = 255; ng = 215; nb = 0;
                        } else { // 原色增强
                            int maxC = qMax(qMax(int(pOrig[2]), int(pOrig[1])), int(pOrig[0]));
                            if (maxC > 10) {
                                nr = qBound(0, (pOrig[2] * 255) / maxC, 255);
                                ng = qBound(0, (pOrig[1] * 255) / maxC, 255);
                                nb = qBound(0, (pOrig[0] * 255) / maxC, 255);
                            } else {
                                nr = 0; ng = 230; nb = 255;
                            }
                        }
                        glow[y * w + x] = (quint32(mag) << 24) | (quint32(nr) << 16) | (quint32(ng) << 8) | quint32(nb);
                    }
                }
            }
        });

        int rBox = qMax(1, int(rad * 0.577));
        boxBlurH(glow.constData(), buf.data(), w, h, rBox);
        boxBlurV(buf.constData(), glow.data(), w, h, rBox);
        boxBlurH(glow.constData(), buf.data(), w, h, rBox);
        boxBlurV(buf.constData(), glow.data(), w, h, rBox);

        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                quint8 *dst = img.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    quint32 gPix = glow[y * w + x];
                    int ga = (gPix >> 24) & 0xFF;
                    const quint8 *pOrig = tmp.constScanLine(y) + x * 4;
                    quint8 *px = dst + x * 4;
                    if (ga > 0) {
                        int gr = (gPix >> 16) & 0xFF;
                        int gg = (gPix >> 8) & 0xFF;
                        int gb = gPix & 0xFF;
                        double gFactor = double(ga) / 255.0;
                        int addR = int(gr * gFactor);
                        int addG = int(gg * gFactor);
                        int addB = int(gb * gFactor);

                        // Screen blend neon glow over artwork
                        px[2] = quint8(qBound(0, 255 - ((255 - pOrig[2]) * (255 - addR)) / 255, 255));
                        px[1] = quint8(qBound(0, 255 - ((255 - pOrig[1]) * (255 - addG)) / 255, 255));
                        px[0] = quint8(qBound(0, 255 - ((255 - pOrig[0]) * (255 - addB)) / 255, 255));
                        int newA = qMax(int(pOrig[3]), ga);
                        px[3] = quint8(qBound(0, newA, 255));
                    } else {
                        px[2] = pOrig[2]; px[1] = pOrig[1]; px[0] = pOrig[0]; px[3] = pOrig[3];
                    }
                }
            }
        });
        break;
    }
    case 26: { // Lens / Defocus Blur: p1 = radius (1..30)
        const int rad = qBound(1, int(p1), 30);
        QVector<quint32> buffer(w * h);
        QVector<quint32> tmp(w * h);
        memcpy(buffer.data(), img.constBits(), w * h * 4);
        int rBox = qMax(1, int(rad * 0.7));
        boxBlurH(buffer.constData(), tmp.data(), w, h, rBox);
        boxBlurV(tmp.constData(), buffer.data(), w, h, rBox);
        boxBlurH(buffer.constData(), tmp.data(), w, h, rBox);
        boxBlurV(tmp.constData(), reinterpret_cast<quint32 *>(img.bits()), w, h, rBox);
        break;
    }
    case 27: { // Shadows & Highlights (阴影与高光): p1 = shadows boost(0..100), p2 = highlights reduce(0..100)
        const double sBoost = qBound(0.0, p1 / 100.0, 1.0);
        const double hReduce = qBound(0.0, p2 / 100.0, 1.0);
        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                quint8 *line = img.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    quint8 *px = line + x * 4;
                    if (px[3] == 0) continue;
                    int r = px[2], g = px[1], b = px[0];
                    double lum = (r * 0.299 + g * 0.587 + b * 0.114) / 255.0;

                    // Shadow factor (strongest at lum=0, fades to 0 at lum=0.7)
                    double sFactor = sBoost * qMax(0.0, 1.0 - lum / 0.7);
                    // Highlight factor (strongest at lum=1, fades to 0 at lum=0.3)
                    double hFactor = hReduce * qMax(0.0, (lum - 0.3) / 0.7);

                    double scale = 1.0 + sFactor * 0.8 - hFactor * 0.5;
                    px[2] = quint8(qBound(0, int(r * scale), 255));
                    px[1] = quint8(qBound(0, int(g * scale), 255));
                    px[0] = quint8(qBound(0, int(b * scale), 255));
                }
            }
        });
        break;
    }
    case 28: { // Vibrance (自然饱和度): p1 = vibrance (-100..100)
        const double vib = qBound(-1.0, p1 / 100.0, 1.0);
        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                quint8 *line = img.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    quint8 *px = line + x * 4;
                    if (px[3] == 0) continue;
                    int r = px[2], g = px[1], b = px[0];
                    int maxC = qMax(r, qMax(g, b));
                    int minC = qMin(r, qMin(g, b));
                    if (maxC == minC) continue;
                    double sat = double(maxC - minC) / double(maxC);
                    // Vibrance boosts unsaturated colors more
                    double amt = vib * (1.0 - sat);
                    double lum = (r * 0.299 + g * 0.587 + b * 0.114);
                    px[2] = quint8(qBound(0, int(lum + (r - lum) * (1.0 + amt)), 255));
                    px[1] = quint8(qBound(0, int(lum + (g - lum) * (1.0 + amt)), 255));
                    px[0] = quint8(qBound(0, int(lum + (b - lum) * (1.0 + amt)), 255));
                }
            }
        });
        break;
    }
    case 29: { // Color to Alpha (颜色转透明度): p1 = targetColor(0xRRGGBB), p2 = tolerance(0..100), p3 = smoothness(0..50)
        const quint32 target = (quint32)p1;
        const int tr = (target >> 16) & 0xFF;
        const int tg = (target >> 8) & 0xFF;
        const int tb = target & 0xFF;
        // Tolerance maps 0..100% onto 0..0.50 unmix-alpha cutoff so dark linework stays protected
        // even at high tolerance; smoothness expands the anti-aliased inverseOver transition up to 1.0.
        const double lower = (qBound(0.0, p2, 100.0) / 100.0) * 0.50;
        const double span = (qBound(0.0, p3, 50.0) / 50.0) * (1.0 - lower);
        const double upper = lower + span;

        auto chanMinAlpha = [](int c, int tc) -> double {
            if (c > tc) return (tc < 255) ? double(c - tc) / double(255 - tc) : 0.0;
            if (c < tc) return (tc > 0) ? double(tc - c) / double(tc) : 0.0;
            return 0.0;
        };

        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                quint8 *line = img.scanLine(y);
                for (int x = 0; x < w; ++x) {
                    quint8 *px = line + x * 4;
                    if (px[3] == 0) continue;
                    const int r = px[2];
                    const int g = px[1];
                    const int b = px[0];
                    const double alphaMin = qMax(chanMinAlpha(r, tr), qMax(chanMinAlpha(g, tg), chanMinAlpha(b, tb)));

                    if (alphaMin <= lower + 1e-6) {
                        px[0] = 0;
                        px[1] = 0;
                        px[2] = 0;
                        px[3] = 0;
                    } else if (alphaMin < upper) {
                        const double factor = (span > 1e-6) ? qBound(0.0, (alphaMin - lower) / span, 1.0) : 1.0;
                        const double unmixAlpha = qMax(factor, alphaMin);
                        const int newA = qBound(0, int(std::lround(px[3] * factor)), 255);
                        if (newA == 0) {
                            px[0] = 0;
                            px[1] = 0;
                            px[2] = 0;
                            px[3] = 0;
                        } else {
                            // inverseOver: unmix target color so semi-transparent edges retain pure ink hue
                            px[2] = quint8(qBound(0, int(std::lround((r - tr) / unmixAlpha + tr)), 255));
                            px[1] = quint8(qBound(0, int(std::lround((g - tg) / unmixAlpha + tg)), 255));
                            px[0] = quint8(qBound(0, int(std::lround((b - tb) / unmixAlpha + tb)), 255));
                            px[3] = quint8(newA);
                        }
                    }
                }
            }
        });
        break;
    }
    case 31: { // Water Ripple / Waves (水波纹扭曲): p1 = amplitude(1..30), p2 = frequency(1..50)
        const double amp = qBound(1.0, p1, 30.0);
        const double freq = qBound(1.0, p2, 50.0);
        const double lambda = (w + h) / (freq * 2.0);
        QVector<quint32> buffer(w * h);
        memcpy(buffer.data(), img.constBits(), w * h * 4);
        const quint32 *srcData = buffer.constData();
        quint32 *dstData = reinterpret_cast<quint32 *>(img.bits());

        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                for (int x = 0; x < w; ++x) {
                    double offX = amp * sin((2.0 * M_PI * y) / lambda);
                    double offY = amp * cos((2.0 * M_PI * x) / lambda);
                    int sx = qBound(0, int(std::lround(x + offX)), w - 1);
                    int sy = qBound(0, int(std::lround(y + offY)), h - 1);
                    dstData[y * w + x] = srcData[sy * w + sx];
                }
            }
        });
        break;
    }
    case 32: { // Twirl / Swirl (旋涡扭曲): p1 = angle(-360..360), p2 = radius(10..300)
        const double maxAngleRad = (p1 * M_PI) / 180.0;
        const double maxRadius = qBound(10.0, p2, 500.0);
        const double cx = w * 0.5;
        const double cy = h * 0.5;
        QVector<quint32> buffer(w * h);
        memcpy(buffer.data(), img.constBits(), w * h * 4);
        const quint32 *srcData = buffer.constData();
        quint32 *dstData = reinterpret_cast<quint32 *>(img.bits());

        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                for (int x = 0; x < w; ++x) {
                    double dx = x - cx;
                    double dy = y - cy;
                    double dist = sqrt(dx * dx + dy * dy);
                    if (dist < maxRadius) {
                        double factor = 1.0 - (dist / maxRadius);
                        double angle = maxAngleRad * factor * factor;
                        double cosA = cos(angle);
                        double sinA = sin(angle);
                        double rx = cx + (dx * cosA - dy * sinA);
                        double ry = cy + (dx * sinA + dy * cosA);
                        int sx = qBound(0, int(std::lround(rx)), w - 1);
                        int sy = qBound(0, int(std::lround(ry)), h - 1);
                        dstData[y * w + x] = srcData[sy * w + sx];
                    } else {
                        dstData[y * w + x] = srcData[y * w + x];
                    }
                }
            }
        });
        break;
    }
    case 33: { // Surface Blur / Bilateral Filter (保边平滑磨皮): p1 = radius(1..6), p2 = threshold(5..80)
        const int rad = qBound(1, int(p1), 6);
        const double maxDistSq = qMax(1.0, p2 * p2 * 3.0);
        QVector<quint32> buffer(w * h);
        memcpy(buffer.data(), img.constBits(), w * h * 4);
        const quint32 *srcData = buffer.constData();
        quint32 *dstData = reinterpret_cast<quint32 *>(img.bits());

        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                for (int x = 0; x < w; ++x) {
                    quint32 centerPix = srcData[y * w + x];
                    int ca = (centerPix >> 24) & 0xFF;
                    if (ca == 0) {
                        dstData[y * w + x] = 0;
                        continue;
                    }
                    int cr = (centerPix >> 16) & 0xFF;
                    int cg = (centerPix >> 8) & 0xFF;
                    int cb = centerPix & 0xFF;

                    double sumWeight = 0.0;
                    double sumR = 0.0, sumG = 0.0, sumB = 0.0;

                    for (int dy = -rad; dy <= rad; ++dy) {
                        int ny = qBound(0, y + dy, h - 1);
                        int rowOff = ny * w;
                        for (int dx = -rad; dx <= rad; ++dx) {
                            int nx = qBound(0, x + dx, w - 1);
                            quint32 p = srcData[rowOff + nx];
                            int pa = (p >> 24) & 0xFF;
                            if (pa == 0) continue;
                            int pr = (p >> 16) & 0xFF;
                            int pg = (p >> 8) & 0xFF;
                            int pb = p & 0xFF;

                            double colorDistSq = (pr - cr) * (pr - cr) + (pg - cg) * (pg - cg) + (pb - cb) * (pb - cb);
                            if (colorDistSq <= maxDistSq) {
                                double diff = 1.0 - (colorDistSq / maxDistSq);
                                double wVal = diff * diff;
                                sumWeight += wVal;
                                sumR += pr * wVal;
                                sumG += pg * wVal;
                                sumB += pb * wVal;
                            }
                        }
                    }
                    if (sumWeight > 0.0) {
                        int fr = qBound(0, int(sumR / sumWeight), 255);
                        int fg = qBound(0, int(sumG / sumWeight), 255);
                        int fb = qBound(0, int(sumB / sumWeight), 255);
                        dstData[y * w + x] = (quint32(ca) << 24) | (quint32(fr) << 16) | (quint32(fg) << 8) | quint32(fb);
                    } else {
                        dstData[y * w + x] = centerPix;
                    }
                }
            }
        });
        break;
    }
    case 34: { // Scanlines / CRT (扫描线与CRT): p1 = spacing(2..12), p2 = intensity(0..100)
        const int spacing = qBound(2, int(p1), 12);
        const double intensity = qBound(0.0, p2 / 100.0, 1.0);
        filterParallelFor(0, h, [&](int startY, int endY) {
            for (int y = startY; y < endY; ++y) {
                quint8 *line = img.scanLine(y);
                bool isScanline = (y % spacing == 0);
                double darkFactor = isScanline ? (1.0 - intensity * 0.6) : 1.0;
                for (int x = 0; x < w; ++x) {
                    quint8 *px = line + x * 4;
                    if (px[3] == 0) continue;
                    px[2] = quint8(qBound(0, int(px[2] * darkFactor), 255));
                    px[1] = quint8(qBound(0, int(px[1] * darkFactor), 255));
                    px[0] = quint8(qBound(0, int(px[0] * darkFactor), 255));
                }
            }
        });
        break;
    }
    default:
        break;
    }
}

void reverieApplyCurvesLutKernel(QImage &img, const quint8 *lutR256, const quint8 *lutG256, const quint8 *lutB256)
{
    const int w = img.width();
    const int h = img.height();
    if (w <= 0 || h <= 0) return;
    img.bits();
    filterParallelFor(0, h, [&](int startY, int endY) {
        for (int y = startY; y < endY; ++y) {
            quint8 *line = img.scanLine(y);
            for (int x = 0; x < w; ++x) {
                quint8 *px = line + x * 4;
                if (px[3] == 0) continue;
                px[2] = lutR256[px[2]]; // Red
                px[1] = lutG256[px[1]]; // Green
                px[0] = lutB256[px[0]]; // Blue
            }
        }
    });
}

void reverieApplyGradientMapKernel(QImage &img, const qint32 *gradientLut256)
{
    const int w = img.width();
    const int h = img.height();
    if (w <= 0 || h <= 0) return;
    img.bits();
    const quint32 *gradientLut = reinterpret_cast<const quint32 *>(gradientLut256);
    filterParallelFor(0, h, [&](int startY, int endY) {
        for (int y = startY; y < endY; ++y) {
            quint8 *line = img.scanLine(y);
            for (int x = 0; x < w; ++x) {
                quint8 *px = line + x * 4;
                if (px[3] == 0) continue;
                int lum = (px[2] * 299 + px[1] * 587 + px[0] * 114) / 1000;
                quint32 gCol = gradientLut[qBound(0, lum, 255)];
                int gr = (gCol >> 16) & 0xFF;
                int gg = (gCol >> 8) & 0xFF;
                int gb = gCol & 0xFF;
                int ga = (gCol >> 24) & 0xFF;
                px[2] = quint8(gr);
                px[1] = quint8(gg);
                px[0] = quint8(gb);
                px[3] = quint8((px[3] * ga) / 255);
            }
        }
    });
}

int reverieFilterMargin(int filterType)
{
    switch (filterType) {
    case 2: return 100;   // 高斯模糊 半径上限
    case 3: return 100;   // 动感模糊 距离上限
    case 4: return 24;    // 锐化 unsharp 邻域
    case 8: return 4;     // Sobel 核
    case 9: return 12;    // 浮雕
    case 11: return 40;   // Glitch 错位上限
    case 18: return 60;   // Bloom 辉光半径上限
    case 19: return 64;   // 投影偏移+模糊余量
    case 21: case 22: case 23: case 26: case 31: case 32: case 33: case 34: return 48; // FX 卷积/位移类保守上限
    default: return 0;    // 逐像素类
    }
}

void reverieApplyFilterWithOpacity(QImage &img, int filterType,
                                   double p1, double p2, double p3, double p4,
                                   const QByteArray &lut, quint8 opacity)
{
    if (img.isNull() || opacity == 0) {
        return;
    }
    QImage origCopy;
    if (opacity < 255) {
        origCopy = img.copy();
    }

    if (filterType == 13 && lut.size() >= 768) {
        const quint8 *base = reinterpret_cast<const quint8 *>(lut.constData());
        reverieApplyCurvesLutKernel(img, base, base + 256, base + 512);
    } else if (filterType == 30 && lut.size() >= 1024) {
        qint32 gradientLut[256];
        memcpy(gradientLut, lut.constData(), sizeof(gradientLut));
        reverieApplyGradientMapKernel(img, gradientLut);
    } else {
        reverieApplyScalarKernel(img, filterType, p1, p2, p3, p4);
    }

    // 直通 BGRA 按预乘 Alpha 混回原图, 防止半透明/透明输出(如透明线稿)被压暗发灰
    if (opacity < 255 && !origCopy.isNull()) {
        const int h = img.height();
        const int w = img.width();
        const int alpha = opacity;
        const int invAlpha = 255 - alpha;
        for (int y = 0; y < h; ++y) {
            quint8 *dstP = img.scanLine(y);
            const quint8 *srcP = origCopy.constScanLine(y);
            for (int x = 0; x < w; ++x) {
                quint8 *dPx = dstP + x * 4;
                const quint8 *sPx = srcP + x * 4;
                const int aD = dPx[3];
                const int aS = sPx[3];
                const int outA = (aD * alpha + aS * invAlpha + 127) / 255;
                if (outA <= 0) {
                    dPx[0] = 0;
                    dPx[1] = 0;
                    dPx[2] = 0;
                    dPx[3] = 0;
                } else {
                    for (int c = 0; c < 3; ++c) {
                        const int pm = (dPx[c] * aD * alpha + sPx[c] * aS * invAlpha) / 255;
                        dPx[c] = static_cast<quint8>(qBound(0, (pm + outA / 2) / outA, 255));
                    }
                    dPx[3] = static_cast<quint8>(qBound(0, outA, 255));
                }
            }
        }
    }
}
