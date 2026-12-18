// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <QByteArray>
#include <QMap>
#include <QTransform>
#include <QtEndian>
#include <cmath>

namespace LayerMotion {
inline const QString prefix = QStringLiteral("reverie.anim.motion.");
using Assets = QMap<QString, QByteArray>;
inline bool present(const Assets &assets)
{
    const auto it = assets.lowerBound(prefix);
    return it != assets.cend() && it.key().startsWith(prefix);
}

// Version 2 appends two cubic Bezier control points to each little-endian key.
inline int stride(const QByteArray &data)
{
    if (data.isEmpty()) return 0;
    return data[0] == 1 ? 32 : data[0] == 2 ? 48 : 0;
}
inline int count(const QByteArray &data)
{
    const int size = stride(data);
    if (!size || data.size() > 1 + 4096 * size || (data.size() - 1) % size) return 0;
    return (data.size() - 1) / size;
}
inline int frame(const QByteArray &data, int index)
{
    return qFromLittleEndian<qint32>(data.constData() + 1 + index * stride(data));
}
// See MotionBezier.map. The normalized frame is the x coordinate, not the curve parameter.
inline double bezier(double x, const double *p)
{
    if (x <= 0.0 || x >= 1.0) return x;
    auto axis = [](double u, double a, double b) {
        const double v = 1.0 - u;
        return 3 * v * u * (v * a + u * b) + u * u * u;
    };
    double lo = 0, hi = 1;
    for (int i = 0; i < 24; ++i) {
        const double mid = (lo + hi) * 0.5;
        const double value = axis(mid, p[0], p[2]);
        if (value == x) return axis(mid, p[1], p[3]);
        if (value < x) lo = mid;
        else hi = mid;
    }
    return axis((lo + hi) * 0.5, p[1], p[3]);
}
inline QTransform at(const QByteArray &data, int time)
{
    const int n = count(data);
    if (!n) return {};
    int lo = 0, hi = n;
    while (lo < hi) {
        const int mid = (lo + hi) / 2;
        if (frame(data, mid) <= time) lo = mid + 1;
        else hi = mid;
    }
    const int a = qMax(0, lo - 1), b = qMin(n - 1, lo);
    const int start = frame(data, a), end = frame(data, b);
    if (start < 0 || end < start || end > 1000000) return {};
    double t = end == start ? 0.0 : double(time - start) / (end - start);
    const char *left = data.constData() + 1 + stride(data) * a;
    const char *right = data.constData() + 1 + stride(data) * b;
    switch (qFromLittleEndian<qint32>(left + 28)) {
    case 0: break;
    case 1: t *= t; break;
    case 2: t *= 2 - t; break;
    case 3: t = t * t * (3 - 2 * t); break;
    case 4: t = 0; break;
    case 5: {
        if (stride(data) != 48) return {};
        double controls[4];
        for (int i = 0; i < 4; ++i) {
            controls[i] = qFromLittleEndian<float>(left + 32 + i * 4);
            if (!(controls[i] >= 0 && controls[i] <= 1)) return {};
        }
        t = bezier(t, controls);
        break;
    }
    default: return {};
    }
    double v[6];
    for (int i = 0; i < 6; ++i) {
        const double x = qFromLittleEndian<float>(left + 4 + i * 4);
        const double y = qFromLittleEndian<float>(right + 4 + i * 4);
        v[i] = x + (y - x) * t;
        if (!std::isfinite(v[i]) || std::abs(v[i]) > 1000000) return {};
    }
    if (v[2] < 0.01f || v[2] > 20) return {};
    QTransform transform;
    transform.translate(v[0] + v[4], v[1] + v[5]);
    transform.rotate(v[3]);
    transform.scale(v[2], v[2]);
    transform.translate(-v[4], -v[5]);
    return transform;
}
} // namespace LayerMotion
