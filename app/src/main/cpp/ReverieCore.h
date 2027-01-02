/*
 * ReverieCore - the painting engine, extracted from CanvasWidget
 *
 * Wraps a Krita KisDocument + KisImage and provides the painting/layer
 * API used by the Compose UI through JNI. No QWidget dependencies: the
 * composited result is exposed as raw RGBA pixels for the Android bitmap.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

#ifndef REVERIECORE_H
#define REVERIECORE_H

#include "LiquifyInverseField.h"
#include "DirtyRectList.h"
#include "MirrorLivePolicy.h"
#include "StrokePaintInfo.h"
#include "AirbrushTickGate.h"
#include <QImage>
#include <QPointF>
#include <QVector>
#include <QColor>
#include <QRect>
#include <QString>
#include <QHash>
#include <QMutex>
#include <QSet>
#include <QElapsedTimer>
#include <functional>
#include <memory>
#include <mutex>

#include <kis_types.h>
#include <kis_random_source.h>
#include <brushengine/KisPerStrokeRandomSource.h>
#include <brushengine/kis_paintop.h>
#include <KisResourcesInterface.h>
#include <KisFakeRunnableStrokeJobsExecutor.h>
// 需要完整类型: m_strokeOnionCache 是 QHash<int, KisPaintDeviceSP>, 其
// 析构/拷贝会触碰 KisPaintDevice 的成员 (kis_shared_ptr.h 的 QSharedPointer
// 析构需要完整类型), 仅靠前置声明会报 "member access into incomplete type"
#include <kis_paint_device.h>

class KisBrush;
typedef QSharedPointer<KisBrush> KisBrushSP;
class KisImage;
class VectorBrushStroke;
class KisPaintLayer;
class PuppetWarpEngine;
class KisPainter;
class KisDistanceInformation;
class ReverieBrushResourcePool;

class ReverieUndoStore;
class KisTransaction;
class KUndo2Command;

class KisMaskingBrushRenderer;
class KisMaskedFreehandStrokePainter;
class KisFreehandStrokeInfo;
class KoStore;

// 运笔静态底图的上界 (实现在 StrokePresentFastPath.h, 要读 m_drawing / m_layers /
// m_currentLayer, 所以在这里前置声明并授予友元)。
class ReverieCore;
namespace reverie {
class CollabRuntime;
struct CollabLayerHistory;
}
int strokeStaticUnderlayStop(const ReverieCore &core);

class ReverieCore
{
public:
    // 保序条带并行执行器: 连续的 CONCURRENT dab 条带在 reverieBackgroundPool() 上 fork-join,
    // SEQUENTIAL / BARRIER 任务仍在调用线程上严格按序执行，兼顾大笔刷吞吐与绘制确定性。
    // 带互斥锁与波次排空循环 (Wave-Drain Loop)，确保工作线程重入投递的 Postprocess 任务被安全排空。
    struct ParallelStrokeJobsExecutor : public KisFakeRunnableStrokeJobsExecutor {
        QMutex m_mutex;
        QVector<KisRunnableStrokeJobDataBase *> m_pendingJobs;
        double m_brushDiameterHint = 0.0;

        ~ParallelStrokeJobsExecutor() override {
            clearPendingJobs();
        }
        void addRunnableJobs(const QVector<KisRunnableStrokeJobDataBase *> &list) override;
        void flushPendingJobs(qreal brushSize = 0.0);
        void setBrushDiameterHint(double diameter) noexcept { m_brushDiameterHint = diameter; }
        void clearPendingJobs();
    };

    ReverieCore();
    ~ReverieCore();

    // Document
    bool newDocument(int width, int height, bool infiniteCanvas = false);
    // 释放当前文档及引用其节点/tile 的全部状态 (undo 栈/渲染管线/洋葱皮与缩略图
    // 缓存/预览事务)。幂等。g_core 是进程级单例, 回主页时必须调用, 否则旧
    // KisImage 一直驻留内存且下次打开时新旧文档共存推高峰值。
    void closeDocument();
    // Logical guard only. Never allocate or iterate over the entire drawing domain.
    QRect paintingBounds() const {
        return m_infiniteCanvas ? QRect(-262144, -262144, 524288, 524288) : QRect(0, 0, m_docWidth, m_docHeight);
    }
    QColor infinitePaperColor() const;
    QRegion infiniteLayerRegion(int first, int end) const;
    QRect infiniteContentBounds();
    QImage renderInfiniteDevice(KisPaintDeviceSP device, const QRect &source, const QSize &size);
    QImage renderInfiniteComposite(int maxEdge, bool fallbackToFrame);
    QImage renderInfiniteLayerThumb(int index, const QSize &size);
    bool renderInfiniteStrip(QImage &strip, const QRect &source, const QSize &output, int top);
    bool renderInfiniteTileToBuffer(quint8 *dst, int w, int h, int x, int y, int sample);
    bool renderInfiniteTileRegion(quint8 *dst, int w, int h, int x, int y, int sample, const QRect &local);
    void collectRemotePreviewRegion(QRegion &occupied) const;
    bool isInfiniteCanvas() const { return m_infiniteCanvas; }
    static constexpr qreal infiniteBrushLimit = 1000.0;
    void setInfiniteCanvas(bool infinite) {
        m_infiniteCanvas = infinite;
        if (infinite && m_brushSize > infiniteBrushLimit) setBrushSize(infiniteBrushLimit);
        if (infinite && m_liquifyBrushSize > infiniteBrushLimit) m_liquifyBrushSize = infiniteBrushLimit;
    }
    void fillBackground(const QString &colorName);
    void clearCanvas();

    // ================= Layers (full Krita KisNode-based system) ==========
    // Layer index 0 is the background layer: white, alpha-locked, locked,
    // not paintable / deletable / renamable / movable. New paint layers are
    // created above it. The layer list is a tree traversal order (bottom to
    // top); group layers contain children reported with layerDepth() > 0.
    int addLayer(const QString &name = QString());       // returns new index
    int addGroupLayer(const QString &name = QString());  // returns new index
    void removeLayer(int index);
    int copyLayer(int index);                            // returns new index
    int stampVisibleLayers();                            // returns new layer index
    bool clearLayer(int index);
    bool editVectorInk(int index, int action, const float *samples, int count,
                       float size, quint32 color, float radius, quint64 gestureId = 0);
    bool previewVectorInk(quint64 layerId, quint64 gestureId, const float *samples, int offset, int count,
                          float size, quint32 color, int action, float radius);
    void cancelVectorPreview(quint64 gestureId = 0);
    bool hasVectorLayers() const;
    // 透明蒙版专用真清空 (透明=遮挡语义, 释放全部瓦片): 与 clearLayer 的语义差异见实现
    void clearLayerToTransparent(int index);
    void setCurrentLayer(int index);
    int layerCount() const { return m_layers.size(); }
    quint64 layerId(int index) const {
        if (index >= 0 && index < m_layers.size() && m_layers[index].node) {
            return reinterpret_cast<quintptr>(m_layers[index].node);
        }
        return static_cast<quint64>(index + 1);
    }
    QString layerUuid(int index) const;
    int layerIndexByUuid(const QString &uuid) const;
    // Keep in sync with LayerSampling on the Kotlin side.
    enum SampleLayers { SampleCurrent = 0, SampleAll = 1, SampleReference = 2 };
    int referenceLayerIndex() const;
    bool setReferenceLayer(quint64 layerId, bool enabled);
    KisPaintDeviceSP samplingDevice(int sampleLayers, KisPaintDeviceSP current);
    quint32 pickLayerArgb(int x, int y, int sampleLayers) const;
    QString layerOwnerPeerId(int index) const;
    void setLayerOwnerPeerId(int index, const QString &ownerPeerId);
    int layerCollabPermission(int index) const;
    void setLayerCollabPermission(int index, int permission);
    QString layerName(int index) const;
    void setLayerName(int index, const QString &name);
    bool layerVisible(int index) const;
    void setLayerVisible(int index, bool visible);
    // -1: invalid/unavailable, 0: already matches, 1: applied as one undo step.
    int applyLayerComp(const QString &states, const QString &label);
    bool renderLayerCompPng(const QString &states, const QString &path, int maxEdge);
    bool layerLocked(int index) const;
    void setLayerLocked(int index, bool locked);
    bool layerAlphaLocked(int index) const;
    void setLayerAlphaLocked(int index, bool locked);
    qreal layerOpacity(int index) const;
    void setLayerOpacity(int index, qreal opacity);
    // Opacity change without the undo stack (slider drag preview - the release
    // commit goes through setLayerOpacity above, collapsing the drag into one
    // undo step)
    void setLayerOpacityDirect(int index, qreal opacity);
    // Blend mode: Krita composite op id (full KoCompositeOpRegistry set:
    // normal, multiply, screen, overlay, darken, lighten, dodge, burn,
    // linear_burn, linear_dodge, difference, add, subtract, divide,
    // hard_light, soft_light, vivid_light, pin_light, linear light,
    // exclusion, hue, saturation, color, value, ...)
    void setLayerBlendMode(int index, const QString &opId);
    QString layerBlendMode(int index) const;
    int layerColorLabel(int index) const;
    void setLayerColorLabel(int index, int label);
    bool layerIsGroup(int index) const;
    int layerNodeType(int index) const;
    int layerDepth(int index) const;
    bool layerBackground(int index) const;
    void setBackgroundColor(quint32 color, bool commit = true);
    QColor backgroundColor() const { return m_backgroundColor; }
    // Clipping mask (self-implemented: Krita only has inherit-opacity):
    // content painted on a clipped layer is masked by the next layer's alpha
    bool layerClipped(int index) const;
    void setLayerClipped(int index, bool clipped);
    bool layerAlphaInherited(int index) const;
    void setLayerAlphaInherited(int index, bool enable);
    void flipLayerHorizontal(int index);
    void flipLayerVertical(int index);
    // Canvas flip: mirror every paintable layer (incl. background/locked and
    // masks) around the document centre as one undo step
    void flipCanvasHorizontal();
    void flipCanvasVertical();
    // Fill the whole layer with the current foreground colour (selection-aware)
    void fillLayer(int index);
    bool mergeDown(int index);   // composite onto the layer below, remove self
    bool moveLayer(int fromIndex, int toIndex);            // move layer to another row's position (cross-parent ok)
    bool moveLayerAbove(int fromIndex, int aboveIndex);   // move layer above the given layer (exact sibling semantics)
    bool moveLayerToGroup(int fromIndex, int groupIndex);  // move layer to the top of a group
    bool moveLayersToGroup(const QVector<int> &fromIndices, int groupIndex); // batch move layers to group in one undo step
    bool moveLayerRelative(int fromIndex, int targetIndex, bool placeAbove); // move layer relative to target layer in hierarchy
    bool moveLayersRelative(const QVector<int> &fromIndices, int targetIndex, bool placeAbove); // batch move layers relative to target in one undo step
    // Solo (独显, FolioLayers logic): toggle solo for one layer; soloing a
    // layer hides every other layer, tapping the soloed layer again restores.
    // Solo mode is PURELY a render-time filter: it never touches the layer
    // state (visibility/opacity/blend/inheritAlpha stay untouched), so closing
    // solo restores the document exactly as it was, and solo can never corrupt
    // the canvas render or the undo stack
    void soloLayer(int index);
    bool layerSoloed(int index) const;
    bool soloActive() const;
    void restoreSolo();
    bool soloRawMode() const;
    void toggleSoloRawMode();
    // Keep set as layer indices (layer panel uses it to gray out hidden rows)
    QVector<int> soloKeepIndices() const;
    // Render-time filtered composite (solo mode) - updates the persistent solo
    // projection incrementally for dirty rects (full rebuild on target/raw-mode change)
    KisPaintDeviceSP compositeSoloProjection();
    int currentLayerIndex() const { return m_currentLayer; }
    QVector<int> findLayersAtPoint(int x, int y, int radius = 4);
    // Recursive solo composite of [startIdx, endIdx) over dirty rect r: groups
    // composite their keep-set children into a scratch device then apply their own opacity/blend
    void compositeSoloRange(KisPaintDeviceSP out, int startIdx, int endIdx, const QRect &r);
    // Direct sub-region layer compositing for zero-latency in-stroke rendering
    struct LayerEntry;
    // excludeIdx: 合成时跳过 m_layers 里的这一项(含它的子树), -1 = 合成整摞。
    // 液化预览要用它得到"不含目标图层"的底图(见 setLiquifyPreviewBaseRect)。
    void compositeLayersRange(KisPaintDeviceSP out, int startIdx, int endIdx, const QRect &r,
                              int excludeIdx = -1);
    // 检查 [startIdx, endIdx) 中是否存在 Krita 原生 projection 无法正确合成的可见自研层
    // (描边图层 / 旧式 RGBA 标记蒙版层); 原生 KisTransparencyMask 由 Krita 投影自动调制,
    // 不在此列。endIdx < 0 表示检查至 m_layers.size()
    bool hasSpecialCompositeLayer(int startIdx = 0, int endIdx = -1) const;
    // 返回包含完整可见合成结果的绘制设备: 存在可见自研层时走 compositeLayersRange,
    // 否则按需等待/刷新 Krita 原生 projection 并返回 image->projection()。
    // region 为空表示整幅画布; 仅限引擎线程串行调用。
    KisPaintDeviceSP mergedProjectionDevice(const QRect &region = QRect(), bool refreshNative = false);
    // 变换预览合成: 按层级树完整合成选中图层/多层嵌套组(含混合模式、不透明度、
    // 剪切链、描边效果、组级蒙版与祖先可见性), 用于生成与画布完全一致的预览位图。
    void compositeTransformPreview(KisPaintDeviceSP out, const QVector<int> &targetIndices, const QRect &r);
    void compositeTransformFilteredRange(KisPaintDeviceSP out, int startIdx, int endIdx,
                                         const QRect &r, const QSet<int> &targetSet);
    void compositeStrokeLayer(KisPaintDeviceSP out, const LayerEntry &e, const QRect &r, bool bake = false);
    KisPaintDeviceSP borrowScratchDevice(const QRect &r);
    void returnScratchDevice();
    void applyStrokeParamsInternal(int index, int size, quint32 color, int position, int opacity);
    void disableStrokeLayerInternal(int index);
    void applyBackgroundColorInternal(const QColor &color);
    int indexOfNode(KisNode *node) const;
    // Multi-layer type creation
    enum LayerType {
        LayerTypePaint = 0,
        LayerTypeGroup = 1,
        LayerTypeFill = 2,
        LayerTypeAdjustment = 3,
        LayerTypeVector = 4,
        LayerTypeClone = 5,
        LayerTypeStroke = 6
    };
    enum MaskType {
        MaskTypeTransparency = 0,
        MaskTypeFilter = 1,
        MaskTypeTransform = 2,
        MaskTypeSelection = 3
    };
    // LayerEntry.nodeType 值域 (与 Kotlin LayerUiState.nodeType 镜像同步)
    enum {
        NodeTypePaint = 0,
        NodeTypeGroup = 1,
        NodeTypeFill = 2,       // KisGeneratorLayer 或带显式填充标记的颜料层
        NodeTypeAdjustment = 3, // KisAdjustmentLayer
        NodeTypeVector = 4,
        NodeTypeClone = 5,
        NodeTypeStroke = 6,
        NodeTypeTransparencyMask = 10,
        NodeTypeFilterMask = 11,
        NodeTypeTransformMask = 12,
        NodeTypeSelectionMask = 13
    };
    // 仅手动新建时指定选中组。空值保留分格、脚本和协同回放原有的组底插入语义。
    struct GroupInsertion {
        quint64 groupId;
        bool aboveGroup;
    };
    bool addLayerWithType(const QString &name, int type, quint32 fillColor = 0xFFFFFFFF,
                          GroupInsertion insertion = {});
    // 非破坏性调整图层 (KisAdjustmentLayer, 滤镜 ID reverie-f<type>)
    bool createAdjustmentLayer(const QString &name, int filterType,
                               double p1 = 0.0, double p2 = 0.0, double p3 = 0.0, double p4 = 0.0,
                               const QByteArray &lut = QByteArray(), GroupInsertion insertion = {});
    bool previewAdjustmentLayerConfig(int index, int filterType,
                                      double p1, double p2, double p3, double p4,
                                      const QByteArray &lut = QByteArray());
    bool setAdjustmentLayerConfig(int index, int filterType,
                                  double p1, double p2, double p3, double p4,
                                  const QByteArray &lut = QByteArray(),
                                  bool recordUndo = true,
                                  const QString &origConfigJson = QString());
    QString getAdjustmentLayerConfig(int index); // JSON; 非调整层返回空串
    // 原生填充层换色 (KisGeneratorLayer + reverie-solid-color); 非填充层返回 false
    bool setFillLayerColor(int index, quint32 colorArgb);
    quint32 getFillLayerColor(int index) const;
    bool setFillLayerPattern(int index, const QByteArray &png);
    bool floodFillPatternAt(int x, int y, int tolerance, int sampleLayers, int expand,
                            int feather, int closeGap, double opacity, const QString &compositeOp,
                            const QByteArray &png);
    // 描边图层属性与栅格化
    bool isLayerStroke(int index) const;
    bool setLayerStrokeParams(int index, int size, quint32 color, int position, int opacity);
    bool setLayerStrokeParamsDirect(int index, int size, quint32 color, int position, int opacity);
    bool getLayerStrokeParams(int index, int &size, quint32 &color, int &position, int &opacity) const;
    bool rasterizeLayerStroke(int index);
    bool addMaskToLayer(int layerIndex, int maskType);
    bool removeMask(int layerIndex);
    bool invertMask(int layerIndex);
    bool applyMask(int layerIndex);
    bool rasterizeLayer(int index);
    bool flattenGroup(int index);
    bool setGroupPassThrough(int index, bool passThrough);
    bool groupPassThrough(int index) const;
    bool moveLayerUp(int index);
    bool moveLayerDown(int index);
    bool moveLayerOut(int index);


    // ================= Animation (frame-by-frame: layers as tracks) ========
    // 动画文档: 每个位图图层 = 一条轨道, 每条轨道可持有多个关键帧(帧).
    // 帧数据由 Krita 的 KisRasterKeyframeChannel 持有 (每个关键帧一份
    // KisPaintDevice, 瓦片+脏区复用文档既有的投影失效机制), 显式长度语义 =
    // 一个关键帧持续到下一个关键帧 (末帧持续到无穷).
    // 当前时间由 KisImageAnimationInterface 统一管理, 渲染路径无需改动:
    // 画面刷新仍走 renderToBuffer / renderPendingDirty.
    //
    // 铁律: 所有动画操作必须由 Kotlin 侧单 reverie-render 线程串行调用,
    // C++ 侧不额外加锁 (与文档其余部分一致).
    //
    // 轨道可动画的前提: 图层持有 KisPaintDevice (位图/克隆/填充层).
    // group / adjustment / 背景层不支持, 与 Krita 桌面行为一致.

    // --- Document: 时间与播放范围 ---
    bool animationEnabled() const;                 // 任一轨道已启用动画
    int animationCurrentTime() const;              // 当前帧号 (从 0 开始)
    void setAnimationCurrentTime(int time, bool recordUndo = false);
    int animationFramerate() const;
    void setAnimationFramerate(int fps);
    int animationLength() const;                   // 末关键帧帧号 + 1, 空文档为 0
    void animationPlaybackRange(int *start, int *end) const;
    void setAnimationPlaybackRange(int start, int end);

    // --- Onion skin: 洋葱皮 ---
    // 全局配置 (KisImageConfig) + 应用到所有动画位图图层并刷新投影。
    // enabled=false 仅关闭图层开关, prev/next 仍写入配置
    // maxOpacity: 最近帧的不透明度上限 (0~255), 默认 160 (全 255 会盖过当前帧)
    // tintFactor: 着色强度 (0~100), 0 = 不着色
    // tintBackwardArgb / tintForwardArgb: 过去/未来帧的着色色板 (ARGB, alpha 忽略)。
    //   Krita 支持前后帧分别配色, 用颜色区分时间方向 (默认 红=过去 / 绿=未来)。
    //   传 0 表示保留当前配置值, 便于老调用方零侵入。
    void configureOnionSkin(bool enabled, int prev, int next, int maxOpacity,
                            int tintFactor, int tintBackwardArgb = 0,
                            int tintForwardArgb = 0);
    // 显式离散偏移与透明度洋葱皮配置 (供仅关键帧模式与自定义衰减曲线使用)
    void configureOnionSkinExplicit(bool enabled,
                                    const QVector<int> &offsets,
                                    const QVector<int> &opacities,
                                    int tintFactor = 100,
                                    int tintBackwardArgb = 0,
                                    int tintForwardArgb = 0);
    // 是否有任一图层开着洋葱皮 (打开动画项目后 UI 同步开关状态用)
    bool anyLayerOnionSkin() const;
    // 每轨道独立洋葱皮覆盖模式: 0=自动(跟随当前层), 1=常开(Pinned ON), -1=常关(Pinned OFF)
    void setLayerOnionSkinMode(int layerIndex, int mode);
    // 返回非零覆盖条目, 交替 [layerIndex, mode, ...]
    QVector<int> allLayerOnionSkinModes() const;
    // 查询所有空白关键帧, 交替 [layerIndex, time, ...]
    QVector<int> animationEmptyKeyframes() const;
    // 读回当前全局洋葱皮配置 (打开项目后 UI 还原色板/强度用)。
    // 输出参数按 ARGB 传回, 与 configureOnionSkin 的入参同一格式。
    // 播放期间临时压掉洋葱皮: 只动 per-layer node property (渲染门, 经
    // applyOnionSkinGate), **不碰 KisImageConfig** (不写盘)。压掉前的各层
    // 状态记在 m_onionSuppressedPrev (仅供抑制窗口内的序列化读取), 恢复
    // 时由渲染门按"当前层 + 全局开关"重放 (播放期间可能换过轨道, 按表
    // 还原会把门留在旧层); .revp/autosave 序列化必须走
    // onionSkinLogicalEnabled(), 否则播放窗口里的 autosave 会把 false 存档。
    void setOnionSkinSuppressed(bool suppressed);
    // 序列化用: 抑制期间返回压掉前的逻辑状态, 平时返回 node property
    bool onionSkinLogicalEnabled(const KisPaintLayer *pl) const;
    // 把洋葱皮"渲染门" (per-layer node property) 落实到各图层: 目标值 =
    // m_onionSkinActive && !m_onionSkinSuppressed && (i == m_currentLayer)
    // —— 洋葱皮只渲染当前选中轨道, 播放抑制期间全部压掉。
    // configureOnionSkin 传 true (配置内容变了, 未变化的层也要刷缓存与脏区);
    // 换层 / 结构重排 / 抑制开关传 false (只搬开关, 未变化的层零开销)。
    void applyOnionSkinGate(bool refreshCaches);
    void onionSkinTintColors(int *backwardArgb, int *forwardArgb) const;
    int onionSkinTintFactor() const;   // 0~255 (Krita 原生值, 非百分比)
    // 丢弃所有洋葱皮图层的缓存并重算脏区。
    //
    // **每次改动任何一帧的像素后都必须调**: 洋葱皮缓存的失效判据只有
    // (currentTime, configSeqNo, channelHash), 不含帧内像素改动, 不调就会
    // 看到旧的邻帧叠影。内部先判 hasAnyOnionSkinLayer() 提前退出, 没开
    // 洋葱皮时开销可忽略。
    void flushOnionSkinCaches();
    bool hasAnyOnionSkinLayer() const;

    // --- Import: 导入 ---
    // 把位图像素 (ARGB_8888 premultiplied) 作为关键帧写入 [layerIndex,time];
    // 帧不存在时自动创建。像素走 rawY 同源通道, 不触碰文档 currentTime
    bool importKeyframeFromBitmap(int layerIndex, int time, int w, int h, void *pixels, int stride);
    // 导入资源 (保存 .revp 时写入 assets/<name>), 加载 .revp 时还原
    void storeRevAsset(const QString &name, const QByteArray &data);
    QVector<QString> revAssetNames() const;
    QByteArray revAssetBytes(const QString &name) const;

    // --- Track: 图层即轨道 ---
    bool layerAnimated(int index) const;           // 已有 keyframe channel
    bool layerAnimatable(int index) const;         // 具备开启动画的资格
    bool enableLayerAnimation(int index);          // 开启动画 (幂等; Krita 自动补 frame 0)

    // --- Keyframe: 帧 ---
    bool hasKeyframe(int layerIndex, int time) const;
    int keyframeCount(int layerIndex) const;
    QVector<int> keyframeTimes(int layerIndex) const;   // 升序
    bool addKeyframe(int layerIndex, int time);             // 空白帧
    bool addDuplicateKeyframe(int layerIndex, int time);    // 复制前一帧内容
    bool removeKeyframe(int layerIndex, int time);
    bool copyKeyframe(int layerIndex, int fromTime, int toTime);   // 独立像素副本
    bool cloneKeyframe(int layerIndex, int fromTime, int toTime);  // 共享同一份像素
    bool copyKeyframeToClipboard(int layerIndex, int time);        // 拷入引擎级帧剪贴板 (跨轨道/跨剪切)
    bool pasteKeyframeFromClipboard(int layerIndex, int toTime);   // 从引擎级帧剪贴板粘贴独立副本
    bool hasKeyframeClipboard() const;
    bool moveKeyframe(int layerIndex, int fromTime, int toTime);
    int previousKeyframeTime(int layerIndex, int time) const;   // 无则 -1
    int nextKeyframeTime(int layerIndex, int time) const;       // 无则 -1
    int keyframeDuration(int layerIndex, int time) const;       // 到下一帧跨度, 末帧 -1
    // 一拍N: 重排整条轨道, 首帧原位, 后续每 duration 帧一个; 单步撤销
    bool setAllKeyframesDuration(int layerIndex, int duration);
    // 一拍N (选中帧版): 只重排选中的帧, 区间内未选中帧保持原间距整体后移
    bool setSelectedKeyframesDuration(int layerIndex, const QVector<int> &selectedTimes, int duration);

    // 自动中割 (Auto In-betweening): 在两帧 (timeA, timeB) 之间依据 Chamfer 距离场生成中间帧并写入 targetTime
    bool generateInbetween(int layerIndex, int timeA, int timeB, int targetTime, float t = 0.5f,
                           qreal epsilon = 1.2, int blurPasses = 1, int denoiseArea = 6);

    // 关键帧色标/类型标签 (0=无, 1=原画/Key-橙红, 2=中割/Breakdown-群青, 3=草稿/Guide-青绿)
    int keyframeTag(int layerIndex, int time) const;
    void setKeyframeTag(int layerIndex, int time, int tag);
    QHash<quint64, int> allKeyframeTags() const { return m_keyframeTags; }
    void loadKeyframeTag(int layerIndex, int time, int tag);

    // 轨道末帧保持时长 (Hold Duration): 末关键帧持续帧数 (默认 1)
    int lastFrameHold(int layerIndex) const;
    void setLastFrameHold(int layerIndex, int hold, bool recordUndo = true);
    QHash<int, int> allLastFrameHolds() const { return m_lastFrameHold; }
    void loadLastFrameHold(int layerIndex, int hold);

    // 把 [time] 位置关键帧的画面渲染成缩略图 (RGBA, w*h*4 字节, 行跨距 dstStride)。
    // 与 renderLayerThumb 的区别: 后者总是画图层的"当前"内容, 而时间轴需要
    // 让每个帧块显示它自己那一帧。实现走 KisRasterKeyframeChannel::writeToDevice
    // 把目标帧拷进一块临时设备再缩放, **不改变文档的 currentTime**, 因此
    // 不会让画布跳帧, 也不需要额外的同步/还原步骤。
    // time < 0 或该位置无关键帧时回退到当前帧内容。
    bool renderKeyframeThumb(int layerIndex, int time, int w, int h, void *dstPixels, int dstStride);
    // 渲染关键帧完整画布内容到指定像素缓冲区 (供透光台对位 Shift & Trace 使用)
    bool renderKeyframeFull(int layerIndex, int time, void *dstPixels, int dstW, int dstH, int dstStride);
    int animationPropagateColor(int layerIndex, int fromTime, int toTime);
    bool uploadKeyframeImage(int layerIndex, int time, const QImage &img);

    // 帧缩略图缓存代际自增: 笔画落笔 / 关键帧增删改后调用, 使 UI 侧
    // (layerIndex, time) 缓存整体失效。
    //
    // 注意: 这里**不要**顺手调 flushOnionSkinCaches()。两者虽然触发条件
    // 有重叠, 但代价完全不同 —— 缩略图代际只是 ++ 一个计数器, 而 flush 要
    // 对每个图层算 calculateFullExtent (遍历整条轨道所有关键帧) 并丢弃缓存
    // 迫使下一帧重新合成。绑在一起会让新建文档 / 加载 .revp / 批量导入这类
    // 会连续触发 11 次的路径反复全量重算。
    quint64 keyframeThumbGen() const { return m_keyframeThumbGen; }
    void bumpKeyframeThumbGen() {
        ++m_keyframeThumbGen;
        // 关键帧结构变了 -> 洋葱皮要合成哪几帧也变了。这里只作废**笔触叠加**
        // 用的自持缓存 (O(1) 的 clear), 不碰 Krita 侧 KisOnionSkinCache ——
        // 后者由 channelHash 自然失效, 强行 flush 会触发全量重合成。
        invalidateStrokeOnionCache();
    }

    // 帧缩略图**精准失效**: 单帧内容变化 (落笔 / 帧增删改 / 复制) 时只作废
    // 这一个 (图层, 帧) 的缓存, 其余帧照常复用。全局代际 (bumpKeyframeThumbGen)
    // 只留给文档级/结构级变化 (加载 / 导入 / undo / 图层增删重排 / 整轨重排)
    // —— 缓存键含图层索引, 结构变化会让索引错位, 必须整体失效。
    //
    // 背景 (性能): 旧实现里抬笔也走全局 bump, 时间轴打开时每画一笔就把
    // 所有图层所有帧的缩略图全部重渲染 (每张 = new KisPaintDevice +
    // writeToDevice + convertToQImage + smooth scale), 是逐帧作画最大的
    // 隐藏开销。UI 侧经 takeDirtyKeyframeThumbs() 取走脏帧并只重渲染它们。
    void dirtyKeyframeThumb(int layerIndex, int time);
    /** 像素类提交 (落笔收尾/撤销/重做) 后失效当前帧缩略图, 保证时间轴及时刷新 */
    void invalidateCurrentFrameThumbs(KisNode *changedNode = nullptr);
    // 取走并清空脏帧集合, 交替 [layer0, time0, layer1, time1, ...]。
    // 只能在 reverie-render 线程调用 (与所有写入方同线程串行)。
    QVector<int> takeDirtyKeyframeThumbs();

    // Filters (interactive preview & commit, single & multi-layer)
    void applyFilter(int index, int filterId);
    void applyFilterMulti(const QVector<int> &indices, int filterId);
    void beginFilterPreview(int index);
    void beginFilterPreviewMulti(const QVector<int> &indices);

    /** 滤镜备份会话是否在途 (m_filterBackups 非空)。插件一次性滤镜在 op 内先查它,
     *  避免与 UI 滤镜会话竞态: beginFilterPreviewMulti 第一行会 clear() 备份表。 */
    bool filterPreviewActive() const;
    void applyFilterPreview(int index, int filterType, double p1, double p2, double p3, double p4);
    void applyFilterPreviewMulti(const QVector<int> &indices, int filterType, double p1, double p2, double p3, double p4);
    void applyCurvesLUTPreview(int index, const quint8 *lutR, const quint8 *lutG, const quint8 *lutB);
    void applyCurvesLUTPreviewMulti(const QVector<int> &indices, const quint8 *lutR, const quint8 *lutG, const quint8 *lutB);
    void applyGradientMapPreview(int index, const quint32 *gradientLut256);
    void applyGradientMapPreviewMulti(const QVector<int> &indices, const quint32 *gradientLut256);
    void commitFilter(int index, const QString &filterName);
    void commitFilterMulti(const QVector<int> &indices, const QString &filterName);
    void cancelFilter(int index);
    void cancelFilterMulti(const QVector<int> &indices);

    // Plugins: shader filter pixel bridge (host GLES runtime renders, engine owns pixels).
    // Session lifecycle reuses beginFilterPreviewMulti/commitFilterMulti/cancelFilterMulti.
    // readSource: backup (or live) layer pixels, premultiplied BGRA -> premultiplied RGBA for GL upload.
    bool pluginShaderReadSource(int index, quint8 *rgbaOut, int w, int h);
    // writePreview: premultiplied RGBA shader result -> BGRA, selection-blended vs backup, written back.
    bool pluginShaderWritePreview(const QVector<int> &indices, const quint8 *rgbaIn, int w, int h);

    // Selection: build a pixel selection from the layer's alpha channel and
    // constrain painting to it (KisSelection, Krita mechanism)
    bool selectionFromLayer(int index, int mode = 0);
    bool hasSelection() const;
    void clearSelection();
    void selectAll();
    void invertSelection();
    int copySelectionToNewLayer(bool cut);
    // Document-local pixel clipboard, owned entirely by the engine.
    int canvasClipboardCapabilities() const; // bits: copy=1, cut=2, paste=4
    bool copyCanvasToClipboard(bool cut);
    int pasteCanvasClipboard();
    // Selection merge mode: 0=replace, 1=add, 2=subtract, 3=intersect
    enum SelMode { SelReplace, SelAdd, SelSubtract, SelIntersect };
    void setSelectionMode(int mode) { m_selectionMode = SelMode(mode); }
    int selectionMode() const { return int(m_selectionMode); }
    void featherSelection(int radius);
    void expandSelection(int px);
    void contractSelection(int px);
    void applySelectionExpandContract(int px);
    void applySelectionModifiers(int expandPx, int smoothRadius, int featherRadius);
    void smoothSelection(int radius);
    // Internal helpers used by file-scope selection functions
    KisPixelSelectionSP currentSelectionPixelSelection() const;
    void setSelection(KisSelectionSP sel);
    void applyInfiniteSelection(KisSelectionSP next, int mode);
    // Export the selection mask (1 byte per pixel, 0/255) for the UI overlay
    QByteArray selectionMask() const;

    /** Selection mask downsampled to the viewport (ARGB 0xFFFFFFFF / 0
     *  per pixel), built on the render thread for the overlay. */
    std::unique_ptr<quint32[]> trySelectionOverlayScaled(int vw, int vh) const;

    /** Vector outline polygons of the current selection for marching ants rendering. */
    QVector<qint32> selectionOutline() const;

    /** Live lasso preview: scanline-fill the polygon into a mask and
     *  downsample it to the viewport without touching the committed
     *  selection (Krita's selection tools preview the growing selection
     *  while the pointer moves). */
    QVector<quint32> previewLassoOverlay(const QVector<QPoint> &points, int vw, int vh) const;

    // Stored Selections (选区历史与存储槽位)
    struct StoredSelection {
        QString id;
        QString name;
        KisSelectionSP selection;
    };
    int saveCurrentSelection(const QString &name = QString());
    bool loadStoredSelection(int index, int mode = 0);
    bool deleteStoredSelection(int index);
    bool updateStoredSelection(int index);
    bool renameStoredSelection(int index, const QString &name);
    int storedSelectionCount() const;
    QString storedSelectionName(int index) const;
    QString storedSelectionId(int index) const;
    QVector<quint32> storedSelectionThumbnail(int index, int thumbW, int thumbH) const;
    void clearStoredSelections();

    // Tool mode: the complete Krita tool set. Brush-family modes drive the
    // stroke composite (eraser -> erase even with a plain brush preset);
    // the others are dispatched from Kotlin/Compose with their own logic.
    enum ToolMode {
        ToolBrush, ToolEraser, ToolFill, ToolSmudge,
        ToolGradient,          // 4
        ToolSelectRect,        // 5
        ToolSelectEllipse,     // 6
        ToolSelectPolygon,     // 7
        ToolSelectSimilar,     // 8
        ToolPolygon,           // 9
        ToolPolyline,          // 10
        ToolMove,              // 11
        ToolCrop,              // 12
        ToolTransform,         // 13
    };
    void setToolMode(int mode);
    int toolMode() const { return int(m_toolMode); }

    // Public data structure: one entry per layer/group in tree traversal
    // order (bottom -> top). Used by file-scope helpers in ReverieCore.cpp.
    // Pre-solo snapshot of one layer (FolioLayers behavior: closing solo mode
    // must restore visible/opacity/blend/inheritAlpha exactly)
    struct SoloBackup {
        bool visible = true;
        quint8 opacity = 255;
        QString blendMode = QStringLiteral("normal");
        bool inheritAlpha = false;
    };
    struct LayerEntry {
        KisNode *node = nullptr;      // paint layer or group layer
        bool visible = true;
        QString name;
        int depth = 0;                // group nesting depth (UI indent)
        bool isGroup = false;
        bool panelGroup = false;      // 漫画分格组 (侧表 reverie_panel 非空), syncLayersFromImage 缓存,
                                      // 合成热路径免每遍侧表哈希查询 (nodeIsPanelGroup 的 entry 缓存位)
        int nodeType = 0;             // NodeType* 值域 (paint/group/fill/adjustment/clone + 四种 mask)
        bool locked = false;          // full lock: no editing at all
        bool alphaLocked = false;     // preserve alpha (transparency lock)
        int colorLabel = 0;           // color label index 0-9
        bool clipped = false;         // clipping mask onto the layer below
        bool alphaInherited = false;  // inherit alpha from layers below (Krita native)
        bool background = false;      // background layer (index 0)
        bool isStrokeLayer = false;   // stroke layer with layer style
        int strokeSize = 6;
        quint32 strokeColor = 0xFF000000;
        int strokePosition = 0;       // 0: outside, 1: inside, 2: center
        int strokeOpacity = 100;
        QVector<SoloBackup> soloPrev; // snapshot before solo (FolioLayers)
        QString uuid;                 // 跨端图层唯一标识 (由 NodeExtra 同步)
        QString ownerPeerId;          // 协同拥有者 ID
        int collabPermission = 0;     // 0=Shared, 1=OwnerOnly, 2=Locked
    };

    // One-shot hint for unbounded bucket fills. Closed regions may extend beyond the viewport.
    void setNextFillViewport(const QRect &viewport) { m_nextFillViewport = viewport; }
    // Fill the current layer's region (or whole layer) with the brush color
    void floodFillAt(int x, int y, int tolerance = 16, int sampleLayers = SampleAll,
                     int expand = 0, int feather = 0, int closeGap = 0, double opacity = 1.0);
    // Live tolerance preview session for flood fill (solid color & pattern)
    bool beginFillPreview(int x, int y, int tolerance, int sampleLayers, int expand, int feather, int closeGap,
                          double opacity = 1.0);
    bool beginPatternFillPreview(int x, int y, int tolerance, int sampleLayers, int expand, int feather, int closeGap,
                                 double opacity, const QString &compositeOp, const QByteArray &png);
    void updateFillPreview(int tolerance);
    void commitFillPreview();
    void cancelFillPreview();
    // Enclose and Fill: fills closed regions bounded by points (Krita KisEncloseAndFillPainter)
    void encloseAndFill(const QVector<QPoint> &points,
                        int tolerance = 16,
                        int sampleLayers = SampleAll,
                        int expand = 0,
                        int feather = 0,
                        int closeGap = 4,
                        int regionSelectionMethod = 0,
                        quint32 regionColorArgb = 0,
                        bool includeContourRegions = false,
                        bool erase = false);

    // Draw a shape: 0=line, 1=rect, 2=ellipse between two points
    void drawShape(int kind, int x1, int y1, int x2, int y2, bool filled = false);
    void setShapeStrokeWidth(qreal w) { m_shapeStrokeWidth = w; }
    qreal shapeStrokeWidth() const { return m_shapeStrokeWidth; }
    void setShapeFilled(bool f) { m_shapeFilled = f; }
    bool shapeFilled() const { return m_shapeFilled; }
    // kind 0=line, 1=rect, 2=ellipse, 3=closed polygon, 4=polyline
    void drawPolygon(const QVector<QPoint> &points, bool closed);
    void gradientFill(int x1, int y1, int x2, int y2, int type = 0, int repeat = 0, bool reverse = false,
                      float opacity = 1.0f);
    void gradientFillV3(
        int x1, int y1, int x2, int y2,
        int type = 0, int repeat = 0, bool reverse = false,
        float opacity = 1.0f, const QString &compositeOpId = QString(), bool dither = false,
        const QVector<QPair<qreal, QColor>> &stops = {}
    );
    void selectShape(int kind, int x1, int y1, int x2, int y2);
    void selectPolygon(const QVector<QPoint> &points);
    void lassoSelect(const QVector<QPoint> &points);
    // Magnetic lasso: edge-snapping path from 'from' to 'to' (Krita's
    // KisMagneticWorker logic, self-contained A* over a Sobel edge map)
    QVector<QPoint> magneticLasso(const QPoint &from, const QPoint &to, int radius);
    void selectContiguousAt(int x, int y, int tolerance = 24, int sampleLayers = SampleAll, int expand = 0, int feather = 0, int closeGap = 4, int smooth = 0);
    void selectSimilarAt(int x, int y, int tolerance = 24, int sampleLayers = SampleAll, int expand = 0, int feather = 0, int smooth = 0);
    // Live tolerance preview session for magic wand & similar-color selection
    bool beginSelectionPreview(bool isSimilar, int x, int y, int tolerance, int sampleLayers,
                               int expand = 0, int feather = 0, int closeGap = 4, int smooth = 0);
    void updateSelectionPreview(int tolerance);
    void commitSelectionPreview();
    void cancelSelectionPreview();
    void moveLayerContent(int dx, int dy);
    // Krita transform tool: apply scale/shear/rotation/translate around the
    // content bounding-box centre. With an active selection only the selected
    // pixels transform (KisToolTransform semantics). Uses Krita's own
    // KisTransformWorker (SC*S*R*T order) for the no-selection case.
    bool applyTransform(double xscale, double yscale, double xshear,
                        double yshear, double rotationRad,
                        double xtranslate, double ytranslate,
                        double originX = -1.0, double originY = -1.0);
    // Transform several layers as one group around the union-bounds center
    // (multi-select); empty list = current layer only
    bool applyTransformLayers(const QVector<int> &layers,
                              double xscale, double yscale, double xshear,
                              double yshear, double rotationRad,
                              double xtranslate, double ytranslate,
                              double originX = -1.0, double originY = -1.0,
                              bool copyOnly = false);
    bool applyPerspectiveTransform(double x0, double y0,
                                   double x1, double y1,
                                   double x2, double y2,
                                   double x3, double y3,
                                   double origX, double origY, double origW, double origH);
    bool applyPerspectiveTransformLayers(const QVector<int> &layers,
                                         double x0, double y0,
                                         double x1, double y1,
                                         double x2, double y2,
                                         double x3, double y3,
                                         double origX, double origY, double origW, double origH);
    bool applyWarpMeshTransform(const QVector<QPointF> &origPoints,
                                const QVector<QPointF> &transfPoints,
                                double origX, double origY, double origW, double origH);
    bool applyWarpMeshTransformLayers(const QVector<int> &layers,
                                      const QVector<QPointF> &origPoints,
                                      const QVector<QPointF> &transfPoints,
                                      double origX, double origY, double origW, double origH);
    // Content bounding box of the edit target set (multi-select union, else
    // the current layer) in document coords (for the transform tool's rubber
    // band). Empty (w<=0) when the target layer is empty.
    QRect contentBounds(const QVector<int> &layers = QVector<int>());
    void cropCanvas(int x, int y, int w, int h);
    void scaleImage(int w, int h, int filterStrategyType = 0);
    
    // Transform preview mechanism (extracts target pixels and hides them in C++)
    QRect transformPreviewArea(const QVector<int> &layers, bool clipboard);
    bool startTransformPreview(const QVector<int> &layers, QImage* outImage, bool copyOnly = false);
    bool startClipboardTransformPreview(QImage *outImage, QVector<int> *outBounds);
    void cancelTransformPreview();
    // 变换轴心兜底: 有选区时把跑到选区外的轴心拉回选区中心 (见 ReverieCoreTransform.cpp)
    void clampTransformPivotToSelection(QPointF &center, const char *where);
    /** 是否有跨用户交互的长预览事务 (变换预览) 还开着; 开着时禁止回滚历史。 */
    bool isTransformPreviewOpen() const;

    // Puppet warp (silhouette mesh + ARAP solver + Z-depth commit)
    void puppetWarpClear();
    bool puppetWarpBuildMesh(int density, float expansion,
                             int &outNumVerts, int &outNumTris,
                             QVector<float> &outVerts, QVector<int> &outTriIndices);
    bool puppetWarpSolve(const float *pinsFlat, int pinCount,
                         QVector<float> &outDeformedVerts, QVector<int> &outTriOrder);
    bool puppetWarpCommitLayers(const QVector<int> &layers, const float *pinsFlat, int pinCount);

    // Draw text at (x, y) with the current brush color/size
    void drawText(int x, int y, const QString &text, qreal fontSize);

    // Stamp an RGBA8888 bitmap onto current layer with source-over alpha blending
    void stampBitmap(int x, int y, int bw, int bh, const void *rgbaPixels);

    // Lasso region ops: fill or clear the polygon defined by points
    void lassoFill(const QVector<QPoint> &points);
    void lassoClear(const QVector<QPoint> &points);

    // Liquify: warp within the brush radius at (fx,fy) toward (tx,ty).
    // mode: 0 推拉, 1 膨胀, 2 收缩, 3 顺时针, 4 逆时针
    // An empty/absent layer list liquifies the current layer only; multiple
    // layers (multi-select) warp together as ONE undo step.
    void liquify(int fx, int fy, int tx, int ty, qreal strength = 0.9, int mode = 0);
    void liquifyDabs(const float *dabs, int count);
    void liquifyAt(qreal fx, qreal fy, qreal tx, qreal ty, qreal strength, int mode);
    void liquifyBegin(const QVector<int> &layers = QVector<int>());
    void liquifyEnd();
    void liquifyCancel();

    /**
     * 无新输入时继续尝试写回上次节流留下的形变。
     *
     * 引擎预览按完整脏区更新。节流发生在写回开始前，所有分块必须在同一引擎任务内完成，
     * 否则跨越分块边界的线条会短暂错位。抬笔始终强制写回。
     *
     * debug.reverie.lqmatbudget 设定最小更新间隔（默认 8ms），0 表示只在抬笔时写回。
     * 宿主预览独立更新，不需要调度引擎追帧。
     *
     * @return true 表示仍需在下一帧重试。
     */
    bool liquifyMaterializeTick();

    // -----------------------------------------------------------------------
    // Phase 5 · C3-2: "GPU 常驻位移场"的落盘通路 (docs/LIQUIFY-C3-FIELD-PLAN.md §3)
    //
    // 拖动期**完全不进引擎解算**: 位移只在 GPU 的浮点位移场里累加(Kotlin 侧), 引擎一个 dab
    // 都不收 —— 于是 `调用/rebase/物化` 全部归零(真机实测 200px 笔刷拖动期引擎线程要 1.07s/s,
    // 全是 per-dab 网格形变与 rebase 物化)。抬笔时把 GPU 已经算好的像素结果**一次性**写回图层,
    // 选区 / Alpha 锁 / 脏区 / 撤销事务语义与 liquifyApplyLocked 完全一致。
    // -----------------------------------------------------------------------

    /** 取一份"未形变的源像素"给 GPU 场预览用(每次手势一次; 需要更大范围时再调一次即可)。
     *  与 liquify() 无关: 只读目标图层**当前**的像素(手势期间它不会被改写 ⇒ 天然是未形变源),
     *  不做网格、不形变、不写回、不生成低分辨率预览。结果走既有的 liquifyPreviewSourceMeta /
     *  liquifyPreviewSourcePixels 通道, 因此 Kotlin 侧取数链路无需新增。
     *  @return false = 不可用(无目标图层 / 非 8bit BGRA / 超预算), 调用方应回退经典路径。 */
    bool liquifyFieldSource(int x, int y, int w, int h);

    /** 把 GPU 算好的形变结果一次性写回图层。
     *  @param rgba     RGBA8888(预乘)像素, 至少 `w * h * 4` 字节
     *  @param bottomUp true = 首行是矩形的**最后一行**(GL 读回的原始行序, 引擎内部翻正) */
    void liquifyFieldCommit(int x, int y, int w, int h, const QVector<quint8> &rgba, bool bottomUp);

    /**
     * 同上, 但直接吃**调用方持有的裸指针**(JNI 侧用 GetPrimitiveArrayCritical 拿到的 Java
     * 数组视图) —— 消掉旧实现"先整块复制进 QVector"带来的 4B/px 额外分配与内存峰值
     * (4M px 文档 = 16MB; 高压连测里这一笔分配失败就是 native abort = 闪退)。
     *
     * @return true = 提交已被受理(形变写回语义与 liquifyApplyLocked 一致);
     *         false = 状态/参数不合法(未在手势中 / 空目标 / 超预算 / 空指针), 调用方应回退
     *                 "重放补点"的经典收口 —— **不允许**把 false 当成"已写回"而丢掉形变。
     */
    bool liquifyFieldCommitPtr(int x, int y, int w, int h, const quint8 *rgba, bool bottomUp);

    /** 本次手势是否走 C3-2 的场落盘通路(纯读数, 供 HUD/诊断)。 */
    bool liquifyFieldMode() const { return m_liquifyFieldMode; }
    /** 标记/清除"本次手势走场落盘"(由 liquifyFieldSource 自动置位, 由 liquifyEnd/Cancel 清除)。 */
    void setLiquifyFieldMode(bool on) { m_liquifyFieldMode = on; }

    /** 上一次液化 apply 的分段耗时(ms)与规模, 供性能标尺显示 —— 用来判断液化到底卡在
     *  "Krita 网格形变 / 补洞内存流量 / 图层回写 / 投影合成"哪一段。
     *  out 至少 8 个 qint64: [total, warp, seed, blit, composite, areaPx, targets, count]。 */
    void liquifyStats(qint64 *out);

    /**
     * Phase 3 埋点 (docs/LIQUIFY-REBASE-INVESTIGATION.md §8): rebase / materialize 生命周期读数。
     * 纯诊断, 不改变任何行为; 独立于 liquifyStats, 不动它的 10 元契约。
     *  out 至少 12 个 qint64:
     *   [rebaseCount, reason(0 none / 1 firstDab / 2 leftInnerBox), flushMs, flushMaxMs, cloneMs,
     *    oldAreaPx, newAreaPx, innerOverflowPx, gridPoints,
     *    throttleCount, throttleMs, throttleMaxMs]
     * 其中 rebaseCount / throttleCount 单调递增, 供调用方按窗口取增量。 */
    void liquifyRebaseStats(qint64 *out);

    /** 当前液化网格的只读导出(row-major: `index = row * columns + col`, 点坐标为文档坐标,
     *  `offset = transformed - original`)。元素顺序与 Krita `GridIterationTools::processGrid`
     *  的迭代顺序一致(逐行逐列 append, 见 `AllPointsFetcherOp`)。
     *  用途: 性能标尺的网格可视化, 以及后续"交互态预览"原型(Phase 2)的位移场来源。
     *  无活动 worker 或数据不完整时 `count = 0`。多个目标图层的网格位移是同一批操作算出来的,
     *  因此只导出第一个目标即可代表全部。 */
    struct LiquifyGridExport {
        QRect bounds;
        int columns = 0;
        int rows = 0;
        int precision = 0;
        int count = 0;
        QVector<QPointF> original;
        QVector<QPointF> offset;
    };
    LiquifyGridExport liquifyGridExport();

    /** Phase 2A-2 预览态 (debug, `setprop debug.reverie.liquifyPreview 1`): 手势期间**不写文档**,
     *  只维护一份低分辨率的"位移场预览", 供 Kotlin 侧覆盖层绘制; 抬笔仍走完整 Krita 路径。
     *  `out` 至少 7 个 int: `[w, h, docX, docY, docW, docH, seq]` —— `w = 0` 表示当前没有预览,
     *  `seq` 每次重建自增(调用方据此判断是否需要重新取像素)。 */
    void liquifyPreviewMeta(int *out);
    /** 预览像素 (RGBA8888, `w * h * 4` 字节, 自上而下)。调用方保证缓冲足够(见 liquifyPreviewMeta)。 */
    void liquifyPreviewPixels(quint8 *out);

    /** Phase 2B 主机侧绘制(AGSL)模式的输入: 引擎**不做**位移采样, 只交出"未形变的 bounds 裁剪"与
     *  网格, 由 Android 侧 `RuntimeShader` 在显示分辨率上完成采样。
     *  `out` 至少 7 个 int: `[cropW, cropH, docX, docY, docW, docH, seq]` —— `cropW = 0` 表示当前
     *  没有可用源像素; 裁剪是 1 像素 = 1 文档像素, 只在 rebase 时重建(整段手势上传一次)。 */
    void liquifyPreviewSourceMeta(int *out);
    /** 源裁剪像素 (RGBA8888, `cropW * cropH * 4` 字节, 自上而下)。 */
    void liquifyPreviewSourcePixels(quint8 *out);
    bool liquifyPreviewUnderlayPixels(quint8 *out);
    /** 覆盖"主机侧绘制"判定: -1 跟随 system property(默认); 0 强制引擎侧叠加(AGSL 初始化失败时的
     *  回退入口); 1 强制主机侧绘制。 */
    void setLiquifyPreviewHostDrawMode(int mode);
    int liquifyPreviewHostDrawMode() const { return m_liquifyPreviewHostDrawMode; }
    /** 本次手势是否走主机侧绘制(property 与 override 合并后的结果)。 */
    bool liquifyPreviewHostDraw() const;

    /**
     * 覆盖层上报"本帧预览真正覆盖的文档矩形"(场通路的源裁剪是整篇文档, 真正会出图的只有
     * 受影响矩形)。引擎据此把这块区域的**画布合成**换成"不含液化目标图层"的底图 ——
     * 目标图层的像素由预览自己提供, 未形变的原始像素必须让位, 否则形变把它们搬走之后
     * 原地会留下残影(透明画布 / 半透明图层上尤其明显, 看起来像"没擦干净的旧笔画")。
     *
     * 只在引擎线程调用; 矩形按"只增不减"增长(每格一次, 见 LiquifyPath.quantizedPreviewRect)。
     * w/h <= 0 = 清空(手势结束 / 场通路回退时复位)。
     */
    void setLiquifyPreviewBaseRect(int x, int y, int w, int h);

    void setLiquifyBrushSize(qreal size) {
        if (qIsFinite(size)) m_liquifyBrushSize = m_infiniteCanvas ? qMin(size, infiniteBrushLimit) : size;
    }
    qreal liquifyBrushSize() const { return m_liquifyBrushSize; }
    void setLiquifyProfile(bool professional, qreal hardness) {
        if (m_liquifyTxnActive) return;
        m_liquifyProfessional = professional;
        m_liquifyHardness = qBound<qreal>(0.0, hardness, 1.0);
    }

    // Move the content of several layers at once (one undo step). An empty
    // list moves the current layer only. ignoreSelection=true 时忽略用户选区
    // (整层平移; 分格内容移动等工具路径使用), false 时行为不变。
    void moveLayerContentLayers(const QVector<int> &layers, int dx, int dy, bool ignoreSelection = false);

private:
    void resetLiquifyWorker();
    void liquifyApplyLocked(const QRect &deltaRect, bool compositeProjection = true);
    void liquifyRecomposeProjection(const QRect &area);

    // ---- Phase 6: 物化节流(见 liquifyMaterializeTick 的说明) ----
    /** 将大块或不相交的脏区拆为 128×32 瓦片并去重。 */
    void liquifyEnqueueMaterialize(const QRect &rect);
    /** 尝试整批写回，force 跳过节流。返回 false 表示需要追帧。 */
    bool liquifyDrainMaterialize(bool force);

    // Phase 2A-2 预览态内部实现(见 LiquifyPreviewMeta 的公开接口说明)
    /** 本次手势是否需要预览(diagnostic property, 或 Kotlin 侧显式指定了绘制模式)。 */
    bool liquifyPreviewWanted() const;
    void liquifyPreviewCaptureLocked(); // rebase 后缓存 bounds 的原始像素(整段手势只读一次)
    void liquifyPreviewBuildLocked();   // 每次 dab 后重建低分辨率预览(反向采样)
    /** 把预览混合进刚写好的显示缓冲区域(缓冲像素坐标; 预览覆盖 m_liquifyWorkerBounds)。 */
    void blendLiquifyPreview(quint8 *buffer, int w, int h, const QRect &written);
    /** blendLiquifyPreview 的通用形式: [originX, originY] 是缓冲原点对应的文档坐标,
     *  [sx, sy] 是文档 -> 缓冲的缩放, written 是缓冲坐标。瓦片调用给 (瓦片原点, 1, 1)。 */
    void blendLiquifyPreviewScaled(quint8 *buffer, int w, int h, int originX, int originY,
                                   qreal sx, qreal sy, const QRect &written);

    // ---- 预览基座(见 setLiquifyPreviewBaseRect): 预览期间目标图层不参与画布合成 ----
    /** 把基座矩形的新增部分合成为"不含目标图层"的像素(内部会标脏, 让渲染重读)。 */
    void ensureLiquifyPreviewBase();
    /** 用基座像素改写显示缓冲里属于基座的那部分(1:1 路径; 缩放路径维持原行为)。 */
    void readLiquifyDisplayRegion(KisPaintDeviceSP projection, quint8 *buffer, const QRect &region);
    /** 摘掉基座: 目标图层立刻回到画布合成, 并让旧矩形按真实文档重读一次。 */
    void invalidateLiquifyPreviewBase();

    /**
     * 缩略图快路径: 逐行连续 readBytes + 最近邻抽样, 直接写成 RGBA 预乘 (Android Bitmap 格式)。
     * 返回 false 表示不适用 (16bit / 自定义 ICC / 失败), 调用方回退到 Krita 原路径。
     */
    bool sampleThumbnailToRgba(const KisPaintDeviceSP &dev, int w, int h, const QRect &rect,
                               quint8 *dstPixels, int dstStride);

public:

    // Brush
    void setBrushSize(qreal size);
    qreal brushSize() const { return m_brushSize; }
    /** 当前预设 Size 压感曲线求值：pressure∈[0,1] → 尺寸比例∈[0,1]（光标环同源缩放） */
    float brushPressureFraction(float pressure);
    /** 获取当前笔刷的基准归一化轮廓多边形点集 (x, y 以半宽半高归一化到 [-1, 1]) */
    QVector<float> currentBrushOutline();
    void setBrushColor(const QColor &c);
    void setBrushSecondaryColor(const QColor &c);
    void setBrushColorName(const QString &colorName);
    void setBrushOpacity(qreal opacity);
    qreal brushOpacity() const { return m_brushOpacity; }
    QColor brushColor() const { return m_brushColor; }

    void recompositeProjection();

    /**
     * 只等 Krita 调度器把**已经排队**的那一轮投影更新合并完, 不做整图重合成。
     *
     * 属性类改动 (显隐 / 不透明度 / 混合模式 / 锁定) 与撤销回放里的属性变更, Krita
     * 自己已经在 `KisNode::setDirty()` 里按节点算好了 N_FILTHY 变更矩形, 并会从该节点
     * 往父级传播 —— 再叠一次 `recompositeProjection()` 等于把整棵树按整幅画布重算一遍。
     * 24MP / 22 节点的工程实测: 整图重合成 11~17 秒 (issue #139), 节点级传播只需
     * 该节点及其上方祖先的合成代价。
     */
    void flushProjectionUpdates();

    /** 把节点标脏并立刻排空调度器 (Krita 自己的 `KisNodePropertyListCommand::doUpdate`
     *  做法: `m_node->setDirty(tightUserVisibleBounds)`)。节点级粒度, 不碰整棵树。 */
    void markNodeDirtyAndFlush(KisNode *node);

    /** 显隐变化后只作废"改动节点 + 其祖先组"的缩略图缓存 (组缩略图是子层合成结果)。 */
    void bumpThumbGensForVisibilityChange(const QVector<bool> &oldVisibilities);

    /**
     * 释放/替换 KisImage 之前排空文档调度器 (含 KisAsyncMerger 合并任务)。
     * 漏掉它会让后台合并线程与文档析构竞态, 触发
     * kis_tile_data_store.cc 的 Q_ASSERT(td->m_store == this) → SIGABRT。
     */
    void waitForDocumentTasks();

    // Strokes (touch input; coordinates in document space)
    void touchStrokeStart(qreal x, qreal y, qreal pressure, qreal tiltX = 0.0, qreal tiltY = 0.0, qreal rotation = 0.0, qreal timeSeconds = -1.0);

    // Application-level undo/redo via per-stroke layer snapshots.
    // Krita's command stack needs the full KisTransaction pipeline; for the
    // MVP we snapshot the current layer before each stroke and restore on
    // undo/redo. (ReverieUndoStore still backs image-level commands.)
    bool canUndo() const;
    bool canRedo() const;
    void undo();
    void redo();
    // Read-only undo stack depth (undo scrub bar). Semantics are self-consistent
    // with canUndo/canRedo above: undoCount() == 0 <=> !canUndo(),
    // redoCount() == 0 <=> !canRedo().
    int undoCount() const;   // 可撤销步数 (KUndo2Stack index)
    int redoCount() const;   // 可重做步数 (count - index)
    QString undoText() const;
    QString redoText() const;
    void beginUndoMacro(const QString &text = QString());
    void endUndoMacro();
    // Replay support: while undo capture is disabled, strokes and ops apply
    // normally but push no undo commands (no memory growth, no history),
    // and clearUndoHistory drops all recorded commands. The document image
    // is untouched by both.
    void setUndoCaptureEnabled(bool on) { m_undoCaptureEnabled = m_collabActive ? false : on; }
    void clearUndoHistory();
    // Release reclaimable native scratch buffers and caches; when aggressive is
    // true also clears thumbnail/onion caches, nudges Krita's tile swapper, and
    // purges allocator pages. Never modifies document pixels or undo history.
    void trimMemory(bool aggressive);
    // Fill outStats[6] with Krita KisTileDataStore memory statistics:
    // [totalMemorySize, realMemorySize, historicalMemorySize, poolSize, swapSize, numTilesInMemory].
    void memoryStats(qint64 outStats[6]);
    // Cap the undo history (number of retained commands). 0 = unlimited.
    // Excess commands are freed from the bottom of the stack on the next
    // push; applies to the live store and to every document created later.
    void setUndoLimit(int limit);
    void resetStrokeCounter() { m_strokeCounter = 0; }

    // ---- Comic panel (分格) ----
    // 分格 = 图层组容器, 元数据 (四角坐标/样式 JSON) 存节点侧表
    // (reverie::NodeExtra, key "reverie_panel"), 写入经撤销栈 (SetPanelMetaCommand,
    // 形状/样式宏打开时命令入当前宏), 撤销/重做同步回滚侧表值。
    // 无蒙版元数据 / index 越界 / 非分格节点均返回空串。
    QString panelMeta(int layerIndex) const;            // 无/非分格返回空串
    void setPanelMeta(int layerIndex, const QString &json);
    // 分格实线绘制: 工具行为, 不读 m_brushPreset/m_brushColor/m_selection/
    // alphaLocked —— 直接在目标颜料层的 paintDevice 上栅格化四边形填充。
    // eraseFill=true 时以 COMPOSITE_ERASE 合成 (擦除蒙版区域); antiAlias=false
    // 关闭多边形填充抗锯齿 (硬边, 量化可能残留有界 1px 边缘, 调用方配合外扩后
    // 严格覆盖), 老 quad 清除/涂黑用。
    bool paintPanelQuad(int layerIndex, const QVector<QPointF> &corners, quint32 argb, bool eraseFill,
                        bool antiAlias = true);
    // Returns true when this call flushed a batch and painted new ink (used
    // by the Kotlin transport to render only after real paint work).
    bool touchStrokeMove(qreal x, qreal y, qreal pressure,
                         qreal tiltX = 0.0, qreal tiltY = 0.0, qreal rotation = 0.0,
                         qreal timeSeconds = -1.0, bool allowTimeFlush = true, bool terminal = false);
    bool touchStrokeMoveBatchInternal(const float *coords, int arrayLen, int count, bool terminal = false);
    // 把一条镜像折线画进当前已经打开的原生笔触。不写入 m_strokeSamples，
    // 因此不会和主笔连成一条跨轴的线。用各分支自己的距离累加器，不用 m_strokeDistance。
    // 返回处理动作 (见 MirrorLivePolicy.h): Reject 时调用方走抬笔重放; Stale 表示
    // [strokeSeq] 不是当前打开的笔画 (快速连笔时上一笔 / 下一笔的点), 整批丢弃。
    reverie::MirrorBatchAction paintMirrorPolyline(const float *samples, int count, int stride, int branchIndex,
                                                   int strokeSeq, bool terminal = false);
    // s12-F1: Kotlin 在 touchStrokeStart 之后告知当前笔画的笔画号; start/end/cancel 清 0。
    void setMirrorStrokeSeq(int strokeSeq);
    // Flush the pending stroke start as an ink dot when no movement arrived
    // yet (hold-still / slow-start latency fix). No-op once the stroke moved.
    // Returns true when a dot was painted.
    bool touchStrokeKickIdle();
    bool flushStrokeBatch(bool terminal = false);
    void touchStrokeEnd();
    void touchStrokeCancel();

    // ---- 插件 dab 级笔迹会话 (pluginStroke*) ----
    //
    // 插件给出**每一个墨点**的文档像素坐标与压力, 宿主用当前笔刷引擎逐点落墨:
    // 每个 dab 走 KisPaintOp::paintAt(info, distance) —— 它直接调受保护的单 dab
    // 虚函数 paintAt(pi), **不做预设 spacing 插值**, 所以插件给的坐标就是墨点位置
    // (采样级入口 touchStrokeMoveBatch 做不到: 样本先过 appendStrokeSample 的间距门,
    //  出墨再由 paintLine 按预设自身 spacing 插值)。
    //
    // 会话与用户笔迹 (touchStroke*) **互斥**: 引擎只有一份笔画状态机, 且
    // touchStrokeStart 开头会强行收掉未关的笔画。所以:
    //   - pluginStrokeBegin 发现用户笔画在途 (m_drawing / m_strokeBatchOpen) 直接**拒绝**,
    //     绝不强行结束用户笔画;
    //   - 反向: 插件会话开着时用户起笔, touchStrokeStart 会先干净回滚插件会话。
    // 撤销: 一笔 = 一个 KisTransaction (不包 beginUndoMacro/endUndoMacro, 空宏会往
    // KUndo2QStack 塞空撤销步)。取消: revert 事务 + 重合成, 无残留像素。
    //
    // 准入校验 (pluginStrokeValidate) 在 begin、**每一次** dab 与 **end** 都重跑一遍:
    // 目标层设备**身份** (会话锁定的是 begin 时的设备, 中途切层/删层必须拒绝, 否则墨
    // 落进旧层而脏区/缩略图/撤销步按新层记账)、协同房间、用户笔画在途、预设能力。
    //
    // 已知差异 (非增量/间接绘制预设): 用户笔迹对这类预设会 setTemporaryTarget 把墨
    // 累积进临时目标, 抬笔时按 indirectPaintingCompositeOp + temporaryOpacity 合并一次;
    // **插件会话不建临时目标**, 每个 dab 直接用 effectivePaintOpCompositeOp 逐点合成进
    // 图层设备 —— 所以这类预设下插件笔迹没有"整笔累积后一次合并"的间接绘制语义。
    // 放行是为了让默认笔刷 (默认 paintbrush 就是非增量) 上 B1 可用。
    enum PluginStrokeResult {
        kPluginStrokeOk = 0,
        kPluginStrokeErrNotReady = -1,             // 无文档 / 无图层 / 引擎未就绪
        kPluginStrokeErrBusy = -2,                 // 用户笔画在途 (拒绝, 不打断用户)
        kPluginStrokeErrLayerNotPaintable = -3,    // currentPaintDevice() 为空 (组/背景/锁定/调整层/选区蒙版/变换蒙版)
        kPluginStrokeErrNoBrush = -4,              // 未加载笔刷预设 / paintop 创建失败
        kPluginStrokeErrUnsupportedPreset = -5,    // 双笔刷蒙版预设 v1 不支持 (非增量/间接绘制预设已放行, 见 pluginStrokeValidate)
        kPluginStrokeErrSelectionUnsupported = -6, // 有选区且引擎绕过 painter 选区裁剪
        kPluginStrokeErrCollab = -7,               // 协同房间内 v1 不支持 (对端看不到 dab 级墨)
        kPluginStrokeErrNotOpen = -8,              // 会话未打开 (dab/end/cancel)
        kPluginStrokeErrBadArgs = -9,              // 参数非法 (空缓冲 / stride 不匹配 / count <= 0)
        kPluginStrokeErrStateChanged = -10,        // 目标层在中途被切换/删除/文档被关
        kPluginStrokeErrInternal = -11,
    };

    /// 打开插件 dab 会话。0 = 成功; 负数 = PluginStrokeResult 失败码 (此时不持有任何会话状态)。
    int pluginStrokeBegin();
    /// 批量落墨。coords 布局与 touchStrokeMoveBatch 一致: 每点 [x, y, pressure, tiltX,
    /// tiltY, rotation] (stride 6) 或 [x, y, pressure] (stride 3), 坐标为**文档像素**,
    /// arrayLen 必须 >= count * stride (比较用 64 位, 不受 count * 6 整数溢出影响)。
    /// 返回本批实际落墨的 dab 数 (>= 0) 或负数失败码 (失败时会话已被干净回滚, 不会
    /// 停在半开 —— 参数非法 BadArgs 也一样回滚)。
    int pluginStrokeDab(const float *coords, int arrayLen, int count);
    /// 提交会话 (一笔 = 一个撤销步)。入口先重跑一遍 validate: 失败 (协同开启 / 目标层
    /// 被切走删除加锁 / 用户笔画在途) 一律走 cancel 回滚, 不提交。0 = 成功; 负数 = 失败码。
    int pluginStrokeEnd();
    /// 回滚会话 (revert 事务 + 重合成, 无残留像素)。0 = 成功; 负数 = 失败码。
    int pluginStrokeCancel();
    bool pluginStrokeIsOpen() const { return m_pluginStrokeOpen; }

    // QuickShape stroke replay and stash
    void setStrokeReplayClock(double pixelsPerSecond);
    void setStrokeReplaySeed(int seed);
    int currentStrokeSeed();
    bool lastFlushHadInk() const { return m_lastFlushHadInk; }
    bool stashOpenStrokePatch();
    bool restoreStashedStrokePatchOpen();
    void commitStashedStrokePatch();
    void revertOpenRestorePatch();
    void discardStashedStrokePatch();

    // ---- Krita brush engine (KisPaintOpPreset / KisBrushOp) ----
    // Registers the bundled Krita paintop factories (must be called once
    // before any preset is used). Implemented in register_paintops.cpp
    // inside the cross-compiled kritadefaultpaintops_static library so the
    // factory vtables match libkritaimage's view.
    static void registerPaintOps();
    // Scans a directory for .kpp presets and loads them lazily
    int loadBrushPresetsFromDir(const QString &dirPath);
    // Scans a directory for brush resource files (.gbr/.gih/.png/.svg) and
    // loads them into the shared KisLocalStrokeResources so preset
    // brush_definition lookups (bestMatch by filename) can resolve them.
    // Must be called before loadBrushPreset. Returns the count loaded.
    int loadBrushResources(const QString &dirPath);
    int loadPatternResources(const QString &dirPath);
    bool loadSingleBrushResource(const QString &baseName);
    void setBrushCacheBudgetMb(int budgetMb);
    void ensureBrushForPreset(const QString &kppPath);
    bool loadBrushPreset(int index);
    bool loadBrushPresetFile(const QString &path);
    bool currentTipResolved();
    // #116: 临时橡皮覆盖的活状态快照。begin 保存当前 preset 对象 (共享指针, 其 settings
    // 已含全部现场 setter 写入) 与引擎镜像变量; 覆盖期间引擎持有橡皮预设, 不会触碰该对象;
    // end 原样换回, 恢复的就是覆盖前正在作画的引擎状态, 与磁盘/v2 持久化时序无关。
    // 无可快照的预设时 begin 返回 false; 无快照时 end 返回 false (调用方退回旧恢复链)。
    bool beginPresetOverrideSnapshot();
    bool endPresetOverrideSnapshot();
    int brushPresetCount() const;
    QVector<double> brushPresetDefaults(int index);
    QString brushPresetName(int index) const;
    QString brushPresetPath(int index) const;
    QString brushPresetPaintOpId(int index);
    QString brushPresetCompositeOp(int index);
    QString currentBrushPaintOpId() const;
    QString brushPresetTipFilename(int index);
    QByteArray brushPresetThumbData(int index) const;
    void setBrushFlow(qreal v);
    void setBrushSmudgeRate(qreal v);
    void setBrushSmudgeLength(qreal v);
    void setBrushAirbrush(bool enabled, qreal rate);
    bool strokeAirbrushTick();
    void setBrushSpacing(qreal v);
    void setBrushAngle(qreal v);
    void setBrushScatter(qreal v);
    void setBrushFade(qreal v);
    void setBrushSoftness(qreal v);
    void setBrushRatio(qreal v);
    void setBrushSharpness(qreal v);
    void setBrushRotation(qreal v);
    bool setPigmentMixing(bool enabled);
    bool pigmentMixing() const { return m_pigmentMixing; }
    void setBrushCompositeOp(const QString &op);
    void setBrushMirror(bool flipX, bool flipY);
    // 大笔刷最小 dab 步长保护 (性能优先, 代价是笔触密度略低)。默认开, 用户可在设置里关闭。
    // 切换后立即对当前预设重新应用间距, 不必等下次选笔刷或改尺寸。
    void setMinDabStepEnabled(bool enabled);
    void setPresetIsEraser(bool eraser);
    bool scratchpadStart(int w, int h);
    bool scratchpadStrokeStart(qreal x, qreal y, qreal pressure, qreal tiltX = 0.0, qreal tiltY = 0.0, qreal rotation = 0.0);
    /// 取样预览的涂抹策略需要设备上挂着 interstroke data (真笔画由事务注入), 见实现处注释。
    void ensureScratchpadInterstrokeData();
    void detachScratchpadInterstrokeData();
    bool scratchpadStrokeMove(qreal x, qreal y, qreal pressure, qreal tiltX = 0.0, qreal tiltY = 0.0, qreal rotation = 0.0);
    void scratchpadStrokeEnd();
    void scratchpadClear();
    bool scratchpadRender(quint8 *buffer, int w, int h, int stride);
    void scratchpadEnd();
    bool renderBrushStrokePreview(int presetIndex, quint8 *buffer, int w, int h, int stride);
    bool hasPendingStrokeSamples() const { return m_strokeSamples.size() > m_strokeCarryCount; }
    int currentBrushPreset() const { return m_brushPresetIndex; }

    // Rendering: fill the given RGBA buffer (w*h*4 bytes, stride w*4)
    // with the composited document. Returns true when the buffer was
    // (re)written; false reports a no-op (nothing changed since the last
    // render) so the caller can skip the display flip. forceFull forces a
    // full-frame write, used when a freshly allocated buffer is handed in.
    bool renderToBuffer(quint8 *buffer, int w, int h, bool forceFull = false);

    // 512 显示瓦片网格的帧准备: 等异步合并落定 + 逐块合成脏区, 然后把本帧脏区
    // **快照**进 outRects (文档坐标, 最多 cap 块) 并清空引擎侧脏区, 返回块数。
    // 投影留在 m_tileFrameProjection 里, 供随后的 renderTileToBuffer 逐瓦片读取 ——
    // 一帧内每个瓦片看到的是同一份脏区快照, 不会因为第一个瓦片清了脏区而丢掉后面的。
    // 返回 0 表示这一帧没有新像素 (调用方按"无操作"处理)。
    int beginTileFrame(QRect *outRects, int cap);

    // 把文档坐标 [docX, docY] 起、尺寸 bufW x bufH 的一块像素写进**瓦片局部**缓冲
    // (原点 0,0 = 瓦片左上角, 行步长 bufW * 4)。dirtyRects/dirtyCount 给出本帧脏区
    // (文档坐标): 只写它们与瓦片矩形的交集; dirtyCount <= 0 表示整块瓦片都要写
    // (新分配或从后备池取出、内容已失效的瓦片)。
    // 与 renderToBuffer 的 1:1 路径同源 (readLiquifyDisplayRegion + PixelAlpha),
    // 区别只在目标缓冲是瓦片而非整幅画布。outWritten 回传实际写过的并集 (瓦片局部坐标)。
    bool renderTileToBuffer(quint8 *buffer, int bufW, int bufH, int docX, int docY,
                            const QRect *dirtyRects, int dirtyCount, QRect *outWritten);

    // Sample the composited color at document-space coordinates;
    // returns "#rrggbb" or empty if outside the document.
    QString pickColorAt(int x, int y, bool currentLayerOnly = false);

    // Export functions
    QImage renderMergedQImage();
    bool savePng(const QString &path);
    bool exportJpg(const QString &path, int quality = 90);
    bool exportPsd(const QString &path);
    // 兼容 KRA 语义的图层树元数据 (定义于 ReverieCoreLayerIO.cpp)
    void writeLayersXml(QString *out);
    static bool loadLayersXmlTree(const QByteArray &xmlData, KisImageSP image, KoStore *store, bool *bgVisible, bool *outHealed = nullptr);
    bool saveRevp(const QString &path, const QString &extraMetaJson = QString(),                  const QByteArray &recordingBlob = QByteArray());
    bool saveRevpAsync(const QString &path, const QString &extraMetaJson = QString(),                       const QByteArray &recordingBlob = QByteArray());
    // With a snapshot completion callback, publish directly to the transport instead
    // of replacing the user's save status or adding a transient file to the reuse cache.
    bool saveRevpAsyncImpl(const QString &path, const QString &extraMetaJson,
                           const QByteArray &recordingBlob, std::function<void(bool)> snapshotDone);
    QString lastSaveErrorJson() const;

    enum RevpStat {
        StatTotal = 0,   // 整个 saveRevp 的墙钟 (ms)
        StatSnapshot,    // 引擎线程: 快照总耗时 (ms)
        StatEncode,      // 工作线程: 编码总耗时 (ms)
        StatWrite,       // 写盘: zip 写入总耗时 (ms)
        StatPngCount,    // PNG 条目数
        StatPngBytes,    // PNG 字节总量
        StatFileBytes,   // 最终 .revp 体积
        StatAsync,       // 1 = 异步保存
        StatComposite,   // 合成/预览转换 (ms)
        StatLayerClone,  // 图层 COW 克隆 + 关键帧 writeToDevice (ms)
        StatSelMask,     // 选区掩码读取 (ms)
        StatConvert,     // readBytes + 色彩转换 (ms)
        StatPngDeflate,  // QImage→PNG (ms)
        StatZipWrite,    // zip 写入，含资产/录制 (ms)
        StatClose,       // zip finalize + fsync + rename (ms)
        StatReusedEntries, // 复用条目数
        StatReusedBytes,   // 复用字节数
        RevpStatCount
    };

    /** 上一次 .revp 保存的阶段耗时(ms)与产物体积, 供 UI 侧性能标尺显示。
     *  out 至少 RevpStatCount 个 qint64。 */
    void revpSaveStats(qint64 *out);
    bool loadRevp(const QString &path);
    bool isLastLoadHealed() const { return m_lastLoadHealed; }
    static bool loadKraTree(const QByteArray &maindocBytes, KisImageSP image, KoStore *store, const QString &docName, bool *bgVisible);
    bool loadPsd(const QString &path);
    bool saveKra(const QString &path);

    // 作者档案配置 (Krita / Dublin Core 兼容)
    struct AuthorProfile {
        bool enabled = false;
        QString name;
        QString nickname;
        QString organization;
        QString email;
        QString website;
        QString copyright;

        bool isEmpty() const {
            return name.trimmed().isEmpty() &&
                   nickname.trimmed().isEmpty() &&
                   organization.trimmed().isEmpty() &&
                   email.trimmed().isEmpty() &&
                   website.trimmed().isEmpty() &&
                   copyright.trimmed().isEmpty();
        }
    };
    void setAuthorProfile(const QString &jsonStr);
    const AuthorProfile &authorProfile() const { return m_authorProfile; }

    // Render a single layer's content into an RGBA buffer (w*h*4 bytes,
    // row stride dstStride) as a thumbnail: transparent background, keep
    // aspect ratio, centered. Returns true on success.
    bool renderLayerThumb(int index, int w, int h, void *dstPixels, int dstStride);

    // Render a single layer's content in canvas document coordinates (0, 0, docW, docH)
    // scaled to (w, h). Perfect 1:1 spatial alignment with the canvas.
    bool renderLayerCanvas(int index, int w, int h, void *dstPixels, int dstStride);

    // Render the merged document content into an RGBA buffer (w*h*4 bytes,
    // row stride dstStride) scaled to (w, h). High-performance in-memory snapshot for timelapse frames.
    bool renderDocumentThumb(int w, int h, void *dstPixels, int dstStride);

    // Load a PNG into a new document (single background layer).
    bool loadPng(const QString &path);
    int docWidth() const;
    int docHeight() const;

    // Called when a stroke modified content so the UI can repaint
    void setDirtyCallback(void (*cb)(void *ctx), void *ctx) {
        m_dirtyCb = cb;
        m_dirtyCtx = ctx;
    }

    // ================= Collaborative Painting (P2P 茶绘) =================
    bool collabStartSession(const QString &roomCode,
                            const QString &selfPeerId,
                            const QString &selfName,
                            const QString &hostPeerId,
                            const QString &iceServersJson,
                            const QString &cacheDir);
    void collabStopSession();
    bool collabIsActive() const { return m_collabActive; }
    bool collabCanEditCurrentLayer() const;
    bool collabCanEditLayer(int index) const;
    bool collabIsHost() const;
    bool collabCanEditBackground() const;
    bool collabCanModifyLayerProps(int index) const;
    bool collabCanManageLayerOwnership(int index) const;
    bool collabCanDeleteLayer(int index) const;
    bool collabCanInsertIntoGroup(int groupIndex) const;
    bool collabCanCopySubtree(int index) const;
    bool collabIsNodeTypeSupported(int nodeType) const;
    void collabOnPeerJoined(const QString &peerId, const QString &name, bool isHostPeer);
    void collabOnPeerLeft(const QString &peerId);
    void collabOnHostChanged(const QString &newHostPeerId);
    void collabOnRemoteSignal(const QString &fromPeerId, const QString &payloadJson);
    void collabSyncOnReconnect(const QString &hostPeerId, const QString &iceServersJson, const QString &peersJson);
    void collabRetryPeer(const QString &peerId);
    bool collabApplyModeration(bool voting, const QString &removedPeerIds);
    bool collabPruneNonOwnLayersForExit(const QString &selfPeerId, bool strict = false);
    void setProjectCollabMeta(bool isCollab, const QString &roomCode);
    bool isCollabProject() const { return m_isCollabProject; }
    QString collabProjectRoomCode() const { return m_collabRoomCode; }
    bool collabDrainInbound();
    QString collabPollEventsJson();
    QString collabPollCursorsJson();
    QString collabNetStatusJson();
    QString collabLayersMetaJson() const;
    void collabSendLocalCursor(float docX, float docY, bool isDrawing);
    bool collabUndo();
    bool collabRedo();
    bool collabCanUndo() const;
    bool collabCanRedo() const;
    int collabUndoCount() const;
    int collabRedoCount() const;
    // 仅供合成管线内部调用: 叠加远端进行中的笔触预览
    bool hasRemotePreviewForLayer(const QString &layerUuid) const;
    void compositeRemotePreviewsForLayer(const QString &layerUuid, KisPaintDeviceSP scratch,
                                         const QRect &r, const QBitArray &alphaLockFlags);
    bool hasActiveRemoteStrokeBelow(int stopIdx) const;

    // 本地模拟/单机双笔并发自测接口 (测试验证多路 StrokeSession 与隔离撤销)
    bool collabTestSimulateRemoteStroke(const QString &peerId, const QString &layerUuid,
                                        quint32 colorArgb, qreal brushSize,
                                        const QVector<QPointF> &points, bool commit);

    enum CollabLayerOpKind {
        CollabLayerAddPaint = 1,
        CollabLayerAddGroup = 2,
        CollabLayerRemove = 3,
        CollabLayerRename = 4,
        CollabLayerVisible = 5,
        CollabLayerLocked = 6,
        CollabLayerAlphaLocked = 7,
        CollabLayerOpacity = 8,
        CollabLayerBlend = 9,
        CollabLayerOwnerPerm = 10,
        CollabLayerClear = 12,
        CollabLayerAddFill = 13,
        CollabLayerClipped = 14,
        CollabLayerAlphaInherited = 15,
        CollabLayerColorLabel = 16,
        CollabLayerGroupPassThrough = 17,
        CollabLayerBgColor = 18,
        CollabLayerMoveRelative = 19,
        CollabLayerAddMask = 20,
        CollabLayerRemoveMask = 21,
    };
    void collabEmitLayerOp(int opKind, int index, const QString &extraStr = QString(),
                           double extraVal = 0.0, int extraInt = 0);
    void collabEmitLayerPixelsInitial(int index);
    void collabEmitLayerTreeAdded(int rootIndex);
    void collabEmitLayerMoved(const QVector<KisNode *> &movedNodes);

private:
    // Native layer actions can nest inside a user macro (group selection, batch delete).
    void collabBeginLayerEdit(bool macroOnly);
    void collabEndLayerEdit();
    class CollabLayerEdit {
    public:
        explicit CollabLayerEdit(ReverieCore &core) : m_core(core) {
            if (m_core.m_collabActive) m_core.collabBeginLayerEdit(false);
        }
        ~CollabLayerEdit() { if (m_core.m_collabActive) m_core.collabEndLayerEdit(); }
        CollabLayerEdit(const CollabLayerEdit &) = delete;
        CollabLayerEdit &operator=(const CollabLayerEdit &) = delete;
    private:
        ReverieCore &m_core;
    };
    void collabEmitNodeAdded(int index);
    void collabAdjustProtectedInsertPosition(KisImageSP image, KisNodeSP &parent, KisNodeSP &above) const;
    void collabSyncAddedLayerPlacement(int idx, int addOpKind, const QString &layerName, int extraInt = 0);
    // 丢掉撤销栈的重做区, 让"引擎的历史状态"和"Kotlin 看到的重做可用性"一起失效。
    //
    // 任何**暂定事务**(变换/液化的预览、笔刷暂存回滚、被取消的笔画)在创建时都会让
    // KisTiledDataManager::getMemento() 清掉 KisMementoManager::m_cancelledRevisions
    // (重做信息没了), 但 KUndo2QStack 的重做区还留着命令; 而 revert() 又会把一条
    // "不进撤销栈"的本地 revision 塞进 cancelled 列表, 它随 ~KisTransactionData 被
    // purgeHistory() 跳过(只查 m_revisions)后变成悬垂 KisMemento*。
    // 之后点重做时 KisMementoManager::rollforward() 会拿这条错位 revision 当重做目标:
    // 瓦片被滚进文档(用户看到的"莫名其妙出现笔仙"), 并对已释放的 KisMemento 做
    // refcount, 在 commit() 的 m_currentMemento=0 处 delete[] 垃圾指针 -> SIGABRT。
    // 所以: 开暂定事务之前必须先调用这里, 让两边一起失效。
    // 详见 docs/incidents/INCIDENT-1.6.4-HISTORY-REDO-CRASH.md
    void invalidateRedoState(const char *reason);
    // 宏事务打开期间 KUndo2QStack::purgeRedoState() 是 no-op, 这里补一次延后的清理。
    void flushPendingRedoPurge();
    // Drop an in-progress stroke and a leftover undo macro before replaying
    // history. A macro holds KisImage::barrierLock; waiting for the scheduler
    // while that lock is held never returns.
    void prepareHistoryReplay();
    // Replay one undo or redo step with the image barrier held, so the async
    // merger cannot touch tile mementos until the stack call returns.
    void replayHistoryCommand(bool redoOp);
    void syncLayersFromImage();
    KisPaintDeviceSP currentPaintDevice();
    KisPaintDeviceSP layerPaintDeviceFor(const LayerEntry &e) const;
    void collectTransformTargets(const QVector<int> &layers,
                                 QVector<KisPaintDeviceSP> &outDevices,
                                 QVector<int> &outLayerIndices, bool includeVectors = false) const;
    bool prepareVectorTransforms(const QVector<int> &indices, const QTransform &matrix, bool copyOnly,
                                 QVector<KUndo2Command *> &children);
    bool clearVectorRegion(const QVector<QPoint> &points);
    bool isLayerEditable(int index) const;   // background/locked check
    // Force a full synchronous recomposite of the root projection. Krita's
    // projection updates are driven by dirty-region propagation, which does
    // not cover node-structure changes (add/remove layer, visibility, blend
    // mode): after those the root projection device is rebuilt empty and
    // convertToQImage returns transparent black. Krita itself uses the
    // refresh-walker + async-merger pair for exactly this case.
    // Returns true when a flush painted ink in this call.
    bool appendStrokeSample(const QPointF &imgPos, qreal pressure,
                            qreal tiltX = 0.0, qreal tiltY = 0.0, qreal rotation = 0.0,
                            qreal timeSeconds = -1.0, bool allowTimeFlush = true, bool terminal = false);
    void endStrokeBatch(bool keepStrokeState = false);
    // ---- 插件 dab 会话内部实现 (定义见 ReverieCoreStroke.cpp) ----
    // 准入校验: begin、**每一次** dab 与 **end** 都重跑一遍, 不信上层快照 (目标层设备
    // 身份复核必须在同一个引擎 op 内做)。返回 0 或 PluginStrokeResult 失败码。
    int pluginStrokeValidate();
    // 惰性建立 painter / paintop / 撤销事务 (第一个 dab 触发; 零 dab 会话零分配零撤销步)。
    int pluginStrokeEnsureSession();
    // 释放会话持有的 painter / paintop / distance / 随机源 / 目标设备强引用 (不动事务)。
    void pluginStrokeReleaseSession();
    // 描边图层的外扩：strokeSize + 4。非描边图层为 0。
    int strokeLayerMargin() const;
    // experimentbrush 抬笔补最后一段扇形。必须在 endStrokeBatch 之前调用。
    void flushExperimentTail();

    struct StrokeSample {
        QPointF imgPos;
        qreal pressure = 1.0;
        qreal tiltX = 0.0;
        qreal tiltY = 0.0;
        qreal rotation = 0.0;
        qreal time = 0.0;
        qreal speed = 0.0; // 新增：当前样本点平滑速度 (px/ms)
    };



    KisImageSP m_document;
    QVector<LayerEntry> m_layers;   // bottom -> top, tree traversal order
    QHash<QString, int> m_uuidToLayerIndex;
    QString m_referenceLayerUuid;
    // m_layers 里存的是裸 KisNode*; 这份强引用保证"已被移出图层树、但 m_layers 还没重建"
    // 的节点在快照线程读取期间仍然活着 (线上 3bfafaf734: 主线程快照读 node->opacity()
    // 撞上核心线程删层 -> UAF)。syncLayersFromImage 重建 m_layers 时同步刷新。
    QVector<KisNodeSP> m_layerMirrorRefs;
    // 保护 m_layers / m_layerMirrorRefs 的重建与快照读取 (快照在主线程, 重建在核心线程)
    mutable std::mutex m_layerMirrorMutex;
    // During an offscreen comp render, snapshots keep reading the original properties.
    QVector<SoloBackup> m_layerCompMirror;
    bool writePng(QImage img, const QString &path) const;
    // Layer thumbnail cache: keyed by node (survives index shifts from
    // add/remove/move). gen is bumped by markDirty (doc-wide ops) or
    // bumpLayerThumbGen (strokes); renderLayerThumb re-blits the cached
    // thumb while gen/bounds/size are unchanged instead of re-converting
    // the whole layer to QImage on every panel refresh.
    struct ThumbCache {
        quint64 gen = 0;
        QImage img;
        quint64 imgGen = 0;
        QRect bounds;
    };
    QHash<KisNode *, ThumbCache> m_thumbCache;
    // 帧缩略图 (时间轴专用): 每次 renderKeyframeThumb 都可能换一块目标帧,
    // 因此缓存键含帧号, 且用代际号整体失效 (笔画/关键帧变更时自增),
    // 避免逐帧比较内容变化。
    struct KeyframeThumbCache {
        quint64 gen = 0;
        QImage img;
    };
    QHash<quint64, KeyframeThumbCache> m_keyframeThumbCache;
    quint64 m_keyframeThumbGen = 1;
    // 精准失效集合: 与全局代际互补 (见 dirtyKeyframeThumb 注释)
    QSet<quint64> m_dirtyKeyframeThumbs;
    // 播放期洋葱皮抑制 (见 setOnionSkinSuppressed)。prev 的 key 用图层
    // 指针: 播放期间结构不变指针稳定; 换文档后旧指针自然不再匹配任何
    // 当前层, 恢复 no-op, 残留条目在下次 suppress(true) 时清掉。
    bool m_onionSkinSuppressed = false;
    QHash<KisPaintLayer *, bool> m_onionSuppressedPrev;
    // 洋葱皮全局开关的生效值 (configureOnionSkin 写入), applyOnionSkinGate
    // 据此 + 当前层索引算每层的目标状态; 换层/结构重排时重放渲染门。
    bool m_onionSkinActive = false;
    // 每轨道洋葱皮模式覆盖: 1=常开(Pinned ON), -1=常关(Pinned OFF), 缺省/0=自动跟随当前层
    QHash<KisPaintLayer *, int> m_onionSkinLayerOverrides;

    // 导入资源 (音频/视频等二进制), 保存 .revp 时写入 assets/ 条目
    QMap<QString, QByteArray> m_revAssets;
    // 关键帧色标与标签: (图层, 帧号) -> 标签值
    QHash<quint64, int> m_keyframeTags;
    // 引擎级动画帧剪贴板: 独立像素设备快照与对应色标 (脱离源帧/源轨道生命周期)
    KisPaintDeviceSP m_keyframeClipboard;
    int m_keyframeClipboardTag = 0;
    // 轨道末帧保持时长 (Hold Duration): 图层索引 -> 持续帧数 (默认 1)
    QHash<int, int> m_lastFrameHold;
    int m_currentLayer = 0;
    KisSelectionSP m_selection;     // optional active selection
    SelMode m_selectionMode = SelReplace;
    QVector<StoredSelection> m_storedSelections; // 已存储的选区列表
    // ---- Solo mode state (render-filter only, never mutates layers) ----
    // The soloed node and its keep set are tracked by node pointer, so layer
    // add/remove/move (which rebuild m_layers) can never invalidate them
    KisNode *m_soloedNode = nullptr;
    QVector<KisNode *> m_soloKeepNodes;
    bool m_soloRawMode = false;      // solo raw mode (pure color) on/off
    KisPaintDeviceSP m_soloProjection;
    bool m_soloProjectionValid = false;
    const KisImage *m_soloProjectionDoc = nullptr;
    QSize m_soloProjectionSize;
    void invalidateSoloProjection() {
        m_soloProjection = nullptr;
        m_soloProjectionValid = false;
        m_soloProjectionDoc = nullptr;
        m_soloProjectionSize = QSize();
    }
    int soloedIndex() const;         // current index of m_soloedNode, -1 if gone
    void computeSoloKeep();          // rebuild m_soloKeepNodes from m_layers

    KisTransaction *m_previewTransaction = nullptr;
    KisPaintDeviceSP m_previewTempDevice;
    bool m_isClipboardTransform = false;
    int m_clipboardTransformLayer = -1;
    bool commitClipboardTransformDevice(KisPaintDeviceSP transformed);
    KisPaintDeviceSP m_canvasClipboard;
    // Multi-layer preview: one transaction per targeted device so a
    // cancel/commit reverts every hidden layer (Kotlin passes the multi-
    // selected set to startTransformPreview). m_previewTransaction stays for
    // the single-layer path.
    QVector<KisTransaction *> m_previewTransactions;
    QVector<KisPaintDeviceSP> m_previewDevices;
    PuppetWarpEngine *m_puppetEngine = nullptr;

    // Brush state
    qreal m_brushSize = 20.0;
    qreal m_shapeStrokeWidth = 4.0;   // shape tools independent stroke width
    bool m_shapeFilled = false;       // shape tools fill with the brush color
    int m_liquifyBatchRemaining = 0;
    LiquifyInverseField m_liquifyInverseField;
    qreal m_liquifyBrushSize = 60.0;   // liquify independent brush size
    // Multi-layer liquify session state. Each target layer keeps its own
    // pristine source copy + grid worker (same displacement ops applied to
    // every worker: they are content-independent); all targets flush as one
    // throttled writeback and one composite undo command.
    struct LiquifyTarget {
        bool written = false; // Empty input must preserve the redo stack.
        KisPaintDeviceSP device;
        KisPaintDeviceSP src;
        KisPaintDeviceSP dst;
        KisPaintDeviceSP maskedDst;
        class KisLiquifyTransformWorker *worker = nullptr;
        KisTransaction *txn = nullptr;
        QRect bounds;
        // 该目标图层当前是否可见(手势开始时冻结)。预览只允许拿**可见**图层的像素当源纹理 ——
        // 多选里夹着隐藏图层时, 若仍按"第 0 个目标"取源, 隐藏图层的像素会被当成预览叠加到
        // 屏幕最上层: 真机表现就是"不可见图层被预览出来 + 屏幕频繁闪烁"(见 m_liquifyPreviewTarget)。
        // 提交路径不受影响: 写隐藏图层的像素本来就看不见, 与 Krita 的单层行为一致。
        bool visible = true;
        // Owning paint layer (null for masks/projections): supplies the
        // alpha-lock channel flags for the writeback
        class KisPaintLayer *layer = nullptr;
        int layerIndex = -1;
        KisPaintDeviceSP collabBefore;
    };
    QVector<LiquifyTarget> m_liquifyTargets;
    bool m_liquifyTxnActive = false;   // a bracketed drag session is open
    bool m_liquifyProfessional = false; // Legacy recordings retain their original geometry.
    qreal m_liquifyHardness = .5;
    bool m_liquifyGraphProjection = false; // Masks/clipping need the Krita node graph.
    bool m_liquifyFullGraphRefresh = false;
    bool m_liquifyProjectionClean = false;
    bool m_liquifyHadPreDirty = false;
    int m_liquifyUnderlayStop = 0;
    KisPaintDeviceSP m_liquifyStaticUnderlay;
    QSet<quint64> m_liquifyUnderlayTiles;
    // 本次手势的预览源目标(m_liquifyTargets 下标): 第一个**可见**的目标图层;
    // -1 = 全部目标都不可见 ⇒ 不生成任何预览(源裁剪元信息上报 0, 覆盖层据此清空)。
    // 只在 liquifyBegin 里算一次: 手势期间可见性不会变(层面板在手势中不可用)。
    int m_liquifyPreviewTarget = -1;
    // The grid worker runs over a LOCAL rect (brush neighbourhood):
    // run() copies the whole bounds complement, so a full-canvas worker
    // cost a full-canvas copy per dab. Rebased when the brush wanders out.
    QRect m_liquifyWorkerBounds;
    // 当前 worker 的网格精度 (2 的幂: 4/8/16/32)。只用于诊断上报"单元数", 不影响行为。
    int m_liquifyPrecision = 16;
    // Phase 2A-2 预览态: 手势期间"只更新网格 + 生成低分辨率预览", 不 run()/不写图层/不触投影。
    bool m_liquifyPreview = false;
    int m_liquifyPreviewW = 0;
    int m_liquifyPreviewH = 0;
    qint64 m_liquifyPreviewSeq = 0;      // 只增不减: 归零会让调用方误判"没有新数据"
    QVector<quint8> m_liquifyPreviewSrc; // bounds 区域的原始像素(文档色彩空间, 8bit)
    QVector<quint8> m_liquifyPreviewOut; // 预览像素(RGBA8888)
    // Phase 2B 主机侧绘制: 同一份 bounds 裁剪的 RGBA 副本(交给 GPU 当源纹理), 只在 rebase 时重建
    QVector<quint8> m_liquifyPreviewSrcRgba;
    QVector<quint8> m_liquifyPreviewUnderlay;
    int m_liquifyPreviewHostDrawMode = -1; // -1 property / 0 CPU overlay / 1 host / 2 document projection
    // 预览基座(见 setLiquifyPreviewBaseRect): 这块区域里画布不合成目标图层, 由预览提供它。
    // 空 = 不做排除(手势结束 / 取消 / 无可见预览目标时)。
    QRect m_liquifyPreviewBaseRect;
    // 已经写进显示缓冲的部分; 单调增长时只有新增的边带需要重新合成。
    QRect m_liquifyPreviewBaseBuilt;
    // "不含目标图层"的合成结果(只在基座矩形内有效; 跨手势复用, 免得每段手势重建大设备)。
    KisPaintDeviceSP m_liquifyPreviewBaseDev;
    // 预览目标图层在 m_layers 里的下标(-1 = 解析不到 ⇒ 不排除, 退回改动前的行为)。
    int m_liquifyPreviewBaseLayer = -1;
    qint64 m_liquifyLastApplyMs = 0;
    // Union of dab influence rects not yet written back to the layer
    QRect m_liquifyPendingDelta;
    // 与 m_liquifyPendingDelta 共同构成待写回区域。
    // 相邻瓦片可以合并计算，全部完成后再更新投影。
    QVector<QRect> m_liquifyMatQueue;
    // Phase 7: 队列去重键(=(y<<32)|x)。同一行带重复入队会让队列随帧数线性膨胀,
    // 收口时一次性消费就是几百 ms 的尖峰(test17: rebase 峰值 975ms)。
    QSet<quint64> m_liquifyMatKeys;
    // Phase 5 · C3-2: 本次手势是否走"GPU 场一次性落盘"(拖动期不收 dab)。由 Kotlin 侧在
    // liquifyFieldSource 成功后置位; liquifyEnd / liquifyCancel 复位。纯状态, 不改任何几何。
    bool m_liquifyFieldMode = false;
    // Phase 3 · Commit 2: 尚未落盘的补点参数(每 6 个 float: fx, fy, tx, ty, strength, mode)。
    // rebase 时若决定"不物化", 就用它把位移**重放**到新窗口的网格上, 从而把 run() 推迟到抬笔。
    QVector<float> m_liquifyPendingDabs;
    // Adaptive writeback pacing (grows when a single apply overruns)
    qint64 m_liquifyApplyIntervalMs = 8;
    QColor m_brushColor = Qt::black;
    QColor m_brushSecondaryColor = Qt::white;
    qreal m_brushOpacity = 1.0;
    qreal m_brushFlow = 1.0;
    qreal m_brushSpacing = 0.1;
    qreal m_brushAngle = 0.0;
    qreal m_brushRotation = 0.0;
    ToolMode m_toolMode = ToolBrush;
    bool m_isLoadingPreset = false;

    // Krita brush engine state
    KisPaintOpPresetSP m_brushPreset;
    KisResourcesInterfaceSP m_brushResources;
    QSharedPointer<ReverieBrushResourcePool> m_brushPool;
    qint64 m_brushCacheBudgetBytes = 48LL * 1024 * 1024;
    QString m_brushDir;
    QString m_patternDir;
    QVector<QPair<QString, QString>> m_presets;  // name -> path
    int m_brushPresetIndex = -1;
    QString m_currentPresetPath;
    int m_presetIsEraserOverride = -1; // -1 unknown (use name heuristic), 0 false, 1 true
    // 预设只读元数据缓存: 一次 .kpp 解析同时提取 defaults/paintOpId/tipFilename。
    // 选择预设时 Kotlin 会在 after{} (主线程) 连查这三个值, 每次都完整解析
    // .kpp (读文件 + PNG zTXt 解压 + XML loadFromDevice) 是"换笔卡顿"主因。
    // 校验 mtime+size: 用户自定义预设保存时写入 .kpp,
    // 文件一变即自动失效重解析。互斥锁保护 (主线程查询/渲染线程切换并发)。
    struct CachedPresetInfo {
        bool valid = false;
        qint64 mtimeMs = 0;
        qint64 fileSize = 0;
        QVector<double> defaults;
        QString paintOpId;
        QString tipFilename;
        QString compositeOp;
    };
    QMutex m_presetInfoMutex;
    QHash<int, CachedPresetInfo> m_presetInfoCache;
    ReverieBrushResourcePool *ensureBrushPool();
    void pinActivePresetResources();
    // 解析并缓存预设只读元数据; 失败返回 false (out 不保证有效)
    bool ensurePresetInfo(int index, CachedPresetInfo &out);
    KisPaintOpPresetSP loadPresetObjectFromPath(const QString &path, const QString &name);
    bool loadBrushPresetCommon(const QString &path, const QString &name, int index);
    // #116 临时橡皮覆盖的活状态快照 (引擎串行线程上 begin/end 配对使用)
    KisPaintOpPresetSP m_overrideSnapshotPreset;
    int m_overrideSnapshotIndex = -1;
    qreal m_overrideSnapshotSize = 0.0;
    qreal m_overrideSnapshotOpacity = 0.0;
    qreal m_overrideSnapshotFlow = 0.0;
    qreal m_overrideSnapshotSpacing = 0.0;
    qreal m_overrideSnapshotAngle = 0.0;
    qreal m_overrideSnapshotRotation = 0.0;
    qreal m_overrideSnapshotSmudgeRate = 0.0;
    qreal m_overrideSnapshotSmudgeLength = 0.0;
    bool m_overrideSnapshotAirbrush = false;
    int m_overrideSnapshotEraserFlag = -1;
    ToolMode m_overrideSnapshotToolMode = ToolBrush;
    QString m_overrideSnapshotCompositeOp;
    QString m_overrideSnapshotPresetPath;
    // Size 压感曲线缓存（预设切换时失效；光标环每帧查询用）
    mutable QMutex m_sizeCurveMutex;
    const void *m_sizeCurveOwner = nullptr;   // settings 指针，变更即重解析
    QVector<QPointF> m_sizeCurveCache;        // 归一化控制点（空 = 无压感响应）
    bool m_sizeUseCurveCache = false;
    // In-progress stroke op + distance accumulator (lives across flushes)
    KisPaintOpSP m_strokeOp;
    KisDistanceInformation *m_strokeDistance = nullptr;
    KisRandomSourceSP m_randomSource;
    KisPerStrokeRandomSourceSP m_perStrokeRandomSource;
    QElapsedTimer m_strokeTimer;
    reverie::AirbrushTickGate m_airbrushGate;
    reverie::StrokeSpeedSmoother m_speedSmoother;
    double m_lastBatchEndSec = 0.0;
    double m_inputTimeShiftSec = 0.0;
    double m_replayPixelsPerSecond = 0.0;
    int m_replaySeed = -1;
    bool m_lastFlushHadInk = false;
    struct StrokeStashPatch {
        QRect bounds;
        QByteArray bytes;
        bool valid = false;
        bool wasIndirect = false;
    };
    StrokeStashPatch m_strokeStash;
    KisTransaction *m_openRestoreTransaction = nullptr;
    KisPaintDeviceSP m_openRestoreBeforeDev;
    ParallelStrokeJobsExecutor m_fakeExecutor;

    // Stroke batching
    QVector<StrokeSample> m_strokeSamples;
    // True once the finger moved beyond the start point; a single-sample
    // flush is only a dot when this is false (a genuine tap). Trailing
    // samples of a real stroke must never render as dots.
    bool m_strokeHadMove = false;
    // How many leading samples of m_strokeSamples were retained from the
    // previous flush (their segments are already painted). Segments before
    // this index must NOT be painted again: re-dabbing the retained joint
    // doubled the opacity there (darker bands for paint, over-erased bands
    // for the eraser) at every 8ms flush boundary.
    int m_strokeCarryCount = 0;
    // True when touchStrokeKickIdle already painted the stroke-start dot and
    // cleared the sample list: touchStrokeEnd must not re-append the start
    // point (it would dab the same spot a second time, doubling ink density).
    bool m_idleKickPainted = false;
    KisPainter *m_strokePainter = nullptr;
    KisMaskingBrushRenderer *m_maskingBrushRenderer = nullptr;
    KisMaskedFreehandStrokePainter *m_maskedStrokePainter = nullptr;
    KisFreehandStrokeInfo *m_strokeInfo = nullptr;
    KisFreehandStrokeInfo *m_maskInfo = nullptr;
    void *m_strokeDevice = nullptr;
    bool m_strokeBatchOpen = false;
    QPointF m_strokeStartImg;
    QRectF m_accumulatedStrokeBounds;
    qreal m_lastPressure = 1.0;
    qreal m_lastTiltX = 0.0;
    qreal m_lastTiltY = 0.0;
    qreal m_lastRotation = 0.0;
    bool m_strokeUsedQuickPath = false;
    bool m_strokeQuickPlanned = false;
    // s12-F1: 当前打开笔画的笔画号 (Kotlin setMirrorStrokeSeq 设置, 0 = 不接受任何镜像批)。
    int m_mirrorStrokeSeq = 0;
    // 实时镜像折线的逐分支游标 (固定数组, 运笔热路径不分配)。
    struct MirrorBranchCursor {
        bool hasLast = false;
        QPointF lastPos;
        qreal lastPressure = 1.0;
        qreal lastTiltX = 0.0;
        qreal lastTiltY = 0.0;
        qreal lastRotation = 0.0;
        qreal lastTime = 0.0;
        KisDistanceInformation distance;
        // s12: 每个镜像分支自己的 painter + paintop (仿 Krita KisFreehandStrokeInfo /
        // KisToolMultihand)。与主笔同一设备、同一 KisTransaction; 颜色/合成/选区每批从
        // m_strokePainter 同步。由 releaseMirrorBranchOps() 释放 (endStrokeBatch 调用)。
        KisPainter *painter = nullptr;
        KisPaintOpSP op;
    };
    MirrorBranchCursor m_mirrorCursor[8];
    // s12: 本笔已有镜像分支建过 paintop (实时出墨)。之后 paintMirrorPolyline 绝不再
    // 返回 false, 否则 Kotlin 会在抬笔重放, 已实时画过的镜像墨被画第二遍。
    bool m_mirrorLiveStarted = false;
    bool m_mirrorDropLogged = false;
    void releaseMirrorBranchOps();
    KisPaintOpSP createStrokePaintOp(KisPainter *painter, KisImageSP image, int layerIndex, bool *fellBack,
                                     ParallelStrokeJobsExecutor *executor = nullptr);

    // ---- 插件 dab 级笔迹会话状态 (与用户笔迹的 m_stroke* 完全隔离, 互不干扰) ----
    // painter / paintop / distance / 随机源都只属于本会话: 复用会让任何一条用户笔画
    // 路径 (airbrush tick / 镜像批 / stash) 有机会拆掉插件会话正在用的对象。
    // job 队列也独占: m_pluginExecutor 只由本会话投递 / 排空 / 清空。m_fakeExecutor 是
    // 用户笔迹 / 试画板 (scratchpadStroke*) / drawShape / drawPolygon 共用的, 那些路径的
    // flushPendingJobs 与 clearPendingJobs 不能碰到插件的待处理 dab, 反之亦然
    // (KisBrushOp 构造时就捕获 painter 的 runnable 接口, 建 op 之前必须挂对队列)。
    ParallelStrokeJobsExecutor m_pluginExecutor;
    bool m_pluginStrokeOpen = false;
    // painter / paintop / 事务是否已经建好 (零 dab 会话保持 false, end/cancel 时直接关闭)
    bool m_pluginSessionReady = false;
    // 事务推迟到第一个 dab 才建 (空会话不留空撤销步)
    bool m_pluginTxnPending = false;
    KisPainter *m_pluginPainter = nullptr;
    KisPaintOpSP m_pluginOp;
    KisDistanceInformation *m_pluginDistance = nullptr;
    KisRandomSourceSP m_pluginRandomSource;
    KisPerStrokeRandomSourceSP m_pluginPerStrokeRandomSource;
    KisTransaction *m_pluginTxn = nullptr;
    // begin 时锁定的目标设备: 强引用防中途删层 UAF, 裸指针用于每次 dab 复核目标是否被换
    KisPaintDeviceSP m_pluginTarget;
    void *m_pluginTargetRaw = nullptr;
    bool m_pluginIsPathEngine = false;
    QElapsedTimer m_pluginTimer;
    bool m_pluginHasLast = false;
    QPointF m_pluginLastPos;
    qreal m_pluginLastPressure = 1.0;
    qreal m_pluginLastTiltX = 0.0;
    qreal m_pluginLastTiltY = 0.0;
    qreal m_pluginLastRotation = 0.0;
    qreal m_pluginLastTimeSec = 0.0;
    QRectF m_pluginBounds;
    int m_pluginDabCount = 0;
    // Rendering: the last composited dirty region, used to copy only the
    // changed rows into the Android bitmap (m_bitmapInited gates the first
    // full copy).
    QRect m_lastDirty;
    bool m_bitmapInited = false;
    // Region actually written by the most recent renderToBuffer call, in
    // RENDER-BUFFER coordinates (empty when the render was a no-op). The
    // Kotlin rotation copies this region into the other non-displayed
    // buffers so every buffer stays incremental without full re-renders.
    QRect m_lastWrittenRect;
    bool m_infiniteCanvas = false;

public:
    /** Region written by the last successful renderToBuffer (buffer coords). */
    QRect lastWrittenRect() const { return m_lastWrittenRect; }

    /** Dirty content exists but the projection recomposite is still running. */
    bool renderPendingDirty() const;

private:
    QColor m_backgroundColor = Qt::white;
    QColor m_backgroundColorDragStart = Qt::white;
    bool m_backgroundColorDragging = false;

    struct StrokeParamsSnapshot {
        int size = 0;
        quint32 color = 0;
        int position = 0;
        int opacity = 0;
    };
    QHash<KisNode *, StrokeParamsSnapshot> m_strokeParamsDragStarts;

    QColor m_strokeColor;
    bool m_pigmentMixing = false;
    bool m_strokePigmentMixing = false;
    qreal m_strokeOpacity = 1.0;
    // 间接绘制 (Wash 模式) 时挂到图层上的临时合成算子。KisPaintLayer::temporaryCompositeOp()
    // 是 protected 取不到, 而 compositeLayersRange 的直通快路径要知道它是不是 normal, 所以在
    // setTemporaryCompositeOp 的同一步镜像下来, 释放临时目标时清掉。只在 hasTemporaryTarget() 时读。
    QString m_indirectTempCompositeOp;
    bool m_drawing = false;
    bool m_lastLoadHealed = false;

    // ------------------------------------------------------------------
    // 笔触进行中的洋葱皮叠加 (onion skin during stroke)
    //
    // 为什么需要: renderToBuffer 在 m_drawing 期间走 compositeLayersRange,
    // 那是为了绕开 Krita 异步调度器而自研的快速合成路径, 只 blit 图层当前帧
    // 的 paintDevice —— **它不知道洋葱皮的存在**。结果是每次落笔, 笔迹经过
    // 的区域里洋葱皮会被"擦掉", 抬笔走回 Krita 完整投影才恢复, 表现为洋葱皮
    // 随笔画闪烁/缺一块。
    //
    // 为什么不能直接调 Krita 的投影: 那正是 m_drawing 要绕开的开销。
    // 折中做法是自己持有一份洋葱皮投影, 只在脏区内叠加:
    //   - 缓存按 (图层, currentTime, configSeqNo, channelHash) 失效, 与 Krita
    //     侧 KisOnionSkinCache 同构;
    //   - 落笔期间 currentTime 不变、configSeqNo 不变、channelHash 不变
    //     (笔画只改像素不改关键帧结构), 所以整个笔画期间只会合成一次;
    //   - 只在脏区 r 上 bitBlt, 代价与笔迹面积成正比而非文档面积。
    // ------------------------------------------------------------------
    QHash<int, KisPaintDeviceSP> m_strokeOnionCache;  // 图层索引 -> 洋葱皮投影
    int m_strokeOnionCacheTime = -1;                  // 缓存对应的 currentTime
    int m_strokeOnionCacheSeq = -1;                   // 缓存对应的 configSeqNo
    bool m_strokeOnionCacheDirty = true;              // 强制失效标记
    QHash<int, QRect> m_strokeOnionCacheExtent;       // 图层索引 -> 合成范围

    // 每个需要洋葱皮的图层复用的"邻帧叠影 + 本层内容"拼装设备。
    //
    // 为什么必须复用: compositeLayersRange 每次渲染**每个图层**都要拼一次,
    // 而它被调用的频率是渲染帧率 (笔画期间 ~8ms 一次)。原来每次 new 一个
    // KisPaintDevice 再 clear(), 光 tile manager 的构造/析构就够把 UI 线程
    // 拖出掉帧 —— 用户反馈的"绘制到洋葱皮区域就会卡"就是这里。
    // 复用后只剩 memcpy 级别的 clear + bitBlt。
    KisPaintDeviceSP m_strokeMergeScratch;
    KisPaintDeviceSP m_strokeOutScratch;
    // 原生 alpha8 蒙版临时笔迹合成 scratch (与蒙版设备同色彩空间, 避免跨空间转换)
    KisPaintDeviceSP m_maskTempScratch;

    // 复用暂存设备池 (组图层递归合成/剪切蒙版栈式复用, 零堆内存分配)
    QVector<KisPaintDeviceSP> m_scratchPool;
    int m_scratchPoolIndex{0};

    /** 取(必要时建)某图层在笔触叠加用的洋葱皮投影; 未开洋葱皮返回空 */
    KisPaintDeviceSP strokeOnionProjection(int layerIndex);

    /** 该图层洋葱皮投影的覆盖范围 (缓存命中时 O(1)); 无洋葱皮返回空矩形 */
    QRect strokeOnionExtent(int layerIndex);

    /** 复用的拼装设备; 保证 [r] 范围是干净的 */
    KisPaintDeviceSP strokeMergeScratch(const QRect &r);
    /** 同一台拼装设备, 不清 (调用方会用 COMPOSITE_COPY 整块覆盖) */
    KisPaintDeviceSP strokeMergeScratchDevice();
    KisPaintDeviceSP strokeOutScratch(const QRect &r);
    /** 组级透明蒙版设备解析 (分格裁剪): compositeLayersRange 的 applyGroupMask
     *  与 compositeSoloRange 共用; 含蒙版临时笔迹 (temporaryTarget) 的合成。 */
    KisPaintDeviceSP groupMaskDeviceFor(int maskIdx, const QRect &r);

    /** 分格组蒙版钳制矩形 (T2): 把分格组的 组合/调制/blit 工作矩形收窄到
     *  蒙版真实内容范围 (exactBounds); 各守卫不满足时原样返回 [r] (不钳)。 */
    QRect panelMaskClampRect(int maskEntryIdx, const QRect &r) const;
    /** entry 区间 [from, to) 内是否存在调整层 entry (不论可见性): 组 span 含
     *  调整层时调用方放弃蒙版钳制 (滤镜 margin 越界读组缓冲, 见实现注释)。 */
    bool spanHasAdjustment(int from, int to) const;

    /** 丢弃笔触洋葱皮缓存 (切帧 / 改配置 / 关键帧结构变化时调) */
    void invalidateStrokeOnionCache() {
        // 下层的洋葱皮也烤在静态底图里 (切帧 / 改配置后叠影变了)
        invalidateStaticUnderlay();
        m_strokeOnionCache.clear();
        m_strokeOnionCacheTime = -1;
        m_strokeOnionCacheSeq = -1;
        m_strokeOnionCacheDirty = true;
        m_strokeOnionCacheExtent.clear();
    }

    // Brush Studio isolated scratchpad
    KisPaintDeviceSP m_scratchpadDev;
    KisPainter *m_scratchpadPainter{nullptr};
    KisDistanceInformation *m_scratchpadDistInfo{nullptr};
    int m_scratchpadWidth{0};
    int m_scratchpadHeight{0};
    bool m_scratchpadStrokeActive{false};
    StrokeSample m_scratchpadLastSample;
    // C3: 试画板每笔状态 (与主画布同构: 时间/速度 KPI、随机源、蒙版链路、间接暂存)
    void scratchpadReleaseStroke();
    QElapsedTimer m_scratchpadStrokeT0;
    // 上一采样点的时刻 (秒, 相对 m_scratchpadStrokeT0):
    // 同一批 JNI 连调点间隔微秒级, 以此强制每点至少 4ms 步进消除速度尖峰
    qreal m_scratchpadLastSampleSec = 0.0;
    KisRandomSourceSP m_scratchpadRandom;
    KisPerStrokeRandomSourceSP m_scratchpadPerStrokeRandom;
    KisPaintDeviceSP m_scratchpadTempDev;
    QString m_scratchpadIndirectCompOp;
    KisMaskingBrushRenderer *m_scratchpadMaskRenderer{nullptr};
    KisMaskedFreehandStrokePainter *m_scratchpadMaskedPainter{nullptr};
    KisFreehandStrokeInfo *m_scratchpadMaskStrokeInfo{nullptr};
    KisFreehandStrokeInfo *m_scratchpadMaskInfo{nullptr};
    // C4: 试画板渲染性能 (VSync 合帧 + 脏区子矩形直写, 见 scratchpadRender):
    // 持久预览设备 (间接笔程实时合成, 免每帧全画布深拷贝) / 脏区读回缓冲 /
    // 自上一帧以来累积的落墨脏区 / 上一帧 tempDev 预览外接矩形 (防间接笔程残影) / 全量脏标记
    KisPaintDeviceSP m_scratchpadPreviewDev;
    QByteArray m_scratchpadReadBuf;
    QRect m_scratchpadDirtyRect;
    QRect m_scratchpadPrevTempRect;
    bool m_scratchpadFullDirty{true};
    // 试画板脏区累计: 并入 painter 精确脏区; 空或低报时用 fallbackRect 兜底 (同主画布策略)
    void scratchpadAccumulateDirty(const QVector<QRect> &exactDirty, const QRect &fallbackRect);

    // Smudge engine state (colorsmudge paintop)
    qreal m_smudgeRate = 0.5;   // color mixing rate -> ColorRateValue/MixValue
    qreal m_smudgeLength = 0.5; // smudge length -> SmudgeRateValue
    // Airbrush hold-still state (Krita PaintOpSettings/isAirbrushing + /rate)
    bool m_airbrushEnabled = false;
    qreal m_airbrushRate = 1.0; // dabs per second

    // Document size
    int m_docWidth = 0;
    int m_docHeight = 0;

    // Render cache: the size of the buffer the last render wrote into plus
    // the dirty region that still needs re-compositing. Krita's projection
    // recomputes only the tiles that changed; we re-run convertToQImage on
    // the dirty region only and copy the rest from the persistent display
    // buffer (m_renderBufW/H mismatch or forceFull triggers a full rewrite).
    int m_renderBufW = -1;
    int m_renderBufH = -1;
    QRect m_dirtyRect;
    // 有界离散脏区列表 (上限 8 块, 合并策略见 DirtyRectList.h), 与 m_dirtyRect 同步维护。
    // m_dirtyRect 仍是总包围盒 (既有调用方与查询沿用), m_dirtyRects 是逐块合成与
    // 逐块转换上屏的输入; 列表为空时回退到 m_dirtyRect 单块。
    QVector<QRect> m_dirtyRects;
    QByteArray m_subRegionBuffer;
    // beginTileFrame 留下的投影引用, 供同一帧的 renderTileToBuffer 复用。
    // KisPaintDeviceSP 只是 shared pointer 拷贝, 不持有额外像素。
    KisPaintDeviceSP m_tileFrameProjection;
    void markBlendChanged(int index);  // blend-only change: targeted thumb invalidation
    std::shared_ptr<VectorBrushStroke> m_vectorPreview;
    std::shared_ptr<VectorBrushStroke> takeVectorPreview(quint64 gestureId);
    KisPaintDeviceSP m_vectorTrimDisplay;
    KisPaintDeviceSP displayLayerDeviceFor(const LayerEntry &e) const;
    KisPaintLayer *attachVectorPreview();
    void flipVectorLayer(int index, bool horizontal);
    void flipCanvasCommon(bool horizontal); // flipCanvasHorizontal/Vertical shared body

    QRect m_lastAsyncUpdateRect;
    std::mutex m_asyncUpdateMutex;
    bool m_nativeProjectionValid = false;
    QMetaObject::Connection m_sigImageUpdatedConn;
    void setupDocumentConnections(KisImageSP image);

    void markDirty() {
        // 文档级改动 (滤镜/变换/撤销/图层操作) 说不清改了哪层, 静态底图无条件作废
        invalidateStaticUnderlay();
        markRegionDirty(QRect(0, 0, m_docWidth, m_docHeight));
        // A document-wide content change invalidates every layer thumbnail:
        // filters/transforms/undo-redo/layer ops cannot say which layer
        // changed, so conservatively mark all cached thumbs stale.
        for (auto it = m_thumbCache.begin(); it != m_thumbCache.end(); ++it) {
            ++it->gen;
        }
    }
    // 区域版文档标脏 (调用方知道改动范围时用, 如 paintPanelQuad 的格框 bbox):
    // 脏区 (总包围盒 + 离散列表 + 回调) 按 r 并入; 静态底图只作废与 r 相交的
    // 512 宏瓦片 (invalidateStaticUnderlayRect 不重置 m_staticUnderlayTop /
    // m_staticUnderlayDoc, 运笔底图上界校验不受影响; r 覆盖整幅时才整体作废)。
    // 缩略图不在此作废: 调用方知道具体被改动的节点, 用 bumpLayerThumbGen 定点
    // 刷新, 比全量 ++gen 便宜得多且不会把无关层的缩略图也标旧。
    void markDirty(const QRect &r) {
        markRegionDirty(r);
    }
    // 图层属性变动 (显隐/透明度/混合模式) 仅使投影与底图失效，不改动图层像素内容，不使缩略图失效
    void markProjectionDirty() {
        invalidateStaticUnderlay();
        markRegionDirty(QRect(0, 0, m_docWidth, m_docHeight));
    }
    // 运笔内部标脏: 本笔只改当前层 k, 而底图是 [0, b) 且 b <= k (见 strokeStaticUnderlayStop),
    // 底图不受影响, 只登记脏区。
    void markStrokeDirty(const QRect &r) {
        m_liquifyProjectionClean = false;
        m_dirtyRect = m_dirtyRect.isNull() ? r : m_dirtyRect.united(r);
        addDirtyRegion(r);
        if (m_dirtyCb) m_dirtyCb(m_dirtyCtx);
    }
    void markRegionDirty(const QRect &r) {
        // 非笔画直接标脏一律按区域作废底图, 杜绝切图层/切帧/动画更新残留旧像素
        invalidateStaticUnderlayRect(r);
        markStrokeDirty(r);
    }
    // 把 r 并入离散脏区列表 (先裁剪到画布, 空矩形忽略), 不更新 m_dirtyRect、不回调。
    void addDirtyRegion(const QRect &r);
    // 同时清空总包围盒与离散列表。不要再直接写 m_dirtyRect = QRect(),
    // 否则列表会残留上一帧的矩形, 被下一帧当成脏区重复合成。
    void clearDirtyRegions() {
        m_liquifyProjectionClean = false;
        m_liquifyHadPreDirty = false;
        m_dirtyRect = QRect();
        m_dirtyRects.clear();
    }
    // 整幅画布标脏 (缓冲重置 / 文档尺寸变化), 列表同步收敛成这一整块。
    void setDirtyFullFrame(const QRect &full) {
        m_liquifyProjectionClean = false;
        m_liquifyHadPreDirty = false;
        invalidateStaticUnderlay();
        m_dirtyRect = full;
        m_dirtyRects.clear();
        if (!full.isEmpty()) {
            m_dirtyRects.append(full);
        }
    }
    void setDirtyFullFrame() { setDirtyFullFrame(QRect(0, 0, m_docWidth, m_docHeight)); }
    // 逐块把脏区 (m_dirtyRects, 为空时为 m_dirtyRect) 重新合成到 out。
    void compositeDirtyRegions(KisPaintDeviceSP out);

    // ---- 运笔静态底图 ----
    // 运笔期间 [0, b) 那摞下层不变 (b 见 strokeStaticUnderlayStop), 把它的合成结果按 512 宏瓦片
    // 懒烘焙进 m_staticUnderlay, 出帧时 COPY 上来再只合成 [b, size), 不必每帧重算全栈。
    // 跨笔保留; 任何可能改动下层的路径都会作废: markRegionDirty (运笔以外的来源, 按区域),
    // markDirty / setDirtyFullFrame / recompositeProjection / syncLayersFromImage /
    // markBlendChanged / invalidateStrokeOnionCache (整体), 换文档、上界或文档对象变化 (整体)。
    void bakeStaticUnderlay(const QRect &r);
    void invalidateStaticUnderlay() {
        m_staticUnderlay = nullptr;
        m_staticUnderlayTiles.clear();
        m_staticUnderlayTop = -1;
        m_staticUnderlayLayer = -1;
        m_staticUnderlayDoc = nullptr;
    }
    // 只作废与 r 相交的宏瓦片 (像素留着, 下次烘焙前会先清掉再重算); 覆盖整幅时整体作废。
    void invalidateStaticUnderlayRect(const QRect &r) {
        if (m_staticUnderlayTiles.isEmpty() || r.isEmpty()) {
            return;
        }
        if (r.contains(QRect(0, 0, m_docWidth, m_docHeight))) {
            invalidateStaticUnderlay();
            return;
        }
        const QRect c = r.intersected(QRect(0, 0, m_docWidth, m_docHeight));
        if (c.isEmpty()) {
            return;
        }
        const int tile = kStaticUnderlayTile;
        for (int ty = c.top() / tile; ty <= c.bottom() / tile; ++ty) {
            for (int tx = c.left() / tile; tx <= c.right() / tile; ++tx) {
                m_staticUnderlayTiles.remove((quint64(quint32(ty)) << 32) | quint64(quint32(tx)));
            }
        }
    }
    static const int kStaticUnderlayTile = 512;
    KisPaintDeviceSP m_staticUnderlay;
    QSet<quint64> m_staticUnderlayTiles;  // 已烘焙的宏瓦片 (ty << 32 | tx)
    int m_staticUnderlayTop = -1;         // 烘焙时的上界 b, 变了整体作废
    int m_staticUnderlayLayer = -1;       // 烘焙时绘制的目标图层, 图层切换时整体作废
    const void *m_staticUnderlayDoc = nullptr;  // 防止换文档后复用旧像素

    friend int strokeStaticUnderlayStop(const ReverieCore &core);
    // A stroke paints one layer: bump the thumbnail generation of the painted
    // node AND every ancestor group (their thumbs show the merged composite,
    // so editing a child must also refresh the group thumb). Strokes are the
    // dominant thumbnail-refresh trigger, so this keeps refreshes per-layer
    // cheap instead of re-converting every layer on each stroke end.
    // (defined in ReverieCoreDocument.cpp: needs the complete KisNode type)
    void bumpLayerThumbGen(KisNode *node);

    // Undo/redo snapshot stacks (serialized layer bytes per stroke)

    // Deferred snapshot: taken on the first real flush of a stroke, not at
    // touch-down, so a pure tap or an instantly-cancelled stroke never pays
    // the full-document read cost.
    bool m_snapshotPending = false;
    // Krita-native undo/redo: ReverieUndoStore (KisSurrogateUndoStore 等价实现
    // + 撤销历史上限, 见 ReverieCoreUndoStore.h) + KisTransaction +
    // libs/image/commands node commands. The store is installed on the
    // KisImage via setUndoStore; every modifying operation is wrapped in a
    // KisTransaction or a node command pushed through the image's undo
    // adapter, so undo/redo restores Krita's own tile-level snapshots
    // (memory-efficient) and covers strokes, fills, shapes, layer
    // add/remove/move and layer attributes - not just brush strokes.
public:
    /// 图层快照线程与核心线程共享 m_layers 时使用 (见 m_layerMirrorMutex)
    std::mutex &layerMirrorMutex() const { return m_layerMirrorMutex; }

private:
    ReverieUndoStore *m_undoStore = nullptr;
    // 撤销历史上限 (命令条数, 0 = 无上限)。默认 50 与 Kotlin 侧
    // maxUndoSteps 的 prefs 默认值一致; 无 Kotlin 接线时也生效。
    int m_undoLimit = 50;
    int m_redoCount = 0;   // redo depth tracked locally (store hides it)
    // 有暂定事务作废过重做区, 但当时宏事务还开着 (purgeRedoState 是 no-op),
    // 需要在宏关掉后补一次清理。见 invalidateRedoState()。
    bool m_redoPurgePending = false;
    int m_macroDepth = 0;  // nested macro transaction depth
    bool m_undoCaptureEnabled = true; // false during replay (no history growth)
    quint64 m_strokeCounter = 0;
    qreal m_lastSimulatedFlushTime = 0.0;
    // Deferred stroke transaction: created at the first real flush (after
    // the stroke device exists), committed at stroke end, discarded on
    // cancel - taps and no-paint strokes never create an undo command.
    KisTransaction *m_strokeTxn = nullptr;
    bool m_strokeTxnActive = false;
    // experimentbrush 抬笔补最后不超过约 40ms 的扇形。默认开，不接 UI。
    bool m_fillTailFlushEnabled = true;
    // 大笔刷最小 dab 步长保护 (Kotlin 设置项, 默认开)。关闭后恢复预设原始笔触密度。
    bool m_minDabStepEnabled = true;
    // 调整层配置组装 (ReverieCoreAdjustment.cpp)
    static KisFilterConfigurationSP reverieMakeConfig(int filterType, double p1, double p2, double p3, double p4,
                                                      const QByteArray &lut = QByteArray());
    // 纯色填充层配置组装 (ReverieCoreGenerators.cpp)
    static KisFilterConfigurationSP reverieMakeSolidColorConfig(quint32 rgba);
    static KisFilterConfigurationSP reverieMakePatternConfig(const QByteArray &png);
    bool applyFillGeneratorConfig(int index, KisFilterConfigurationSP config);

    // Filter backup devices for non-destructive live preview (single & multi-layer)
    struct FilterBackupEntry {
        int index;
        KisPaintDeviceSP device;
        QRect ext;
    };
    QVector<FilterBackupEntry> m_filterBackups;
    KisPaintDeviceSP findFilterBackup(int index) const;

    // Reusable buffers for zero-allocation filter preview
    QVector<quint8> m_filterWorkBuffer;
    QVector<quint8> m_filterOrigBuffer;
    void ensureFilterBuffers(int width, int height);

    QRect m_nextFillViewport;
    bool prepareInfiniteSample(int x, int y, int sampleLayers, KisPaintDeviceSP target, bool restrictToSelection,
                               QRect &window, QRect &openLimit, KisPaintDeviceSP &snapshot);
    bool prepareInfiniteFill(int x, int y, int sampleLayers, KisPaintDeviceSP target);
    void applyInfiniteFill(int tolerance, KisPaintDeviceSP target);
    struct FillPreviewSession {
        QRect fillWindow;
        QRect openLimit;
        QRect affected;
        bool active = false;
        bool isPattern = false;
        int x = 0;
        int y = 0;
        int expand = 0;
        int feather = 0;
        int closeGap = 0;
        double opacity = 1.0;
        QString compositeOp;
        QImage patternImg;
        KisTransaction *txn = nullptr;
        KisPaintDeviceSP srcSnapshot;
        KisPaintDeviceSP collabBefore;
    };
    FillPreviewSession m_fillPreview;

    struct SelectionPreviewSession {
        QRect window, openLimit;
        KisSelectionSP rawSelection;
        bool active = false;
        bool isSimilar = false;
        int x = 0;
        int y = 0;
        int expand = 0;
        int feather = 0;
        int closeGap = 4;
        int smooth = 0;
        bool oldHasSelection = false;
        KisSelectionSP oldSel;
        QVector<quint8> oldMask;
        QVector<quint8> rawMask;
        KisPaintDeviceSP sourceDevice;
        QVector<quint8> similarSourceBytes;
    };
    SelectionPreviewSession m_selPreview;
    KisSelectionSP mergedInfiniteSelection(KisSelectionSP before, KisSelectionSP next, int mode) const;
    KisSelectionSP modifiedInfiniteSelection(KisSelectionSP source, int expand, int smooth, int feather) const;
    void updateInfiniteSelectionPreview();

    // Baseline for non-compounding selection modifiers (expand/contract, smooth, feather)
    bool m_selModBaselineValid = false;
    KisSelectionSP m_selModResultSel;
    KisSelectionSP m_selModInfiniteBase, m_selModInfiniteBefore;
    QVector<quint8> m_selModBaseMask;
    bool m_selModHasMerge = false;
    int m_selModMergeMode = 0;
    QVector<quint8> m_selModPreMergeMask;

    // Wrap a command push through the image's undo adapter and clear redo
    void pushUndoCommand(KUndo2Command *cmd);

    AuthorProfile m_authorProfile;

    void (*m_dirtyCb)(void *) = nullptr;
    void *m_dirtyCtx = nullptr;

    friend class reverie::CollabRuntime;
    friend struct reverie::CollabLayerHistory;
    reverie::CollabRuntime *m_collab = nullptr;
    bool m_collabActive = false;
    bool m_collabSuppressEmit = false;
    bool m_isCollabProject = false;
    QString m_collabRoomCode;
    int m_lastStrokeSeed = 0;
    QVector<StrokeSample> m_collabPendingSamples;
    void collabResetDocumentState();
    void collabOnLocalStrokeBegin(int seed);
    void collabOnLocalStrokeFlushed();
    void collabOnLocalStrokeEnd(const QRect &dirtyRect);
    void collabOnLocalStrokeCancel();
    bool collabCanEditLayerIndex(int index) const;
    KisPaintDeviceSP collabSnapshotLayerBefore(int layerIndex) const;
    void collabRecordLayerPixelEdit(int layerIndex, const KisPaintDeviceSP &beforeDev,
                                    const QRect &hintRect, bool isEraserLike = false);
    void collabRecordLayerPixelBatch(const QVector<QPair<int, KisPaintDeviceSP>> &beforeList,
                                     const QVector<QRect> &hintRects = QVector<QRect>(),
                                     bool isEraserLike = false);
    void finishPixelTransaction(KisTransaction &txn);
    void finishPixelTransactionPtr(KisTransaction *txn);
};

#endif // REVERIECORE_H
