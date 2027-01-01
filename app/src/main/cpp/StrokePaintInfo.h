/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * StrokePaintInfo.h - KisPaintInformation 统一构造入口
 *
 * 全部笔画路径 (镜像/点按/段/tail) 共用同一份 9 参构造约定:
 * 位置 / 压力(qBound 0..1) / tiltX / tiltY / rotation / 切向压力 0 / 透视 1 /
 * StrokeTimeContract::toKritaMs(timeSec) / 速度。
 * 时间入参一律是秒, 只在构造时换算成毫秒 (单位契约见 StrokeTimeContract.h)。
 * 随机源非空才挂接, 与既有各构造点的判空行为一致。
 */
#pragma once

#include <brushengine/kis_paint_information.h>
#include <QLineF>
#include <QPointF>
#include <QtGlobal>

#include "StrokeSpeedWindow.h"
#include "StrokeTimeContract.h"

namespace reverie {

class StrokeSpeedSmoother {
public:
    void reset(const QPointF &startPos = QPointF(), double startTimeSec = 0.0, bool hasStart = false) {
        m_window.reset();
        m_lastPos = startPos;
        m_lastTimeSec = startTimeSec;
        m_hasLast = hasStart;
    }

    // 在 dist < spacing 门禁之前对每个有效移动事件调用，返回平滑后的速度 (px/ms)
    qreal next(const QPointF &pos, double timeSec) {
        if (!m_hasLast) {
            reset(pos, timeSec, true);
            return 0.0;
        }
        const qreal dist = QLineF(m_lastPos, pos).length();
        if (dist < StrokeSpeedWindow::MinMovement) {
            return m_window.lastSpeedPxPerMs(); // 零距离重复点直接跳过，对齐 kis_speed_smoother.cpp:118
        }

        const double rawDtMs = (timeSec - m_lastTimeSec) * 1000.0;
        m_lastPos = pos;
        m_lastTimeSec = timeSec;

        return m_window.next(dist, rawDtMs);
    }

    qreal lastSpeedPxPerMs() const { return m_window.lastSpeedPxPerMs(); }
    void advanceLastTime(double timeSec) {
        if (m_hasLast && timeSec > m_lastTimeSec) m_lastTimeSec = timeSec;
    }
    qreal meanDtMs() const { return m_window.meanDtMs(); }

private:
    StrokeSpeedWindow m_window;
    QPointF m_lastPos;
    double m_lastTimeSec = 0.0;
    bool m_hasLast = false;
};

struct StrokePaintSample {
    QPointF pos;
    qreal pressure;
    qreal tiltX;
    qreal tiltY;
    qreal rotation;
    qreal timeSec;
};

// 两个样本之间的速度 (px/ms), 与旧公式同源:
// QLineF 求距 + StrokeTimeContract::speedPxPerMs (秒差, dt 下限 1e-4s)。
inline qreal speedBetween(const StrokePaintSample &a, const StrokePaintSample &b)
{
    return StrokeTimeContract::speedPxPerMs(QLineF(a.pos, b.pos).length(), a.timeSec, b.timeSec);
}

inline KisPaintInformation makePaintInfo(const StrokePaintSample &sample, qreal speedPxPerMs,
                                         const KisRandomSourceSP &random,
                                         const KisPerStrokeRandomSourceSP &perStroke)
{
    // 速度归一化: 上游 kis_painting_information_builder.cpp:137 以
    // m_maxAllowedSpeedValue=30 px/ms 把原始速度折算到 0..1
    // (KisDynamicSensorSpeed::value() 直接把 drawingSpeed() 当 0..1 曲线横坐标),
    // 这里对齐同一刻度, 避免 speed 传感器曲线被原始 px/ms 放大 30 倍。
    const qreal normalizedSpeed = qMin<qreal>(1.0, speedPxPerMs / StrokeSpeedWindow::FullSpeedPxPerMs);
    KisPaintInformation info(sample.pos,
                             qBound<qreal>(0.0, sample.pressure, 1.0),
                             sample.tiltX, sample.tiltY, sample.rotation,
                             0.0, 1.0,
                             StrokeTimeContract::toKritaMs(sample.timeSec),
                             normalizedSpeed);
    if (random) {
        info.setRandomSource(random);
    }
    if (perStroke) {
        info.setPerStrokeRandomSource(perStroke);
    } else {
        static const KisPerStrokeRandomSourceSP s_fallbackPerStroke(new KisPerStrokeRandomSource());
        info.setPerStrokeRandomSource(s_fallbackPerStroke);
    }
    return info;
}

} // namespace reverie
