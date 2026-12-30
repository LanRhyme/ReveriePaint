/*
 * Pencil2D - Traditional Animation Software
 * Copyright (C) 2005-2007 Patrick Corrieri & Pascal Naidon
 * Copyright (C) 2012-2020 Matthew Chiawen Chang
 *
 * SPDX-License-Identifier: GPL-2.0-or-later
 * Adapted for ReveriePaint from Pencil2D core_lib/src/graphics/bitmap/inbetween.cpp
 * Desktop port of app/src/main/cpp/ReverieCoreInbetween.cpp.
 */
#include "DesktopPortableInbetween.h"

#include <algorithm>
#include <cmath>
#include <limits>

namespace reverie::desktop {
namespace {
constexpr double Pi = 3.14159265358979323846;
constexpr int16_t Background = -2, Unlabelled = -1;
constexpr int MaxComponents = 256;
constexpr double Radius = 1.2;
constexpr int MinArea = 6;

struct Moments {
    double area = 0, cx = 0, cy = 0, xx = 0, yy = 0, xy = 0;

    void add(int x, int y) {
        ++area;
        cx += x;
        cy += y;
    }
    void center() {
        cx /= area;
        cy /= area;
    }
    void accumulate(int x, int y) {
        const double dx = x - cx, dy = y - cy;
        xx += dx * dx;
        yy += dy * dy;
        xy += dx * dy;
    }
    double angle() const { return 0.5 * std::atan2(2 * xy, xx - yy); }
};

struct Similarity {
    double scale, angle, cosine, sine;

    Similarity(const Moments &a, const Moments &b) {
        scale = std::sqrt(b.area / a.area);
        angle = b.angle() - a.angle();
        // Principal axes are unoriented: use the shorter rotation modulo pi.
        if (angle > Pi / 2) angle -= Pi;
        if (angle < -Pi / 2) angle += Pi;
        cosine = std::cos(angle);
        sine = std::sin(angle);
    }

    int map(const Moments &a, const Moments &b, int x, int y, int w, int h) const {
        const double dx = x - a.cx, dy = y - a.cy;
        const int ix = int(std::lround(b.cx + scale * (cosine * dx - sine * dy)));
        const int iy = int(std::lround(b.cy + scale * (sine * dx + cosine * dy)));
        return ix < 0 || ix >= w || iy < 0 || iy >= h ? -1 : iy * w + ix;
    }
};

struct Rotation {
    float cosine, sine, scale;
};

struct Motion {
    bool valid = false;
    float ax = 0, ay = 0, bx = 0, by = 0, weight = 0;
    Rotation forward{}, backward{};

    Motion() = default;
    Motion(const Moments &a, const Moments &b, const Similarity &fit, double t, double confidence)
        : valid(true), ax(float(a.cx)), ay(float(a.cy)), bx(float(b.cx)), by(float(b.cy)),
          weight(float(std::clamp(confidence, 0.0, 1.0))) {
        const double k = 1 + t * (fit.scale - 1);
        const double f = t * fit.angle, r = (t - 1) * fit.angle;
        forward = {float(std::cos(f)), float(std::sin(f)), float(k)};
        backward = {float(std::cos(r)), float(std::sin(r)), float(k / fit.scale)};
    }

    void blend(int x, int y, bool reverse, double t, double &px, double &py) const {
        if (!valid) return;
        const Rotation &r = reverse ? backward : forward;
        const double dx = x - (reverse ? bx : ax), dy = y - (reverse ? by : ay);
        const double mx = ax + t * (bx - ax) + r.scale * (r.cosine * dx - r.sine * dy);
        const double my = ay + t * (by - ay) + r.scale * (r.sine * dx + r.cosine * dy);
        px += weight * (mx - px);
        py += weight * (my - py);
    }
};

template<class Visit>
void neighbours(int x, int y, int w, int h, Visit visit)
{
    for (int j = std::max(0, y - 1); j <= std::min(h - 1, y + 1); ++j) {
        for (int i = std::max(0, x - 1); i <= std::min(w - 1, x + 1); ++i) visit(j * w + i);
    }
}

struct Ink {
    int w, h;
    Moments all;
    std::vector<int16_t> labels;
    std::vector<Moments> parts;
    std::vector<Motion> motions;

    explicit Ink(const Raster &image) : w(image.width()), h(image.height()), labels(w * h, Background) {
        std::vector<Pixel> row(w);
        for (int y = 0; y < h; ++y) {
            image.readRow(y, row.data());
            for (int x = 0; x < w; ++x) {
                if ((row[x] >> 24) <= 16) continue;
                labels[y * w + x] = Unlabelled;
                all.add(x, y);
            }
        }
        if (!all.area) return;
        all.center();
        for (int y = 0; y < h; ++y) {
            for (int x = 0; x < w; ++x) {
                if (labels[y * w + x] != Background) all.accumulate(x, y);
            }
        }
    }

    void labelParts() {
        std::vector<int> stack, points;
        stack.reserve(size_t(all.area));
        points.reserve(size_t(all.area));
        for (int start = 0; start < w * h && parts.size() < MaxComponents; ++start) {
            if (labels[start] != Unlabelled) continue;
            const auto id = int16_t(parts.size());
            Moments part;
            points.clear();
            stack.push_back(start);
            labels[start] = id;
            while (!stack.empty()) {
                const int i = stack.back();
                stack.pop_back();
                points.push_back(i);
                const int x = i % w, y = i / w;
                part.add(x, y);
                neighbours(x, y, w, h, [&](int j) {
                    if (labels[j] != Unlabelled) return;
                    labels[j] = id;
                    stack.push_back(j);
                });
            }
            part.center();
            for (int i : points) part.accumulate(i % w, i / w);
            parts.push_back(part);
        }
        motions.resize(parts.size());
    }
};

// Validate the full warp against the other image before trusting an arc over
// the distance field. Count a destination pixel once for the global fit.
Motion globalMotion(const Ink &a, const Ink &b, double t)
{
    if (a.all.area < 16 || b.all.area < 16) return {};
    const Similarity fit(a.all, b.all);
    if (fit.scale < 0.25 || fit.scale > 4.0) return {};
    int hits = 0, area = int(b.all.area);
    std::vector<uint8_t> warped(a.labels.size());
    for (int y = 0; y < a.h; ++y) {
        for (int x = 0; x < a.w; ++x) {
            if (a.labels[y * a.w + x] == Background) continue;
            const int i = fit.map(a.all, b.all, x, y, a.w, a.h);
            if (i < 0 || warped[i]) continue;
            warped[i] = 1;
            if (b.labels[i] == Background) ++area;
            else ++hits;
        }
    }
    const double iou = double(hits) / area;
    if (iou < 0.55) return {};
    return Motion(a.all, b.all, fit, t, (iou - 0.55) / 0.25);
}

int bestMatch(const Moments &a, const Ink &b, const std::vector<bool> &used)
{
    if (a.area < 24) return -1;
    const double size = std::sqrt(a.area);
    int best = -1;
    double bestScore = std::numeric_limits<double>::max();
    for (int j = 0; j < int(b.parts.size()); ++j) {
        const auto &p = b.parts[j];
        if (used[j] || p.area < 24) continue;
        const double ratio = p.area / a.area;
        if (ratio < 0.35 || ratio > 2.8) continue;
        const double dx = p.cx - a.cx, dy = p.cy - a.cy;
        const double distance = std::sqrt(dx * dx + dy * dy);
        if (distance > 24 + 0.6 * size) continue;
        const double score = distance / size + std::abs(std::log(ratio));
        if (score < bestScore) {
            bestScore = score;
            best = j;
        }
    }
    return best;
}

void matchParts(Ink &a, Ink &b, double t)
{
    a.labelParts();
    b.labelParts();
    struct Match {
        int target;
        Similarity fit;
        int hits = 0, warped = 0;
    };
    std::vector<bool> used(b.parts.size());
    std::vector<std::optional<Match>> pairs(a.parts.size());
    for (size_t i = 0; i < a.parts.size(); ++i) {
        const int j = bestMatch(a.parts[i], b, used);
        if (j < 0) continue;
        used[j] = true;
        pairs[i] = Match{j, Similarity(a.parts[i], b.parts[j])};
    }

    // One scan instead of retaining a full list of pixels for every part.
    // Android's local validation counts each in-bounds source sample.
    for (int y = 0; y < a.h; ++y) {
        for (int x = 0; x < a.w; ++x) {
            const int id = a.labels[y * a.w + x];
            if (id < 0 || !pairs[id]) continue;
            auto &pair = *pairs[id];
            const int j = pair.target;
            const int p = pair.fit.map(a.parts[id], b.parts[j], x, y, a.w, a.h);
            if (p < 0) continue;
            ++pair.warped;
            if (b.labels[p] == j) ++pair.hits;
        }
    }
    for (size_t i = 0; i < pairs.size(); ++i) {
        if (!pairs[i]) continue;
        const auto &pair = *pairs[i];
        const int j = pair.target;
        const double iou = pair.hits / (pair.warped + b.parts[j].area - pair.hits);
        if (iou < 0.5) continue;
        a.motions[i] = b.motions[j] = Motion(a.parts[i], b.parts[j], pair.fit, t, (iou - 0.5) / 0.3);
    }
}

// At most 8191 diagonal steps are needed. Add costs as int so relaxation
// from the "unreached" sentinel cannot wrap around on large canvases.
constexpr int16_t Unreached = std::numeric_limits<int16_t>::max();
static_assert((MaxSide - 1) * 4 < Unreached);
struct Nearest {
    int16_t distance = Unreached, x = -1, y = -1;
};

void chamfer(const Ink &ink, std::vector<Nearest> &field)
{
    const int w = ink.w, h = ink.h;
    field.assign(ink.labels.size(), Nearest{});
    auto relax = [&](int i, int j, int step) {
        const int distance = field[j].distance + step;
        if (distance < field[i].distance) field[i] = {int16_t(distance), field[j].x, field[j].y};
    };
    // Preserve the 3-4 scan and tie order of ReverieCoreInbetween.
    for (int y = 0; y < h; ++y) {
        for (int x = 0; x < w; ++x) {
            const int i = y * w + x;
            if (ink.labels[i] != Background) {
                field[i] = {0, int16_t(x), int16_t(y)};
                continue;
            }
            if (x > 0) relax(i, i - 1, 3);
            if (y > 0) {
                relax(i, i - w, 3);
                if (x > 0) relax(i, i - w - 1, 4);
                if (x < w - 1) relax(i, i - w + 1, 4);
            }
        }
    }
    for (int y = h - 1; y >= 0; --y) {
        for (int x = w - 1; x >= 0; --x) {
            const int i = y * w + x;
            if (!field[i].distance) continue;
            if (x < w - 1) relax(i, i + 1, 3);
            if (y < h - 1) {
                relax(i, i + w, 3);
                if (x < w - 1) relax(i, i + w + 1, 4);
                if (x > 0) relax(i, i + w - 1, 4);
            }
        }
    }
}

void stamp(std::vector<double> &alpha, int w, int h, double cx, double cy)
{
    const int x0 = std::max(0, int(cx - Radius) - 1);
    const int x1 = std::min(w - 1, int(cx + Radius) + 1);
    const int y0 = std::max(0, int(cy - Radius) - 1);
    const int y1 = std::min(h - 1, int(cy + Radius) + 1);
    for (int y = y0; y <= y1; ++y) {
        for (int x = x0; x <= x1; ++x) {
            auto &slot = alpha[y * w + x];
            if (slot == 1.0) continue;
            const double dx = x - cx, dy = y - cy;
            const double coverage = Radius + 0.5 - std::sqrt(dx * dx + dy * dy);
            if (coverage > slot) slot = std::min(1.0, coverage);
        }
    }
}

void paintInk(const Ink &ink, const std::vector<Nearest> &field, const Motion &global,
              bool reverse, double t, std::vector<double> &alpha)
{
    const double step = reverse ? 1 - t : t;
    for (int y = 0; y < ink.h; ++y) {
        for (int x = 0; x < ink.w; ++x) {
            const int i = y * ink.w + x;
            const int id = ink.labels[i];
            if (id == Background || field[i].x < 0) continue;
            double px = x + step * (field[i].x - x), py = y + step * (field[i].y - y);
            const auto &motion = id >= 0 && ink.motions[id].valid ? ink.motions[id] : global;
            motion.blend(x, y, reverse, t, px, py);
            stamp(alpha, ink.w, ink.h, px, py);
        }
    }
}

void boxBlur(std::vector<double> &alpha, int w, int h)
{
    // One 3x3 pass, retaining just the previous input row before overwriting it.
    std::vector<double> above(alpha.begin(), alpha.begin() + w), result(w);
    for (int y = 0; y < h; ++y) {
        double *row = alpha.data() + y * w;
        const double *below = y == h - 1 ? row : row + w;
        for (int x = 0; x < w; ++x) {
            const int l = std::max(0, x - 1), r = std::min(w - 1, x + 1);
            result[x] = (above[l] + above[x] + above[r] +
                         row[l] + row[x] + row[r] +
                         below[l] + below[x] + below[r]) / 9;
        }
        std::copy_n(row, w, above.data());
        std::copy_n(result.data(), w, row);
    }
}

void denoise(std::vector<double> &alpha, int w, int h)
{
    std::vector<uint8_t> seen(alpha.size());
    std::vector<int> points;
    points.reserve(alpha.size());
    for (int start = 0; start < w * h; ++start) {
        if (alpha[start] <= 0.5 || seen[start]) continue;
        points.clear();
        points.push_back(start);
        seen[start] = 1;
        for (size_t p = 0; p < points.size(); ++p) {
            const int i = points[p];
            neighbours(i % w, i / w, w, h, [&](int j) {
                if (alpha[j] <= 0.5 || seen[j]) return;
                seen[j] = 1;
                points.push_back(j);
            });
        }
        if (points.size() < MinArea) {
            for (int i : points) alpha[i] = 0;
        }
    }
}
} // namespace

bool interpolateKeys(const Raster &a, const Raster &b, double t, Pixel strokeColor, Raster &output)
{
    const int w = a.width(), h = a.height();
    if (!validDimensions(w, h, 1) || !b.fits(w, h) || !output.fits(w, h) || !(t > 0 && t < 1)) return false;
    std::vector<double> alpha;
    {
        // Unlike Android, a missing endpoint must not turn a ripple into a
        // blank key: there is no matching ink to interpolate in that case.
        Ink first(a);
        if (!first.all.area) return false;
        Ink second(b);
        if (!second.all.area) return false;

        const auto global = globalMotion(first, second, t);
        matchParts(first, second, t);

        // Reuse one nearest-point map in both directions. Peak per-pixel
        // scratch is two 16-bit labels, one 6-byte map entry and one double.
        alpha.resize(w * h);
        std::vector<Nearest> field;
        chamfer(second, field);
        paintInk(first, field, global, false, t, alpha);
        chamfer(first, field);
        paintInk(second, field, global, true, t, alpha);
    }
    boxBlur(alpha, w, h);
    denoise(alpha, w, h);

    bool visible = false;
    const Pixel rgb = strokeColor & 0x00ffffffu;
    std::vector<Pixel> row(w);
    for (int y = 0; y < h; ++y) {
        for (int x = 0; x < w; ++x) {
            const Pixel coverage = Pixel(std::lround(alpha[y * w + x] * 255));
            row[x] = coverage ? (coverage << 24) | rgb : 0;
            visible |= coverage != 0;
        }
        output.putRow(y, row.data());
    }
    return visible;
}
} // namespace reverie::desktop
