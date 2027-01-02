/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

/* ============================================================
 * ReverieCoreRender.cpp - Rendering: composite projection to bitmap, flood fill, color pick, shapes
 * (part of the ReverieCore module split; shared helpers live in
 * ReverieCoreInternal.h, public API in ReverieCore.h)
 * ============================================================ */
#include <QScopeGuard>
#include <KisRegion.h>
#include <QRegion>
#include "ReverieCoreInternal.h"
#include "InfiniteEdit.h"
#include "LayerMotion.h"
#include "PixelAlpha.h"
#include "ReverieCoreLayerExtras.h"
#include "ReverieCoreFilterKernels.h"
#include "ReverieCoreColorSpaceHook.h"
#include "StrokePresentFastPath.h"
#include "RenderLockGate.h"
#include <kis_indirect_painting_support.h>
#include <kis_transparency_mask.h>
#include <KisEncloseAndFillPainter.h>
#include <android/log.h>
#include <kis_image_animation_interface.h>

namespace {
// 逐块处理的输入: 优先离散列表, 列表为空时退回总包围盒单块。
inline int dirtyRegionCount(const QVector<QRect> &list, const QRect &fallback)
{
    if (!list.isEmpty()) {
        return list.size();
    }
    return fallback.isEmpty() ? 0 : 1;
}

inline QRect dirtyRegionAt(const QVector<QRect> &list, const QRect &fallback, int i)
{
    return list.isEmpty() ? fallback : list.at(i);
}
} // namespace

// ============================================================
// 离散脏区列表
// ============================================================

void ReverieCore::addDirtyRegion(const QRect &r)
{
    if (r.isEmpty()) {
        return;
    }
    const int docW = m_document ? m_document->width() : m_docWidth;
    const int docH = m_document ? m_document->height() : m_docHeight;
    if (docW <= 0 || docH <= 0) {
        return;
    }
    const QRect docRect(0, 0, docW, docH);
    const QRect clipped = r.intersected(m_infiniteCanvas ? paintingBounds() : docRect);
    if (clipped.isEmpty()) {
        return;
    }
    // 整幅画布脏: 列表收敛成这一块 (其余块都是它的子集, 留着只会重复合成)
    if (clipped == docRect) {
        m_dirtyRects.clear();
        m_dirtyRects.append(clipped);
        return;
    }

    reverie::DirtyRectList list;
    list.count = qMin(m_dirtyRects.size(), reverie::DirtyRectList::kCapacity);
    for (int i = 0; i < list.count; ++i) {
        const QRect &q = m_dirtyRects.at(i);
        list.rects[i] = reverie::DirtyRect{q.x(), q.y(), q.width(), q.height()};
    }
    reverie::appendOrCoalesce(list,
                              reverie::DirtyRect{clipped.x(), clipped.y(), clipped.width(), clipped.height()},
                              reverie::DirtyRectList::kCapacity);
    m_dirtyRects.resize(list.count);
    for (int i = 0; i < list.count; ++i) {
        const reverie::DirtyRect &d = list.rects[i];
        m_dirtyRects[i] = QRect(d.x, d.y, d.w, d.h);
    }
}

// ============================================================
// 运笔静态底图
// ============================================================

void ReverieCore::bakeStaticUnderlay(const QRect &r)
{
    const int stopIdx = strokeStaticUnderlayStop(*this);
    // 渲染线程与核心线程共享 m_document / m_staticUnderlay: 入口判空后另一线程仍可能
    // 换文档或调用 invalidateStaticUnderlay 把成员清成空 SP。全程持本地引用, 避免
    // "判空通过 -> 下一行对空 KisSharedPtr 解引用" 触发 Krita 的 Q_ASSERT(d) 整进程 SIGABRT
    // (1.6.2 线上 34af6991ae 的 abort 就在这条链上)。
    KisImageSP image = m_document;
    if (!image || r.isEmpty() || stopIdx <= 0) {
        return;
    }

    // 底图记的是 [0, stopIdx) 那摞下层的像素: 上界换了、图层换了 (或换了文档) 就整体作废。
    if (m_staticUnderlayTop != stopIdx || m_staticUnderlayDoc != image.data() || m_staticUnderlayLayer != m_currentLayer) {
        invalidateStaticUnderlay();
        m_staticUnderlayTop = stopIdx;
        m_staticUnderlayLayer = m_currentLayer;
        m_staticUnderlayDoc = image.data();
    }
    if (!m_staticUnderlay) {
        m_staticUnderlay = new KisPaintDevice(image->colorSpace());
    }
    // 再取一次本地引用: 上面几行之间渲染线程没有机会把成员清掉, 但后面循环里
    // compositeLayersRange 可能让出控制权, 统一用本地引用最稳。
    KisPaintDeviceSP underlay = m_staticUnderlay;
    if (!underlay) {
        return;
    }

    const QRect docRect(0, 0, image->width(), image->height());
    const QRect clip = r.intersected(docRect);
    if (clip.isEmpty()) {
        return;
    }

    const KoColor defaultBg = image->defaultProjectionColor();
    const bool hasBg = (defaultBg.opacityU8() > 0);

    // 一行里连续缺失的宏瓦片并成一段一起合成; 碰到已烘焙的瓦片先把攒着的那段冲掉,
    // 否则段会跨过已烘焙的瓦片, 把它也清掉重算 (白算一遍)。
    const int tile = kStaticUnderlayTile;
    for (int ty = clip.top() / tile; ty <= clip.bottom() / tile; ++ty) {
        QRect rowSpan;
        for (int tx = clip.left() / tile; tx <= clip.right() / tile; ++tx) {
            const quint64 key = (quint64(quint32(ty)) << 32) | quint64(quint32(tx));
            if (m_staticUnderlayTiles.contains(key)) {
                if (!rowSpan.isEmpty()) {
                    if (hasBg) {
                        underlay->fill(rowSpan, defaultBg);
                    } else {
                        underlay->clear(rowSpan);
                    }
                    compositeLayersRange(underlay, 0, stopIdx, rowSpan);
                    rowSpan = QRect();
                }
                continue;
            }
            m_staticUnderlayTiles.insert(key);
            const QRect tc = QRect(tx * tile, ty * tile, tile, tile).intersected(docRect);
            if (!tc.isEmpty()) {
                rowSpan = rowSpan.isEmpty() ? tc : rowSpan.united(tc);
            }
        }
        if (!rowSpan.isEmpty()) {
            if (hasBg) {
                underlay->fill(rowSpan, defaultBg);
            } else {
                underlay->clear(rowSpan);
            }
            compositeLayersRange(underlay, 0, stopIdx, rowSpan);
        }
    }
}

void ReverieCore::compositeDirtyRegions(KisPaintDeviceSP out)
{
    KisImageSP image = m_document;
    if (!out || !image) {
        return;
    }
    const QRect docRect(0, 0, image->width(), image->height());
    // A source dirty rectangle no longer bounds its transformed output. Expand only while
    // a live layer actually moves, leaving ordinary documents on the sparse tile path.
    if (!m_dirtyRect.isEmpty() && m_dirtyRect != docRect && LayerMotion::present(m_revAssets)) {
        const int frame = animationCurrentTime();
        for (const auto &entry : std::as_const(m_layers)) {
            const auto it = m_revAssets.constFind(LayerMotion::prefix + entry.uuid);
            if (it != m_revAssets.cend() && !LayerMotion::at(it.value(), frame).isIdentity()) {
                setDirtyFullFrame();
                break;
            }
        }
    }
    const int stopIdx = strokeStaticUnderlayStop(*this);
    const int n = dirtyRegionCount(m_dirtyRects, m_dirtyRect);
    const KoColor defaultBg = image->defaultProjectionColor();
    const bool hasBg = (defaultBg.opacityU8() > 0);

    if (stopIdx > 0) {
        // [0, stopIdx) 由静态底图提供: COMPOSITE_COPY 覆盖 r 内全部像素 (不必先 clear), 再从
        // stopIdx 往上合成当前单元与上方可见层, 与从 0 全量合成逐像素一致。
        // COPY 的 painter 只在循环外建一次; bakeStaticUnderlay 会按需创建底图, 所以先烘焙再判空。
        // 每块必须"COPY 之后紧接着合成上层": 离散脏区合并后可能互相重叠, 若先把所有块 COPY 完
        // 再统一合成上层, 重叠处的上层会被叠两遍 (半透明/叠加模式下颜色错)。
        KisPainter copyPainter(out);
        copyPainter.setCompositeOpId(COMPOSITE_COPY);
        for (int i = 0; i < n; ++i) {
            const QRect r = dirtyRegionAt(m_dirtyRects, m_dirtyRect, i).intersected(docRect);
            if (r.isEmpty()) {
                continue;
            }
            bakeStaticUnderlay(r);
            // 本地快照: 烘焙后成员仍可能被核心线程的 invalidate 清掉
            KisPaintDeviceSP baked = m_staticUnderlay;
            if (baked) {
                copyPainter.bitBlt(r.topLeft(), baked, r);
                compositeLayersRange(out, stopIdx, m_layers.size(), r);
            } else {
                if (hasBg) {
                    out->fill(r, defaultBg);
                } else {
                    out->clear(r);
                }
                compositeLayersRange(out, 0, m_layers.size(), r);
            }
        }
        copyPainter.end();
        return;
    }

    for (int i = 0; i < n; ++i) {
        const QRect r = dirtyRegionAt(m_dirtyRects, m_dirtyRect, i).intersected(docRect);
        if (r.isEmpty()) {
            continue;
        }
        if (hasBg) {
            out->fill(r, defaultBg);
        } else {
            out->clear(r);
        }
        compositeLayersRange(out, 0, m_layers.size(), r);
    }
}

bool ReverieCore::hasSpecialCompositeLayer(int startIdx, int endIdx) const
{
    if (LayerMotion::present(m_revAssets)) return true;
    const int n = m_layers.size();
    const int s = qMax(0, startIdx);
    const int e = (endIdx < 0 || endIdx > n) ? n : endIdx;
    for (int i = s; i < e; ++i) {
        const LayerEntry &le = m_layers[i];
        // 原生 KisTransparencyMask 由 Krita 投影 (KisLayer::applyMasks) 自动调制,
        // 不再是必须走自定义合成的"特殊层"; 仅描边图层与旧式 RGBA 标记蒙版
        // (非 KisMask 的颜料层, 原生投影不认识) 仍需自定义合成。
        const bool legacyPaintMask = le.nodeType == NodeTypeTransparencyMask &&
                                     !dynamic_cast<const KisMask *>(le.node);
        if (le.visible && (le.isStrokeLayer || le.nodeType == NodeTypeStroke || legacyPaintMask)) {
            return true;
        }
    }
    return false;
}

KisPaintDeviceSP ReverieCore::mergedProjectionDevice(const QRect &region, bool refreshNative)
{
    KisImageSP image = m_document ? m_document : KisImageSP();
    if (!image) {
        return KisPaintDeviceSP();
    }
    const QRect docRect(0, 0, image->width(), image->height());
    const QRect rect = region.isEmpty() ? docRect : region.intersected(paintingBounds());
    if (rect.isEmpty()) {
        return KisPaintDeviceSP();
    }
    if (m_infiniteCanvas || hasSpecialCompositeLayer()) {
        KisPaintDeviceSP compDev(new KisPaintDevice(image->colorSpace()));
        const KoColor defaultBg = image->defaultProjectionColor();
        if (defaultBg.opacityU8() > 0) {
            compDev->fill(rect, defaultBg);
        } else {
            compDev->clear(rect);
        }
        compositeLayersRange(compDev, 0, m_layers.size(), rect);
        return compDev;
    }
    if (refreshNative) {
        recompositeProjection();
    } else if (reverie::mayWaitForImage(image->locked())) {
        image->waitForDone();
    }
    return image->projection();
}

// ============================================================
// 笔触进行中的洋葱皮
// ============================================================

KisPaintDeviceSP ReverieCore::strokeOnionProjection(int layerIndex)
{
    KisImageSP image = m_document;
    if (!image || layerIndex < 0 || layerIndex >= m_layers.size()) return KisPaintDeviceSP();

    KisPaintLayer *pl = dynamic_cast<KisPaintLayer *>(m_layers[layerIndex].node);
    if (!pl || !pl->onionSkinEnabled()) return KisPaintDeviceSP();

    KisPaintDeviceSP src = pl->paintDevice();
    if (!src) return KisPaintDeviceSP();

    // 关键帧总数 <= 1 时 Krita 自己也不画洋葱皮 (copyOriginalToProjection 的同款
    // 判据), 这里保持一致, 免得出现"引擎投影没有、笔触叠加却有"的双标
    KisRasterKeyframeChannel *channel =
        dynamic_cast<KisRasterKeyframeChannel *>(src->keyframeChannel());
    if (!channel || channel->keyframeCount() <= 1) return KisPaintDeviceSP();

    const int time = image->animationInterface()->currentTime();
    const int seq = KisOnionSkinCompositor::instance()->configSeqNo();

    // 缓存校验: 时间 / 配置代际 / 通道结构三者任一变化就重算。
    // 笔画只改像素, 这三样在整个笔画期间都不动, 所以一笔只合成一次。
    if (m_strokeOnionCacheDirty || time != m_strokeOnionCacheTime ||
        seq != m_strokeOnionCacheSeq) {
        m_strokeOnionCache.clear();
        m_strokeOnionCacheTime = time;
        m_strokeOnionCacheSeq = seq;
        m_strokeOnionCacheDirty = false;
    }

    auto it = m_strokeOnionCache.constFind(layerIndex);
    if (it != m_strokeOnionCache.constEnd()) {
        return it.value();
    }

    KisOnionSkinCompositor *compositor = KisOnionSkinCompositor::instance();
    const QRect extent = compositor->calculateExtent(src);
    m_strokeOnionCacheExtent.insert(layerIndex, extent);
    if (extent.isEmpty()) {
        m_strokeOnionCache.insert(layerIndex, KisPaintDeviceSP());
        return KisPaintDeviceSP();
    }

    KisPaintDeviceSP skins(new KisPaintDevice(src->colorSpace()));
    compositor->composite(src, skins, extent);
    m_strokeOnionCache.insert(layerIndex, skins);
    return skins;
}

// 洋葱皮投影的覆盖范围, 供 compositeLayersRange 快速跳过"脏区碰不到洋葱皮"
// 的绝大多数情况 (笔画在当前位置画, 邻帧叠影往往在别处)。
QRect ReverieCore::strokeOnionExtent(int layerIndex)
{
    return m_strokeOnionCacheExtent.value(layerIndex, QRect());
}

// 复用的拼装设备。每次使用前必须把 [r] 范围清干净:
//   - 上一图层/上一帧在这里留下的像素不清掉就会叠出重影
//     (用户看到的"多渲染几层洋葱皮"正是旧像素没清);
//   - 但 clear 只需覆盖这次的脏区 r, 不必清整块画布。
// 复用设备本身省掉的是 KisPaintDevice 的构造/析构 (tile manager 那一坨),
// 那才是掉帧的主因; clear(r) 走的是 tile 级 memset, 相对廉价。
KisPaintDeviceSP ReverieCore::strokeMergeScratchDevice()
{
    KisImageSP image = m_document;
    if (!image) {
        return KisPaintDeviceSP();
    }
    if (!m_strokeMergeScratch) {
        m_strokeMergeScratch = new KisPaintDevice(image->colorSpace());
    }
    return m_strokeMergeScratch;
}

KisPaintDeviceSP ReverieCore::strokeMergeScratch(const QRect &r)
{
    KisPaintDeviceSP scratch = strokeMergeScratchDevice();
    if (!scratch) {
        return KisPaintDeviceSP();
    }
    scratch->clear(r);
    return scratch;
}

KisPaintDeviceSP ReverieCore::strokeOutScratch(const QRect &r)
{
    // 旧条件 `!m_strokeOutScratch || !m_document` 在文档为空时反而去解引用 m_document:
    // 这里先判空返回, 把"换/关文档瞬间渲染线程仍有一帧在跑"降级成空帧而不是崩溃。
    KisImageSP image = m_document;
    if (!image) {
        return KisPaintDeviceSP();
    }
    if (!m_strokeOutScratch) {
        m_strokeOutScratch = new KisPaintDevice(image->colorSpace());
    }
    m_strokeOutScratch->clear(r);
    return m_strokeOutScratch;
}

KisPaintDeviceSP ReverieCore::borrowScratchDevice(const QRect &r)
{
    if (!m_document) return nullptr;
    if (m_scratchPoolIndex >= m_scratchPool.size()) {
        m_scratchPool.append(new KisPaintDevice(m_document->colorSpace()));
    }
    KisPaintDeviceSP dev = m_scratchPool[m_scratchPoolIndex++];
    dev->clear(r);
    return dev;
}

void ReverieCore::returnScratchDevice()
{
    if (m_scratchPoolIndex > 0) {
        --m_scratchPoolIndex;
    }
}

namespace {
struct ScratchDeviceGuard {
    ReverieCore *core;
    KisPaintDeviceSP dev;
    ScratchDeviceGuard(ReverieCore *c, const QRect &r)
        : core(c), dev(c ? c->borrowScratchDevice(r) : nullptr) {}
    ~ScratchDeviceGuard() {
        if (core) core->returnScratchDevice();
    }
    KisPaintDeviceSP device() const { return dev; }
};
}

bool ReverieCore::renderToBuffer(quint8 *buffer, int w, int h, bool forceFull)
{
    KisImageSP image = m_document;
    if (!image || !buffer || w <= 0 || h <= 0) {
        return false;
    }

    const int iw = image->width();
    const int ih = image->height();

    // The Kotlin side renders into one persistent buffer and reallocates it
    // only on document/viewport size changes. A reallocation (forceFull, set
    // whenever a fresh buffer is handed in) or a different buffer size
    // invalidates the incremental state kept for the previous buffer: force
    // a full-frame rewrite and re-init the dirty tracking.
    const bool bufReset = forceFull || m_renderBufW != w || m_renderBufH != h;
    if (bufReset) {
        m_renderBufW = w;
        m_renderBufH = h;
        m_bitmapInited = false;
        setDirtyFullFrame(QRect(0, 0, iw, ih));
    }

    // Solo mode is a pure render-time filter: composite only the keep layers
    // (soloed + ancestors + descendants + background) into a fresh device and
    // read from that instead of the full projection. No layer state is ever
    // modified, so closing solo restores the document exactly and solo can
    // never corrupt the canvas render or the undo stack.
    reverie::PerfTimer perf("renderToBuffer");
    KisPaintDeviceSP proj;
    // 锁图 (对称笔画撤销宏) 时只读 locked() (无副作用), 不查询调度器, 也不 waitForDone
    // (见 RenderLockGate.h)。锁住时放行同步合成, 保证主笔与实时镜像脏区每帧上屏。
    const reverie::RenderGate gate =
        reverie::renderGateFor(image->locked(), [&] { return image->isIdle(); });
    if (gate.waitForMerger) {
        // If Krita's background async scheduler is actively updating projection (e.g. undo/redo,
        // committed layer opacity/blend/visibility), wait for it to settle first so projection tiles
        // are not concurrently written to by multiple threads (prevents KisTiledExtentManager SIGABRT).
        image->waitForDone();
    }

    // Attach only while composing a display frame. Saves and layer snapshots
    // must never see the in-flight vector stroke as committed layer pixels.
    auto *inkLayer = attachVectorPreview();
    const auto detachInk = qScopeGuard([this, inkLayer] {
        m_vectorTrimDisplay.clear();
        if (inkLayer) inkLayer->setTemporaryTarget(nullptr);
    });
    if (m_soloedNode) {
        proj = compositeSoloProjection();
    } else {
        proj = image->projection();
        // If Krita's async merger just ran to completion (gate.waitForMerger), the projection device is already
        // fully composited by Krita's native merger and clean. We do NOT need to re-clear and re-composite.
        // Fast synchronous compositeLayersRange is used when the background scheduler is idle:
        // 1) Active in-stroke drawing (m_drawing)
        // 2) Visible stroke layers requiring real-time stroke synchronization
        // 3) Pen-up final stroke completion or direct slider drag previews (!m_dirtyRect.isEmpty())
        const bool hasSpecial = hasSpecialCompositeLayer();
        const bool haveDirtyWork =
            m_drawing || hasSpecial || !m_dirtyRect.isEmpty() || !m_nativeProjectionValid;
        if (haveDirtyWork && !m_liquifyProjectionClean) {
            // 逐块合成离散脏区, 不再先把几处笔迹并成一个大包围盒再整体合成。
            compositeDirtyRegions(proj);
        }
        m_liquifyProjectionClean = false;
        m_nativeProjectionValid = false;
    }
    perf.phase("composite");
    if (!proj) {
        return false;
    }

    // 1:1 Native Resolution Rendering Path (Direct Krita GPU Engine Alignment)
    if (w == iw && h == ih) {
        // 预览基座(残影修复): 液化预览期间目标图层的像素由预览自己提供, 所以这里必须先把
        // "不含目标图层"的底图写回这块区域 —— 顺序在 blendLiquifyPreview / 覆盖层之前。
        // 少了这一步, 被形变搬走的原始像素会留在原地透出来(透明画布上就是残影)。
        // Phase 2A-2: 预览叠加 (只有在 debug 开关打开且预览有内容时才非空) —— 把低分辨率形变
        // 预览混进刚写好的缓冲区域, 于是旋转/缩放/平移都沿用画布自身的变换。
        // Phase 2B: 主机侧(AGSL)绘制时引擎不叠加, 否则会和 GPU 覆盖层叠两次。
        const bool blendPreview = !m_liquifyPreviewOut.isEmpty() && !liquifyPreviewHostDraw();
        // compositeSoloProjection() marks full frame dirty on rebuild; subsequent
        // frames only recomposite & read back discrete dirty regions.
        if (!m_bitmapInited || m_dirtyRect == QRect(0, 0, iw, ih)) {
            // Full frame update: direct in-place read and SIMD conversion
            readLiquifyDisplayRegion(proj, buffer, QRect(0, 0, iw, ih));
            PixelAlpha::toDisplayRows(buffer, iw * 4, buffer, w * 4, iw, ih);
            m_bitmapInited = true;
            m_lastWrittenRect = QRect(0, 0, w, h);
            if (blendPreview) {
                blendLiquifyPreview(buffer, w, h, m_lastWrittenRect);
            }
        } else if (m_dirtyRect.isNull()) {
            // Nothing painted since the last render and the buffer already
            // holds a complete frame: skip the write and report a no-op so
            // the caller can drop the (identical) display flip instead of
            // re-drawing the canvas for unchanged pixels.
            clearDirtyRegions();
            m_lastWrittenRect = QRect();
            return false;
        } else {
            // 逐块增量更新, 每块按自己的精确像素边界读回并转换 (无取整缝隙/错位)。
            // 预览也逐块叠加: 并集里的空洞本帧没有重读, 在那里再叠一次会重复混合。
            // m_lastWrittenRect 是本帧实际写过的并集。
            const QRect imageRect(0, 0, iw, ih);
            QRect written;
            const int count = dirtyRegionCount(m_dirtyRects, m_dirtyRect);
            for (int i = 0; i < count; ++i) {
                const QRect r = dirtyRegionAt(m_dirtyRects, m_dirtyRect, i).intersected(imageRect);
                if (r.isEmpty()) {
                    continue;
                }
                const size_t req = size_t(r.width()) * r.height() * 4;
                if (size_t(m_subRegionBuffer.size()) < req) {
                    m_subRegionBuffer.resize(req);
                }
                readLiquifyDisplayRegion(proj, reinterpret_cast<quint8 *>(m_subRegionBuffer.data()), r);
                quint8 *dst = buffer + size_t(r.y()) * (w * 4) + size_t(r.x()) * 4;
                PixelAlpha::toDisplayRows(reinterpret_cast<const quint8 *>(m_subRegionBuffer.constData()), r.width() * 4,
                                   dst, w * 4, r.width(), r.height());
                if (blendPreview) {
                    blendLiquifyPreview(buffer, w, h, r);
                }
                written = written.isNull() ? r : written.united(r);
            }
            m_lastWrittenRect = written;
        }
        clearDirtyRegions();
        return true;
    }

    perf.phase("read1to1");
    // Scaled viewport fallback path (if buffer size != document size). The
    // display buffer persists across frames exactly like the 1:1 path, so the
    // scaled dirty region is blitted straight into it — the old full-frame
    // staging copy out of m_displayImage (w*h*4 bytes per render, plus the
    // same again resident for a 4096px doc) is gone.
    const qreal sx = qreal(w) / iw;
    const qreal sy = qreal(h) / ih;

    if (m_dirtyRect.isEmpty()) {
        // Nothing changed since the last render. bufReset above always sets a
        // full dirty rect, so an empty rect here means the buffer is complete:
        // report a no-op so the caller skips the display flip.
        m_lastWrittenRect = QRect();
        return false;
    }

    // 逐块缩放后贴回, 每块的两端都走同一条 round(edge*scale) 映射规则。
    // 预览逐块叠加 (理由同 1:1 路径); m_lastWrittenRect 是本帧实际写过的并集。
    const auto mapX = [&](int v) { return qRound(v * sx); };
    const auto mapY = [&](int v) { return qRound(v * sy); };
    const QRect imageRect(0, 0, iw, ih);
    QRect written;
    const int count = dirtyRegionCount(m_dirtyRects, m_dirtyRect);
    for (int i = 0; i < count; ++i) {
        const QRect r = dirtyRegionAt(m_dirtyRects, m_dirtyRect, i).intersected(imageRect);
        if (r.isEmpty()) {
            continue;
        }
        const int targetX = mapX(r.x());
        const int targetY = mapY(r.y());
        const int targetW = mapX(r.x() + r.width()) - targetX;
        const int targetH = mapY(r.y() + r.height()) - targetY;
        if (targetW <= 0 || targetH <= 0) {
            continue;
        }
        const size_t req = size_t(r.width()) * r.height() * 4;
        if (size_t(m_subRegionBuffer.size()) < req) {
            m_subRegionBuffer.resize(req);
        }
        quint8 *scratch = reinterpret_cast<quint8 *>(m_subRegionBuffer.data());
        readLiquifyDisplayRegion(proj, scratch, r);
        QImage subBgra(scratch, r.width(), r.height(), r.width() * 4, QImage::Format_RGBA8888_Premultiplied);
        PixelAlpha::toDisplayRows(scratch, r.width() * 4, scratch, r.width() * 4, r.width(), r.height());
        const QImage scaled = (subBgra.width() != targetW || subBgra.height() != targetH)
                ? subBgra.scaled(targetW, targetH, Qt::IgnoreAspectRatio, Qt::SmoothTransformation)
                : subBgra;
        if (scaled.isNull()) {
            continue;
        }
        const QRect vp(targetX, targetY, scaled.width(), scaled.height());
        const QRect clip = vp.intersected(QRect(0, 0, w, h));
        if (clip.isEmpty()) {
            continue;
        }
        for (int y = clip.top(); y <= clip.bottom(); ++y) {
            memcpy(buffer + size_t(y) * (w * 4) + clip.left() * 4,
                   scaled.constScanLine(y - vp.y()) + (clip.left() - vp.x()) * 4,
                   size_t(clip.width()) * 4);
        }
        if (!m_liquifyPreviewOut.isEmpty() && !liquifyPreviewHostDraw()) {
            blendLiquifyPreview(buffer, w, h, clip);
        }
        written = written.isNull() ? clip : written.united(clip);
    }
    m_lastWrittenRect = written;
    clearDirtyRegions();
    perf.phase("scale");
    return true;
}

// True when a render was skipped because the async recomposite is still
// running but dirty content is waiting (the Kotlin side retries in ~8ms).
bool ReverieCore::renderPendingDirty() const
{
    return m_document && !m_dirtyRect.isNull();
}

// ============================================================
// 512 显示瓦片网格
//
// renderToBuffer 是"一整张缓冲"的契约: 每帧 lockPixels 的是一整幅画布, HWUI 也就必须
// 整张重传纹理 (4K 下 33 MB/帧)。下面两个入口把它拆成"一帧准备一次 + 每块瓦片各写各的":
// 投影与脏区在一帧内只算一次, 但 lockPixels 的目标缓冲只有 512x512, 于是未被脏区命中
// 的瓦片位图引用不变, HWUI 直接复用显存里的旧纹理。
// ============================================================

int ReverieCore::beginTileFrame(QRect *outRects, int cap)
{
    m_tileFrameProjection = KisPaintDeviceSP();
    if (!outRects || cap <= 0) {
        return 0;
    }
    KisImageSP image = m_document;
    if (!image) {
        return 0;
    }
    const int iw = image->width();
    const int ih = image->height();
    if (iw <= 0 || ih <= 0) {
        return 0;
    }

    reverie::PerfTimer perf("tileFramePrep");
    // 与 renderToBuffer 同一套准备: 锁图时放行同步合成脏区, 未锁且调度器忙才等待
    const reverie::RenderGate gate =
        reverie::renderGateFor(image->locked(), [&] { return image->isIdle(); });
    if (gate.waitForMerger) {
        image->waitForDone();
    }
    perf.phase("waitMerger");

    if (m_infiniteCanvas) {
        const int count = dirtyRegionCount(m_dirtyRects, m_dirtyRect);
        int n = 0;
        for (int i = 0; i < count; ++i) {
            const QRect r = dirtyRegionAt(m_dirtyRects, m_dirtyRect, i);
            if (r.contains(QRect(0, 0, iw, ih))) {
                outRects[0] = paintingBounds();
                n = 1;
                break;
            }
            if (n < cap) outRects[n++] = r;
            else outRects[cap - 1] |= r;
        }
        clearDirtyRegions();
        return n;
    }

    KisPaintDeviceSP proj;
    // Attach only while composing a display frame. Saves and layer snapshots
    // must never see the in-flight vector stroke as committed layer pixels.
    auto *inkLayer = attachVectorPreview();
    const auto detachInk = qScopeGuard([this, inkLayer] {
        m_vectorTrimDisplay.clear();
        if (inkLayer) inkLayer->setTemporaryTarget(nullptr);
    });
    if (m_soloedNode) {
        proj = compositeSoloProjection();
    } else {
        proj = image->projection();
        const bool hasSpecial = hasSpecialCompositeLayer();
        const bool haveDirtyWork =
            m_drawing || hasSpecial || !m_dirtyRect.isEmpty() || !m_nativeProjectionValid;
        if (haveDirtyWork && !m_liquifyProjectionClean) {
            compositeDirtyRegions(proj);
        }
        m_liquifyProjectionClean = false;
        m_nativeProjectionValid = false;
    }
    perf.phase("composite");
    if (!proj) {
        return 0;
    }
    m_tileFrameProjection = proj;

    int n = 0;
    const QRect docRect(0, 0, iw, ih);
    const int count = dirtyRegionCount(m_dirtyRects, m_dirtyRect);
    for (int i = 0; i < count; ++i) {
        const QRect r = dirtyRegionAt(m_dirtyRects, m_dirtyRect, i).intersected(docRect);
        if (r.isEmpty()) {
            continue;
        }
        if (n < cap) {
            outRects[n++] = r;
        } else {
            // 块数超过调用方容量: 剩余部分并进最后一块, 不能丢脏区。
            outRects[cap - 1] = outRects[cap - 1].united(r);
        }
    }
    // 脏区在这里一次性取走: 同一帧后面的每个瓦片都拿同一份快照, 不会因为先写的
    // 瓦片清了脏区而漏掉后面的。
    clearDirtyRegions();
    return n;
}

QColor ReverieCore::infinitePaperColor() const
{
    if (!m_document || m_soloedNode) return QColor(Qt::transparent);
    return m_document->defaultProjectionColor().toQColor();
}

// Each output tile has a bounded working set even when zoomed far out. Composite only
// populated 512px source blocks, never the bounding rectangle between distant islands.
bool ReverieCore::renderInfiniteTileToBuffer(quint8 *dst, int w, int h, int x, int y, int sample)
{
    if (w <= 0 || h <= 0 || w > 1024 || h > 1024) return false;
    return renderInfiniteTileRegion(dst, w, h, x, y, sample, QRect(0, 0, w, h));
}

bool ReverieCore::renderInfiniteTileRegion(quint8 *dst, int w, int h, int x, int y, int sample, const QRect &local)
{
    if (!m_document || !m_infiniteCanvas || !dst || w <= 0 || h <= 0 || w > 1024 || h > 1024 ||
        sample < 1 || sample > 64 || (sample & (sample - 1)) || !paintingBounds().contains(x, y)) return false;
    if (local.isEmpty() || !QRect(0, 0, w, h).contains(local)) return false;
    QImage target(dst, w, h, w * 4, QImage::Format_RGBA8888_Premultiplied);
    if (target.isNull()) return false;
    const auto bg = m_document->defaultProjectionColor();
    // Undo may remove the final occupied block. Restore paper before skipping empty blocks.
    if (local == target.rect()) {
        target.fill(infinitePaperColor());
    } else {
        QPainter painter(&target);
        if (!painter.isActive()) return false;
        painter.setCompositionMode(QPainter::CompositionMode_Source);
        painter.fillRect(local, infinitePaperColor());
    }
    const QRect source(x + local.x() * sample, y + local.y() * sample,
                       local.width() * sample, local.height() * sample);
    QRegion occupied;
    auto *inkLayer = attachVectorPreview();
    const auto detachInk = qScopeGuard([this, inkLayer] {
        m_vectorTrimDisplay.clear();
        if (inkLayer) inkLayer->setTemporaryTarget(nullptr);
    });
    for (const auto &e : std::as_const(m_layers)) {
        if (!e.visible || !e.node || e.background || e.isGroup) continue;
        // An outer stroke may be the only content in an adjacent tile or PNG strip.
        const int pad = (e.isStrokeLayer || e.nodeType == NodeTypeStroke) ? e.strokeSize + 3 : 0;
        auto include = [&](KisPaintDeviceSP dev) {
            if (!dev) return;
            const QRect ext = dev->extent().adjusted(-pad, -pad, pad, pad);
            if (!ext.intersects(source)) return;
            if (sample <= 2) {
                occupied += ext.intersected(source);
            } else if (!pad) {
                occupied += dev->region().toQRegion().intersected(source);
            } else {
                const auto region = dev->region().toQRegion();
                for (const auto &part : region) {
                    occupied += part.adjusted(-pad, -pad, pad, pad).intersected(source);
                }
            }
        };
        include(displayLayerDeviceFor(e));
        auto *paint = dynamic_cast<KisPaintLayer *>(e.node);
        if (paint && paint->hasTemporaryTarget()) include(paint->temporaryTarget());
    }
    if (m_collabActive) collectRemotePreviewRegion(occupied);
    if (occupied.isEmpty()) return true;

    const int step = 512 / sample;
    for (int row = local.top(); row <= local.bottom(); row += step) {
        for (int col = local.left(); col <= local.right(); col += step) {
            const int dw = qMin(step, local.right() + 1 - col), dh = qMin(step, local.bottom() + 1 - row);
            const QRect r(x + col * sample, y + row * sample, dw * sample, dh * sample);
            if (!occupied.intersects(r)) continue;
            ScratchDeviceGuard guard(this, r);
            auto dev = guard.device();
            if (!dev) return false;
            if (m_soloedNode) {
                compositeSoloRange(dev, 0, m_layers.size(), r);
            } else {
                if (bg.opacityU8()) dev->fill(r, bg);
                compositeLayersRange(dev, 0, m_layers.size(), r, 0);
            }
            const int bytes = r.width() * r.height() * 4;
            if (m_subRegionBuffer.size() < bytes) m_subRegionBuffer.resize(bytes);
            auto *pixels = reinterpret_cast<quint8 *>(m_subRegionBuffer.data());
            dev->readBytes(pixels, r.left(), r.top(), r.width(), r.height());
            dev->clear();
            auto *out = target.scanLine(row) + col * 4;
            if (sample == 1) {
                PixelAlpha::toDisplayRows(pixels, dw * 4, out, w * 4, dw, dh);
            } else {
                PixelAlpha::toDisplay(pixels, pixels, size_t(r.width()) * r.height());
                QImage block(pixels, r.width(), r.height(), QImage::Format_RGBA8888_Premultiplied);
                const auto scaled = block.scaled(dw, dh, Qt::IgnoreAspectRatio, Qt::SmoothTransformation);
                if (scaled.isNull()) return false;
                for (int i = 0; i < dh; ++i) memcpy(out + i * w * 4, scaled.constScanLine(i), dw * 4);
            }
        }
    }
    return true;
}

bool ReverieCore::renderTileToBuffer(quint8 *buffer, int bufW, int bufH, int docX, int docY,
                                     const QRect *dirtyRects, int dirtyCount, QRect *outWritten)
{
    if (outWritten) {
        *outWritten = QRect();
    }
    KisImageSP image = m_document;
    KisPaintDeviceSP proj = m_tileFrameProjection;
    if (!image || !proj || !buffer || bufW <= 0 || bufH <= 0) {
        return false;
    }
    if (dirtyCount > 0 && !dirtyRects) {
        return false;
    }
    const QRect docRect(0, 0, image->width(), image->height());
    const QRect tileRect = QRect(docX, docY, bufW, bufH).intersected(docRect);
    if (tileRect.isEmpty()) {
        return false;
    }

    const bool blendPreview = !m_liquifyPreviewOut.isEmpty() && !liquifyPreviewHostDraw();
    // dirtyCount <= 0 = 整块瓦片都要写 (新分配 / 刚从后备池取出, 内容已失效)。
    const int steps = (dirtyCount > 0) ? dirtyCount : 1;
    QRect writtenLocal;
    QRect writtenDoc;
    for (int i = 0; i < steps; ++i) {
        const QRect r = ((dirtyCount > 0) ? dirtyRects[i] : tileRect).intersected(tileRect);
        if (r.isEmpty()) {
            continue;
        }
        const int localX = r.x() - docX;
        const int localY = r.y() - docY;
        quint8 *dst = buffer + size_t(localY) * size_t(bufW) * 4 + size_t(localX) * 4;
        // 只有当脏区正好完整横贯整张瓦片宽度 (localX == 0 且 r.width() == bufW) 时,
        // 整行带才全部属于已合成的脏区, 此时可直接按 bufW 行步长就地读取与转码。
        // 若脏区未覆盖整行, 绝不能读整行带: 脏区外的投影像素在本帧未参与合成 (含陈旧历史像素),
        // 读取整行会把未合成的陈旧数据写进瓦片, 导致画面横贯条带与线条断层/错位。
        const bool wholeBand = localX == 0 && r.width() == bufW && tileRect.width() == bufW && !blendPreview;
        QRect local(localX, localY, r.width(), r.height());
        if (wholeBand) {
            const QRect band(docX, r.y(), bufW, r.height());
            quint8 *bandDst = buffer + size_t(localY) * size_t(bufW) * 4;
            readLiquifyDisplayRegion(proj, bandDst, band);
            PixelAlpha::toDisplayRows(bandDst, bufW * 4, bandDst, bufW * 4, band.width(), band.height());
            local = QRect(0, localY, bufW, r.height());
        } else {
            // 转码暂存用线程局部缓冲, 不再依赖成员 m_subRegionBuffer (compositeLayersRange 的蒙版
            // 调制也用它): 瓦片转码不再和合成共用状态, 日后多线程转码互不踩踏。
            static thread_local QByteArray tlSubRegionBuf;
            const int need = r.width() * r.height() * 4;
            if (tlSubRegionBuf.size() < need) {
                tlSubRegionBuf.resize(need);
            }
            readLiquifyDisplayRegion(proj, reinterpret_cast<quint8 *>(tlSubRegionBuf.data()), r);
            PixelAlpha::toDisplayRows(reinterpret_cast<const quint8 *>(tlSubRegionBuf.constData()),
                                      r.width() * 4, dst, bufW * 4, r.width(), r.height());
        }
        if (blendPreview) {
            blendLiquifyPreviewScaled(buffer, bufW, bufH, docX, docY, 1.0, 1.0, local);
        }
        // outWritten 是瓦片局部坐标, Kotlin 侧再加上 tileLeft/tileTop 还原成文档坐标。
        writtenLocal = writtenLocal.isNull() ? local : writtenLocal.united(local);
        const QRect localDoc = local.translated(docX, docY);
        writtenDoc = writtenDoc.isNull() ? localDoc : writtenDoc.united(localDoc);
    }
    if (outWritten) {
        *outWritten = writtenLocal;
    }
    if (!writtenDoc.isNull()) {
        m_lastWrittenRect = writtenDoc;
    }
    return !writtenLocal.isNull();
}

// Krita's scanline fill is rooted at (0, 0). Translate a read-only snapshot and the
// seed together, then translate just the mask back. Never move the actual layer.
bool ReverieCore::prepareInfiniteFill(int x, int y, int sampleLayers, KisPaintDeviceSP target)
{
    auto &session = m_fillPreview;
    session.affected = {};
    return prepareInfiniteSample(x, y, sampleLayers, target, true, session.fillWindow,
                                 session.openLimit, session.srcSnapshot);
}

bool ReverieCore::prepareInfiniteSample(int x, int y, int sampleLayers, KisPaintDeviceSP target,
                                        bool restrictToSelection, QRect &window, QRect &openLimit,
                                        KisPaintDeviceSP &snapshot)
{
    constexpr int side = 4096;
    constexpr int limit = reverie::edit::InputLimit;
    const QRect domain(-limit, -limit, 2 * limit, 2 * limit);
    const QRect viewport = m_nextFillViewport.intersected(domain);
    m_nextFillViewport = {};
    if (!domain.contains(x, y)) return false;

    auto bounded = [&](QRect r) {
        // Keep the seed inside even when zoomed out.
        auto start = [](int low, int high, int seed) {
            return qBound(low, seed - 2048, qMax(low, high - 4095));
        };
        return QRect(start(r.left(), r.right(), x), start(r.top(), r.bottom(), y),
                     qMin(side, r.width()), qMin(side, r.height()));
    };
    openLimit = bounded(viewport.contains(x, y) ? viewport : QRect(x - 512, y - 512, 1024, 1024));
    if (restrictToSelection && m_selection) {
        const QRect selected = m_selection->selectedExactRect().intersected(domain);
        if (selected.isEmpty()) return false;
        if (selected.contains(x, y)) openLimit = bounded(selected);
    }
    const QRect nearby(x - side, y - side, 2 * side, 2 * side);
    QRect ink;
    auto consider = [&](KisPaintDeviceSP dev) {
        if (!dev || !dev->extent().intersects(nearby)) return;
        // extent() alone would include empty space between remote islands.
        for (const QRect &r : dev->region().rects()) ink |= r.intersected(nearby);
    };
    KisPaintDeviceSP src;
    if (sampleLayers == SampleAll) {
        for (const auto &layer : std::as_const(m_layers)) {
            if (layer.visible && !layer.background && !layer.isGroup && layer.node) {
                consider(layerPaintDeviceFor(layer));
            }
        }
    } else {
        src = samplingDevice(sampleLayers, target);
        if (!src) return false;
        consider(src);
    }

    // Include off-screen outlines, but constrain open areas to the visible document footprint.
    window = bounded((ink | openLimit).adjusted(-8, -8, 8, 8).intersected(domain));
    if (sampleLayers == SampleAll) {
        src = new KisPaintDevice(m_document->colorSpace());
        src->setDefaultPixel(m_document->defaultProjectionColor());
        const QRect area = ink.intersected(window);
        if (!area.isEmpty()) compositeLayersRange(src, 0, m_layers.size(), area);
    } else {
        src = new KisPaintDevice(*src);
    }
    src->moveTo(src->x() - window.x(), src->y() - window.y());
    snapshot = src;
    return true;
}

static QRect limitInfiniteMask(QRect region, KisPixelSelectionSP mask, KisSelectionSP selection)
{
    if (selection) region &= selection->selectedExactRect();
    if (region.isEmpty()) return {};

    if (selection) {
        // Krita's applySelection(INTERSECT) visits the union, potentially spanning distant islands.
        auto current = selection->projection();
        QVector<quint8> a(region.width()), b(region.width());
        for (int y = region.top(); y <= region.bottom(); ++y) {
            current->readBytes(a.data(), region.x(), y, region.width(), 1);
            mask->readBytes(b.data(), region.x(), y, region.width(), 1);
            for (int i = 0; i < region.width(); ++i) b[i] = qMin(a[i], b[i]);
            mask->writeBytes(b.constData(), region.x(), y, region.width(), 1);
        }
    }

    return region;
}

void ReverieCore::applyInfiniteFill(int tolerance, KisPaintDeviceSP target)
{
    auto &session = m_fillPreview;
    const QRect bounds = session.fillWindow;
    const QRect local(QPoint(), bounds.size());
    KisFillPainter flood(target);
    flood.setWidth(bounds.width());
    flood.setHeight(bounds.height());
    flood.setUseCompositing(true);
    flood.setOpacitySpread(100);
    flood.setAntiAlias(true);
    flood.setFillThreshold(tolerance);
    flood.setSizemod(qBound(-32, session.expand, 64));
    flood.setFeather(qBound(0, session.feather, 32));
    flood.setCloseGap(qBound(0, session.closeGap, 32));

    KisSelectionSP selection = new KisSelection();
    auto mask = selection->pixelSelection();
    flood.createFloodSelection(mask, session.x - bounds.x(), session.y - bounds.y(), session.srcSnapshot, {});
    const QRect extent = mask->selectedExactRect();
    if (extent.isEmpty()) return;
    mask->moveTo(bounds.topLeft());
    QRect region = extent.translated(bounds.topLeft()).intersected(bounds);
    if (!local.adjusted(1, 1, -1, -1).contains(extent)) region &= session.openLimit;
    region = limitInfiniteMask(region, mask, m_selection);
    if (region.isEmpty()) return;

    auto filled = target->createCompositionSourceDevice();
    KisPainter painter(target, selection);
    auto *layer = dynamic_cast<KisPaintLayer *>(m_layers[m_currentLayer].node);
    if (layer && layer->alphaLocked()) painter.setChannelFlags(layer->channelLockFlags());
    painter.setOpacityF(qBound(0.0, session.opacity, 1.0));
    if (session.isPattern) {
        painter.setCompositeOpId(session.compositeOp == "normal" ? COMPOSITE_OVER :
            session.compositeOp == "difference" ? COMPOSITE_DIFF : session.compositeOp);
        KisFillPainter pattern(filled);
        pattern.fillRectNoCompose(region, KoPatternSP(new KoPattern(session.patternImg, "Pattern", "pattern.png")),
                                  QTransform());
    } else {
        painter.setCompositeOpId(COMPOSITE_OVER);
        KoColor color(m_brushColor.isValid() ? m_brushColor : QColor(Qt::black), filled->colorSpace());
        color.setOpacity(OPACITY_OPAQUE_U8);
        filled->fill(region, color);
    }
    painter.bitBlt(region.topLeft(), filled, region);
    session.affected = region;
    target->setDirty(region);
    markRegionDirty(region);
}

void ReverieCore::floodFillAt(int x, int y, int tolerance, int sampleLayers, int expand, int feather,
                              int closeGap, double opacity)
{
    if (m_infiniteCanvas) {
        if (beginFillPreview(x, y, tolerance, sampleLayers, expand, feather, closeGap, opacity)) commitFillPreview();
        return;
    }
    ensureRgbU8DifferenceHook();
    KisImageSP image = m_document ? m_document : KisImageSP();
    if (!image) return;
    if (!collabCanEditLayerIndex(m_currentLayer)) return;
    if (x < 0 || y < 0 || x >= image->width() || y >= image->height()) return;
    KisPaintDeviceSP targetDevice = currentPaintDevice();
    if (!targetDevice) return;
    KisPaintDeviceSP srcDevice = samplingDevice(sampleLayers, targetDevice);
    if (!srcDevice) return;
    KisPaintDeviceSP collabBefore = collabSnapshotLayerBefore(m_currentLayer);

    const int clampedTol = qBound(1, tolerance, 100);

    // 填充日志按需开启: 每次填充一次 logcat 写入 + 两次 exactBounds() 全瓦片扫描,
    // 而填充是绘画软件的高频操作, 生产构建不该付这份代价 (`setprop debug.reverie.trace 1` 打开)
    const bool traceFill = rpDebugFlag("debug.reverie.trace", "REVERIE_TRACE", false);
    if (traceFill) {
        KoColor seedCol = srcDevice->pixel(QPoint(x, y));
        QColor qSeed;
        seedCol.toQColor(&qSeed);
        const QRect beforeBounds = targetDevice->exactBounds();
        __android_log_print(ANDROID_LOG_INFO, "RP_FILL",
            "floodFillAt START: pt=(%d, %d), tol=%d, exp=%d, fth=%d, gap=%d, sampleLayers=%d, seedRGBA=(%d,%d,%d,%d), targetBefore=(%d,%d,%d,%d)",
            x, y, clampedTol, expand, feather, closeGap, sampleLayers,
            qSeed.red(), qSeed.green(), qSeed.blue(), qSeed.alpha(),
            beforeBounds.x(), beforeBounds.y(), beforeBounds.width(), beforeBounds.height());
    }

    KisTransaction txn(kundo2_i18n("Fill"), targetDevice);
    
    KisFillPainter painter(targetDevice);
    painter.setWidth(image->width());
    painter.setHeight(image->height());
    painter.setCareForSelection(true);
    painter.setUseCompositing(true);
    painter.setOpacitySpread(100);
    painter.setAntiAlias(true);
    painter.setFillThreshold(clampedTol);
    painter.setSizemod(qBound(-32, expand, 64));
    painter.setFeather(qBound(0, feather, 32));
    painter.setCloseGap(qBound(0, closeGap, 32));
    if (m_selection) {
        painter.setSelection(m_selection);
    }
    KisPaintLayer *pl = (m_currentLayer >= 0 && m_currentLayer < m_layers.size())
        ? dynamic_cast<KisPaintLayer *>(m_layers[m_currentLayer].node)
        : nullptr;
    if (pl && pl->alphaLocked()) {
        painter.setChannelFlags(pl->channelLockFlags());
    } else {
        painter.setChannelFlags(QBitArray());
    }
    
    QColor qColor(m_brushColor);
    if (!qColor.isValid()) qColor = Qt::black;
    KoColor koColor(qColor, image->colorSpace());
    painter.setPaintColor(koColor);
    painter.setOpacityF(qBound(0.0, opacity, 1.0));
    painter.setCompositeOpId(COMPOSITE_OVER);

    // fillColor will flood fill starting from x, y sampling from srcDevice
    painter.fillColor(x, y, srcDevice);

    targetDevice->setDirty();
    recompositeProjection();
    markDirty();
    finishPixelTransaction(txn);
    collabRecordLayerPixelEdit(m_currentLayer, collabBefore, QRect());

    if (traceFill) {
        const QRect afterBounds = targetDevice->exactBounds();
        __android_log_print(ANDROID_LOG_INFO, "RP_FILL",
            "floodFillAt END: targetAfter=(%d,%d,%d,%d)",
            afterBounds.x(), afterBounds.y(), afterBounds.width(), afterBounds.height());
    }
}

bool ReverieCore::beginFillPreview(int x, int y, int tolerance, int sampleLayers, int expand, int feather,
                                   int closeGap, double opacity)
{
    ensureRgbU8DifferenceHook();
    KisImageSP image = m_document ? m_document : KisImageSP();
    if (!image) return false;
    if (!collabCanEditLayerIndex(m_currentLayer)) return false;
    if (!paintingBounds().contains(x, y)) return false;
    KisPaintDeviceSP targetDevice = currentPaintDevice();
    if (!targetDevice) return false;
    if (m_fillPreview.active) cancelFillPreview();
    if (m_infiniteCanvas) {
        if (!prepareInfiniteFill(x, y, sampleLayers, targetDevice)) return false;
    } else {
        KisPaintDeviceSP srcDevice = samplingDevice(sampleLayers, targetDevice);
        if (!srcDevice) return false;
        m_fillPreview.srcSnapshot = new KisPaintDevice(*srcDevice);
    }

    m_fillPreview.active = true;
    m_fillPreview.isPattern = false;
    m_fillPreview.opacity = opacity;
    m_fillPreview.x = x;
    m_fillPreview.y = y;
    m_fillPreview.expand = expand;
    m_fillPreview.feather = feather;
    m_fillPreview.closeGap = closeGap;
    m_fillPreview.collabBefore = collabSnapshotLayerBefore(m_currentLayer);

    updateFillPreview(tolerance);
    return true;
}

void ReverieCore::updateFillPreview(int tolerance)
{
    if (!m_fillPreview.active || !m_document) return;
    KisPaintDeviceSP targetDevice = currentPaintDevice();
    if (!targetDevice || !m_fillPreview.srcSnapshot) return;

    if (m_fillPreview.txn) {
        m_fillPreview.txn->revert();
        delete m_fillPreview.txn;
        m_fillPreview.txn = nullptr;
    }

    const int clampedTol = qBound(1, tolerance, 100);
    m_fillPreview.txn = new KisTransaction(
        kundo2_i18n(m_fillPreview.isPattern ? "Pattern Fill" : "Fill"),
        targetDevice);

    if (m_infiniteCanvas) {
        if (!m_fillPreview.affected.isEmpty()) markRegionDirty(m_fillPreview.affected);
        m_fillPreview.affected = {};
        applyInfiniteFill(clampedTol, targetDevice);
        return;
    }

    KisFillPainter painter(targetDevice);
    painter.setWidth(m_document->width());
    painter.setHeight(m_document->height());
    painter.setCareForSelection(true);
    painter.setUseCompositing(true);
    painter.setOpacitySpread(100);
    painter.setAntiAlias(true);
    painter.setFillThreshold(clampedTol);
    painter.setSizemod(qBound(-32, m_fillPreview.expand, 64));
    painter.setFeather(qBound(0, m_fillPreview.feather, 32));
    painter.setCloseGap(qBound(0, m_fillPreview.closeGap, 32));
    if (m_selection) {
        painter.setSelection(m_selection);
    }
    KisPaintLayer *pl = (m_currentLayer >= 0 && m_currentLayer < m_layers.size())
        ? dynamic_cast<KisPaintLayer *>(m_layers[m_currentLayer].node)
        : nullptr;
    if (pl && pl->alphaLocked()) {
        painter.setChannelFlags(pl->channelLockFlags());
    } else {
        painter.setChannelFlags(QBitArray());
    }

    painter.setOpacityF(qBound(0.0, m_fillPreview.opacity, 1.0));
    if (m_fillPreview.isPattern) {
        const QString effectiveOp = (m_fillPreview.compositeOp == "normal") ? COMPOSITE_OVER :
                                    ((m_fillPreview.compositeOp == "difference") ? COMPOSITE_DIFF : m_fillPreview.compositeOp);
        painter.setCompositeOpId(effectiveOp);
        painter.setPattern(KoPatternSP(new KoPattern(m_fillPreview.patternImg, "Pattern", "pattern.png")));
        painter.fillPattern(m_fillPreview.x, m_fillPreview.y, m_fillPreview.srcSnapshot);
    } else {
        QColor qColor(m_brushColor);
        if (!qColor.isValid()) qColor = Qt::black;
        KoColor koColor(qColor, m_document->colorSpace());
        painter.setPaintColor(koColor);
        painter.setCompositeOpId(COMPOSITE_OVER);
        painter.fillColor(m_fillPreview.x, m_fillPreview.y, m_fillPreview.srcSnapshot);
    }

    targetDevice->setDirty();
    recompositeProjection();
    markDirty();
}

void ReverieCore::commitFillPreview()
{
    if (!m_fillPreview.active) return;
    if (m_fillPreview.txn) {
        finishPixelTransactionPtr(m_fillPreview.txn);
        invalidateCurrentFrameThumbs();
        m_fillPreview.txn = nullptr;
    }
    if (!m_infiniteCanvas || !m_fillPreview.affected.isEmpty()) {
        collabRecordLayerPixelEdit(m_currentLayer, m_fillPreview.collabBefore,
                                   m_infiniteCanvas ? m_fillPreview.affected : QRect());
    }
    m_fillPreview.active = false;
    m_fillPreview.isPattern = false;
    m_fillPreview.srcSnapshot.clear();
    m_fillPreview.collabBefore.clear();
    m_fillPreview.patternImg = QImage();
}

void ReverieCore::cancelFillPreview()
{
    if (!m_fillPreview.active) return;
    KisPaintDeviceSP targetDevice = currentPaintDevice();
    if (m_fillPreview.txn) {
        m_fillPreview.txn->revert();
        delete m_fillPreview.txn;
        m_fillPreview.txn = nullptr;
    }
    if (m_infiniteCanvas) {
        if (targetDevice && !m_fillPreview.affected.isEmpty()) {
            targetDevice->setDirty(m_fillPreview.affected);
            markRegionDirty(m_fillPreview.affected);
        }
    } else if (m_document) {
        if (targetDevice) targetDevice->setDirty();
        recompositeProjection();
        markDirty();
    }
    m_fillPreview.active = false;
    m_fillPreview.isPattern = false;
    m_fillPreview.srcSnapshot.clear();
    m_fillPreview.collabBefore.clear();
    m_fillPreview.patternImg = QImage();
}

void ReverieCore::encloseAndFill(const QVector<QPoint> &points,
                                 int tolerance,
                                 int sampleLayers,
                                 int expand,
                                 int feather,
                                 int closeGap,
                                 int regionSelectionMethod,
                                 quint32 regionColorArgb,
                                 bool includeContourRegions,
                                 bool erase)
{
    ensureRgbU8DifferenceHook();
    KisImageSP image = m_document ? m_document : KisImageSP();
    if (!image) return;
    if (!collabCanEditLayerIndex(m_currentLayer)) return;
    QPolygon poly;
    poly.reserve(points.size());
    for (const QPoint &p : points) {
        poly << p;
    }
    const QRect polyBounds = poly.boundingRect();
    if (polyBounds.isEmpty()) return;

    KisPaintDeviceSP targetDevice = currentPaintDevice();
    if (!targetDevice) return;
    KisPaintDeviceSP collabBefore = collabSnapshotLayerBefore(m_currentLayer);

    // 圈涂只在套索范围内工作: 参考图与遮罩都只按这个范围生成, 不再整幅合成/整幅栅格化,
    // 大画布上这一步是"松手到出结果"的主要耗时。拓展会让填充区越过套索, 所以外扩同样的量。
    const int grow = qBound(0, expand, 64) + qBound(0, feather, 32) + 4;
    const QRect workRect = polyBounds.adjusted(-grow, -grow, grow, grow).intersected(paintingBounds());
    if (workRect.isEmpty()) return;
    if (m_infiniteCanvas && (workRect.width() > 4096 || workRect.height() > 4096)) return;

    KisPaintDeviceSP srcDevice;
    if (sampleLayers == SampleAll) {
        const int startIdx = (!m_layers.isEmpty() && m_layers[0].background) ? 1 : 0;
        if (startIdx < m_layers.size()) {
            KisPaintDeviceSP compDev = new KisPaintDevice(image->colorSpace());
            compositeLayersRange(compDev, startIdx, m_layers.size(), workRect);
            srcDevice = compDev;
        } else {
            srcDevice = targetDevice;
        }
    } else {
        srcDevice = samplingDevice(sampleLayers, targetDevice);
    }
    if (!srcDevice) return;

    const int clampedTol = qBound(1, tolerance, 100);

    const bool traceFill = true; // Log unconditionally for diagnosis
    if (traceFill) {
        __android_log_print(ANDROID_LOG_INFO, "RP_FILL",
            "encloseAndFill START: pts=%d, tol=%d, exp=%d, fth=%d, gap=%d, method=%d, incContour=%d, sampleLayers=%d",
            (int)points.size(), clampedTol, expand, feather, closeGap, regionSelectionMethod, includeContourRegions ? 1 : 0, sampleLayers);
    }

    KisTransaction txn(kundo2_i18n("Enclose and Fill"), targetDevice);

    const QSize fillSize = m_infiniteCanvas ? workRect.size() : image->size();
    KisEncloseAndFillPainter painter(targetDevice, m_selection, fillSize);
    painter.setWidth(fillSize.width());
    painter.setHeight(fillSize.height());
    painter.setCareForSelection(true);
    painter.setUseCompositing(true);
    painter.setOpacitySpread(100);
    painter.setAntiAlias(true);
    painter.setFillThreshold(clampedTol);
    painter.setSizemod(qBound(-32, expand, 64));
    painter.setFeather(qBound(0, feather, 32));
    painter.setCloseGap(qBound(0, closeGap, 64));

    painter.setRegionSelectionMethod(static_cast<KisEncloseAndFillPainter::RegionSelectionMethod>(regionSelectionMethod));
    if (regionColorArgb != 0) {
        QColor qc = QColor::fromRgba(regionColorArgb);
        painter.setRegionSelectionColor(KoColor(qc, image->colorSpace()));
    }
    painter.setRegionSelectionIncludeContourRegions(includeContourRegions);

    if (m_selection) {
        painter.setSelection(m_selection);
    }

    KisPaintLayer *pl = (m_currentLayer >= 0 && m_currentLayer < m_layers.size())
        ? dynamic_cast<KisPaintLayer *>(m_layers[m_currentLayer].node)
        : nullptr;
    if (pl && pl->alphaLocked()) {
        painter.setChannelFlags(pl->channelLockFlags());
    } else {
        painter.setChannelFlags(QBitArray());
    }

    QColor qColor(m_brushColor);
    if (!qColor.isValid()) qColor = Qt::black;
    KoColor koColor(qColor, image->colorSpace());
    painter.setPaintColor(koColor);
    painter.setOpacityF(m_brushOpacity);
    // 擦除模式: 同一套圈选与连通判定, 只是把结果按 ERASE 合成回目标图层
    painter.setCompositeOpId(erase ? COMPOSITE_ERASE : COMPOSITE_OVER);

    // 遮罩只栅格化套索包围盒, 不再按整幅画布尺寸分配与写入
    KisPixelSelectionSP enclosingMask = new KisPixelSelection(new KisSelectionDefaultBounds(targetDevice));
    const QRect maskRect = polyBounds.intersected(paintingBounds());
    if (maskRect.isEmpty()) return;
    {
        QImage maskImg(maskRect.width(), maskRect.height(), QImage::Format_Alpha8);
        maskImg.fill(0);

        QPainter qp(&maskImg);
        qp.setRenderHint(QPainter::Antialiasing, false);
        qp.setBrush(Qt::white);
        qp.setPen(Qt::NoPen);
        qp.translate(-maskRect.x(), -maskRect.y());

        qp.drawPolygon(poly);
        qp.end();

        const QVector<quint8> maskBytes = qimageAlpha8ToMask(maskImg);
        enclosingMask->writeBytes(maskBytes.constData(), maskRect.x(), maskRect.y(),
                                  maskRect.width(), maskRect.height());
        enclosingMask->setDirty(maskRect);
    }

    const QRect selectedRect = enclosingMask->selectedExactRect();
    __android_log_print(ANDROID_LOG_INFO, "RP_FILL",
        "encloseAndFill enclosingMask rect=(%d,%d,%d,%d) work=(%d,%d,%d,%d) erase=%d",
        selectedRect.x(), selectedRect.y(), selectedRect.width(), selectedRect.height(),
        workRect.x(), workRect.y(), workRect.width(), workRect.height(), erase ? 1 : 0);

    if (m_infiniteCanvas) {
        KisPaintDeviceSP local = new KisPaintDevice(*srcDevice);
        local->moveTo(local->x() - workRect.x(), local->y() - workRect.y());
        enclosingMask->moveTo(-workRect.topLeft());
        KisSelectionSP selection = new KisSelection();
        auto mask = selection->pixelSelection();
        painter.createEncloseAndFillSelection(mask, enclosingMask, local, {});
        mask->moveTo(workRect.topLeft());
        const QRect region = limitInfiniteMask(mask->selectedExactRect().intersected(workRect), mask, m_selection);
        if (region.isEmpty()) {
            txn.revert();
            return;
        }
        painter.setSelection(selection);
        auto filled = targetDevice->createCompositionSourceDevice();
        KisFillPainter solid(filled);
        solid.fillRect(region, koColor);
        painter.bitBlt(region.topLeft(), filled, region);
        targetDevice->setDirty(region);
        markRegionDirty(region);
        finishPixelTransaction(txn);
        collabRecordLayerPixelEdit(m_currentLayer, collabBefore, region);
        return;
    }
    painter.encloseAndFillColor(enclosingMask, srcDevice);

    targetDevice->setDirty();
    recompositeProjection();
    markDirty();
    finishPixelTransaction(txn);
    collabRecordLayerPixelEdit(m_currentLayer, collabBefore, QRect());

    const QRect afterBounds = targetDevice->exactBounds();
    __android_log_print(ANDROID_LOG_INFO, "RP_FILL",
        "encloseAndFill END: targetAfter=(%d,%d,%d,%d)",
        afterBounds.x(), afterBounds.y(), afterBounds.width(), afterBounds.height());
}


QString ReverieCore::pickColorAt(int x, int y, bool currentLayerOnly)
{
    KisImageSP image = m_document ? m_document : KisImageSP();
    if (!image) {
        return QString();
    }
    if (!paintingBounds().contains(x, y)) {
        return QString();
    }
    KisPaintDeviceSP dev;
    if (currentLayerOnly) {
        if (m_currentLayer >= 0 && m_currentLayer < m_layers.size()) {
            dev = layerPaintDeviceFor(m_layers[m_currentLayer]);
        }
    } else {
        dev = mergedProjectionDevice(QRect(x, y, 1, 1));
    }
    if (!dev) return QString();
    if (dev->pixelSize() == 1) {
        // 原生 KisTransparencyMask (alpha8): 单字节 0..255 对应灰度 #000000..#ffffff
        quint8 v = 0;
        dev->readBytes(&v, x, y, 1, 1);
        return QStringLiteral("#%1%2%3")
                .arg(v, 2, 16, QLatin1Char('0'))
                .arg(v, 2, 16, QLatin1Char('0'))
                .arg(v, 2, 16, QLatin1Char('0'));
    }
    quint8 pixel[4] = {0, 0, 0, 0};
    dev->readBytes(pixel, x, y, 1, 1);
    if (pixel[3] == 0) return QString(); // transparent
    // KoBgrU8Traits: pixel[0]=B, pixel[1]=G, pixel[2]=R, pixel[3]=A
    return QStringLiteral("#%1%2%3")
            .arg(pixel[2], 2, 16, QLatin1Char('0'))
            .arg(pixel[1], 2, 16, QLatin1Char('0'))
            .arg(pixel[0], 2, 16, QLatin1Char('0'));
}

void ReverieCore::drawShape(int kind, int x1, int y1, int x2, int y2, bool filled)
{
    KisImageSP image = m_document ? m_document : KisImageSP();
    if (!image) return;
    if (!collabCanEditLayerIndex(m_currentLayer)) return;
    KisPaintDeviceSP device = currentPaintDevice();
    if (!device) return;
    KisPaintDeviceSP collabBefore = collabSnapshotLayerBefore(m_currentLayer);

    KisTransaction txn(kundo2_i18n("Shape"), device);
    KisPainter painter(device);
    
    KoColor paintColor(QColor(m_brushColor), image->colorSpace());
    painter.setPaintColor(paintColor);
    painter.setBackgroundColor(paintColor);
    painter.setOpacityF(m_brushOpacity);
    
    painter.setStrokeStyle(KisPainter::StrokeStyleBrush);
    painter.setFillStyle(filled ? KisPainter::FillStyleForegroundColor : KisPainter::FillStyleNone);
    
    if (m_selection) {
        painter.setSelection(m_selection);
    }
    KisPaintLayer *pl = (m_currentLayer >= 0 && m_currentLayer < m_layers.size())
        ? dynamic_cast<KisPaintLayer *>(m_layers[m_currentLayer].node)
        : nullptr;
    if (pl && pl->alphaLocked()) {
        painter.setChannelFlags(pl->channelLockFlags());
    }
    
    const int layerIndex = qBound(0, m_currentLayer, (int)m_layers.size() - 1);
    if (m_brushPreset) {
        painter.setPaintOpPreset(m_brushPreset, KisNodeSP(m_layers[layerIndex].node), image);
        if (m_brushPreset->settings()) {
            painter.setCompositeOpId(m_brushPreset->settings()->effectivePaintOpCompositeOp());
        }
    }
    
    painter.setRunnableStrokeJobsInterface(&m_fakeExecutor);
    
    QRect rect(qMin(x1, x2), qMin(y1, y2), qAbs(x2 - x1), qAbs(y2 - y1));
    if (kind == 0) { // Line
        painter.drawLine(QPointF(x1, y1), QPointF(x2, y2));
    } else if (kind == 1) { // Rect
        painter.paintRect(rect);
    } else if (kind == 2) { // Ellipse
        painter.paintEllipse(rect);
    }

    m_fakeExecutor.flushPendingJobs(m_brushSize);

    // 区域化标脏: 不走 device->setDirty() (Krita 后台异步调度器会与自研渲染管线竞争产生
    // 脏块/闪烁, 见 touchStrokeEnd 内注释), 也不做全画布 markDirty(), 只标形状脏区。
    // Line/Rect/Ellipse 统一沿用上方 qMin/qAbs 两点包围盒 rect —— 不能用端点 0 尺寸矩形
    // 求并: 零尺寸 QRect 恒为 null, united 对 null 操作数直接返回另一操作数, 直线主体会漏标脏。
    const int margin = qMax(int(m_brushSize * 2.0), 32) + 16 + strokeLayerMargin();
    const QRect dirty = rect.adjusted(-margin, -margin, margin, margin)
        .intersected(paintingBounds());
    if (!dirty.isEmpty()) {
        markRegionDirty(dirty);
    }
    if (pl) {
        bumpLayerThumbGen(pl);
    }
    finishPixelTransaction(txn);
    collabRecordLayerPixelEdit(m_currentLayer, collabBefore, dirty);
}

void ReverieCore::drawPolygon(const QVector<QPoint> &points, bool closed)
{
    KisImageSP image = m_document ? m_document : KisImageSP();
    if (!image) return;
    if (!collabCanEditLayerIndex(m_currentLayer)) return;
    KisPaintDeviceSP device = currentPaintDevice();
    if (!device) return;
    if (points.size() < 2) return;
    KisPaintDeviceSP collabBefore = collabSnapshotLayerBefore(m_currentLayer);

    KisTransaction txn(kundo2_i18n("Polygon"), device);
    KisPainter painter(device);
    
    KoColor paintColor(QColor(m_brushColor), image->colorSpace());
    painter.setPaintColor(paintColor);
    painter.setBackgroundColor(paintColor);
    painter.setOpacityF(m_brushOpacity);

    painter.setStrokeStyle(KisPainter::StrokeStyleBrush);
    painter.setFillStyle(m_shapeFilled ? KisPainter::FillStyleForegroundColor : KisPainter::FillStyleNone);
    
    if (m_selection) {
        painter.setSelection(m_selection);
    }
    KisPaintLayer *pl = (m_currentLayer >= 0 && m_currentLayer < m_layers.size())
        ? dynamic_cast<KisPaintLayer *>(m_layers[m_currentLayer].node)
        : nullptr;
    if (pl && pl->alphaLocked()) {
        painter.setChannelFlags(pl->channelLockFlags());
    }
    
    const int layerIndex = qBound(0, m_currentLayer, (int)m_layers.size() - 1);
    if (m_brushPreset) {
        painter.setPaintOpPreset(m_brushPreset, KisNodeSP(m_layers[layerIndex].node), image);
        if (m_brushPreset->settings()) {
            painter.setCompositeOpId(m_brushPreset->settings()->effectivePaintOpCompositeOp());
        }
    }
    
    painter.setRunnableStrokeJobsInterface(&m_fakeExecutor);
    
    vQPointF pts;
    QRect bounds(points.at(0), points.at(0));
    for (const QPoint &p : points) {
        pts.append(p);
        bounds = bounds.united(QRect(p, p));
    }

    if (closed) {
        painter.paintPolygon(pts);
    } else {
        painter.paintPolyline(pts);
    }

    m_fakeExecutor.flushPendingJobs(m_brushSize);

    // 区域化标脏: 同 drawShape, 只标多边形包围盒脏区, 不触发全画布重合成。
    const int margin = qMax(int(m_brushSize * 2.0), 32) + 16 + strokeLayerMargin();
    const QRect dirty = bounds.adjusted(-margin, -margin, margin, margin)
        .intersected(paintingBounds());
    if (!dirty.isEmpty()) {
        markRegionDirty(dirty);
    }
    if (pl) {
        bumpLayerThumbGen(pl);
    }
    finishPixelTransaction(txn);
    collabRecordLayerPixelEdit(m_currentLayer, collabBefore, dirty);
}

void ReverieCore::gradientFill(int x1, int y1, int x2, int y2, int type, int repeat, bool reverse,
                               float opacity)
{
    gradientFillV3(x1, y1, x2, y2, type, repeat, reverse, opacity, QString(), false, {});
}

void ReverieCore::gradientFillV3(
    int x1, int y1, int x2, int y2,
    int type, int repeat, bool reverse,
    float opacity, const QString &compositeOpId, bool dither,
    const QVector<QPair<qreal, QColor>> &stops)
{
    KisImageSP image = m_document ? m_document : KisImageSP();
    if (!image) return;
    if (!collabCanEditLayerIndex(m_currentLayer)) return;
    KisPaintDeviceSP device = currentPaintDevice();
    if (!device) return;
    if (x1 == x2 && y1 == y2) return;
    KisPaintDeviceSP collabBefore = collabSnapshotLayerBefore(m_currentLayer);

    KisTransaction txn(kundo2_i18n("Gradient"), device);

    const int iw = image->width();
    const int ih = image->height();
    QImage gradImg(iw, ih, QImage::Format_ARGB32_Premultiplied);
    gradImg.fill(Qt::transparent);

    QVector<QPair<qreal, QColor>> effectiveStops = stops;
    if (effectiveStops.isEmpty()) {
        QColor fgColor(m_brushColor);
        if (!fgColor.isValid()) fgColor = Qt::black;
        fgColor.setAlphaF(1.0);

        QColor bgColor(m_brushSecondaryColor);
        if (!bgColor.isValid()) {
            bgColor = QColor(m_brushColor);
            bgColor.setAlphaF(0.0);
        } else {
            bgColor.setAlphaF(1.0);
        }
        effectiveStops.append(qMakePair(0.0, fgColor));
        effectiveStops.append(qMakePair(1.0, bgColor));
    }

    if (reverse) {
        QVector<QPair<qreal, QColor>> revStops;
        revStops.reserve(effectiveStops.size());
        for (int i = effectiveStops.size() - 1; i >= 0; --i) {
            revStops.append(qMakePair(1.0 - effectiveStops[i].first, effectiveStops[i].second));
        }
        std::sort(revStops.begin(), revStops.end(), [](const QPair<qreal, QColor> &a, const QPair<qreal, QColor> &b) {
            return a.first < b.first;
        });
        effectiveStops = revStops;
    }

    QPointF p1(x1, y1);
    QPointF p2(x2, y2);

    QGradient::Spread spread = QGradient::PadSpread;
    if (repeat == 1) spread = QGradient::RepeatSpread;
    else if (repeat == 2) spread = QGradient::ReflectSpread;

    if (type == 4) { // Diamond (菱形)
        const int LUT_SIZE = 1024;
        QRgb lut[LUT_SIZE];
        for (int i = 0; i < LUT_SIZE; ++i) {
            qreal t = (qreal)i / (LUT_SIZE - 1);
            QColor col = effectiveStops.last().second;
            if (t <= effectiveStops.first().first) {
                col = effectiveStops.first().second;
            } else if (t < effectiveStops.last().first) {
                for (int s = 0; s < effectiveStops.size() - 1; ++s) {
                    if (t >= effectiveStops[s].first && t <= effectiveStops[s + 1].first) {
                        qreal span = effectiveStops[s + 1].first - effectiveStops[s].first;
                        qreal factor = (span > 0.00001) ? (t - effectiveStops[s].first) / span : 0.0;
                        int r = effectiveStops[s].second.red() + factor * (effectiveStops[s + 1].second.red() - effectiveStops[s].second.red());
                        int g = effectiveStops[s].second.green() + factor * (effectiveStops[s + 1].second.green() - effectiveStops[s].second.green());
                        int b = effectiveStops[s].second.blue() + factor * (effectiveStops[s + 1].second.blue() - effectiveStops[s].second.blue());
                        int a = effectiveStops[s].second.alpha() + factor * (effectiveStops[s + 1].second.alpha() - effectiveStops[s].second.alpha());
                        col = QColor(r, g, b, a);
                        break;
                    }
                }
            }
            lut[i] = col.rgba();
        }

        qreal len = std::hypot(p2.x() - p1.x(), p2.y() - p1.y());
        if (len < 1.0) len = 1.0;
        qreal ux = (p2.x() - p1.x()) / len;
        qreal uy = (p2.y() - p1.y()) / len;
        qreal vx = -uy;
        qreal vy = ux;

        for (int y = 0; y < ih; ++y) {
            QRgb *line = reinterpret_cast<QRgb *>(gradImg.scanLine(y));
            qreal dy = y - p1.y();
            for (int x = 0; x < iw; ++x) {
                qreal dx = x - p1.x();
                qreal projU = dx * ux + dy * uy;
                qreal projV = dx * vx + dy * vy;
                qreal dist = (std::abs(projU) + std::abs(projV)) / len;
                qreal tVal = dist;
                if (repeat == 1) {
                    tVal = dist - std::floor(dist);
                } else if (repeat == 2) {
                    int floorVal = (int)std::floor(dist);
                    qreal frac = dist - floorVal;
                    tVal = (floorVal % 2 == 1) ? (1.0 - frac) : frac;
                } else {
                    tVal = qBound<qreal>(0.0, dist, 1.0);
                }
                int lutIdx = qBound(0, (int)(tVal * (LUT_SIZE - 1)), LUT_SIZE - 1);
                line[x] = lut[lutIdx];
            }
        }
    } else {
        QPainter qp(&gradImg);
        qp.setRenderHint(QPainter::Antialiasing, true);

        if (type == 1) { // Radial
            qreal r = QLineF(p1, p2).length();
            if (r < 1.0) r = 1.0;
            QRadialGradient grad(p1, r);
            grad.setSpread(spread);
            for (const auto &stop : effectiveStops) {
                grad.setColorAt(qBound<qreal>(0.0, stop.first, 1.0), stop.second);
            }
            qp.setBrush(grad);
        } else if (type == 2) { // Conical
            qreal angle = -QLineF(p1, p2).angle();
            QConicalGradient grad(p1, angle);
            for (const auto &stop : effectiveStops) {
                grad.setColorAt(qBound<qreal>(0.0, stop.first, 1.0), stop.second);
            }
            qp.setBrush(grad);
        } else if (type == 3) { // Symmetric
            QPointF dir = p2 - p1;
            QPointF pStart = p1 - dir;
            QPointF pEnd = p2;
            QLinearGradient grad(pStart, pEnd);
            grad.setSpread(spread);
            for (const auto &stop : effectiveStops) {
                qreal origPos = qBound<qreal>(0.0, stop.first, 1.0);
                grad.setColorAt(0.5 + origPos * 0.5, stop.second);
                grad.setColorAt(0.5 - origPos * 0.5, stop.second);
            }
            qp.setBrush(grad);
        } else { // Linear (0)
            QLinearGradient grad(p1, p2);
            grad.setSpread(spread);
            for (const auto &stop : effectiveStops) {
                grad.setColorAt(qBound<qreal>(0.0, stop.first, 1.0), stop.second);
            }
            qp.setBrush(grad);
        }
        qp.setPen(Qt::NoPen);
        qp.drawRect(0, 0, iw, ih);
        qp.end();
    }

    if (dither) {
        static const int bayer4x4[4][4] = {
            {  0,  8,  2, 10 },
            { 12,  4, 14,  6 },
            {  3, 11,  1,  9 },
            { 15,  7, 13,  5 }
        };
        for (int y = 0; y < ih; ++y) {
            QRgb *line = reinterpret_cast<QRgb *>(gradImg.scanLine(y));
            const int *bRow = bayer4x4[y & 3];
            for (int x = 0; x < iw; ++x) {
                QRgb c = line[x];
                int a = qAlpha(c);
                if (a == 0) continue;
                int d = bRow[x & 3] - 8;
                int r = qBound(0, qRed(c) + d / 4, 255);
                int g = qBound(0, qGreen(c) + d / 4, 255);
                int b = qBound(0, qBlue(c) + d / 4, 255);
                line[x] = qRgba(r, g, b, a);
            }
        }
    }

    KisPaintDeviceSP tempSrc = new KisPaintDevice(image->colorSpace());
    tempSrc->convertFromQImage(gradImg, 0);

    KisPainter painter(device);
    if (m_selection) {
        painter.setSelection(m_selection);
    }
    KisPaintLayer *pl = (m_currentLayer >= 0 && m_currentLayer < m_layers.size())
        ? dynamic_cast<KisPaintLayer *>(m_layers[m_currentLayer].node)
        : nullptr;
    if (pl && pl->alphaLocked()) {
        painter.setChannelFlags(pl->channelLockFlags());
    }
    painter.setOpacityF(qBound<qreal>(0.0, opacity, 1.0));
    QString effectiveOp = (compositeOpId == "normal" || compositeOpId.isEmpty()) ? COMPOSITE_OVER :
                          ((compositeOpId == "difference") ? COMPOSITE_DIFF : compositeOpId);
    painter.setCompositeOpId(effectiveOp);
    painter.bitBlt(QPoint(0, 0), tempSrc, QRect(0, 0, iw, ih));

    device->setDirty();
    recompositeProjection();
    markDirty();
    finishPixelTransaction(txn);
    collabRecordLayerPixelEdit(m_currentLayer, collabBefore, QRect());
}



// Solo mode: composite ONLY the keep layers (soloed + ancestors + descendants
// + background) into a fresh device, in document stack order. Pure render-time
// filter - no layer state (visible/opacity/blend/inheritAlpha) is ever
// modified, so closing solo restores the document exactly and solo can never
// corrupt the canvas render or the undo stack.
// Recursive solo composite of [startIdx, endIdx). Leaf layers are drawn
// only when they are in the solo keep set; groups composite their keep-set
// children into a temp device and then apply the group's own opacity/blend,
// so group nesting (and group opacity) stays correct and a soloed child is
// never drawn twice (once via its ancestor's projection, once directly).
namespace {
// 组是否处于穿透混合模式 (Pass-through)。
// 穿透组不产生自己的合成表面: 子层直接按各自混合模式混入父级上下文,
// 组自身的混合模式与不透明度被忽略。Krita 原生 merger 走 kis_projection_leaf
// 的 checkPassThrough(); 本工程的同步合成路径必须显式复刻这一语义。
static inline bool nodeIsPassThroughGroup(KisNodeWSP node)
{
    const KisGroupLayer *grp = dynamic_cast<const KisGroupLayer *>(node.data());
    return grp && grp->passThroughMode();
}

// 组是否带分格元数据 (漫画分格): 组级透明蒙版 (分格裁剪) 的消费只对分格组
// 生效 —— 无 meta 的既有文档组级蒙版保持改动前的忽略行为。合成热路径
// (compositeLayersRange 分支 A/B 与 compositeSoloRange) 一律读 LayerEntry 的
// panelGroup 缓存位 (syncLayersFromImage 时写入), 不再每遍查侧表; 本谓词保留
// 给没有 LayerEntry 的场景 (如节点侧写/独立工具路径)。
static inline bool nodeIsPanelGroup(const KisNode *node)
{
    return node && !reverie::layerProperty(node, "reverie_panel").toString().isEmpty();
}

// 组级透明蒙版调制核心 (分格裁剪): groupBuf[r] 的 BGRA 像素按蒙版像素调制
// (白=透光, 黑/空=遮挡), 约定与 compositePaintLayer 暂存路径完全一致
// (PixelAlpha::applyMaskModulation, 4 字节直通)。scratch 由调用方跨调用复用
// (容量按需扩到 2*byteCount), 热路径零分配。
// 早退/裁剪: 调制只对组缓冲 extent 与 r 的交集 rr 生效 (交集外组缓冲没有内容,
// 读写都是 no-op), 多格文档一次格操作只调制被改格的 bbox 而非 11 次全画布;
// rr 内 alpha 全 0 (applyMaskModulation 对 la==0 直接跳过) 时同样跳过全部读写,
// 省掉无效的蒙版 readBytes 与整块写回 (多格文档的常规情形)。
static void applyGroupMaskModulation(KisPaintDeviceSP groupBuf, KisPaintDeviceSP maskDev,
                                     const QRect &r, QByteArray &scratch)
{
    if (!groupBuf || !maskDev || r.isEmpty()) return;
    const QRect rr = groupBuf->extent().intersected(r);
    if (rr.isEmpty()) return;
    const size_t pixelCount = size_t(rr.width()) * rr.height();
    const size_t byteCount = pixelCount * 4;
    if (size_t(scratch.size()) < byteCount * 2) {
        scratch.resize(byteCount * 2);
    }
    quint8 *lBuf = reinterpret_cast<quint8 *>(scratch.data());
    quint8 *mBuf = lBuf + byteCount;
    groupBuf->readBytes(lBuf, rr.x(), rr.y(), rr.width(), rr.height());
    bool anyInk = false;
    for (size_t i = 0; i < pixelCount; ++i) {
        if (lBuf[i * 4 + 3] != 0) {
            anyInk = true;
            break;
        }
    }
    if (!anyInk) return;
    maskDev->readBytes(mBuf, rr.x(), rr.y(), rr.width(), rr.height());
    if (maskDev->pixelSize() == 1) {
        PixelAlpha::applyMaskModulationA8(lBuf, mBuf, pixelCount);
    } else {
        PixelAlpha::applyMaskModulation(lBuf, mBuf, pixelCount);
    }
    groupBuf->writeBytes(lBuf, rr.x(), rr.y(), rr.width(), rr.height());
}
} // namespace

void ReverieCore::compositeSoloRange(KisPaintDeviceSP out, int startIdx, int endIdx, const QRect &r)
{
    if (!out || r.isEmpty() || !m_document) {
        return;
    }
    int i = startIdx;
    while (i < endIdx) {
        const LayerEntry &e = m_layers[i];
        if (e.isGroup && e.node) {
            // Find the group's span: entries with depth > e.depth
            int j = i + 1;
            while (j < endIdx && m_layers[j].depth > e.depth) {
                ++j;
            }
            if (!m_soloKeepNodes.contains(e.node)) {
                i = j;
                continue;
            }
            // 组级透明蒙版 (分格裁剪): 查找口径与 compositeLayersRange 主循环一致,
            // 消费同样以分格组 (reverie_panel 非空) 为前提, 与普通合成路径对称
            int maskEntryIdx = -1;
            for (int mi = i + 1; mi < j; ++mi) {
                if (m_layers[mi].depth == e.depth + 1 &&
                    m_layers[mi].nodeType == NodeTypeTransparencyMask &&
                    m_layers[mi].visible && m_layers[mi].node) {
                    maskEntryIdx = mi;
                    break;
                }
            }
            const bool panelMasked = e.panelGroup && maskEntryIdx >= 0;
            // 穿透组: 子层直接合成到 out, 不套用组自身的混合模式/不透明度。
            // 例外与 compositeLayersRange 相同: 带蒙版的分格穿透组退化为下方
            // 隔离路径, 否则蒙版无处施加 (直接调制 out 会波及已合成的下层像素)。
            if (nodeIsPassThroughGroup(KisNodeWSP(e.node)) && !panelMasked) {
                compositeSoloRange(out, i + 1, j, r);
                i = j;
                continue;
            }
            QRect workR = r;
            if (panelMasked) {
                const QString soloOp = e.node->compositeOpId();
                if ((soloOp.isEmpty() || soloOp == QLatin1String("normal")) && !spanHasAdjustment(i + 1, j)) {
                    workR = panelMaskClampRect(maskEntryIdx, r);
                }
                if (workR.isEmpty()) {
                    // 蒙版在独显范围内无内容 ⇒ 调制因子恒 0 ⇒ 本组无可见贡献
                    i = j;
                    continue;
                }
            }
            ScratchDeviceGuard tmpGuard(this, workR);
            KisPaintDeviceSP tmp = tmpGuard.device();
            if (!tmp) {
                i = j;
                continue;
            }
            compositeSoloRange(tmp, i + 1, j, workR);
            if (panelMasked) {
                applyGroupMaskModulation(tmp, groupMaskDeviceFor(maskEntryIdx, workR), workR, m_subRegionBuffer);
            }
            KisPainter painter(out);
            painter.setOpacityF(qreal(e.node->opacity()) / 255.0);
            painter.setCompositeOpId(e.node->compositeOpId());
            KisLayer *layer = dynamic_cast<KisLayer *>(e.node);
            if (layer && !layer->channelFlags().isEmpty()) {
                painter.setChannelFlags(layer->channelFlags());
            }
            painter.bitBlt(workR.topLeft(), tmp, workR);
            painter.end();
            i = j;
        } else {
            // Leaf: composite only if it belongs to the solo keep set
            if (e.node && m_soloKeepNodes.contains(e.node)) {
                // 独立蒙版图层 (透明度蒙版等) 不作为普通叶子输出到画布 —— 与
                // compositeLayersRange 的跳过一致; 独显分格组时蒙版 entry 在
                // keep 集 (后代扫描含 depth+1), 若照画会把蒙版位图整片盖在内容
                // 上, 其消费走上方组级调制。例外: 用户直接独显蒙版本身, 仍画出
                // 蒙版位图便于查看。
                if (e.node != m_soloedNode &&
                    e.nodeType >= NodeTypeTransparencyMask && e.nodeType <= NodeTypeSelectionMask) {
                    ++i;
                    continue;
                }
                if (!m_soloRawMode && (e.isStrokeLayer || e.nodeType == NodeTypeStroke)) {
                    compositeStrokeLayer(out, e, r);
                } else {
                    KisPaintDeviceSP dev = displayLayerDeviceFor(e);
                    if (dev) {
                        const bool rawOverride = (m_soloRawMode && e.node == m_soloedNode);
                        const qreal opacity = rawOverride ? 1.0 : (qreal(e.node->opacity()) / 255.0);
                        const QString opId = rawOverride ? QStringLiteral("normal") : e.node->compositeOpId();
                        QBitArray chanFlags;
                        KisLayer *layer = dynamic_cast<KisLayer *>(e.node);
                        if (!rawOverride && layer && !layer->channelFlags().isEmpty()) {
                            chanFlags = layer->channelFlags();
                        }

                        if (dev->pixelSize() == 1) {
                            // 原生 alpha8 蒙版独显: 先合并运笔中的 temporaryTarget,
                            // 再按脏区 r 转成不透明灰度 RGBA (白=透光 黑=遮挡),
                            // 避免 Android 无 GrayA 时 alpha8->RGBA8 跨空间 bitBlt 无转换路径
                            KisPaintDeviceSP srcDev = dev;
                            KisIndirectPaintingSupport *indirect = dynamic_cast<KisIndirectPaintingSupport *>(e.node);
                            if (indirect && indirect->hasTemporaryTarget()) {
                                if (KisPaintDeviceSP mTemp = indirect->temporaryTarget()) {
                                    if (!m_maskTempScratch || *m_maskTempScratch->colorSpace() != *dev->colorSpace()) {
                                        m_maskTempScratch = new KisPaintDevice(dev->colorSpace());
                                    }
                                    m_maskTempScratch->setDefaultPixel(dev->defaultPixel());
                                    m_maskTempScratch->clear(r);
                                    KisPainter bp(m_maskTempScratch);
                                    bp.setCompositeOpId(COMPOSITE_COPY);
                                    bp.bitBlt(r.topLeft(), dev, r);
                                    bp.end();

                                    KisPainter tp(m_maskTempScratch);
                                    indirect->setupTemporaryPainter(&tp);
                                    if (tp.compositeOpId().isEmpty()) tp.setCompositeOpId(QStringLiteral("normal"));
                                    if ((m_toolMode == ToolEraser || m_indirectTempCompositeOp == QLatin1String("erase")) && i == m_currentLayer) {
                                        tp.setCompositeOpId(QStringLiteral("erase"));
                                    }
                                    if (m_selection) tp.setSelection(m_selection);
                                    tp.bitBlt(r.topLeft(), mTemp, r);
                                    tp.end();
                                    srcDev = m_maskTempScratch;
                                }
                            }
                            if (KisPaintDeviceSP blitDev = strokeMergeScratchDevice()) {
                                const size_t px = size_t(r.width()) * r.height();
                                if (size_t(m_subRegionBuffer.size()) < px * 5) {
                                    m_subRegionBuffer.resize(int(px * 5));
                                }
                                quint8 *a8 = reinterpret_cast<quint8 *>(m_subRegionBuffer.data());
                                quint8 *rgba = a8 + px;
                                srcDev->readBytes(a8, r.x(), r.y(), r.width(), r.height());
                                for (size_t pi = 0; pi < px; ++pi) {
                                    const quint8 v = a8[pi];
                                    rgba[pi * 4] = v;
                                    rgba[pi * 4 + 1] = v;
                                    rgba[pi * 4 + 2] = v;
                                    rgba[pi * 4 + 3] = 255;
                                }
                                blitDev->writeBytes(rgba, r.x(), r.y(), r.width(), r.height());

                                KisPainter painter(out);
                                painter.setOpacityF(opacity);
                                painter.setCompositeOpId(opId);
                                if (!chanFlags.isEmpty()) {
                                    painter.setChannelFlags(chanFlags);
                                }
                                painter.bitBlt(r.topLeft(), blitDev, r);
                                painter.end();
                            }
                        } else {
                            KisPaintLayer *pl = dynamic_cast<KisPaintLayer *>(e.node);
                            KisIndirectPaintingSupport *indirect = dynamic_cast<KisIndirectPaintingSupport *>(e.node);
                            const bool hasTemp = indirect && indirect->hasTemporaryTarget();
                            const bool hasRemote = m_collabActive && hasRemotePreviewForLayer(e.uuid);
                            const bool canDirectTempOver = hasTemp && !hasRemote && pl && opacity >= 0.999 &&
                                (opId.isEmpty() || opId == QLatin1String("normal")) && chanFlags.isEmpty() &&
                                !pl->alphaLocked() && m_toolMode != ToolEraser &&
                                (m_indirectTempCompositeOp.isEmpty() || m_indirectTempCompositeOp == QLatin1String("normal"));

                            if (!hasTemp && !hasRemote) {
                                const QRect devExt = dev->extent();
                                const KoColorSpace *cs = dev->colorSpace();
                                const bool isDefaultTransparent = !cs || cs->opacityU8(dev->defaultPixel().data()) == 0;
                                if (!isDefaultTransparent || (!devExt.isEmpty() && devExt.intersects(r)) ||
                                    opId == COMPOSITE_COPY || opId == COMPOSITE_CLEAR) {
                                    KisPainter painter(out);
                                    painter.setOpacityF(opacity);
                                    painter.setCompositeOpId(opId);
                                    if (!chanFlags.isEmpty()) {
                                        painter.setChannelFlags(chanFlags);
                                    }
                                    painter.bitBlt(r.topLeft(), dev, r);
                                    painter.end();
                                }
                            } else if (canDirectTempOver) {
                                KisPainter devPainter(out);
                                devPainter.setCompositeOpId(QStringLiteral("normal"));
                                devPainter.setOpacityToUnit();
                                devPainter.bitBlt(r.topLeft(), dev, r);
                                devPainter.end();
                                if (KisPaintDeviceSP tempTarget = pl->temporaryTarget()) {
                                    KisPainter tempPainter(out);
                                    pl->setupTemporaryPainter(&tempPainter);
                                    if (tempPainter.compositeOpId().isEmpty()) {
                                        tempPainter.setCompositeOpId(QStringLiteral("normal"));
                                    }
                                    if (m_selection) {
                                        tempPainter.setSelection(m_selection);
                                    }
                                    tempPainter.bitBlt(r.topLeft(), tempTarget, r);
                                    tempPainter.end();
                                }
                            } else if (KisPaintDeviceSP scratch = strokeMergeScratchDevice()) {
                                {
                                    KisPainter basePainter(scratch);
                                    basePainter.setCompositeOpId(COMPOSITE_COPY);
                                    basePainter.bitBlt(r.topLeft(), dev, r);
                                    basePainter.end();
                                }
                                if (hasTemp) {
                                    if (KisPaintDeviceSP tempTarget = indirect->temporaryTarget()) {
                                        KisPainter tempPainter(scratch);
                                        indirect->setupTemporaryPainter(&tempPainter);
                                        if (tempPainter.compositeOpId().isEmpty()) {
                                            tempPainter.setCompositeOpId(QStringLiteral("normal"));
                                        }
                                        if (m_toolMode == ToolEraser || m_indirectTempCompositeOp == QLatin1String("erase")) {
                                            tempPainter.setCompositeOpId(QStringLiteral("erase"));
                                        }
                                        if (m_selection) {
                                            tempPainter.setSelection(m_selection);
                                        }
                                        tempPainter.bitBlt(r.topLeft(), tempTarget, r);
                                        tempPainter.end();
                                    }
                                }
                                if (hasRemote) {
                                    const QBitArray layerAlphaFlags = (pl && pl->alphaLocked()) ? pl->channelLockFlags() : QBitArray();
                                    compositeRemotePreviewsForLayer(e.uuid, scratch, r, layerAlphaFlags);
                                }
                                KisPainter painter(out);
                                painter.setOpacityF(opacity);
                                painter.setCompositeOpId(opId);
                                if (!chanFlags.isEmpty()) {
                                    painter.setChannelFlags(chanFlags);
                                }
                                painter.bitBlt(r.topLeft(), scratch, r);
                                painter.end();
                            }
                        }
                    }
                }
            }
            ++i;
        }
    }
}

// 组级透明蒙版设备解析 (分格裁剪): 可见的透明蒙版 (原生 KisTransparencyMask 子节点
// 或旧式标记颜料层); 蒙版上有临时笔迹时先把临时目标合成进 scratch 一并返回。
// 供 compositeLayersRange 的 maskDeviceFor lambda 与 compositeSoloRange 共用。
// scratch 与蒙版设备同色彩空间 (原生蒙版为 alpha8), 避免 Android 无 GrayA 时
// RGBA8<->ALPHA8 跨空间 bitBlt 触发无路径色彩转换。
KisPaintDeviceSP ReverieCore::groupMaskDeviceFor(int mIdx, const QRect &r)
{
    if (mIdx < 0 || mIdx >= m_layers.size()) return nullptr;
    const LayerEntry &me = m_layers[mIdx];
    if (!me.visible || !me.node) return nullptr;
    KisPaintDeviceSP mDev = layerPaintDeviceFor(me);
    if (!mDev) return nullptr;
    KisIndirectPaintingSupport *indirect = dynamic_cast<KisIndirectPaintingSupport *>(me.node);
    if (indirect && indirect->hasTemporaryTarget()) {
        KisPaintDeviceSP mTemp = indirect->temporaryTarget();
        if (mTemp) {
            if (!m_maskTempScratch || *m_maskTempScratch->colorSpace() != *mDev->colorSpace()) {
                m_maskTempScratch = new KisPaintDevice(mDev->colorSpace());
            }
            m_maskTempScratch->setDefaultPixel(mDev->defaultPixel());
            m_maskTempScratch->clear(r);
            KisPainter bp(m_maskTempScratch);
            bp.setCompositeOpId(COMPOSITE_COPY);
            bp.bitBlt(r.topLeft(), mDev, r);
            bp.end();

            KisPainter tp(m_maskTempScratch);
            indirect->setupTemporaryPainter(&tp);
            if (tp.compositeOpId().isEmpty()) tp.setCompositeOpId(QStringLiteral("normal"));
            if ((m_toolMode == ToolEraser || m_indirectTempCompositeOp == QLatin1String("erase")) && mIdx == m_currentLayer) tp.setCompositeOpId(QStringLiteral("erase"));
            tp.bitBlt(r.topLeft(), mTemp, r);
            tp.end();
            return m_maskTempScratch;
        }
    }
    return mDev;
}

// 分格组蒙版钳制矩形 (分格裁剪 T2): 返回本组 组合/调制/blit 的收窄工作矩形。
//
// 等价性论证: 钳制矩形 = r ∩ 文档矩形 ∩ 蒙版设备 exactBounds()。分格蒙版的
// 白域 (可见 quad 像素) 恒 ⊆ exactBounds(), 所以钳制矩形外蒙版像素要么在瓦片
// 外 (读取为 defaultPixel), 要么在瓦片内但 alpha==0 —— 两种情况经
// PixelAlpha::applyMaskModulation 调制后 factor 均为 0 (ma==0 时 gray=0,
// mFactor=0), 组内容在该处贡献 alpha-0 像素, OVER blit 到 out 上是恒等操作。
// 因此只合成/调制/blit 钳制矩形与原来的全 r 结果逐像素一致, 省掉格外像素的
// 全部组合、调制与 blit 工作。注意不能只收紧 applyGroupMaskModulation 内部的
// rr: 界外组内容像素未被调制, 会以原 alpha blit 出去造成泄漏 —— 必须
// 组合、调制、blit 三者同用收窄矩形。
//
// 各守卫理由 (任一不满足即返回原 r, 退回改动前行为):
//  - r 空 / maskEntryIdx 越界: 无可钳信息;
//  - 蒙版 entry 不可见 / node 为空 / 取不到颜料设备: 蒙版不生效, 无从收窄;
//  - 蒙版有 temporaryTarget (运笔中): 临时笔迹不在 paintDevice 的 exactBounds
//    里, 钳了会裁掉正在画的蒙版笔迹, 保守不钳 (与 groupMaskDeviceFor 的
//    temporaryTarget 判据同款);
//  - 蒙版 defaultPixel 的 alpha 非 0: 瓦片外像素按该不透明默认色参与调制,
//    "界外=遮挡" 不成立, exactBounds 不代表真实白域, 不钳;
//  - 组 span 内含调整层时调用方放弃钳制 (spanHasAdjustment, 在分支 A/B 调用
//    前自查): applyAdjustment 以 r.adjusted(-margin..) 向外读组缓冲, 收窄后
//    边带 [workR, r) 读到的是池化 scratch 的上一次合成残留 (分支 A) 或透明
//    (分支 B), 滤镜输出边缘被污染/与改动前行为发散;
//  - 否则 r ∩ 文档矩形 ∩ exactBounds()。
//
// exactBounds 成本: 稀疏蒙版瓦片少时近乎廉价; 旧的全画布白底文档蒙版是
// O(tile) 遍历, 只发生在重合成路径上, 可接受。
QRect ReverieCore::panelMaskClampRect(int maskEntryIdx, const QRect &r) const
{
    if (!m_document || r.isEmpty() || maskEntryIdx < 0 || maskEntryIdx >= m_layers.size()) {
        return r;
    }
    const LayerEntry &me = m_layers[maskEntryIdx];
    if (!me.visible || !me.node) {
        return r;
    }
    KisPaintDeviceSP mDev = layerPaintDeviceFor(me);
    if (!mDev) {
        return r;
    }
    // 运笔中 (临时笔迹未落盘) 保守不钳
    KisIndirectPaintingSupport *indirect = dynamic_cast<KisIndirectPaintingSupport *>(me.node);
    if (indirect && indirect->hasTemporaryTarget()) {
        return r;
    }
    const KoColorSpace *cs = mDev->colorSpace();
    if (cs && cs->opacityU8(mDev->defaultPixel().data()) != 0) {
        return r;
    }
    return r.intersected(QRect(0, 0, m_document->width(), m_document->height()))
            .intersected(mDev->exactBounds());
}

// entry 区间 [from, to) 内是否存在调整层 entry (不论可见性): 分格组蒙版钳制的
// 调用方守卫 —— applyAdjustment 以 r.adjusted(-margin..) 向外读组缓冲, 组合/
// blit 收窄后边带 [workR, r) 不再是干净内容 (分支 A 是池化 scratch 的上次合成
// 残留, 分支 B 是透明), 滤镜边缘输出被污染或与改动前行为发散, 故含调整层时
// 整组放弃钳制。solo 路径递归组合保持 full, 无此问题, 不需要该守卫。
bool ReverieCore::spanHasAdjustment(int from, int to) const
{
    for (int i = from; i < to && i < m_layers.size(); ++i) {
        if (m_layers[i].nodeType == NodeTypeAdjustment) {
            return true;
        }
    }
    return false;
}

void ReverieCore::compositeLayersRange(KisPaintDeviceSP out, int startIdx, int endIdx, const QRect &r,
                                       int excludeIdx)
{
    KisImageSP image = m_document;
    if (!out || r.isEmpty() || !image) {
        return;
    }

    auto adjustmentMargin = [&](const LayerEntry &adjEntry) -> int {
        KisAdjustmentLayer *adj = dynamic_cast<KisAdjustmentLayer *>(adjEntry.node);
        if (!adj || adjEntry.node->opacity() == 0) {
            return 0;
        }
        KisFilterConfigurationSP config = adj->filter();
        if (!config) {
            return 0;
        }
        QVariant v;
        const int type = config->getProperty("reverieType", v) ? v.toInt() : 0;
        return reverieFilterMargin(type);
    };

    auto applyAdjustment = [&](KisPaintDeviceSP srcDev, KisPaintDeviceSP dstDev,
                               const LayerEntry &adjEntry, const QRect &targetRect) {
        KisAdjustmentLayer *adj = dynamic_cast<KisAdjustmentLayer *>(adjEntry.node);
        const quint8 op = adjEntry.node->opacity();
        KisFilterConfigurationSP config = adj ? adj->filter() : nullptr;
        if (adj && config && op > 0) {
            QVariant v;
            const int type = config->getProperty("reverieType", v) ? v.toInt() : 0;
            const double p1 = config->getProperty("p1", v) ? v.toDouble() : 0.0;
            const double p2 = config->getProperty("p2", v) ? v.toDouble() : 0.0;
            const double p3 = config->getProperty("p3", v) ? v.toDouble() : 0.0;
            const double p4 = config->getProperty("p4", v) ? v.toDouble() : 0.0;
            const bool hasLut = config->getProperty("lut", v);
            const QByteArray lut = hasLut ? v.toByteArray() : QByteArray();

            const int margin = reverieFilterMargin(type);
            const QRect docRect = paintingBounds();
            const QRect targetR = targetRect.intersected(docRect);
            const QRect work = targetR.adjusted(-margin, -margin, margin, margin).intersected(docRect);

            if (!work.isEmpty() && !targetR.isEmpty()) {
                QImage img(work.width(), work.height(), QImage::Format_ARGB32_Premultiplied);
                if (!img.isNull()) {
                    srcDev->readBytes(img.bits(), work.x(), work.y(), work.width(), work.height());
                    reverieApplyFilterWithOpacity(img, type, p1, p2, p3, p4, lut, op);

                    if (work == targetR) {
                        dstDev->writeBytes(img.constBits(), work.x(), work.y(), work.width(), work.height());
                    } else {
                        const int sx = targetR.x() - work.x();
                        const int sy = targetR.y() - work.y();
                        QImage cropped(targetR.width(), targetR.height(), img.format());
                        for (int row = 0; row < cropped.height(); ++row) {
                            memcpy(cropped.scanLine(row),
                                   img.scanLine(sy + row) + sx * 4,
                                   size_t(cropped.width()) * 4);
                        }
                        dstDev->writeBytes(cropped.constBits(), targetR.x(), targetR.y(), cropped.width(), cropped.height());
                    }
                }
            }
        }
    };

    auto maskDeviceFor = [&](int mIdx, const QRect &maskRect) -> KisPaintDeviceSP {
        return groupMaskDeviceFor(mIdx, maskRect);
    };

    // 组级透明蒙版调制 (分格): 组可见子层中带 reverie_is_transparency_mask 的
    // 颜料层与 paint 层共用同一 maskEntryIdx 查找 (见主循环); 组内子层合成进
    // 组缓冲后按与 compositePaintLayer 暂存路径完全相同的 region/像素数/stride
    // (4 字节直通 BGRA) 约定做 applyMaskModulation (白=透光 黑/空=遮挡)。
    // 调制核心与早退逻辑在文件级 applyGroupMaskModulation (compositeSoloRange
    // 亦复用); 消费口径见各调用点的分格组判定。
    // maskR: 调制工作矩形 —— 分格组走 panelMaskClampRect 收窄矩形 (组合/blit
    // 同用, 见分支 A/B), 非钳制路径传原 r。
    auto applyGroupMask = [&](KisPaintDeviceSP groupBuf, int maskIdx, const QRect &maskR) {
        KisPaintDeviceSP mDev = (maskIdx >= 0) ? maskDeviceFor(maskIdx, maskR) : nullptr;
        if (!groupBuf || !mDev) return;
        applyGroupMaskModulation(groupBuf, mDev, maskR, m_subRegionBuffer);
    };

    auto compositePaintLayer = [&](KisPaintDeviceSP target, const LayerEntry &le, int leIdx, bool lockAlpha, qreal overrideOpacity, const QString &overrideOp, int maskIdx, const QRect &paintR) {
        KisPaintDeviceSP dev = displayLayerDeviceFor(le);
        if (!dev) return;

        KisPaintDeviceSP src = nullptr;
        if (KisPaintLayer *plOnion = dynamic_cast<KisPaintLayer *>(le.node)) {
            if (plOnion->onionSkinEnabled()) {
                if (!m_strokeOnionCacheExtent.contains(leIdx)) {
                    strokeOnionProjection(leIdx);
                }
                const QRect onionExt = strokeOnionExtent(leIdx);
                if (!onionExt.isEmpty() && onionExt.intersects(paintR)) {
                    src = strokeOnionProjection(leIdx);
                }
            }
        }

        KisPaintLayer *pl = dynamic_cast<KisPaintLayer *>(le.node);
        const bool hasTemp = pl && pl->hasTemporaryTarget();
        const bool hasRemote = m_collabActive && hasRemotePreviewForLayer(le.uuid);
        KisPaintDeviceSP maskDev = (maskIdx >= 0) ? maskDeviceFor(maskIdx, paintR) : nullptr;

        const qreal opacity = (overrideOpacity >= 0.0) ? overrideOpacity : (qreal(le.node->opacity()) / 255.0);
        const QString opId = (!overrideOp.isEmpty()) ? overrideOp : le.node->compositeOpId();

        QBitArray chanFlags;
        if (lockAlpha) {
            chanFlags = target->colorSpace()->channelFlags(true, false);
        }
        KisLayer *layer = dynamic_cast<KisLayer *>(le.node);
        if (layer && !layer->channelFlags().isEmpty()) {
            if (lockAlpha) {
                chanFlags &= layer->channelFlags();
            } else {
                chanFlags = layer->channelFlags();
            }
        }

        // Wash 模式 (间接绘制, hasTemp) 在 100% 不透明、normal、无 Alpha 锁的图层上走直通:
        //   Over(Over(out, dev, 1), temp, tempOpacity) == Over(out, Over(dev, temp, tempOpacity), 1)
        // 按次序把 dev 与临时目标直接合到 target, 省掉拼装暂存的整块写入与读出 (两次 bitBlt)。
        // 数学上等价; 8 位整数下两种结合次序的舍入可能差 1 LSB (只影响运笔中的显示, 抬笔后
        // 由 Krita 自己的合成接管)。洋葱皮 / 图层蒙版 / 半透明 / 非 normal 混合 / 通道锁 /
        // Alpha 锁 / 橡皮擦 / 非 normal 的临时算子任一成立就退回暂存路径。
        const bool canDirectTempOver = !src && hasTemp && !hasRemote && pl && !maskDev && opacity >= 0.999 &&
            (opId.isEmpty() || opId == QLatin1String("normal")) && chanFlags.isEmpty() &&
            !pl->alphaLocked() && m_toolMode != ToolEraser &&
            (m_indirectTempCompositeOp.isEmpty() || m_indirectTempCompositeOp == QLatin1String("normal"));

        if (!src && !hasTemp && !hasRemote && !maskDev) {
            const QRect devExt = dev->extent();
            const KoColorSpace *cs = dev->colorSpace();
            const bool isDefaultTransparent = !cs || cs->opacityU8(dev->defaultPixel().data()) == 0;
            if (isDefaultTransparent && (devExt.isEmpty() || !devExt.intersects(paintR))) {
                if (opId != COMPOSITE_COPY && opId != COMPOSITE_CLEAR) {
                    return;
                }
            }

            KisPainter painter(target);
            painter.setOpacityF(opacity);
            painter.setCompositeOpId(opId);
            if (!chanFlags.isEmpty()) {
                painter.setChannelFlags(chanFlags);
            }
            painter.bitBlt(paintR.topLeft(), dev, paintR);
            painter.end();
        } else if (canDirectTempOver) {
            KisPainter devPainter(target);
            devPainter.setCompositeOpId(QStringLiteral("normal"));
            devPainter.setOpacityToUnit();
            devPainter.bitBlt(paintR.topLeft(), dev, paintR);
            devPainter.end();
            // 临时目标的合成设置与暂存路径完全一致 (setupTemporaryPainter + 同样的覆盖), 只是直接落在 target 上
            if (KisPaintDeviceSP tempTarget = pl->temporaryTarget()) {
                KisPainter tempPainter(target);
                pl->setupTemporaryPainter(&tempPainter);
                if (tempPainter.compositeOpId().isEmpty()) {
                    tempPainter.setCompositeOpId(QStringLiteral("normal"));
                }
                if (m_selection) {
                    tempPainter.setSelection(m_selection);
                }
                tempPainter.bitBlt(paintR.topLeft(), tempTarget, paintR);
                tempPainter.end();
            }
        } else {
            // 没有洋葱皮时本层直接 COMPOSITE_COPY 进暂存 (覆盖 paintR 内全部像素), 与"先 clear 再 normal
            // 叠到全透明上"结果相同, 省掉一次 clear(paintR) 遍历。
            KisPaintDeviceSP scratch = src ? strokeMergeScratch(paintR) : strokeMergeScratchDevice();
            if (!scratch) return;
            if (src) {
                KisPainter onionPainter(scratch);
                onionPainter.setCompositeOpId(QStringLiteral("behind"));
                onionPainter.bitBlt(paintR.topLeft(), src, paintR);
                onionPainter.end();
            }
            {
                KisPainter basePainter(scratch);
                basePainter.setCompositeOpId(src ? QStringLiteral("normal") : QString(COMPOSITE_COPY));
                basePainter.bitBlt(paintR.topLeft(), dev, paintR);
                basePainter.end();
            }
            if (hasTemp) {
                KisPaintDeviceSP tempTarget = pl ? pl->temporaryTarget() : nullptr;
                if (tempTarget) {
                    KisPainter tempPainter(scratch);
                    if (pl) {
                        pl->setupTemporaryPainter(&tempPainter);
                    } else {
                        tempPainter.setOpacityF(qBound<qreal>(0.0, m_strokeOpacity, 1.0));
                    }
                    if (tempPainter.compositeOpId().isEmpty()) {
                        tempPainter.setCompositeOpId(QStringLiteral("normal"));
                    }
                    if (m_toolMode == ToolEraser || m_indirectTempCompositeOp == QLatin1String("erase")) {
                        tempPainter.setCompositeOpId(QStringLiteral("erase"));
                    }
                    if (m_selection) {
                        tempPainter.setSelection(m_selection);
                    }
                    tempPainter.bitBlt(paintR.topLeft(), tempTarget, paintR);
                    tempPainter.end();
                }
            }
            if (hasRemote) {
                const QBitArray layerAlphaFlags = (pl && pl->alphaLocked()) ? pl->channelLockFlags() : QBitArray();
                compositeRemotePreviewsForLayer(le.uuid, scratch, paintR, layerAlphaFlags);
            }
            if (maskDev) {
                const size_t pixelCount = size_t(paintR.width()) * paintR.height();
                const size_t byteCount = pixelCount * 4;
                if (size_t(m_subRegionBuffer.size()) < byteCount * 2) {
                    m_subRegionBuffer.resize(byteCount * 2);
                }
                quint8 *lBuf = reinterpret_cast<quint8 *>(m_subRegionBuffer.data());
                quint8 *mBuf = lBuf + byteCount;
                scratch->readBytes(lBuf, paintR.x(), paintR.y(), paintR.width(), paintR.height());
                maskDev->readBytes(mBuf, paintR.x(), paintR.y(), paintR.width(), paintR.height());
                if (maskDev->pixelSize() == 1) {
                    PixelAlpha::applyMaskModulationA8(lBuf, mBuf, pixelCount);
                } else {
                    PixelAlpha::applyMaskModulation(lBuf, mBuf, pixelCount);
                }
                scratch->writeBytes(lBuf, paintR.x(), paintR.y(), paintR.width(), paintR.height());
            }
            KisPainter painter(target);
            painter.setOpacityF(opacity);
            painter.setCompositeOpId(opId);
            if (!chanFlags.isEmpty()) {
                painter.setChannelFlags(chanFlags);
            }
            painter.bitBlt(paintR.topLeft(), scratch, paintR);
            painter.end();
        }
    };

    // Transform isolated content before applying its opacity, blend mode and clipping.
    // Children recurse normally, so nested groups compose in local-to-parent order.
    const bool motion = LayerMotion::present(m_revAssets);
    const int motionTime = motion ? animationCurrentTime() : 0;
    auto drawMotion = [&](int idx, int subtreeEnd, int mask, KisPaintDeviceSP dst,
                          const QRect &area, bool base, bool clipped) {
        const auto &entry = m_layers[idx];
        if (!motion || entry.uuid.isEmpty() || area.isEmpty()) return false;
        const auto it = m_revAssets.constFind(LayerMotion::prefix + entry.uuid);
        if (it == m_revAssets.cend()) return false;
        const QTransform pose = LayerMotion::at(it.value(), motionTime);
        if (pose.isIdentity() || dst->pixelSize() != 4) return false;
        const QRect doc(0, 0, image->width(), image->height());
        QRect source = pose.inverted().mapRect(QRectF(area)).toAlignedRect()
            .adjusted(-2, -2, 2, 2).intersected(doc);
        if (!entry.isGroup && mask < 0 && !m_drawing && !m_collabActive) {
            auto *paint = dynamic_cast<KisPaintLayer *>(entry.node);
            const auto device = displayLayerDeviceFor(entry);
            if (paint && !paint->onionSkinEnabled() && !paint->hasTemporaryTarget() && device &&
                device->colorSpace()->opacityU8(device->defaultPixel().data()) == 0) {
                source &= device->extent();
            }
        }
        if (source.isEmpty()) return true;
        ScratchDeviceGuard input(this, source);
        auto content = input.device();
        if (!content) return false;
        if (entry.isGroup) {
            compositeLayersRange(content, idx + 1, subtreeEnd, source, excludeIdx);
            if (mask >= 0) applyGroupMask(content, mask, source);
        } else {
            compositePaintLayer(content, entry, idx, false, 1.0, QStringLiteral("normal"), mask, source);
        }
        const QRect bounds = content->extent().intersected(source);
        if (bounds.isEmpty()) return true;
        const QRect dest = pose.mapRect(QRectF(bounds)).toAlignedRect().adjusted(-1,-1,1,1).intersected(area);
        if (dest.isEmpty()) return true;
        QImage src(bounds.size(), QImage::Format_ARGB32), result(dest.size(), QImage::Format_ARGB32);
        if (src.isNull() || result.isNull()) return false;
        content->readBytes(src.bits(), bounds.x(), bounds.y(), bounds.width(), bounds.height());
        result.fill(Qt::transparent);
        {
            QPainter p(&result);
            p.setRenderHint(QPainter::SmoothPixmapTransform);
            p.translate(-dest.topLeft());
            p.setTransform(pose, true);
            p.drawImage(bounds.topLeft(), src);
        }
        ScratchDeviceGuard output(this, dest);
        auto transformed = output.device();
        if (!transformed) return false;
        transformed->writeBytes(result.constBits(), dest.x(), dest.y(), dest.width(), dest.height());
        KisPainter painter(dst);
        painter.setOpacityF(base ? 1.0 : qreal(entry.node->opacity()) / 255.0);
        painter.setCompositeOpId(base ? QStringLiteral("normal") : entry.node->compositeOpId());
        QBitArray flags = dst->colorSpace()->channelFlags(true, !clipped);
        auto *layer = dynamic_cast<KisLayer *>(entry.node);
        if (layer && !layer->channelFlags().isEmpty()) flags &= layer->channelFlags();
        painter.setChannelFlags(flags);
        painter.bitBlt(dest.topLeft(), transformed, dest);
        painter.end();
        return true;
    };

    int i = startIdx;
    while (i < endIdx) {
        if (i < 0 || i >= m_layers.size()) break;
        const LayerEntry &e = m_layers[i];
        if (i == excludeIdx || !e.visible || !e.node) {
            if (e.isGroup) {
                int j = i + 1;
                while (j < endIdx && m_layers[j].depth > e.depth) {
                    ++j;
                }
                i = j;
            } else {
                ++i;
            }
            continue;
        }

        // 独立蒙版图层 (透明度蒙版、局部选区蒙版、变换蒙版、滤镜蒙版): 不作为普通图层直接输出到画布
        if (e.nodeType >= NodeTypeTransparencyMask && e.nodeType <= NodeTypeSelectionMask) {
            ++i;
            continue;
        }

        // 剪切蒙版孤立层 (下方的基底被隐藏/被排除/不存在): 跳过绘制
        if (e.clipped) {
            if (e.isGroup) {
                int j = i + 1;
                while (j < endIdx && m_layers[j].depth > e.depth) {
                    ++j;
                }
                i = j;
            } else {
                ++i;
            }
            continue;
        }

        // 计算当前图层及其子树结束位置 (包含其下的子图层与蒙版)
        int eEnd = i + 1;
        while (eEnd < endIdx && m_layers[eEnd].depth > e.depth) {
            ++eEnd;
        }

        // 查找直接挂载在当前图层下的可见透明度蒙版 (若有)
        int maskEntryIdx = -1;
        for (int mi = i + 1; mi < eEnd; ++mi) {
            if (m_layers[mi].depth == e.depth + 1 &&
                m_layers[mi].nodeType == NodeTypeTransparencyMask &&
                m_layers[mi].visible && m_layers[mi].node) {
                maskEntryIdx = mi;
                break;
            }
        }

        // 检查上方紧邻且同深度的剪切蒙版层链 (逐层跳过整棵子树: 被剪切层挂载的蒙版条目
        // depth+1 紧跟其后, 只前进一格会把链扫描截断在蒙版上, 其后的剪切层会被主循环
        // 误判为孤立剪切层而跳过)
        int clipEnd = eEnd;
        while (clipEnd < endIdx && m_layers[clipEnd].depth == e.depth && m_layers[clipEnd].clipped) {
            int cEnd = clipEnd + 1;
            while (cEnd < endIdx && m_layers[cEnd].depth > e.depth) {
                ++cEnd;
            }
            clipEnd = cEnd;
        }

        // 分支 A: 无剪切蒙版层, 走快速既有路径
        if (clipEnd == eEnd) {
            if (motion && drawMotion(i, eEnd, maskEntryIdx, out, r, false, false)) {
                i = eEnd;
                continue;
            }
            if (e.isGroup) {
                // 穿透混合模式: 子层各自按自身混合模式直接合成到父级上下文,
                // 组自身的混合模式/不透明度被忽略 (与 Krita 原生 merger 语义一致)。
                // 此处不能走 tmp 中转, 否则组会退化成隔离组。
                // 例外: 组级裁剪蒙版 (分格) 只能作用于组的隔离合成结果 —— 直接在
                // out 上调制会波及更下层已合成的像素, 所以带可见蒙版的穿透组
                // 退化为下方 tmp 隔离路径 (蒙版调制见 applyGroupMask)。
                // 该退化只对分格组 (reverie_panel 非空) 生效: 无 meta 的既有穿透
                // 组文档回到改动前行为 (直接合成, 组级蒙版忽略)。
                const bool eIsPanelGroup = e.panelGroup;
                const bool applyNativeGroupMask = maskEntryIdx >= 0 &&
                    (eIsPanelGroup || dynamic_cast<const KisMask *>(m_layers[maskEntryIdx].node) != nullptr);
                if (nodeIsPassThroughGroup(KisNodeWSP(e.node)) && !applyNativeGroupMask) {
                    compositeLayersRange(out, i + 1, eEnd, r, excludeIdx);
                } else {
                    // 分格组蒙版钳制 (T2): 组合/调制/blit 三者同用收窄矩形 (等价性
                    // 论证见 panelMaskClampRect); 仅对混合模式为空/normal 的分格组
                    // 生效 —— 透明源对其他混合模式不保证恒等, 不钳; 组 span 含
                    // 调整层时也不钳 (滤镜 margin 越界读组缓冲, 见 spanHasAdjustment)
                    QRect workR = r;
                    if (eIsPanelGroup && maskEntryIdx >= 0 && !spanHasAdjustment(i + 1, eEnd)) {
                        const QString groupOp = e.node->compositeOpId();
                        if (groupOp.isEmpty() || groupOp == QLatin1String("normal")) {
                            workR = panelMaskClampRect(maskEntryIdx, r);
                            if (workR.isEmpty()) {
                                // 蒙版在本脏区无内容 ⇒ 调制因子恒 0 ⇒ 本组无可见贡献
                                i = eEnd;
                                continue;
                            }
                        }
                    }
                    ScratchDeviceGuard tmpGuard(this, workR);
                    KisPaintDeviceSP tmp = tmpGuard.device();
                    compositeLayersRange(tmp, i + 1, eEnd, workR, excludeIdx);
                    applyGroupMask(tmp, applyNativeGroupMask ? maskEntryIdx : -1, workR);   // 非分格/无原生蒙版时内部直通
                    KisPainter painter(out);
                    painter.setOpacityF(qreal(e.node->opacity()) / 255.0);
                    painter.setCompositeOpId(e.node->compositeOpId());
                    KisLayer *layer = dynamic_cast<KisLayer *>(e.node);
                    if (layer && !layer->channelFlags().isEmpty()) {
                        painter.setChannelFlags(layer->channelFlags());
                    }
                    painter.bitBlt(workR.topLeft(), tmp, workR);
                    painter.end();
                }
            } else if (e.nodeType == NodeTypeAdjustment) {
                const QRect docRect = paintingBounds();
                const QRect targetR = r.intersected(docRect);
                const int adjM = adjustmentMargin(e);
                const QRect workR = targetR.adjusted(-adjM, -adjM, adjM, adjM).intersected(docRect);
                if (adjM > 0 && workR != targetR) {
                    ScratchDeviceGuard workGuard(this, workR);
                    KisPaintDeviceSP workDev = workGuard.device();
                    if (workDev) {
                        if (startIdx == 0 && out.data() == image->projection().data()) {
                            const KoColor defaultBg = image->defaultProjectionColor();
                            if (defaultBg.opacityU8() > 0) {
                                workDev->fill(workR, defaultBg);
                            }
                        }
                        if (i > startIdx) {
                            compositeLayersRange(workDev, startIdx, i, workR, excludeIdx);
                        }
                        applyAdjustment(workDev, out, e, targetR);
                    } else {
                        applyAdjustment(out, out, e, targetR);
                    }
                } else {
                    applyAdjustment(out, out, e, targetR);
                }
            } else if (e.isStrokeLayer || e.nodeType == NodeTypeStroke) {
                compositeStrokeLayer(out, e, r);
            } else {
                compositePaintLayer(out, e, i, false, -1.0, QString(), maskEntryIdx, r);
            }
            i = eEnd;
            continue;
        }

        // 分支 B: 存在剪切蒙版链 (Base Layer + 1..N Clipped Layers)
        // 计算剪切链内可见调整层的卷积外扩余量总和 (局部脏区时防止邻域采样读到陈旧残留)
        int clipAdjMargin = (!e.isGroup && e.nodeType == NodeTypeAdjustment) ? adjustmentMargin(e) : 0;
        for (int scanIdx = eEnd; scanIdx < clipEnd; ) {
            const LayerEntry &sc = m_layers[scanIdx];
            if (sc.isGroup) {
                int gEnd = scanIdx + 1;
                while (gEnd < clipEnd && m_layers[gEnd].depth > sc.depth) ++gEnd;
                scanIdx = gEnd;
            } else {
                if (sc.visible && sc.node && scanIdx != excludeIdx && sc.nodeType == NodeTypeAdjustment) {
                    clipAdjMargin += adjustmentMargin(sc);
                }
                ++scanIdx;
            }
        }
        const QRect docRect = paintingBounds();
        const QRect chainR = (clipAdjMargin > 0)
            ? r.adjusted(-clipAdjMargin, -clipAdjMargin, clipAdjMargin, clipAdjMargin).intersected(docRect)
            : r;

        // 分格组基底的蒙版钳制 (T2): 仅对分格组基底、混合模式为空/normal 时把
        // 基底组合与组蒙版调制收窄到蒙版真实内容范围 (等价性论证见
        // panelMaskClampRect); 组 span 含调整层时不钳 (同分支 A, 见
        // spanHasAdjustment); 剪切链层被基底 alpha 锁定, 界外恒 alpha-0,
        // 链循环与最终 blit 保持用原 r 无需钳
        QRect panelBaseR = chainR;
        if (e.isGroup && maskEntryIdx >= 0 && e.panelGroup && !spanHasAdjustment(i + 1, clipEnd)) {
            const QString baseOp = e.node->compositeOpId();
            if (baseOp.isEmpty() || baseOp == QLatin1String("normal")) {
                panelBaseR = panelMaskClampRect(maskEntryIdx, chainR);
                if (panelBaseR.isEmpty()) {
                    // 基底在收窄矩形外全透明 ⇒ 剪切链锁定 alpha 后同样无贡献
                    // ⇒ 整条"基底+剪切"在本脏区不可见
                    i = clipEnd;
                    continue;
                }
            }
        }
        ScratchDeviceGuard clipGuard(this, chainR);
        KisPaintDeviceSP clipScratch = clipGuard.device();

        // 1. 渲染 Base Layer 内容到 clipScratch (以 100% 不透明度与 Normal 混合, 自身混合模式/不透明度在最终合入 out 时应用)
        // 穿透组作为剪切基底: 其子层直接合成到 clipScratch, 仍由第 3 步按组的属性合入 out,
        // 保证"被剪切的层"能正确透过基底内容显示
        int remMargin = clipAdjMargin;
        const bool movedBase = motion && drawMotion(i, eEnd, maskEntryIdx, clipScratch, chainR, true, false);
        if (movedBase) {
            // The group mask was sampled in source coordinates.
        } else if (e.isGroup) {
            compositeLayersRange(clipScratch, i + 1, eEnd, panelBaseR, excludeIdx);
        } else if (e.nodeType == NodeTypeAdjustment) {
            remMargin = qMax(0, remMargin - adjustmentMargin(e));
            const QRect stepR = (remMargin > 0)
                ? r.adjusted(-remMargin, -remMargin, remMargin, remMargin).intersected(docRect)
                : r.intersected(docRect);
            applyAdjustment(clipScratch, clipScratch, e, stepR);
        } else if (e.isStrokeLayer || e.nodeType == NodeTypeStroke) {
            compositeStrokeLayer(clipScratch, e, chainR);
        } else {
            compositePaintLayer(clipScratch, e, i, false, 1.0, QStringLiteral("normal"), maskEntryIdx, chainR);
        }
        // 组作为剪切基底时同样消费组级蒙版 (分格或原生 KisMask): 先调制基底内容,
        // 之后的剪切链以 alpha 锁叠加, 使整条"基底+剪切"都被组蒙版约束
        if (!movedBase && e.isGroup && maskEntryIdx >= 0 &&
            (e.panelGroup || dynamic_cast<const KisMask *>(m_layers[maskEntryIdx].node) != nullptr)) {
            applyGroupMask(clipScratch, maskEntryIdx, panelBaseR);
        }

        // 2. 依次渲染剪切蒙版层链到 clipScratch (锁定 Alpha 通道)
        int cIdx = eEnd;
        while (cIdx < clipEnd) {
            const LayerEntry &c = m_layers[cIdx];
            // 逐层跳过整棵子树: 蒙版条目不是剪切链成员, 不能当图层画进 clipScratch
            int cEnd = cIdx + 1;
            while (cEnd < clipEnd && m_layers[cEnd].depth > c.depth) ++cEnd;
            if (!c.visible || !c.node || cIdx == excludeIdx) {
                cIdx = cEnd;
                continue;
            }

            if (motion) {
                int mask = -1;
                for (int j = cIdx + 1; j < cEnd; ++j) {
                    if (m_layers[j].depth == c.depth + 1 && m_layers[j].visible &&
                        m_layers[j].nodeType == NodeTypeTransparencyMask) { mask = j; break; }
                }
                if (drawMotion(cIdx, cEnd, mask, clipScratch, chainR, false, true)) {
                    cIdx = cEnd;
                    continue;
                }
            }
            if (c.isGroup) {
                // 穿透组作为被剪切层: 子层直接合成到 clipScratch, 跳过组的属性包裹,
                // 否则组会退化成隔离组, 剪切成片丢失
                if (nodeIsPassThroughGroup(KisNodeWSP(c.node))) {
                    compositeLayersRange(clipScratch, cIdx + 1, cEnd, chainR, excludeIdx);
                } else {
                    ScratchDeviceGuard tmpGuard(this, chainR);
                    KisPaintDeviceSP tmp = tmpGuard.device();
                    compositeLayersRange(tmp, cIdx + 1, cEnd, chainR, excludeIdx);

                    KisPainter cPainter(clipScratch);
                    cPainter.setOpacityF(qreal(c.node->opacity()) / 255.0);
                    cPainter.setCompositeOpId(c.node->compositeOpId());
                    QBitArray cFlags = clipScratch->colorSpace()->channelFlags(true, false);
                    KisLayer *cLayer = dynamic_cast<KisLayer *>(c.node);
                    if (cLayer && !cLayer->channelFlags().isEmpty()) {
                        cFlags &= cLayer->channelFlags();
                    }
                    cPainter.setChannelFlags(cFlags);
                    cPainter.bitBlt(chainR.topLeft(), tmp, chainR);
                    cPainter.end();
                }
                cIdx = cEnd;
            } else if (c.nodeType == NodeTypeAdjustment) {
                remMargin = qMax(0, remMargin - adjustmentMargin(c));
                const QRect stepR = (remMargin > 0)
                    ? r.adjusted(-remMargin, -remMargin, remMargin, remMargin).intersected(docRect)
                    : r.intersected(docRect);
                applyAdjustment(clipScratch, clipScratch, c, stepR);
                cIdx = cEnd;
            } else if (c.isStrokeLayer || c.nodeType == NodeTypeStroke) {
                ScratchDeviceGuard sGuard(this, chainR);
                KisPaintDeviceSP sScratch = sGuard.device();
                compositeStrokeLayer(sScratch, c, chainR);

                KisPainter cPainter(clipScratch);
                cPainter.setOpacityF(qreal(c.node->opacity()) / 255.0);
                cPainter.setCompositeOpId(c.node->compositeOpId());
                QBitArray cFlags = clipScratch->colorSpace()->channelFlags(true, false);
                KisLayer *cLayer = dynamic_cast<KisLayer *>(c.node);
                if (cLayer && !cLayer->channelFlags().isEmpty()) {
                    cFlags &= cLayer->channelFlags();
                }
                cPainter.setChannelFlags(cFlags);
                cPainter.bitBlt(chainR.topLeft(), sScratch, chainR);
                cPainter.end();
                cIdx = cEnd;
            } else {
                // 被剪切层自身的透明度蒙版同样要参与合成: 否则把它设为剪切蒙版后,
                // 其透明度蒙版在渲染里被完全跳过 (表现为蒙版"消失")
                int cMaskIdx = -1;
                for (int mi = cIdx + 1; mi < cEnd; ++mi) {
                    if (m_layers[mi].depth == c.depth + 1 &&
                        m_layers[mi].nodeType == NodeTypeTransparencyMask &&
                        m_layers[mi].visible && m_layers[mi].node) {
                        cMaskIdx = mi;
                        break;
                    }
                }
                compositePaintLayer(clipScratch, c, cIdx, true, -1.0, QString(), cMaskIdx, chainR);
                cIdx = cEnd;
            }
        }

        // 3. 将组装完成的基底 + 剪切蒙版整体通过基底图层的属性叠入 out
        KisPainter painter(out);
        painter.setOpacityF(qreal(e.node->opacity()) / 255.0);
        painter.setCompositeOpId(e.node->compositeOpId());
        KisLayer *layer = dynamic_cast<KisLayer *>(e.node);
        if (layer && !layer->channelFlags().isEmpty()) {
            painter.setChannelFlags(layer->channelFlags());
        }
        painter.bitBlt(r.topLeft(), clipScratch, r);
        painter.end();

        i = clipEnd;
    }
}

namespace {
static bool isNodeAncestorsVisible(KisNode *node, KisNode *root)
{
    if (!node) return false;
    KisNode *p = node->parent().data();
    while (p && p != root) {
        if (!p->visible()) return false;
        p = p->parent().data();
    }
    return true;
}
} // namespace

void ReverieCore::compositeTransformPreview(KisPaintDeviceSP out, const QVector<int> &targetIndices, const QRect &r)
{
    KisImageSP image = m_document;
    if (!out || !image || r.isEmpty() || targetIndices.isEmpty()) return;

    QSet<int> targetSet;
    targetSet.reserve(targetIndices.size());
    for (int idx : targetIndices) {
        if (idx >= 0 && idx < m_layers.size()) {
            targetSet.insert(idx);
        }
    }
    if (targetSet.isEmpty()) return;

    // 单选一个图层组作为当前层时走快速完整合成路径: 直接复用 compositeLayersRange 渲染组内子树
    // (含多层嵌套组、混合模式、剪切链、描边特效、调整层、组级蒙版与隐藏子层过滤)。
    if (m_currentLayer >= 0 && m_currentLayer < m_layers.size() &&
        m_layers[m_currentLayer].isGroup && m_layers[m_currentLayer].node) {
        const LayerEntry &ge = m_layers[m_currentLayer];
        int gEnd = m_currentLayer + 1;
        while (gEnd < m_layers.size() && m_layers[gEnd].depth > ge.depth) {
            ++gEnd;
        }
        bool allInsideGroup = true;
        for (int idx : targetSet) {
            if (idx <= m_currentLayer || idx >= gEnd) {
                allInsideGroup = false;
                break;
            }
        }
        if (allInsideGroup) {
            if (!ge.visible || !isNodeAncestorsVisible(ge.node, image->rootLayer().data())) {
                return;
            }
            int maskEntryIdx = -1;
            for (int mi = m_currentLayer + 1; mi < gEnd; ++mi) {
                if (m_layers[mi].depth == ge.depth + 1 &&
                    m_layers[mi].nodeType == NodeTypeTransparencyMask &&
                    m_layers[mi].visible && m_layers[mi].node) {
                    maskEntryIdx = mi;
                    break;
                }
            }
            const bool panelMasked = ge.panelGroup && maskEntryIdx >= 0;
            const bool passThrough = nodeIsPassThroughGroup(KisNodeWSP(ge.node)) && !panelMasked;

            ScratchDeviceGuard tmpGuard(this, r);
            KisPaintDeviceSP tmp = tmpGuard.device();
            if (!tmp) return;
            compositeLayersRange(tmp, m_currentLayer + 1, gEnd, r);
            if (panelMasked) {
                if (KisPaintDeviceSP mDev = groupMaskDeviceFor(maskEntryIdx, r)) {
                    applyGroupMaskModulation(tmp, mDev, r, m_subRegionBuffer);
                }
            }
            KisPainter painter(out);
            painter.setOpacityF(passThrough ? 1.0 : (qreal(ge.node->opacity()) / 255.0));
            painter.setCompositeOpId(QStringLiteral("normal"));
            KisLayer *layer = dynamic_cast<KisLayer *>(ge.node);
            if (!passThrough && layer && !layer->channelFlags().isEmpty()) {
                painter.setChannelFlags(layer->channelFlags());
            }
            painter.bitBlt(r.topLeft(), tmp, r);
            painter.end();
            return;
        }
    }

    compositeTransformFilteredRange(out, 0, m_layers.size(), r, targetSet);
}

void ReverieCore::compositeTransformFilteredRange(KisPaintDeviceSP out, int startIdx, int endIdx,
                                                  const QRect &r, const QSet<int> &targetSet)
{
    KisImageSP image = m_document;
    if (!out || r.isEmpty() || !image) return;

    auto spanHasTarget = [&](int from, int to) -> bool {
        for (int k = from; k < to; ++k) {
            if (targetSet.contains(k)) return true;
        }
        return false;
    };

    auto drawLeafLayer = [&](KisPaintDeviceSP target, const LayerEntry &le, bool lockAlpha,
                             qreal overrideOpacity, const QString &overrideOp, int maskIdx) {
        if (!le.visible || !le.node) return;
        if (le.isStrokeLayer || le.nodeType == NodeTypeStroke) {
            if (lockAlpha || overrideOpacity >= 0.0 || !overrideOp.isEmpty()) {
                ScratchDeviceGuard sGuard(this, r);
                KisPaintDeviceSP sScratch = sGuard.device();
                if (!sScratch) return;
                compositeStrokeLayer(sScratch, le, r);
                KisPainter painter(target);
                painter.setOpacityF((overrideOpacity >= 0.0) ? overrideOpacity : 1.0);
                painter.setCompositeOpId((!overrideOp.isEmpty()) ? overrideOp : QStringLiteral("normal"));
                if (lockAlpha) {
                    QBitArray cFlags = target->colorSpace()->channelFlags(true, false);
                    KisLayer *cLayer = dynamic_cast<KisLayer *>(le.node);
                    if (cLayer && !cLayer->channelFlags().isEmpty()) cFlags &= cLayer->channelFlags();
                    painter.setChannelFlags(cFlags);
                }
                painter.bitBlt(r.topLeft(), sScratch, r);
                painter.end();
            } else {
                compositeStrokeLayer(target, le, r);
            }
            return;
        }
        KisPaintDeviceSP dev = displayLayerDeviceFor(le);
        if (!dev) return;
        KisPaintDeviceSP maskDev = (maskIdx >= 0) ? groupMaskDeviceFor(maskIdx, r) : nullptr;
        const qreal opacity = (overrideOpacity >= 0.0) ? overrideOpacity : (qreal(le.node->opacity()) / 255.0);
        const QString opId = (!overrideOp.isEmpty()) ? overrideOp : le.node->compositeOpId();

        QBitArray chanFlags;
        if (lockAlpha) chanFlags = target->colorSpace()->channelFlags(true, false);
        KisLayer *layer = dynamic_cast<KisLayer *>(le.node);
        if (layer && !layer->channelFlags().isEmpty()) {
            chanFlags = lockAlpha ? (chanFlags & layer->channelFlags()) : layer->channelFlags();
        }

        if (!maskDev) {
            const QRect devExt = dev->extent();
            const KoColorSpace *cs = dev->colorSpace();
            const bool isDefaultTransparent = !cs || cs->opacityU8(dev->defaultPixel().data()) == 0;
            if (isDefaultTransparent && (devExt.isEmpty() || !devExt.intersects(r))) {
                if (opId != COMPOSITE_COPY && opId != COMPOSITE_CLEAR) return;
            }
            KisPainter painter(target);
            painter.setOpacityF(opacity);
            painter.setCompositeOpId(opId);
            if (!chanFlags.isEmpty()) painter.setChannelFlags(chanFlags);
            painter.bitBlt(r.topLeft(), dev, r);
            painter.end();
        } else {
            KisPaintDeviceSP scratch = strokeMergeScratchDevice();
            if (!scratch) return;
            {
                KisPainter basePainter(scratch);
                basePainter.setCompositeOpId(COMPOSITE_COPY);
                basePainter.bitBlt(r.topLeft(), dev, r);
                basePainter.end();
            }
            const size_t pixelCount = size_t(r.width()) * r.height();
            const size_t byteCount = pixelCount * 4;
            if (size_t(m_subRegionBuffer.size()) < byteCount * 2) {
                m_subRegionBuffer.resize(byteCount * 2);
            }
            quint8 *lBuf = reinterpret_cast<quint8 *>(m_subRegionBuffer.data());
            quint8 *mBuf = lBuf + byteCount;
            scratch->readBytes(lBuf, r.x(), r.y(), r.width(), r.height());
            maskDev->readBytes(mBuf, r.x(), r.y(), r.width(), r.height());
            if (maskDev->pixelSize() == 1) {
                PixelAlpha::applyMaskModulationA8(lBuf, mBuf, pixelCount);
            } else {
                PixelAlpha::applyMaskModulation(lBuf, mBuf, pixelCount);
            }
            scratch->writeBytes(lBuf, r.x(), r.y(), r.width(), r.height());

            KisPainter painter(target);
            painter.setOpacityF(opacity);
            painter.setCompositeOpId(opId);
            if (!chanFlags.isEmpty()) painter.setChannelFlags(chanFlags);
            painter.bitBlt(r.topLeft(), scratch, r);
            painter.end();
        }
    };

    const bool singleTopSelection = (startIdx == 0 && endIdx == m_layers.size() && targetSet.size() == 1);
    int i = startIdx;
    while (i < endIdx) {
        if (i < 0 || i >= m_layers.size()) break;
        const LayerEntry &e = m_layers[i];
        int eEnd = i + 1;
        while (eEnd < endIdx && m_layers[eEnd].depth > e.depth) {
            ++eEnd;
        }
        if (!e.visible || !e.node) {
            i = eEnd;
            continue;
        }
        if (e.nodeType >= NodeTypeTransparencyMask && e.nodeType <= NodeTypeSelectionMask) {
            i = eEnd;
            continue;
        }

        int maskEntryIdx = -1;
        for (int mi = i + 1; mi < eEnd; ++mi) {
            if (m_layers[mi].depth == e.depth + 1 &&
                m_layers[mi].nodeType == NodeTypeTransparencyMask &&
                m_layers[mi].visible && m_layers[mi].node) {
                maskEntryIdx = mi;
                break;
            }
        }

        // 未被基底消费的剪切蒙版 (单独选了被剪切层而未选其基底): 独立渲染该选中内容
        if (e.clipped) {
            if (e.isGroup) {
                if (spanHasTarget(i + 1, eEnd)) {
                    const bool panelMasked = e.panelGroup && maskEntryIdx >= 0;
                    if (nodeIsPassThroughGroup(KisNodeWSP(e.node)) && !panelMasked) {
                        compositeTransformFilteredRange(out, i + 1, eEnd, r, targetSet);
                    } else {
                        ScratchDeviceGuard tmpGuard(this, r);
                        if (KisPaintDeviceSP tmp = tmpGuard.device()) {
                            compositeTransformFilteredRange(tmp, i + 1, eEnd, r, targetSet);
                            if (panelMasked) {
                                if (KisPaintDeviceSP mDev = groupMaskDeviceFor(maskEntryIdx, r)) {
                                    applyGroupMaskModulation(tmp, mDev, r, m_subRegionBuffer);
                                }
                            }
                            KisPainter painter(out);
                            painter.setOpacityF(qreal(e.node->opacity()) / 255.0);
                            painter.setCompositeOpId(singleTopSelection ? QStringLiteral("normal") : e.node->compositeOpId());
                            KisLayer *layer = dynamic_cast<KisLayer *>(e.node);
                            if (layer && !layer->channelFlags().isEmpty()) {
                                painter.setChannelFlags(layer->channelFlags());
                            }
                            painter.bitBlt(r.topLeft(), tmp, r);
                            painter.end();
                        }
                    }
                }
            } else if (targetSet.contains(i)) {
                const QString opOverride = (singleTopSelection || e.node->compositeOpId() == COMPOSITE_ERASE)
                    ? QStringLiteral("normal") : QString();
                drawLeafLayer(out, e, false, -1.0, opOverride, maskEntryIdx);
            }
            i = eEnd;
            continue;
        }

        // 逐层跳过整棵子树, 避免被剪切层挂载的蒙版条目截断链扫描 (同 compositeLayersRange)
        int clipEnd = eEnd;
        while (clipEnd < endIdx && m_layers[clipEnd].depth == e.depth && m_layers[clipEnd].clipped) {
            int cEnd = clipEnd + 1;
            while (cEnd < endIdx && m_layers[cEnd].depth > e.depth) ++cEnd;
            clipEnd = cEnd;
        }

        const bool baseSelected = e.isGroup ? spanHasTarget(i + 1, eEnd) : targetSet.contains(i);
        const bool clipHasSelected = (clipEnd > eEnd) && spanHasTarget(eEnd, clipEnd);

        if (!baseSelected && !clipHasSelected) {
            i = clipEnd;
            continue;
        }
        if (!baseSelected && clipHasSelected) {
            // 基底不在变换目标集内, 仅部分剪切层被选中 -> 推进到 eEnd 让后续迭代按单独选中绘制
            i = eEnd;
            continue;
        }

        if (clipEnd == eEnd || !clipHasSelected) {
            if (e.isGroup) {
                const bool panelMasked = e.panelGroup && maskEntryIdx >= 0;
                if (nodeIsPassThroughGroup(KisNodeWSP(e.node)) && !panelMasked) {
                    compositeTransformFilteredRange(out, i + 1, eEnd, r, targetSet);
                } else {
                    ScratchDeviceGuard tmpGuard(this, r);
                    if (KisPaintDeviceSP tmp = tmpGuard.device()) {
                        compositeTransformFilteredRange(tmp, i + 1, eEnd, r, targetSet);
                        if (panelMasked) {
                            if (KisPaintDeviceSP mDev = groupMaskDeviceFor(maskEntryIdx, r)) {
                                applyGroupMaskModulation(tmp, mDev, r, m_subRegionBuffer);
                            }
                        }
                        KisPainter painter(out);
                        painter.setOpacityF(qreal(e.node->opacity()) / 255.0);
                        painter.setCompositeOpId((startIdx == 0 && endIdx == m_layers.size() && i == startIdx)
                            ? QStringLiteral("normal") : e.node->compositeOpId());
                        KisLayer *layer = dynamic_cast<KisLayer *>(e.node);
                        if (layer && !layer->channelFlags().isEmpty()) {
                            painter.setChannelFlags(layer->channelFlags());
                        }
                        painter.bitBlt(r.topLeft(), tmp, r);
                        painter.end();
                    }
                }
            } else {
                const QString opOverride = (singleTopSelection || e.node->compositeOpId() == COMPOSITE_ERASE)
                    ? QStringLiteral("normal") : QString();
                drawLeafLayer(out, e, false, -1.0, opOverride, maskEntryIdx);
            }
            i = clipEnd;
            continue;
        }

        // 基底 + 被剪切层都在目标集: 按剪切蒙版语义组合 (锁定基底 Alpha)
        ScratchDeviceGuard clipGuard(this, r);
        KisPaintDeviceSP clipScratch = clipGuard.device();
        if (!clipScratch) {
            i = clipEnd;
            continue;
        }
        if (e.isGroup) {
            compositeTransformFilteredRange(clipScratch, i + 1, eEnd, r, targetSet);
            if (e.panelGroup && maskEntryIdx >= 0) {
                if (KisPaintDeviceSP mDev = groupMaskDeviceFor(maskEntryIdx, r)) {
                    applyGroupMaskModulation(clipScratch, mDev, r, m_subRegionBuffer);
                }
            }
        } else {
            drawLeafLayer(clipScratch, e, false, 1.0, QStringLiteral("normal"), maskEntryIdx);
        }

        int cIdx = eEnd;
        while (cIdx < clipEnd) {
            const LayerEntry &c = m_layers[cIdx];
            // 蒙版条目不是剪切链成员, 必须整棵子树跳过
            int cEnd = cIdx + 1;
            while (cEnd < clipEnd && m_layers[cEnd].depth > c.depth) ++cEnd;
            if (!c.visible || !c.node) {
                cIdx = cEnd;
                continue;
            }
            if (c.isGroup) {
                if (spanHasTarget(cIdx + 1, cEnd)) {
                    if (nodeIsPassThroughGroup(KisNodeWSP(c.node))) {
                        compositeTransformFilteredRange(clipScratch, cIdx + 1, cEnd, r, targetSet);
                    } else {
                        ScratchDeviceGuard tmpGuard(this, r);
                        if (KisPaintDeviceSP tmp = tmpGuard.device()) {
                            compositeTransformFilteredRange(tmp, cIdx + 1, cEnd, r, targetSet);
                            KisPainter cPainter(clipScratch);
                            cPainter.setOpacityF(qreal(c.node->opacity()) / 255.0);
                            cPainter.setCompositeOpId(c.node->compositeOpId());
                            QBitArray cFlags = clipScratch->colorSpace()->channelFlags(true, false);
                            KisLayer *cLayer = dynamic_cast<KisLayer *>(c.node);
                            if (cLayer && !cLayer->channelFlags().isEmpty()) cFlags &= cLayer->channelFlags();
                            cPainter.setChannelFlags(cFlags);
                            cPainter.bitBlt(r.topLeft(), tmp, r);
                            cPainter.end();
                        }
                    }
                }
            } else if (targetSet.contains(cIdx)) {
                int cMaskIdx = -1;
                for (int mi = cIdx + 1; mi < cEnd; ++mi) {
                    if (m_layers[mi].depth == c.depth + 1 &&
                        m_layers[mi].nodeType == NodeTypeTransparencyMask &&
                        m_layers[mi].visible && m_layers[mi].node) {
                        cMaskIdx = mi;
                        break;
                    }
                }
                drawLeafLayer(clipScratch, c, true, -1.0, QString(), cMaskIdx);
            }
            cIdx = cEnd;
        }

        KisPainter painter(out);
        painter.setOpacityF(qreal(e.node->opacity()) / 255.0);
        painter.setCompositeOpId((startIdx == 0 && endIdx == m_layers.size() && e.node->compositeOpId() == COMPOSITE_ERASE)
            ? QStringLiteral("normal") : e.node->compositeOpId());
        KisLayer *layer = dynamic_cast<KisLayer *>(e.node);
        if (layer && !layer->channelFlags().isEmpty()) {
            painter.setChannelFlags(layer->channelFlags());
        }
        painter.bitBlt(r.topLeft(), clipScratch, r);
        painter.end();

        i = clipEnd;
    }
}

KisPaintDeviceSP ReverieCore::compositeSoloProjection()
{
    KisImageSP image = m_document;
    if (!image || !m_soloedNode) {
        return KisPaintDeviceSP();
    }
    const QRect docRect(0, 0, image->width(), image->height());
    if (docRect.isEmpty()) {
        return KisPaintDeviceSP();
    }
    const bool needRebuild = !m_soloProjection || !m_soloProjectionValid ||
        *m_soloProjection->colorSpace() != *image->colorSpace() ||
        m_soloProjectionDoc != image.data() ||
        m_soloProjectionSize != docRect.size();
    if (needRebuild) {
        m_soloProjection = new KisPaintDevice(image->colorSpace());
        m_soloProjectionValid = true;
        m_soloProjectionDoc = image.data();
        m_soloProjectionSize = docRect.size();
        setDirtyFullFrame(docRect);
    }
    KisPaintDeviceSP out = m_soloProjection;
    if (!out) {
        return KisPaintDeviceSP();
    }
    const int n = dirtyRegionCount(m_dirtyRects, m_dirtyRect);
    for (int i = 0; i < n; ++i) {
        const QRect r = dirtyRegionAt(m_dirtyRects, m_dirtyRect, i).intersected(docRect);
        if (r.isEmpty()) {
            continue;
        }
        out->clear(r);
        compositeSoloRange(out, 0, m_layers.size(), r);
    }
    return out;
}

namespace {
// 1D squared Euclidean distance transform (Felzenszwalb & Huttenlocher, PAMI 2012)
static inline void edt1d(const float *f, float *d, int *v, float *z, int n)
{
    int k = 0;
    v[0] = 0;
    z[0] = -1e20f;
    z[1] = 1e20f;
    for (int q = 1; q < n; ++q) {
        float s = ((f[q] + float(q * q)) - (f[v[k]] + float(v[k] * v[k]))) / (2.0f * float(q - v[k]));
        while (s <= z[k]) {
            --k;
            s = ((f[q] + float(q * q)) - (f[v[k]] + float(v[k] * v[k]))) / (2.0f * float(q - v[k]));
        }
        ++k;
        v[k] = q;
        z[k] = s;
        z[k + 1] = 1e20f;
    }
    k = 0;
    for (int q = 0; q < n; ++q) {
        while (z[k + 1] < float(q)) {
            ++k;
        }
        float dq = float(q - v[k]);
        d[q] = dq * dq + f[v[k]];
    }
}

struct EdtWorkspace {
    std::vector<float> colBuf;
    std::vector<float> fCol;
    std::vector<float> dCol;
    std::vector<float> dRow;
    std::vector<int> vBuf;
    std::vector<float> zBuf;

    void ensureCapacity(int w, int h) {
        const int maxDim = std::max(w, h);
        if (int(vBuf.size()) < maxDim + 2) vBuf.resize(maxDim + 2);
        if (int(zBuf.size()) < maxDim + 2) zBuf.resize(maxDim + 2);
        if (int(fCol.size()) < h) fCol.resize(h);
        if (int(dCol.size()) < h) dCol.resize(h);
        if (int(dRow.size()) < w) dRow.resize(w);
        if (int(colBuf.size()) < w * h) colBuf.resize(w * h);
    }
};

static void computeEDT2D(const float *fIn, float *dOut, int w, int h, EdtWorkspace &ws)
{
    ws.ensureCapacity(w, h);

    // Pass 1: Along each column
    for (int x = 0; x < w; ++x) {
        for (int y = 0; y < h; ++y) {
            ws.fCol[y] = fIn[y * w + x];
        }
        edt1d(ws.fCol.data(), ws.dCol.data(), ws.vBuf.data(), ws.zBuf.data(), h);
        for (int y = 0; y < h; ++y) {
            ws.colBuf[y * w + x] = ws.dCol[y];
        }
    }

    // Pass 2: Along each row
    for (int y = 0; y < h; ++y) {
        const float *fRow = ws.colBuf.data() + y * w;
        edt1d(fRow, ws.dRow.data(), ws.vBuf.data(), ws.zBuf.data(), w);
        for (int x = 0; x < w; ++x) {
            dOut[y * w + x] = ws.dRow[x];
        }
    }
}
} // namespace

void ReverieCore::compositeStrokeLayer(KisPaintDeviceSP out, const LayerEntry &e, const QRect &r, bool bake)
{
    KisPaintLayer *pl = dynamic_cast<KisPaintLayer *>(e.node);
    if (!pl || !out || r.isEmpty() || !m_document) return;

    KisPaintDeviceSP dev = pl->paintDevice();
    if (!dev) return;

    const bool hasTemp = pl->hasTemporaryTarget();
    QRect bounds = dev->exactBounds();
    if (hasTemp && pl->temporaryTarget()) {
        bounds = bounds.united(pl->temporaryTarget()->exactBounds());
    }
    if (bounds.isEmpty()) return;

    const int sz = qBound(1, e.strokeSize, 100);
    const int pos = qBound(0, e.strokePosition, 2);
    const int op = qBound(0, e.strokeOpacity, 100);
    const quint32 col = e.strokeColor;

    const int pad = sz + 3;
    const QRect docRect = paintingBounds();
    const QRect strokeBounds = bounds.adjusted(-pad, -pad, pad, pad).intersected(docRect);
    const QRect targetRect = r.intersected(strokeBounds);
    if (targetRect.isEmpty()) return;

    const QRect readRect = targetRect.adjusted(-pad, -pad, pad, pad).intersected(docRect);
    if (readRect.isEmpty()) return;

    // Merge base layer + temporary in-progress stroke into a scratch device for padded read rect
    KisPaintDeviceSP scratch = strokeMergeScratch(readRect);
    {
        KisPainter basePainter(scratch);
        basePainter.setCompositeOpId(QStringLiteral("normal"));
        basePainter.bitBlt(readRect.topLeft(), dev, readRect);
        basePainter.end();
    }
    if (hasTemp) {
        KisPaintDeviceSP tempTarget = pl->temporaryTarget();
        if (tempTarget) {
            KisPainter tempPainter(scratch);
            pl->setupTemporaryPainter(&tempPainter);
            if (tempPainter.compositeOpId().isEmpty()) {
                tempPainter.setCompositeOpId(QStringLiteral("normal"));
            }
            if (m_toolMode == ToolEraser || m_indirectTempCompositeOp == QLatin1String("erase")) {
                tempPainter.setCompositeOpId(QStringLiteral("erase"));
            }
            if (m_selection) {
                tempPainter.setSelection(m_selection);
            }
            tempPainter.bitBlt(readRect.topLeft(), tempTarget, readRect);
            tempPainter.end();
        }
    }

    // Baking replaces the source pixels. The node properties are applied later, exactly once.
    auto composite = [&](KisPaintDeviceSP source) {
        KisPainter painter(out);
        if (!bake) {
            painter.setOpacityF(qreal(pl->opacity()) / 255.0);
            painter.setCompositeOpId(pl->compositeOpId());
            if (!pl->channelFlags().isEmpty()) painter.setChannelFlags(pl->channelFlags());
        }
        painter.bitBlt(targetRect.topLeft(), source, targetRect);
        painter.end();
    };
    if (sz <= 0 || op <= 0) {
        composite(scratch);
        return;
    }

    const int rw = readRect.width();
    const int rh = readRect.height();
    const size_t pixelCount = size_t(rw) * rh;

    QImage baseImg(rw, rh, QImage::Format_ARGB32_Premultiplied);
    scratch->readBytes(baseImg.bits(), readRect.x(), readRect.y(), rw, rh);

    thread_local EdtWorkspace edtWs;
    thread_local std::vector<float> fInBuf;
    thread_local std::vector<float> sqDistOut;
    thread_local std::vector<float> sqDistIn;
    if (fInBuf.size() < pixelCount) fInBuf.resize(pixelCount);
    if (sqDistOut.size() < pixelCount) sqDistOut.resize(pixelCount);
    if (sqDistIn.size() < pixelCount) sqDistIn.resize(pixelCount);

    const quint8 *baseData = baseImg.constBits();

    // 1. Outside distance field: sub-pixel continuous distance from background to foreground boundary
    if (pos == 0 || pos == 2) {
        for (size_t k = 0; k < pixelCount; ++k) {
            const float a = float(baseData[k * 4 + 3]) / 255.0f;
            if (a >= 0.5f) {
                fInBuf[k] = 0.0f;
            } else if (a > 0.0f) {
                const float diff = 0.5f - a;
                fInBuf[k] = diff * diff;
            } else {
                fInBuf[k] = 1e8f;
            }
        }
        computeEDT2D(fInBuf.data(), sqDistOut.data(), rw, rh, edtWs);
    }

    // 2. Inside distance field: sub-pixel continuous distance from foreground to background boundary
    if (pos == 1 || pos == 2) {
        for (size_t k = 0; k < pixelCount; ++k) {
            const float a = float(baseData[k * 4 + 3]) / 255.0f;
            if (a <= 0.5f) {
                fInBuf[k] = 0.0f;
            } else if (a < 1.0f) {
                const float diff = a - 0.5f;
                fInBuf[k] = diff * diff;
            } else {
                fInBuf[k] = 1e8f;
            }
        }
        computeEDT2D(fInBuf.data(), sqDistIn.data(), rw, rh, edtWs);
    }

    const float sR = float((col >> 16) & 0xFF);
    const float sG = float((col >> 8) & 0xFF);
    const float sB = float(col & 0xFF);
    const float opF = float(op) / 100.0f;
    const float radius = float(sz);

    const int tw = targetRect.width();
    const int th = targetRect.height();
    const int offsetX = targetRect.x() - readRect.x();
    const int offsetY = targetRect.y() - readRect.y();

    QImage composited(tw, th, QImage::Format_ARGB32_Premultiplied);

    for (int y = 0; y < th; ++y) {
        quint8 *dstPix = composited.scanLine(y);
        const int srcY = offsetY + y;
        const int srcRowOffset = srcY * rw;
        for (int x = 0; x < tw; ++x) {
            const int srcX = offsetX + x;
            const int srcIdx = srcRowOffset + srcX;
            const quint8 *basePix = baseData + srcIdx * 4;

            const float bB = float(basePix[0]);
            const float bG = float(basePix[1]);
            const float bR = float(basePix[2]);
            const float bA = float(basePix[3]) / 255.0f;

            quint8 *outP = dstPix + x * 4;

            if (pos == 0) { // Outside
                const float d = std::sqrt(sqDistOut[srcIdx]);
                float stA = 0.0f;
                if (d <= radius - 0.5f) {
                    stA = 1.0f;
                } else if (d < radius + 0.5f) {
                    stA = (radius + 0.5f) - d;
                }
                const float a_stroke = stA * opF;
                const float a_base = bA;
                const float a_out = a_base + a_stroke * (1.0f - a_base);

                if (a_out <= 0.001f) {
                    outP[0] = 0;
                    outP[1] = 0;
                    outP[2] = 0;
                    outP[3] = 0;
                } else {
                    const float w_base = a_base / a_out;
                    const float w_stroke = (a_stroke * (1.0f - a_base)) / a_out;

                    const float outB = bB * w_base + sB * w_stroke;
                    const float outG = bG * w_base + sG * w_stroke;
                    const float outR = bR * w_base + sR * w_stroke;

                    outP[0] = static_cast<quint8>(qBound(0.0f, outB + 0.5f, 255.0f));
                    outP[1] = static_cast<quint8>(qBound(0.0f, outG + 0.5f, 255.0f));
                    outP[2] = static_cast<quint8>(qBound(0.0f, outR + 0.5f, 255.0f));
                    outP[3] = static_cast<quint8>(qBound(0.0f, a_out * 255.0f + 0.5f, 255.0f));
                }
            } else if (pos == 1) { // Inside
                const float a_base = bA;
                if (a_base <= 0.001f) {
                    outP[0] = 0;
                    outP[1] = 0;
                    outP[2] = 0;
                    outP[3] = 0;
                } else {
                    const float d = std::sqrt(sqDistIn[srcIdx]);
                    float stA = 0.0f;
                    if (d <= radius - 0.5f) {
                        stA = 1.0f;
                    } else if (d < radius + 0.5f) {
                        stA = (radius + 0.5f) - d;
                    }
                    const float a_stroke = stA * opF;

                    const float outB = sB * a_stroke + bB * (1.0f - a_stroke);
                    const float outG = sG * a_stroke + bG * (1.0f - a_stroke);
                    const float outR = sR * a_stroke + bR * (1.0f - a_stroke);

                    outP[0] = static_cast<quint8>(qBound(0.0f, outB + 0.5f, 255.0f));
                    outP[1] = static_cast<quint8>(qBound(0.0f, outG + 0.5f, 255.0f));
                    outP[2] = static_cast<quint8>(qBound(0.0f, outR + 0.5f, 255.0f));
                    outP[3] = static_cast<quint8>(qBound(0.0f, a_base * 255.0f + 0.5f, 255.0f));
                }
            } else { // Center
                const float halfRadius = radius * 0.5f;
                const float dOut = std::sqrt(sqDistOut[srcIdx]);
                const float dIn = std::sqrt(sqDistIn[srcIdx]);

                float stAOut = 0.0f;
                if (dOut <= halfRadius - 0.5f) stAOut = 1.0f;
                else if (dOut < halfRadius + 0.5f) stAOut = (halfRadius + 0.5f) - dOut;
                const float a_out = stAOut * opF;

                const float a_base = bA;
                float innerB = bB, innerG = bG, innerR = bR;
                if (a_base > 0.001f) {
                    float stAIn = 0.0f;
                    if (dIn <= halfRadius - 0.5f) stAIn = 1.0f;
                    else if (dIn < halfRadius + 0.5f) stAIn = (halfRadius + 0.5f) - dIn;
                    const float a_in = stAIn * opF;
                    innerB = sB * a_in + bB * (1.0f - a_in);
                    innerG = sG * a_in + bG * (1.0f - a_in);
                    innerR = sR * a_in + bR * (1.0f - a_in);
                }

                const float a_total = a_base + a_out * (1.0f - a_base);
                if (a_total <= 0.001f) {
                    outP[0] = 0;
                    outP[1] = 0;
                    outP[2] = 0;
                    outP[3] = 0;
                } else {
                    const float w_base = a_base / a_total;
                    const float w_stroke = (a_out * (1.0f - a_base)) / a_total;

                    const float finalB = innerB * w_base + sB * w_stroke;
                    const float finalG = innerG * w_base + sG * w_stroke;
                    const float finalR = innerR * w_base + sR * w_stroke;

                    outP[0] = static_cast<quint8>(qBound(0.0f, finalB + 0.5f, 255.0f));
                    outP[1] = static_cast<quint8>(qBound(0.0f, finalG + 0.5f, 255.0f));
                    outP[2] = static_cast<quint8>(qBound(0.0f, finalR + 0.5f, 255.0f));
                    outP[3] = static_cast<quint8>(qBound(0.0f, a_total * 255.0f + 0.5f, 255.0f));
                }
            }
        }
    }

    KisPaintDeviceSP tempDev = strokeOutScratch(targetRect);
    tempDev->writeBytes(composited.constBits(), targetRect.x(), targetRect.y(), tw, th);

    composite(tempDev);
}
