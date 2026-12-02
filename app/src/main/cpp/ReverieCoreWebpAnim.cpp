/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

#include "ReverieCoreWebpAnim.h"

#include <webp/encode.h>
#include <webp/mux.h>
#include <atomic>
#include <cstring>

namespace
{

WebPAnimEncoder *g_enc = nullptr;
WebPConfig g_config;
WebPData g_data;
int g_timestampMs = 0;
int g_w = 0, g_h = 0;
std::atomic<bool> g_cancelled{false};
bool g_active = false;

void resetState()
{
    if (g_enc) {
        WebPAnimEncoderDelete(g_enc);
        g_enc = nullptr;
    }
    WebPDataClear(&g_data);
    g_timestampMs = 0;
    g_cancelled.store(false, std::memory_order_relaxed);
    g_active = false;
}

} // namespace

namespace ReverieWebpAnim
{

bool start(int w, int h, bool lossless, int quality, int loopCount)
{
    resetState();
    if (w <= 0 || h <= 0 || w > 16383 || h > 16383) return false;
    WebPAnimEncoderOptions opts;
    if (!WebPAnimEncoderOptionsInit(&opts)) return false;
    opts.anim_params.loop_count = loopCount < 0 ? 1 : loopCount;
    opts.minimize_size = 1;
    g_enc = WebPAnimEncoderNew(w, h, &opts);
    if (!g_enc) return false;
    if (!WebPConfigInit(&g_config)) {
        resetState();
        return false;
    }
    g_config.lossless = lossless ? 1 : 0;
    g_config.quality = lossless ? 100.f : float(quality < 0 ? 0 : (quality > 100 ? 100 : quality));
    g_config.method = 4;
    if (!WebPValidateConfig(&g_config)) {
        resetState();
        return false;
    }
    g_w = w; g_h = h;
    g_active = true;
    return true;
}

bool addFrame(const quint8 *rgba, int width, int height, int stride, int durationMs)
{
    if (!g_active || g_cancelled.load(std::memory_order_relaxed) || !g_enc || !rgba) return false;
    if (width != g_w || height != g_h || stride < g_w * 4) return false;
    WebPPicture pic;
    if (!WebPPictureInit(&pic)) return false;
    pic.width = g_w;
    pic.height = g_h;
    if (pic.width <= 0 || pic.height <= 0) {
        WebPPictureFree(&pic);
        return false;
    }
    pic.use_argb = 1;
    if (!WebPPictureImportRGBA(&pic, rgba, stride)) {
        WebPPictureFree(&pic);
        return false;
    }
    const int ok = WebPAnimEncoderAdd(g_enc, &pic, g_timestampMs, &g_config);
    WebPPictureFree(&pic);
    if (!ok) return false;
    g_timestampMs += durationMs < 1 ? 1 : durationMs;
    return true;
}

QByteArray finish()
{
    if (!g_active || !g_enc) {
        resetState();
        return QByteArray();
    }
    QByteArray out;
    if (!g_cancelled.load(std::memory_order_relaxed)) {
        WebPAnimEncoderAdd(g_enc, nullptr, g_timestampMs, nullptr);
        if (WebPAnimEncoderAssemble(g_enc, &g_data) && g_data.bytes && g_data.size > 0) {
            out = QByteArray(reinterpret_cast<const char *>(g_data.bytes), int(g_data.size));
        }
    }
    resetState();
    return out;
}

void cancel()
{
    g_cancelled.store(true, std::memory_order_relaxed);
}

} // namespace ReverieWebpAnim