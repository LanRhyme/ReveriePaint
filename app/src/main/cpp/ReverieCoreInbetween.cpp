/*
 * Pencil2D - Traditional Animation Software
 * Copyright (C) 2005-2007 Patrick Corrieri & Pascal Naidon
 * Copyright (C) 2012-2020 Matthew Chiawen Chang
 *
 * SPDX-License-Identifier: GPL-2.0-or-later
 * Adapted for ReveriePaint from Pencil2D core_lib/src/graphics/bitmap/inbetween.cpp
 */

#include "ReverieCoreInbetween.h"

#include <QVector>
#include <QtMath>
#include <algorithm>
#include <cmath>
#include <limits>

namespace
{

// 距离场条目：3-4 chamfer 距离 (单位=1/3像素) + 最近线像素坐标
struct DtEntry
{
    qint32 dist = std::numeric_limits<qint32>::max() / 4;
    qint32 srcX = -1;
    qint32 srcY = -1;
};

// 3-4 chamfer 距离变换 + 最近源点传播 (两遍扫描)
void chamferWithSources(const QVector<quint8> &binary, int w, int h, QVector<DtEntry> &out)
{
    out.resize(static_cast<int>(binary.size()));

    for (int y = 0; y < h; ++y) {
        for (int x = 0; x < w; ++x) {
            DtEntry &e = out[y * w + x];
            if (binary[y * w + x] != 0) {
                e.dist = 0;
                e.srcX = x;
                e.srcY = y;
            }
        }
    }

    auto relax = [&](int i, int j, qint32 step) {
        if (out[j].dist + step < out[i].dist) {
            out[i].dist = out[j].dist + step;
            out[i].srcX = out[j].srcX;
            out[i].srcY = out[j].srcY;
        }
    };

    for (int y = 0; y < h; ++y) {
        const int row = y * w;
        for (int x = 0; x < w; ++x) {
            const int i = row + x;
            if (x > 0) relax(i, i - 1, 3);
            if (y > 0) {
                relax(i, i - w, 3);
                if (x > 0) relax(i, i - w - 1, 4);
                if (x < w - 1) relax(i, i - w + 1, 4);
            }
        }
    }

    for (int y = h - 1; y >= 0; --y) {
        const int row = y * w;
        for (int x = w - 1; x >= 0; --x) {
            const int i = row + x;
            if (x < w - 1) relax(i, i + 1, 3);
            if (y < h - 1) {
                relax(i, i + w, 3);
                if (x < w - 1) relax(i, i + w + 1, 4);
                if (x > 0) relax(i, i + w - 1, 4);
            }
        }
    }
}

// 3x3 盒式平滑
void boxBlur(QVector<qreal> &field, int w, int h)
{
    QVector<qreal> src = field;
    for (int y = 0; y < h; ++y) {
        const int y0 = (y > 0 ? y - 1 : y) * w;
        const int y1 = y * w;
        const int y2 = (y < h - 1 ? y + 1 : y) * w;
        for (int x = 0; x < w; ++x) {
            const int x0 = x > 0 ? x - 1 : x;
            const int x2 = x < w - 1 ? x + 1 : x;
            field[y1 + x] = (src[y0 + x0] + src[y0 + x] + src[y0 + x2] +
                             src[y1 + x0] + src[y1 + x] + src[y1 + x2] +
                             src[y2 + x0] + src[y2 + x] + src[y2 + x2]) / 9.0;
        }
    }
}

// 移除面积小于 minArea 的连通域 (8连通)
void denoiseField(QVector<qreal> &alpha, int w, int h, int minArea)
{
    const int n = w * h;
    QVector<quint8> visited(n, 0);
    QVector<int> stack;
    QVector<int> component;

    for (int start = 0; start < n; ++start) {
        if (alpha[start] <= 0.5 || visited[start] != 0) continue;

        stack.clear();
        component.clear();
        stack.append(start);
        visited[start] = 1;
        while (!stack.isEmpty()) {
            const int i = stack.takeLast();
            component.append(i);
            const int x = i % w;
            const int y = i / w;
            for (int dy = -1; dy <= 1; ++dy) {
                const int ny = y + dy;
                if (ny < 0 || ny >= h) continue;
                for (int dx = -1; dx <= 1; ++dx) {
                    const int nx = x + dx;
                    if (nx < 0 || nx >= w) continue;
                    const int j = ny * w + nx;
                    if (alpha[j] > 0.5 && visited[j] == 0) {
                        visited[j] = 1;
                        stack.append(j);
                    }
                }
            }
        }

        if (component.size() < minArea) {
            for (int i : component) {
                alpha[i] = 0.0;
            }
        }
    }
}

QVector<quint8> binarize(const QImage &image)
{
    const int w = image.width();
    QVector<quint8> binary(static_cast<size_t>(w) * image.height());
    for (int y = 0; y < image.height(); ++y) {
        const QRgb *line = reinterpret_cast<const QRgb *>(image.scanLine(y));
        for (int x = 0; x < w; ++x) {
            binary[static_cast<int>(y) * w + x] = (qAlpha(line[x]) > 16) ? 1 : 0;
        }
    }
    return binary;
}

// ============================================================
// 旋转/缩放感知中割 (ReveriePaint 扩展)
//
// 纯 DT 最近点对应在旋转/缩放下会指到错误部位, 插值向质心塌缩。这里用图像
// 矩估计 A→B 的全局相似变换 (质心平移 + 主轴旋转 + 面积缩放), 先把 A 完整
// 变换到 B 做 IoU 自校验: 只有刚体/相似运动 (校验通过) 才用变换插值走圆弧,
// 非刚体场景 (多部件各自运动) 校验失败, 行为与旧版 DT 完全一致。
// ============================================================

struct GlobalMotion
{
    bool valid = false;
    float cAx = 0, cAy = 0, cBx = 0, cBy = 0;
    float cosF = 1, sinF = 0, sF = 1;   // A→mid: R(t*dTheta), k(t)=1+t(s-1)
    float cosB = 1, sinB = 0, sB = 1;   // B→mid: R((t-1)*dTheta), k(t)/s
    float weight = 0;
};

struct Moments
{
    double n = 0, cx = 0, cy = 0, mu20 = 0, mu02 = 0, mu11 = 0;
};

Moments computeMoments(const QVector<quint8> &bin, int w, int h)
{
    Moments m;
    for (int y = 0; y < h; ++y) {
        for (int x = 0; x < w; ++x) {
            if (bin[y * w + x]) { m.n += 1; m.cx += x; m.cy += y; }
        }
    }
    if (m.n <= 0) return m;
    m.cx /= m.n; m.cy /= m.n;
    for (int y = 0; y < h; ++y) {
        for (int x = 0; x < w; ++x) {
            if (bin[y * w + x]) {
                const double dx = x - m.cx, dy = y - m.cy;
                m.mu20 += dx * dx; m.mu02 += dy * dy; m.mu11 += dx * dy;
            }
        }
    }
    return m;
}

GlobalMotion fitGlobalMotion(const QVector<quint8> &binA, const QVector<quint8> &binB,
                             int w, int h, qreal t)
{
    GlobalMotion g;
    const Moments ma = computeMoments(binA, w, h);
    const Moments mb = computeMoments(binB, w, h);
    if (ma.n < 16 || mb.n < 16) return g;
    const double scale = std::sqrt(mb.n / ma.n);
    if (scale < 0.25 || scale > 4.0) return g;
    const double thetaA = 0.5 * std::atan2(2 * ma.mu11, ma.mu20 - ma.mu02);
    const double thetaB = 0.5 * std::atan2(2 * mb.mu11, mb.mu20 - mb.mu02);
    double dTheta = thetaB - thetaA;
    // 主轴方向模 pi: 取最短旋转路径
    while (dTheta > M_PI / 2) dTheta -= M_PI;
    while (dTheta < -M_PI / 2) dTheta += M_PI;

    // 自校验: 把 A 完整变换到 B, 与 B 二值图求 IoU
    const double cs = std::cos(dTheta), sn = std::sin(dTheta);
    QVector<quint8> warped(static_cast<size_t>(w) * h, 0);
    for (int y = 0; y < h; ++y) {
        for (int x = 0; x < w; ++x) {
            if (!binA[y * w + x]) continue;
            const double vx = x - ma.cx, vy = y - ma.cy;
            const double tx = mb.cx + scale * (cs * vx - sn * vy);
            const double ty = mb.cy + scale * (sn * vx + cs * vy);
            const int ix = qRound(tx), iy = qRound(ty);
            if (ix >= 0 && ix < w && iy >= 0 && iy < h) warped[iy * w + ix] = 1;
        }
    }
    int inter = 0, uni = 0;
    for (int i = 0; i < w * h; ++i) {
        const bool a = warped[i] != 0, b = binB[i] != 0;
        if (a && b) ++inter;
        if (a || b) ++uni;
    }
    const qreal iou = uni > 0 ? qreal(inter) / uni : 0;
    if (iou < 0.55) return g;   // 非刚体/对应不可靠: 回退旧 DT 路径

    g.valid = true;
    g.cAx = float(ma.cx); g.cAy = float(ma.cy);
    g.cBx = float(mb.cx); g.cBy = float(mb.cy);
    const double k = 1.0 + t * (scale - 1.0);
    const double tf = t * dTheta;
    g.cosF = float(std::cos(tf)); g.sinF = float(std::sin(tf)); g.sF = float(k);
    const double tb = (t - 1.0) * dTheta;
    g.cosB = float(std::cos(tb)); g.sinB = float(std::sin(tb)); g.sB = float(k / scale);
    g.weight = float(qBound(qreal(0), (iou - 0.55) / 0.25, qreal(1)));
    return g;
}

} // namespace

namespace ReverieInbetween
{

QImage interpolate(const QImage &a, const QImage &b, qreal t, const Options &options)
{
    if (a.size() != b.size() || a.width() == 0 || a.height() == 0) {
        return QImage();
    }

    t = qBound(0.0, t, 1.0);
    const int w = a.width();
    const int h = a.height();

    const QImage ia = (a.format() == QImage::Format_ARGB32_Premultiplied) ? a : a.convertToFormat(QImage::Format_ARGB32_Premultiplied);
    const QImage ib = (b.format() == QImage::Format_ARGB32_Premultiplied) ? b : b.convertToFormat(QImage::Format_ARGB32_Premultiplied);

    const QVector<quint8> binA = binarize(ia);
    const QVector<quint8> binB = binarize(ib);
    QVector<DtEntry> nearB, nearA;
    chamferWithSources(binB, w, h, nearB);
    chamferWithSources(binA, w, h, nearA);

    // 全局相似变换 (旋转/缩放感知); 自校验不通过时 invalid, 走纯 DT 旧路径
    const GlobalMotion gm = fitGlobalMotion(binA, binB, w, h, t);

    QVector<qreal> alpha(static_cast<size_t>(w) * h, 0.0);
    const qreal radius = qMax(0.6, options.epsilon);

    auto stamp = [&](qreal cx, qreal cy) {
        const int x0 = qMax(0, int(cx - radius) - 1);
        const int x1 = qMin(w - 1, int(cx + radius) + 1);
        const int y0 = qMax(0, int(cy - radius) - 1);
        const int y1 = qMin(h - 1, int(cy + radius) + 1);
        for (int y = y0; y <= y1; ++y) {
            for (int x = x0; x <= x1; ++x) {
                const qreal d = qSqrt((x - cx) * (x - cx) + (y - cy) * (y - cy));
                const qreal value = qBound(0.0, radius + 0.5 - d, 1.0);
                qreal &slot = alpha[y * w + x];
                if (value > slot) slot = value;
            }
        }
    };

    for (int y = 0; y < h; ++y) {
        const QRgb *lineA = reinterpret_cast<const QRgb *>(ia.scanLine(y));
        for (int x = 0; x < w; ++x) {
            if (qAlpha(lineA[x]) <= 16) continue;
            const DtEntry &e = nearB[y * w + x];
            if (e.srcX < 0) continue;
            qreal px = x + t * (e.srcX - x);
            qreal py = y + t * (e.srcY - y);
            const GlobalMotion &m = gm;
            if (m.valid) {
                const qreal vx = x - m.cAx, vy = y - m.cAy;
                const qreal mx = m.cAx + t * (m.cBx - m.cAx) + m.sF * (m.cosF * vx - m.sinF * vy);
                const qreal my = m.cAy + t * (m.cBy - m.cAy) + m.sF * (m.sinF * vx + m.cosF * vy);
                px += m.weight * (mx - px);
                py += m.weight * (my - py);
            }
            stamp(px, py);
        }
    }

    for (int y = 0; y < h; ++y) {
        const QRgb *lineB = reinterpret_cast<const QRgb *>(ib.scanLine(y));
        for (int x = 0; x < w; ++x) {
            if (qAlpha(lineB[x]) <= 16) continue;
            const DtEntry &e = nearA[y * w + x];
            if (e.srcX < 0) continue;
            qreal px = x + (1.0 - t) * (e.srcX - x);
            qreal py = y + (1.0 - t) * (e.srcY - y);
            const GlobalMotion &m = gm;
            if (m.valid) {
                const qreal vx = x - m.cBx, vy = y - m.cBy;
                const qreal mx = m.cAx + t * (m.cBx - m.cAx) + m.sB * (m.cosB * vx - m.sinB * vy);
                const qreal my = m.cAy + t * (m.cBy - m.cAy) + m.sB * (m.sinB * vx + m.cosB * vy);
                px += m.weight * (mx - px);
                py += m.weight * (my - py);
            }
            stamp(px, py);
        }
    }

    for (int pass = 0; pass < options.blurPasses; ++pass) {
        boxBlur(alpha, w, h);
    }

    if (options.denoiseArea > 0) {
        denoiseField(alpha, w, h, options.denoiseArea);
    }

    QImage out(w, h, QImage::Format_ARGB32_Premultiplied);
    const QColor stroke = options.strokeColor;
    const int sr = stroke.red(), sg = stroke.green(), sb = stroke.blue();
    for (int y = 0; y < h; ++y) {
        QRgb *line = reinterpret_cast<QRgb *>(out.scanLine(y));
        const int row = y * w;
        for (int x = 0; x < w; ++x) {
            const int al = qRound(alpha[row + x] * 255);
            if (al <= 0) {
                line[x] = 0;
            } else {
                line[x] = qRgba(sr * al / 255, sg * al / 255, sb * al / 255, al);
            }
        }
    }
    return out;
}

} // namespace ReverieInbetween
