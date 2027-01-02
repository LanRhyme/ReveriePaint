/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

/* ============================================================
 * ReverieCoreDocument.cpp - Document lifecycle: create/open/resize/close, doc metrics and display pipeline
 * (part of the ReverieCore module split; shared helpers live in
 * ReverieCoreInternal.h, public API in ReverieCore.h)
 * ============================================================ */
#include "ReverieCoreInternal.h"
#include "LayerMotion.h"
#include "ReverieBrushResourcePool.h"
#include "ReverieCoreLayerExtras.h"
#include "ReverieCoreColorSpaceHook.h"
#include "ReverieCoreUndoStore.h"
#include "RenderLockGate.h"
#include <kis_abstract_projection_plane.h>
#include <kis_projection_updates_filter.h>

#include <future>
#include <QSet>
#include <QThread>
#include <QThreadPool>
#include <QUuid>
#include <tiles3/kis_tile_data_store.h>
#if defined(__ANDROID__)
#include <dlfcn.h>
#include <malloc.h>
#endif

static void purgeNativeHeapPages()
{
#if defined(__ANDROID__) && defined(M_PURGE)
    using MalloptFn = int (*)(int, int);
    static MalloptFn fn = reinterpret_cast<MalloptFn>(dlsym(RTLD_DEFAULT, "mallopt"));
    if (fn) {
        fn(M_PURGE, 0);
    }
#endif
}

QThreadPool *reverieBackgroundPool()
{
    // 进程级单例: 刻意不析构 (静态析构顺序不可控, 退出期回收线程池没有意义)
    static QThreadPool *pool = [] {
        QThreadPool *p = new QThreadPool();
        p->setMaxThreadCount(qBound(2, QThread::idealThreadCount(), 4));
        p->setExpiryTimeout(30000);
        return p;
    }();
    return pool;
}

ReverieCore::ReverieCore()
{
    ensureRgbU8DifferenceHook();
    registerPigmentMixing();
}

void ReverieCore::setupDocumentConnections(KisImageSP image)
{
    {
        std::lock_guard<std::mutex> lock(m_layerMirrorMutex);
        m_referenceLayerUuid.clear();
    }
    m_pigmentMixing = false;
    if (m_sigImageUpdatedConn) {
        QObject::disconnect(m_sigImageUpdatedConn);
    }
    if (!image) {
        return;
    }
    m_sigImageUpdatedConn = QObject::connect(image.data(), &KisImage::sigImageUpdated, [this](const QRect &rc) {
        if (!rc.isEmpty()) {
            std::lock_guard<std::mutex> lock(m_asyncUpdateMutex);
            m_lastAsyncUpdateRect = m_lastAsyncUpdateRect.isNull() ? rc : m_lastAsyncUpdateRect.united(rc);
        }
    });

    if (reverie::perfLogEnabled()) {
        // 诊断: 打印每一次投影更新请求 (节点名 + 请求矩形)。回答的是"这次操作到底让
        // 哪些节点、在多大范围上重合成" —— 例: 单笔撤销之所以要整幅重合成, 是因为
        // 交易提交时请求的矩形本身就是整幅。返回 false = 只旁观, 不吞掉更新。
        class RPLoggingProjectionFilter : public KisProjectionUpdatesFilter
        {
        public:
            bool filter(KisImage *, KisNode *node, const QVector<QRect> &rects, KisProjectionUpdateFlags) override
            {
                logRequest(node, rects);
                return false;
            }
            bool filterRefreshGraph(KisImage *, KisNode *node, const QVector<QRect> &rects,
                                    const QRect &, KisProjectionUpdateFlags) override
            {
                logRequest(node, rects);
                return false;
            }

        private:
            static void logRequest(KisNode *node, const QVector<QRect> &rects)
            {
                QRect united;
                for (const QRect &r : rects) {
                    united = united.isNull() ? r : united.united(r);
                }
                __android_log_print(ANDROID_LOG_INFO, "RP-PERF",
                                    "op=updateReq node=%s w=%d h=%d count=%d",
                                    node ? node->name().toUtf8().constData() : "?",
                                    united.width(), united.height(), rects.size());
            }
        };
        image->addProjectionUpdatesFilter(toQShared(new RPLoggingProjectionFilter()));
    }
}

ReverieCore::~ReverieCore()
{
    puppetWarpClear();
    collabStopSession();
    // 插件 dab 会话持有事务与 painter, 必须先于文档释放
    cancelVectorPreview();
    pluginStrokeCancel();
    if (m_sigImageUpdatedConn) {
        QObject::disconnect(m_sigImageUpdatedConn);
    }
    endStrokeBatch();
    discardStashedStrokePatch();
    waitForDocumentTasks();
    {
        std::lock_guard<std::mutex> mirrorLock(m_layerMirrorMutex);
        m_layers.clear();
        m_layerMirrorRefs.clear();
    }
    m_canvasClipboard = nullptr;
    m_document.clear(); // KisImageSP releases the image
}

bool ReverieCore::newDocument(int width, int height, bool infiniteCanvas)
{
    if (width <= 0 || height <= 0) {
        return false;
    }

    // 插件 dab 会话的事务绑定旧图像, 先回滚再换文档
    cancelVectorPreview();
    pluginStrokeCancel();
    setInfiniteCanvas(infiniteCanvas);

    // Release any previous document. KisImage destructor frees its owned undo store,
    // so m_undoStore must be reset to nullptr to prevent dangling pointer access.
    m_canvasClipboard = nullptr;
    waitForDocumentTasks();
    m_document.clear();
    m_undoStore = nullptr;
    m_macroDepth = 0;
    m_selection = KisSelectionSP();
    m_storedSelections.clear();
    // Motion assets belong to the previous document's UUIDs, never to the next canvas.
    auto track = m_revAssets.lowerBound(LayerMotion::prefix);
    while (track != m_revAssets.end() && track.key().startsWith(LayerMotion::prefix)) {
        track = m_revAssets.erase(track);
    }
    revpClearSaveCache();

    // Reset the display pipeline: a new document (possibly same size as the
    // previous one) must not inherit stale display pixels or skip the first
    // full bitmap copy.
    m_renderBufW = -1;
    m_renderBufH = -1;
    clearDirtyRegions();
    invalidateStaticUnderlay();
    m_bitmapInited = false;
    m_lastDirty = QRect();
    // Reset ALL per-document engine state. g_core is a process-lifetime
    // singleton, so when the Activity is recreated on top of a live process
    // (Android task restore) a new document must not inherit the previous
    // document's stroke buffer / painter / undo snapshots - that left stale
    // devices bound and made painting fail on the second open.
    reverie::clearLayerProperties();  // 换文档: 附加属性按节点指针索引, 不能跨文档残留
    m_onionSuppressedPrev.clear();
    m_onionSkinLayerOverrides.clear();
    m_onionSkinActive = false;
    m_onionSkinSuppressed = false;
    m_strokeParamsDragStarts.clear();
    m_backgroundColorDragging = false;
    endStrokeBatch();               // delete m_strokePainter
    m_strokeDevice = nullptr;
    m_strokeSamples.clear();
    m_strokeHadMove = false;
    m_strokeBatchOpen = false;
    m_drawing = false;
    m_snapshotPending = false;
    m_strokeStartImg = QPointF();
    m_lastPressure = 1.0;
    m_strokeColor = QColor();
    m_strokeOpacity = 1.0;
    m_isCollabProject = m_collabActive;
    if (!m_collabActive) {
        m_collabRoomCode.clear();
    }
    if (m_collabActive) {
        collabResetDocumentState();
    }
    // Krita-native undo store: fresh instance per document (owned by KisImage).
    delete m_strokeTxn;
    m_strokeTxn = nullptr;
    m_strokeTxnActive = false;
    m_undoStore = new ReverieUndoStore();
    m_undoStore->setUndoLimit(m_undoLimit);
    m_redoCount = 0;

    const KoColorSpace *cs = KoColorSpaceRegistry::instance()->rgb8();
    if (!cs) {
        return false;
    }

    // Create a standalone Krita image without KisDocument/KisPart (which
    // live in kritaui and need a full QApplication). KisImage's public
    // ctor is sufficient for a single-document painting engine.
    KisImageSP image = new KisImage(m_undoStore, width, height, cs,
                                    QStringLiteral("Untitled"));
    // setUndoStore re-wires the legacy + post-execution undo adapters so
    // image->undoAdapter()->addCommand() routes into our store
    image->setUndoStore(m_undoStore);
    if (!image) {
        return false;
    }
    image->setResolution(1.0, 1.0);

    m_backgroundColor = Qt::white;
    KoColor bgKoColor(m_backgroundColor, cs);
    image->setDefaultProjectionColor(bgKoColor);
    registerCoreFilters();

    // Background layer (solid background, locked): index 0, controls projection background
    KisPaintLayerSP bg = new KisPaintLayer(image, QStringLiteral("背景"), 255, cs);
    if (!bg) {
        return false;
    }
    // Infinite documents use the projection color. No raster allocation for empty paper.
    if (!infiniteCanvas) bg->original()->fill(QRect(0, 0, width, height), bgKoColor);
    bg->original()->setDirty();
    bg->setUserLocked(true);
    bg->setAlphaLocked(true);
    image->addNode(bg, image->rootLayer());

    // First paint layer above the background (Krita-style 颜料图层)
    KisPaintLayerSP paint = new KisPaintLayer(image, QStringLiteral("颜料图层 1"), 255, cs);
    if (!paint) {
        m_document = image.data();
        setupDocumentConnections(image);
        m_docWidth = width;
        m_docHeight = height;
        syncLayersFromImage();
        markDirty();
        return true;
    }
    image->addNode(paint, image->rootLayer());

    m_document = image.data();
    setupDocumentConnections(image);
    m_docWidth = width;
    m_docHeight = height;
    // Must run AFTER m_document is set (recompositeProjection reads it)
    recompositeProjection();
    syncLayersFromImage();
    m_currentLayer = 1;
    markDirty();
    return true;
}

// Release the current document and everything that references its nodes or
// tiles. g_core is a process-lifetime singleton: without this, returning to
// Home leaves the whole KisImage (all layers' tiles, easily hundreds of MB on
// large documents) alive until the next open - and during that next open the
// new document coexists with the old one, spiking peak memory (LMK kills on
// 169-layer 4K documents). Mirrors the newDocument()/loadRevp() teardown
// without creating a replacement document.
void ReverieCore::closeDocument()
{
    m_isCollabProject = m_collabActive;
    if (!m_collabActive) {
        m_collabRoomCode.clear();
    }
    if (m_collabActive) {
        collabResetDocumentState();
    }
    m_isCollabProject = false;
    m_collabRoomCode.clear();
    // Liquify owns transactions, tile snapshots and raw layer pointers. Release
    // them while their document is still alive, including an interrupted gesture.
    liquifyCancel();
    // 插件 dab 会话同理: 事务绑定旧图像, 必须在文档销毁前回滚
    cancelVectorPreview();
    pluginStrokeCancel();
    cancelFillPreview();
    cancelSelectionPreview();
    m_selModBaselineValid = false;
    m_selModResultSel.clear();
    m_selModInfiniteBase.clear();
    m_selModInfiniteBefore.clear();
    m_selModBaseMask.clear();
    m_selModHasMerge = false;
    m_selModMergeMode = 0;
    m_selModPreMergeMask.clear();
    if (!m_document && !m_undoStore && m_layers.isEmpty()) {
        return; // already closed (idempotent, safe to call repeatedly)
    }

    // Preview transactions keep undo commands bound to the old image; they
    // must die before the document itself. (Normally the UI has already
    // cancelled any active preview before leaving the painting page; this is
    // a defensive teardown, same as delete m_strokeTxn below.)
    for (KisTransaction *tx : m_previewTransactions) {
        delete tx;
    }
    m_previewTransactions.clear();
    m_previewDevices.clear();
    m_previewTempDevice = nullptr;
    m_isClipboardTransform = false;
    m_clipboardTransformLayer = -1;

    // Document + undo history. KisImage owns the node tree: clearing the SP
    // frees all layers and their tiles.
    m_canvasClipboard = nullptr;
    waitForDocumentTasks();
    if (m_sigImageUpdatedConn) {
        QObject::disconnect(m_sigImageUpdatedConn);
    }
    m_nativeProjectionValid = false;
    {
        std::lock_guard<std::mutex> lock(m_asyncUpdateMutex);
        m_lastAsyncUpdateRect = QRect();
    }
    m_document.clear();
    m_undoStore = nullptr;
    m_macroDepth = 0;
    m_selection = KisSelectionSP();
    m_storedSelections.clear();
    revpClearSaveCache();

    // Layer list mirror holds bare KisNode* into the freed tree
    {
        std::lock_guard<std::mutex> mirrorLock(m_layerMirrorMutex);
        m_layers.clear();
        m_layerMirrorRefs.clear();
    }
    m_currentLayer = 0;
    m_soloedNode = nullptr;
    m_soloKeepNodes.clear();
    m_soloRawMode = false;
    invalidateSoloProjection();
    m_thumbCache.clear();
    m_onionSuppressedPrev.clear();
    m_onionSkinLayerOverrides.clear();
    m_onionSkinActive = false;
    m_onionSkinSuppressed = false;

    // Display pipeline: force full re-init on the next open (same as newDocument)
    m_renderBufW = -1;
    m_renderBufH = -1;
    clearDirtyRegions();
    invalidateStaticUnderlay();
    m_bitmapInited = false;
    m_lastDirty = QRect();

    // Stroke state (same order as newDocument)
    endStrokeBatch();               // delete m_strokePainter
    m_strokeDevice = nullptr;
    m_strokeSamples.clear();
    m_strokeHadMove = false;
    m_strokeBatchOpen = false;
    m_drawing = false;
    m_snapshotPending = false;
    m_strokeStartImg = QPointF();
    m_lastPressure = 1.0;
    m_strokeColor = QColor();
    m_strokeOpacity = 1.0;
    delete m_strokeTxn;
    m_strokeTxn = nullptr;
    m_strokeTxnActive = false;
    m_redoCount = 0;
    m_accumulatedStrokeBounds = QRectF();

    // Stroke onion-skin caches hold per-layer devices from the old document;
    // the scratch devices are lazily recreated by the next stroke.
    invalidateStrokeOnionCache();
    m_strokeMergeScratch = nullptr;
    m_strokeOutScratch = nullptr;
    m_scratchPool.clear();
    m_scratchPool.squeeze();
    m_scratchPoolIndex = 0;
    m_filterBackups.clear();
    QVector<quint8>().swap(m_filterWorkBuffer);
    QVector<quint8>().swap(m_filterOrigBuffer);
    QByteArray().swap(m_subRegionBuffer);
    QByteArray().swap(m_scratchpadReadBuf);
    m_liquifyPreviewBaseDev.clear();
    m_liquifyStaticUnderlay.clear();
    m_liquifyUnderlayTiles.clear();
    purgeNativeHeapPages();

    // Keyframe thumbnail caches reference live nodes. The generation counter
    // stays monotonic: Kotlin caches gen values to decide UI rebuilds, so it
    // must never observe a smaller gen than what it already saw.
    ++m_keyframeThumbGen;
    m_keyframeThumbCache.clear();
    m_dirtyKeyframeThumbs.clear();
    m_keyframeClipboard.clear();
    m_keyframeClipboardTag = 0;

    // Cosmetic defaults for the next document (newDocument re-sets these)
    m_backgroundColor = Qt::white;
    m_infiniteCanvas = false;
}

void ReverieCore::trimMemory(bool aggressive)
{
    if (m_filterBackups.isEmpty()) {
        QVector<quint8>().swap(m_filterWorkBuffer);
        QVector<quint8>().swap(m_filterOrigBuffer);
    }
    QByteArray().swap(m_subRegionBuffer);

    if (!m_drawing && !m_strokeBatchOpen) {
        if (m_scratchPoolIndex == 0) {
            m_scratchPool.clear();
            m_scratchPool.squeeze();
        }
        m_strokeMergeScratch = nullptr;
        m_strokeOutScratch = nullptr;
        invalidateStaticUnderlay();
    }
    if (!m_liquifyTxnActive) {
        m_liquifyPreviewBaseDev.clear();
        m_liquifyStaticUnderlay.clear();
        m_liquifyUnderlayTiles.clear();
    }
    if (!m_scratchpadStrokeActive && !m_scratchpadDev) {
        QByteArray().swap(m_scratchpadReadBuf);
    }
    if (m_brushPool) {
        m_brushPool->trim(aggressive);
    }
    if (aggressive) {
        m_thumbCache.clear();
        m_keyframeThumbCache.clear();
        clearReverieMaskingBrushCloneCache();
        {
            QMutexLocker lock(&m_presetInfoMutex);
            m_presetInfoCache.clear();
        }
        if (!m_drawing && !m_strokeBatchOpen) {
            invalidateStrokeOnionCache();
        }
        if (KisTileDataStore *store = KisTileDataStore::instance()) {
            store->checkFreeMemory();
            store->kickPooler();
        }
        purgeNativeHeapPages();
    }
}

void ReverieCore::memoryStats(qint64 outStats[6])
{
    for (int i = 0; i < 6; ++i) {
        outStats[i] = 0;
    }
    KisTileDataStore *store = KisTileDataStore::instance();
    if (!store) return;
    if (!m_drawing && (!m_document || m_document->isIdle())) {
        store->tryForceUpdateMemoryStatisticsWhileIdle();
    }
    const KisTileDataStore::MemoryStatistics s = store->memoryStatistics();
    outStats[0] = s.totalMemorySize;
    outStats[1] = s.realMemorySize;
    outStats[2] = s.historicalMemorySize;
    outStats[3] = s.poolSize;
    outStats[4] = s.swapSize;
    outStats[5] = static_cast<qint64>(store->numTilesInMemory());
}

namespace {
class SetBackgroundColorCommand : public KUndo2Command {
public:
    SetBackgroundColorCommand(ReverieCore *core, const QColor &oldColor, const QColor &newColor)
        : KUndo2Command(kundo2_i18n("Change Background Color"))
        , m_core(core), m_oldColor(oldColor), m_newColor(newColor)
    {}

    void undo() override {
        if (m_core) {
            m_core->applyBackgroundColorInternal(m_oldColor);
        }
    }
    void redo() override {
        if (m_core) {
            m_core->applyBackgroundColorInternal(m_newColor);
        }
    }
private:
    ReverieCore *m_core;
    QColor m_oldColor;
    QColor m_newColor;
};
}

void ReverieCore::applyBackgroundColorInternal(const QColor &color)
{
    m_backgroundColor = color;
    if (m_document && !m_layers.isEmpty()) {
        const KoColorSpace *cs = m_document->colorSpace();
        if (m_layers[0].visible) {
            m_document->setDefaultProjectionColor(KoColor(color, cs));
        } else {
            m_document->setDefaultProjectionColor(KoColor(Qt::transparent, cs));
        }
    }
}

void ReverieCore::setBackgroundColor(quint32 color, bool commit)
{
    KisImageSP image = m_document;
    if (!image || m_layers.isEmpty()) return;
    if (m_collabActive && !m_collabSuppressEmit && !collabCanEditBackground()) {
        return;
    }
    KisPaintDeviceSP dev = layerPaintDeviceFor(m_layers[0]);
    if (!dev) return;
    const KoColorSpace *cs = image->colorSpace();
    QColor qc = QColor::fromRgba(color);
    if (!qc.isValid()) qc = Qt::white;

    if (!commit) {
        if (!m_backgroundColorDragging) {
            m_backgroundColorDragging = true;
            m_backgroundColorDragStart = m_backgroundColor;
        }
        applyBackgroundColorInternal(qc);
        if (!m_infiniteCanvas) dev->fill(QRect(0, 0, image->width(), image->height()), KoColor(qc, cs));
        dev->setDirty();
    } else {
        QColor oldColor = m_backgroundColor;
        if (m_backgroundColorDragging) {
            m_backgroundColorDragging = false;
            oldColor = m_backgroundColorDragStart;
            if (!m_infiniteCanvas) dev->fill(QRect(0, 0, image->width(), image->height()), KoColor(oldColor, cs));
        }
        if (oldColor != qc) {
            beginUndoMacro(QStringLiteral("修改背景颜色"));
            KisTransaction txn(kundo2_i18n("Change Background Color"), dev);
            if (!m_infiniteCanvas) dev->fill(QRect(0, 0, image->width(), image->height()), KoColor(qc, cs));
            dev->setDirty();
            txn.commit(image->undoAdapter());
            pushUndoCommand(new SetBackgroundColorCommand(this, oldColor, qc));
            endUndoMacro();
        } else {
            if (!m_infiniteCanvas) dev->fill(QRect(0, 0, image->width(), image->height()), KoColor(qc, cs));
            dev->setDirty();
        }
        applyBackgroundColorInternal(qc);
        if (m_collabActive && !m_collabSuppressEmit) {
            collabEmitLayerOp(CollabLayerBgColor, 0, QString(), 0.0, static_cast<int>(qc.rgba()));
        }
    }
    recompositeProjection();
    markDirty();
}

void ReverieCore::fillBackground(const QString &colorName)
{
    KisImageSP image = m_document;
    if (!image || m_layers.isEmpty()) {
        return;
    }
    const KoColorSpace *cs = image->colorSpace();
    QColor c(colorName);
    if (!c.isValid()) {
        c = Qt::white;
    }
    KoColor koColor(c, cs);
    // Fill the topmost paintable layer (never the locked background)
    KisPaintDeviceSP dev;
    for (int i = m_layers.size() - 1; i >= 0; --i) {
        if (!m_layers[i].isGroup && !m_layers[i].background && !m_layers[i].locked) {
            if (m_layers[i].nodeType == NodeTypeVector) return;
            dev = layerPaintDeviceFor(m_layers[i]);
            break;
        }
    }
    if (!dev) {
        return;
    }
    // 整层填充是文档修改, 桌面端一定可以撤销 (清空画布 = 填充白色)
    KisTransaction txn(kundo2_i18n("Fill Background"), dev);
    dev->fill(QRect(0, 0, image->width(), image->height()), koColor);
    dev->setDirty();
    pushUndoCommand(txn.endAndTake());
    markDirty();
}

void ReverieCore::clearCanvas()
{
    fillBackground(QStringLiteral("#ffffff"));
}

void ReverieCore::setBrushColorName(const QString &colorName)
{
    QColor c(colorName);
    if (c.isValid()) {
        setBrushColor(c);
    }
}

// ---------------------------------------------------------------------------
// Layer system
// ---------------------------------------------------------------------------

// Force a full synchronous recomposite of the root projection.
//
// Krita recomputes its projection only for dirty regions propagated through
// the node graph. Node-structure changes (add/remove layer, visibility, blend
// mode) rebuild the root projection device as empty without marking it dirty,
// so convertToQImage would read transparent black afterwards. This is the
// same refresh-walker + async-merger pair Krita uses internally to regenerate
// a projection synchronously.
// Structural changes (KisImage::addNode) do NOT schedule a native projection
// recomposite: KisImage::nodeHasBeenAdded only bumps a sequence number, and
// requestProjectionUpdate(root,...) does not rebuild the root projection for
// a new child. A full walker+merger pass is required after addNode. Content
// changes (device setDirty -> requestProjectionUpdate -> waitForDone) are
// handled by the native scheduler and must NOT go through this path.
void ReverieCore::recompositeProjection()
{
    KisImageSP image = m_document;
    if (!image) {
        return;
    }
    reverie::PerfTimer perf("recompositeProjection");
    // 走到这里说明有图层改了像素或属性 (图层操作/撤销/滤镜), 底图不再可信
    invalidateStaticUnderlay();
    image->refreshGraphAsync();
    perf.phase("graph");
    // 图像被撤销宏锁住时只入队不等: 锁住的调度器排不空队列, waitForDone 会卡死
    // (见 RenderLockGate.h)。任务在 endMacro -> unlock 时派发, 解锁后的第一帧
    // 看到调度器忙会先 waitForDone 再出图。调用方不得在锁住期间指望投影已刷新。
    if (reverie::mayWaitForImage(image->locked())) {
        image->waitForDone();
        perf.phase("waitDone");
        m_nativeProjectionValid = true;
    }
}

void ReverieCore::flushProjectionUpdates()
{
    KisImageSP image = m_document;
    if (!image) {
        return;
    }
    reverie::PerfTimer perf("flushProjectionUpdates");
    // 走到这里说明有节点改过像素或属性: 底图不再可信
    invalidateStaticUnderlay();
    // 与 recompositeProjection 同一套锁语义: 撤销宏锁住时只入队不等 (见 RenderLockGate.h)
    if (reverie::mayWaitForImage(image->locked())) {
        image->waitForDone();
        perf.phase("waitDone");
    }
}

void ReverieCore::markNodeDirtyAndFlush(KisNode *node)
{
    if (!node) {
        return;
    }
    // Krita 在 KisNodePropertyListCommand::doUpdate 里就是这么做的: 用节点自己
    // 的可见边界 (组取子层并集) 标脏, 变更矩形由调度器按 N_FILTHY / N_ABOVE_FILTHY
    // 从该节点往父级传播, 兄弟节点不会被重算。
    QRect rect;
    if (KisAbstractProjectionPlaneSP plane = node->projectionPlane()) {
        rect = plane->tightUserVisibleBounds();
    }
    if (rect.isEmpty()) {
        rect = node->extent();
    }
    node->setDirty(rect);
    if (KisLayer *layer = dynamic_cast<KisLayer *>(node)) {
        if (layer->clippingEnabled()) {
            if (KisNodeSP base = node->findClippingBase()) {
                base->setDirty(rect);
            }
        }
    }
    for (KisNodeSP clipped : node->gatherClippingLayers()) {
        clipped->setDirty(rect);
    }
    flushProjectionUpdates();
}

void ReverieCore::bumpThumbGensForVisibilityChange(const QVector<bool> &oldVisibilities)
{
    for (int i = 0; i < m_layers.size() && i < oldVisibilities.size(); ++i) {
        if (oldVisibilities[i] == m_layers[i].visible) {
            continue;
        }
        // 该节点自己的缩略图 (组: 子层合成结果) 与所有祖先组都要重取
        for (KisNode *n = m_layers[i].node; n; n = n->parent().data()) {
            auto it = m_thumbCache.find(n);
            if (it != m_thumbCache.end()) {
                ++it->gen;
            }
        }
    }
}

void ReverieCore::waitForDocumentTasks()
{
    // 释放文档前必须排空文档调度器, 否则会踩 SIGABRT:
    // KisAsyncMerger 的合并任务是挂在文档调度器上的作业 (KisUpdateJobItem),
    // 它在后台线程跑 startMerge -> KisTiledDataManager::clear -> 释放 tile;
    // 若此时主线程 drop 掉 KisImage, 合并线程就会把 tile 交给错误的 store 释放,
    // 触发 kis_tile_data_store.cc 的 Q_ASSERT(td->m_store == this) (SIGABRT)。
    // 典型复现: 绘制 -> 撤销 -> 立刻新建画布/关闭文档。
    if (!m_document) {
        return;
    }
    // 文档要被替换/释放: 先关掉还开着的撤销宏 (对称笔画), 解除 barrierLock,
    // 否则锁住的调度器排不空队列, 下面的 waitForDone 会卡死 (见 RenderLockGate.h);
    // 也避免 m_macroDepth 残留到下一份文档。
    while (m_macroDepth > 0) {
        if (m_document->undoAdapter()) {
            m_document->undoAdapter()->endMacro();
        }
        m_macroDepth--;
    }
    m_document->requestStrokeEnd();
    m_document->waitForDone();
}

void ReverieCore::syncLayersFromImage()
{
    // 快照线程 (主线程) 可能正在遍历 m_layers, 重建期间必须独占
    std::lock_guard<std::mutex> mirrorLock(m_layerMirrorMutex);
    // 图层表重建 (结构/顺序/属性可能都变了): 静态底图的上界与像素都不再可信
    invalidateStaticUnderlay();
    QHash<KisNode *, LayerEntry> oldEntries;
    for (const LayerEntry &e : m_layers) {
        if (e.node) oldEntries.insert(e.node, e);
    }
    m_layers.clear();
    m_layerMirrorRefs.clear();
    m_uuidToLayerIndex.clear();
    KisImageSP image = m_document;
    if (!image) {
        return;
    }
    KisNodeSP root = image->rootLayer();
    if (!root) {
        return;
    }
    auto populateCollabMeta = [&](KisNode *nodePtr, LayerEntry &entry) {
        QString uuid = reverie::layerProperty(nodePtr, "reverie_uuid").toString();
        if (uuid.isEmpty()) {
            uuid = QUuid::createUuid().toString(QUuid::WithoutBraces);
            reverie::setLayerProperty(nodePtr, "reverie_uuid", uuid);
        }
        entry.uuid = uuid;
        entry.ownerPeerId = reverie::layerProperty(nodePtr, "reverie_owner").toString();
        entry.collabPermission = reverie::layerProperty(nodePtr, "reverie_collab_perm").toInt();
    };
    std::function<void(KisNodeSP, int)> walk = [&](KisNodeSP parent, int depth) {
        KisNodeSP node = parent->firstChild();
        while (node) {
            const bool isGroup = dynamic_cast<KisGroupLayer *>(node.data()) != nullptr;
            if (KisLayer *l = dynamic_cast<KisLayer *>(node.data())) {
                LayerEntry entry;
                entry.node = node.data();
                entry.visible = l->visible();
                entry.name = l->name();
                entry.depth = depth;
                entry.isGroup = isGroup;
                entry.locked = l->userLocked();
                if (KisPaintLayer *pl = dynamic_cast<KisPaintLayer *>(l)) {
                    entry.alphaLocked = pl->alphaLocked();
                } else {
                    entry.alphaLocked = false;
                }
                entry.colorLabel = l->colorLabelIndex();
                entry.clipped = l->clippingEnabled() && (node->prevSibling() != nullptr);
                entry.alphaInherited = l->alphaChannelDisabled();
                entry.background = m_layers.isEmpty();  // first layer = bg

                if (oldEntries.contains(node.data())) {
                    const LayerEntry &old = oldEntries.value(node.data());
                    entry.isStrokeLayer = old.isStrokeLayer;
                    entry.strokeSize = old.strokeSize;
                    entry.strokeColor = old.strokeColor;
                    entry.strokePosition = old.strokePosition;
                    entry.strokeOpacity = old.strokeOpacity;
                } else if (reverie::layerProperty(&*node, "reverie_is_stroke").toBool()) {
                    entry.isStrokeLayer = true;
                    entry.strokeSize = reverie::layerProperty(&*node, "reverie_stroke_size").toInt();
                    entry.strokeColor = reverie::layerProperty(&*node, "reverie_stroke_color").toUInt();
                    entry.strokePosition = reverie::layerProperty(&*node, "reverie_stroke_pos").toInt();
                    entry.strokeOpacity = reverie::layerProperty(&*node, "reverie_stroke_opacity").toInt();
                }

                if (isGroup) {
                    entry.nodeType = NodeTypeGroup;
                    // 分格组缓存位 (漫画分格): 合成热路径读 entry.panelGroup,
                    // 免去每遍合成对每个组的侧表哈希查询 (见 nodeIsPanelGroup)
                    entry.panelGroup = !reverie::layerProperty(&*node, "reverie_panel").toString().isEmpty();
                } else if (dynamic_cast<KisAdjustmentLayer *>(l)) {
                    entry.nodeType = NodeTypeAdjustment;
                } else if (dynamic_cast<KisGeneratorLayer *>(l) || reverie::layerProperty(&*node, "reverie_is_fill").toBool()) {
                    entry.nodeType = NodeTypeFill;
                } else if (dynamic_cast<KisCloneLayer *>(l)) {
                    entry.nodeType = NodeTypeClone;
                } else if (reverie::vectorInk(node.data())) {
                    entry.nodeType = NodeTypeVector;
                } else if (entry.isStrokeLayer) {
                    entry.nodeType = NodeTypeStroke;
                } else if (reverie::layerProperty(&*node, "reverie_is_transparency_mask").toBool()) {
                    entry.nodeType = NodeTypeTransparencyMask;
                    entry.depth = depth + 1;
                } else {
                    KisPSDLayerStyleSP style = l->layerStyle();
                    if (style && style->stroke() && style->stroke()->effectEnabled()) {
                        entry.nodeType = NodeTypeStroke;
                        entry.isStrokeLayer = true;
                        const psd_layer_effects_stroke *st = style->stroke();
                        entry.strokeSize = static_cast<int>(st->size());
                        entry.strokePosition = static_cast<int>(st->position());
                        entry.strokeOpacity = static_cast<int>(st->opacity());
                        QColor qc = st->color().toQColor();
                        entry.strokeColor = qc.isValid() ? qc.rgba() : 0xFF000000;
                    } else {
                        entry.nodeType = NodeTypePaint;
                    }
                }

                if (entry.isStrokeLayer) {
                    reverie::setLayerProperty(&*node, "reverie_is_stroke", true);
                    reverie::setLayerProperty(&*node, "reverie_stroke_size", entry.strokeSize);
                    reverie::setLayerProperty(&*node, "reverie_stroke_color", entry.strokeColor);
                    reverie::setLayerProperty(&*node, "reverie_stroke_pos", entry.strokePosition);
                    reverie::setLayerProperty(&*node, "reverie_stroke_opacity", entry.strokeOpacity);
                }
                populateCollabMeta(node.data(), entry);
                m_layers.append(entry);
                m_uuidToLayerIndex.insert(entry.uuid, m_layers.size() - 1);
                m_layerMirrorRefs.append(node);
            } else if (KisMask *m = dynamic_cast<KisMask *>(node.data())) {
                LayerEntry entry;
                entry.node = node.data();
                entry.visible = m->visible();
                entry.name = m->name();
                // 原生蒙版是宿主的子节点, walk 递归已传入 depth+1 (子层深度),
                // 此处直接用 depth 即宿主深度+1; 再 +1 会变成宿主+2, 导致 UI
                // 按「宿主+1」收直接子层时漏掉蒙版行 (创建蒙版不显示)。
                entry.depth = depth;
                entry.isGroup = false;
                entry.locked = m->userLocked();
                entry.alphaLocked = false;
                entry.colorLabel = m->colorLabelIndex();
                entry.clipped = false;
                entry.background = false;
                if (dynamic_cast<KisFilterMask *>(m)) {
                    entry.nodeType = NodeTypeFilterMask;
                } else if (dynamic_cast<KisTransformMask *>(m)) {
                    entry.nodeType = NodeTypeTransformMask;
                } else if (dynamic_cast<KisSelectionMask *>(m)) {
                    entry.nodeType = NodeTypeSelectionMask;
                } else {
                    entry.nodeType = NodeTypeTransparencyMask;
                }
                populateCollabMeta(node.data(), entry);
                m_layers.append(entry);
                m_uuidToLayerIndex.insert(entry.uuid, m_layers.size() - 1);
                m_layerMirrorRefs.append(node);
            }
            if (node->childCount() > 0) {
                walk(node, depth + 1);
            }
            node = node->nextSibling();
        }
    };
    walk(root, 0);
    // Prune thumbnail cache entries whose layer node is gone (deleted or
    // replaced layers must not leak the tiny cached thumbs or serve stale
    // pixels to a recycled index)
    QSet<KisNode *> liveNodes;
    for (const LayerEntry &e : m_layers) {
        liveNodes.insert(e.node);
    }
    for (auto it = m_thumbCache.begin(); it != m_thumbCache.end();) {
        if (!liveNodes.contains(it.key())) {
            it = m_thumbCache.erase(it);
        } else {
            ++it;
        }
    }
    if (!m_layers.isEmpty()) {
        m_layers[0].background = true;
        // Background is always fully opaque + alpha-locked
        m_layers[0].locked = true;
        m_layers[0].alphaLocked = true;
        m_layers[0].clipped = false;

        // Keep default projection color in sync with background layer visibility
        if (m_document) {
            const KoColorSpace *cs = m_document->colorSpace();
            if (m_layers[0].visible) {
                m_document->setDefaultProjectionColor(KoColor(m_backgroundColor, cs));
            } else {
                m_document->setDefaultProjectionColor(KoColor(Qt::transparent, cs));
            }
        }
    }
    if (m_currentLayer >= m_layers.size()) {
        m_currentLayer = m_layers.isEmpty() ? 0 : m_layers.size() - 1;
    }
    // Solo mode is a node-keyed render filter: if the soloed node was removed
    // by this resync, close solo; otherwise refresh the keep set so layer
    // add/remove/move cannot desync the composite
    if (m_soloedNode) {
        if (soloedIndex() < 0) {
            restoreSolo();
        } else {
            computeSoloKeep();
        }
    }
    // 图层结构重同步的公共出口 (增/删/重排/undo): 帧缩略图缓存键含**图层
    // 索引**, 结构变化会让索引错位 (张冠李戴), 必须整体失效。只改像素的
    // 高频路径 (落笔) 不走这里, 那边用 dirtyKeyframeThumb 精准失效。
    bumpKeyframeThumbGen();
    // 结构重排可能让"当前层"索引变化, 重放洋葱皮渲染门 (只搬开关, 零开销)
    applyOnionSkinGate(false);
    // 注意: 这里刻意不裁剪附加属性条目。撤销"删除图层"时 Krita 会复用同一个节点
    // 指针, 若在删层后的 sync 就把条目裁掉, undo 回来的描边/填充标记就丢了。
    // 条目只在文档切换/关闭时整体清空 (见 clearLayerProperties)。
}

void ReverieCore::bumpLayerThumbGen(KisNode *node)
{
    KisNode *n = node;
    while (n) {
        auto it = m_thumbCache.find(n);
        if (it != m_thumbCache.end()) {
            ++it->gen;
        }
        KisNodeSP p = n->parent();
        n = p ? p.data() : nullptr;
    }
    // 笔画批次中这里只刷新图层。帧缩略图及克隆帧统一在收笔或取消时失效,
    // 避免每批触摸采样都查询关键帧和构造克隆集合。
    if (node && !m_strokeBatchOpen) invalidateCurrentFrameThumbs(node);
}


void ReverieCore::markBlendChanged(int index)
{
    // Blend-mode change recomposites the whole canvas but only alters the
    // merged view: bump thumbs just for the node's ancestor groups (their
    // thumbs show composite) instead of stamping every cached thumb stale.
    // 混合模式可能在运笔中途被改 (markRegionDirty 此时不作废底图), 这里显式整体作废。
    invalidateStaticUnderlay();
    markRegionDirty(QRect(0, 0, m_docWidth, m_docHeight));
    if (index > 0 && index < m_layers.size() && m_layers[index].node) {
        KisNode *n = m_layers[index].node->parent().data();
        while (n) {
            auto it = m_thumbCache.find(n);
            if (it != m_thumbCache.end()) ++it->gen;
            KisNodeSP p = n->parent();
            n = p ? p.data() : nullptr;
        }
    }
}
