// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

namespace reverie {

// A moving sample enters once, before brush spacing, clipping and symmetry.
// Keep the rolling window identical for the Qt and portable stroke paths.
class StrokeSpeedWindow {
public:
    static constexpr double MinMovement = 1e-3;
    static constexpr double FullSpeedPxPerMs = 30.0;

    void reset() {
        m_count = 0;
        m_head = 0;
        m_meanDtMs = 4.16; // default sampling interval at 240 Hz
        m_hasMean = false;
        m_lastSpeedPxPerMs = 0.0;
    }

    double next(double dist, double rawDtMs) {
        // 超过 500ms 的长停顿重置历史窗口，防止停笔后再动分母爆炸
        if (rawDtMs > 500.0) {
            m_count = 0;
            m_head = 0;
            m_lastSpeedPxPerMs = 0.0;
            return 0.0;
        }

        // 更新采样间隔的滤波均值 (对应 KisFilteredRollingMean timeDiffsMean)
        if (rawDtMs >= 1.0 && rawDtMs <= 100.0) {
            m_meanDtMs = m_hasMean ? (0.8 * m_meanDtMs + 0.2 * rawDtMs) : rawDtMs;
            m_hasMean = true;
        }

        m_dist[m_head] = dist;
        m_head = (m_head + 1) % kWindowSize;
        if (m_count < kWindowSize) {
            ++m_count;
        }

        double totalDist = 0.0;
        double totalTimeMs = 0.0;
        int items = 0;
        for (int i = 0; i < m_count; ++i) {
            const int idx = (m_head - 1 - i + kWindowSize) % kWindowSize;
            totalDist += m_dist[idx];
            totalTimeMs += m_meanDtMs; // 对齐 kis_speed_smoother.cpp:152 (totalTime += avgTimeDiff)
            ++items;
            // 对齐 kis_speed_smoother.cpp:153: 至少 3 个样本且累计距离 >= 5px 即截断窗口
            if (items >= kMinSamples && totalDist >= kMinTrackingDistPx) {
                break;
            }
        }

        if (totalTimeMs > 0.0 && totalDist >= kMinTrackingDistPx) {
            m_lastSpeedPxPerMs = totalDist / totalTimeMs;
        }
        return m_lastSpeedPxPerMs;
    }

    double lastSpeedPxPerMs() const { return m_lastSpeedPxPerMs; }
    double meanDtMs() const { return m_meanDtMs; }

private:
    static constexpr int kWindowSize = 128; // 对齐 Krita 长历史回溯能力，防止 240Hz 慢画达不到 5px 门槛而锁定前速
    static constexpr int kMinSamples = 3;
    static constexpr double kMinTrackingDistPx = 5.0;

    double m_dist[kWindowSize] = {0.0};
    int m_head = 0;
    int m_count = 0;
    double m_meanDtMs = 4.16;
    bool m_hasMean = false;
    double m_lastSpeedPxPerMs = 0.0;
};
} // namespace reverie
