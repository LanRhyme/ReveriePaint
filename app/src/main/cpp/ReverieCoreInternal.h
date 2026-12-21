/*
 * ReverieCoreInternal - shared file-scope helpers for the ReverieCore split
 * implementation files.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
#ifndef REVERIECORE_INTERNAL_H
#define REVERIECORE_INTERNAL_H

#include "ReverieCore.h"
#include "ReveriePerfLog.h"
#include "DirtyRectList.h"

#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QBuffer>
#include <QElapsedTimer>
#include <QJsonDocument>
#include <QJsonObject>
#include <QJsonArray>
#include <QDateTime>
#include <KoStore.h>
#include <KoStoreDevice.h>
#include <psd.h>
#include <psd_header.h>
#include <psd_utils.h>
#include <psd_resource_block.h>
#include <psd_resource_section.h>
#include <psd_layer_section.h>
#include <psd_colormode_block.h>
#include <psd_image_data.h>
#include <psd_saver.h>

#include <brushengine/kis_paintop_preset.h>
#include <brushengine/kis_paintop_registry.h>
#include <brushengine/kis_paint_information.h>
#include <kis_distance_information.h>
#include <KisLocalStrokeResources.h>
#include <KisFakeRunnableStrokeJobsExecutor.h>
#include <KisRunnableStrokeJobData.h>
#include <kis_brush_based_paintop_settings.h>
#include <kis_brushop.h>
#include <kis_gbr_brush.h>
#include <kis_png_brush.h>
#include <kis_imagepipe_brush.h>
#include <kis_svg_brush.h>
#include <kis_brush_option.h>
#include <KisOptimizedBrushOutline.h>
#include <kis_boundary.h>
#include <KoPattern.h>
#include <QMutex>
#include <QImage>
#include <png.h>
#include <exception>
#include <utility>

class QThreadPool;

#include <QDebug>
#if defined(Q_OS_ANDROID)
#include <android/log.h>
#include <sys/system_properties.h>
#define RPC_LOG(...) __android_log_print(ANDROID_LOG_INFO, "ReverieCore", __VA_ARGS__)
#else
#define RPC_LOG(...) do { fprintf(stderr, __VA_ARGS__); fflush(stderr); } while (0)
#endif

/** 诊断开关: Android 读系统属性 (`setprop debug.reverie.<name> 1`), 其它宿主读环境
 *  变量。只在"每次操作一次"的粒度上调用 (保存一次、液化一次 apply), 不做进程内缓存
 *  以免引入跨线程状态; __system_property_get 本身是共享内存读, 开销可忽略。 */
inline bool rpDebugFlag(const char *propName, const char *envName, bool defVal)
{
#if defined(Q_OS_ANDROID)
    char value[PROP_VALUE_MAX] = {0};
    if (__system_property_get(propName, value) > 0) {
        return QByteArray(value).trimmed() != QByteArrayLiteral("0");
    }
    return defVal;
#else
    const QByteArray value = qgetenv(envName);
    return value.isEmpty() ? defVal : (value.trimmed() != QByteArrayLiteral("0"));
#endif
}

/**
 * 属性类改动的投影刷新策略。默认开 (节点级), `setprop debug.reverie.scopedrefresh 0`
 * 退回"整棵树按整幅画布重合成"的旧行为 —— 只在真机怀疑节点级传播漏了某类节点
 * (克隆层 / 图层样式 / 蒙版组合) 时做 A/B 用。
 */
namespace reverie {
inline bool scopedProjectionRefreshEnabled()
{
    static const bool enabled = rpDebugFlag("debug.reverie.scopedrefresh", "REVERIE_SCOPEDREFRESH", true);
    return enabled;
}
} // namespace reverie

/** 诊断日志: 默认关闭。热路径 (液化 apply / 填充等) 用它而不是 RPC_LOG —— 这些路径
 *  每秒可触发数十次, 无条件写 logcat 会带来可见的 CPU/IO 开销与发热。
 *  打开: `setprop debug.reverie.trace 1`。 */
#if defined(Q_OS_ANDROID)
#define RPC_TRACE(...)                                                          \
    do {                                                                        \
        if (rpDebugFlag("debug.reverie.trace", "REVERIE_TRACE", false))          \
            __android_log_print(ANDROID_LOG_INFO, "ReverieCore", __VA_ARGS__);   \
    } while (0)
#else
#define RPC_TRACE(...)                                                          \
    do {                                                                        \
        if (rpDebugFlag("debug.reverie.trace", "REVERIE_TRACE", false)) {        \
            fprintf(stderr, __VA_ARGS__);                                        \
            fflush(stderr);                                                      \
        }                                                                        \
    } while (0)
#endif

/** 引擎后台并行池: 供"可并行的纯计算"使用 (保存期 PNG 编码、液化多目标 warp)。
 *  刻意独立于 QThreadPool::globalInstance() 与 Krita 内部线程池, 避免争池;
 *  上限 4 线程 (移动端 4 大核已能打满 zlib/warp 吞吐, 更多只增功耗与发热)。
 *  定义于 ReverieCoreDocument.cpp。 */
QThreadPool *reverieBackgroundPool();
void revpClearSaveCache();
#include <algorithm>
#include <queue>
#include <kis_clone_layer.h>
#include <kis_transparency_mask.h>
#include <kis_filter_mask.h>
#include <kis_transform_mask.h>
#include <kis_selection_mask.h>
#include <kis_adjustment_layer.h>
#include <generator/kis_generator_layer.h>
#include <kis_fill_painter.h>
#include <kis_gradient_painter.h>
#include <kis_transform_worker.h>
#include <kis_warptransform_worker.h>
#include <kis_perspectivetransform_worker.h>
#include <kis_default_bounds.h>
#include <KoColor.h>
#include <QPainter>
#include <QFont>
#include <QFontMetrics>
#include <QLineF>

#include <kis_image.h>
#include <kis_image_animation_interface.h>
#include <kis_time_span.h>
#include <kis_undo_store.h>
#include <kis_undo_stores.h>
#include <kis_transaction.h>
#include <kundo2command.h>
#include <kundo2magicstring.h>
#include <commands/kis_image_layer_add_command.h>
#include <commands/kis_image_layer_remove_command.h>
#include <commands/kis_image_layer_move_command.h>
#include <commands/kis_node_opacity_command.h>
#include <commands/kis_node_compositeop_command.h>
#include <commands/KisNodeRenameCommand.h>
#include <kis_painter.h>
#include <layerstyles/kis_ls_utils.h>
#include <kis_psd_layer_style.h>
#include <psd.h>
#include <commands_new/kis_set_layer_style_command.h>
#include <resources/KisRequiredResourcesOperators.h>
#include <KisGlobalResourcesInterface.h>
#include <KisRenderPassFlags.h>
#include <kis_selection_filters.h>
#include <kis_gaussian_kernel.h>
#include <kis_transform_worker.h>
#include <kis_filter_strategy.h>
#include <kis_convolution_painter.h>
#include <KoColorSpaceRegistry.h>
#include <KoColorSpace.h>
#include <kis_paint_device.h>
#include <kis_refresh_subtree_walker.h>
#include <kis_async_merger.h>
#include <kis_group_layer.h>
#include <kis_selection.h>
#include <kis_pixel_selection.h>
#include <kis_default_bounds.h>
#include <KisImageResolutionProxy.h>
#include <kis_node_facade.h>
#include <kis_layer.h>
#include <KoCompositeOpRegistry.h>
#include <kis_paint_layer.h>
#include <kis_keyframe_channel.h>
#include <kis_raster_keyframe_channel.h>
#include <kis_paint_device_frames_interface.h>
#include <kis_onion_skin_compositor.h>
#include <kis_group_layer.h>
#include <kis_layer.h>
#include <kis_node.h>
#include <kis_abstract_projection_plane.h>
#include <KisInterstrokeDataTransactionWrapperFactory.h>
#include <KisInterstrokeDataFactory.h>
#include <KisInterstrokeData.h>
#include <KoBgrColorSpaceTraits.h>
#include <compositeops/KoCompositeOps.h>
#include <QThread>

// ---------------------------------------------------------------------------
// 设备 -> QImage 的快路径 (保存/导出/缩略图/关键帧渲染共用)。
//
// 本工程文档固定使用 KoRgbU8 ("RGBA", 内存序 B,G,R,A, 非预乘), 与
// QImage::Format_ARGB32 的字节布局逐字节一致, 所以"设备 -> QImage"可以退化成
// 一次 readBytes 行拷贝 (4096x4096 实测 21ms)。
// Krita 的 KoSimpleColorSpace::convertPixelsTo 走逐像素 QColor + QVector<float>
// 往返 (每像素一次堆分配), 同一幅面实测 1555ms —— 保存/导出/缩略图的主要开销
// 就是它。非该色彩空间 (导入的 LAB / 16bit / CMYK 文档) 自动回退到 Krita 转换,
// 行为与逐像素路径一致。
// ---------------------------------------------------------------------------
inline QImage reverieDeviceToQImage(const KisPaintDeviceSP &dev, int x, int y, int w, int h)
{
    if (!dev || w <= 0 || h <= 0) return QImage();
    const KoColorSpace *cs = dev->colorSpace();
    if (cs && cs->pixelSize() == 4 && cs->id() == QLatin1String("RGBA")) {
        QImage img(w, h, QImage::Format_ARGB32);
        if (!img.isNull()) {
            dev->readBytes(img.bits(), x, y, w, h);
            return img;
        }
    }
    return dev->convertToQImage(nullptr, x, y, w, h);
}

// ---------------------------------------------------------------------------
// 图层像素加载流水线 (loadRevp 平铺路径 / .kra 树 / layers.xml 树共用)。
//
// KoStore 非线程安全: ZIP 条目的字节读取必须串行。而 PNG 解码是多核并行
// 的大头 (169 层 4K 文档串行解码实测 30s+, 是"大文档打开慢"的主因)。
// 两阶段: stage() 只做字节收集 (调用方仍持有 store), flush() 分块并行
// 解码后串行写回设备 (Krita tile 分配/写入不并发)。
// ---------------------------------------------------------------------------
struct PendingLayerPixels
{
    KisPaintDeviceSP dev;      // 目标设备 (弱持有: 调用方保证 flush 前存活)
    QByteArray pngBytes;       // 像素数据原始字节
    QByteArray defaultPixel;   // 可选 .defaultpixel 字节
    QImage decoded;            // flush 阶段填充
    QRect bbox;                // decoded 的非透明边界 (flush 阶段并行计算)
    bool hasPng = false;       // pngBytes 是 PNG (否则走 dev->read 慢路径)
    bool hasData = false;      // 读到了像素数据
};

class LayerPixelLoader
{
public:
    ~LayerPixelLoader();       // 兜底 flush (正常路径调用方显式 flush)
    // 记录一个待加载任务; 累计字节超阈值时自动 flush 一批以限制峰值内存
    void stage(PendingLayerPixels job);
    // 并行解码 + 串行写回全部未决任务, 释放全部字节缓冲
    void flush();
private:
    QVector<PendingLayerPixels> m_jobs;
    qint64 m_stagedBytes = 0;
};

// One undo step wrapping several per-device KisTransaction children (taken
// via KisTransaction::endAndTake). Krita's undo adapter pushes every
// addCommand separately, so multi-device edits need an explicit composite
// to stay a single undo step.
/**
 * 载入/批量替换像素期间屏蔽"逐节点脏请求"(Krita 自己的 KisProcessingApplicator 同款做法)。
 *
 * 解密后的逐层写回都会 `dev->setDirty()`, 没有这道闸时每写一层就触发一轮
 * "从该层到根投影"的合并 —— 22 层的工程等于把根投影重写 22 遍。屏蔽之后由调用方
 * 在最后一轮整树重合成里一次性写完 (`release()` 必须在 refreshGraphAsync 之前调用,
 * 否则刷新请求自己也会被丢弃)。
 */
class ScopedDirtyRequestsBlock
{
public:
    explicit ScopedDirtyRequestsBlock(KisImageSP image)
        : m_image(image)
    {
        if (m_image) {
            m_image->disableDirtyRequests();
        }
    }
    ~ScopedDirtyRequestsBlock() { release(); }
    ScopedDirtyRequestsBlock(const ScopedDirtyRequestsBlock &) = delete;
    ScopedDirtyRequestsBlock &operator=(const ScopedDirtyRequestsBlock &) = delete;

    void release()
    {
        if (m_image) {
            m_image->enableDirtyRequests();
            m_image = KisImageSP();
        }
    }

private:
    KisImageSP m_image;
};

class ReverieCompositeCommand : public KUndo2Command
{
public:
    ReverieCompositeCommand(const KUndo2MagicString &text, const QVector<KUndo2Command *> &children)
        : KUndo2Command(text)
        , m_children(children)
    {
    }
    ~ReverieCompositeCommand() override { qDeleteAll(m_children); }
    void redo() override
    {
        for (KUndo2Command *c : m_children) {
            if (c) c->redo();
        }
    }
    void undo() override
    {
        for (int i = m_children.size() - 1; i >= 0; --i) {
            if (m_children[i]) m_children[i]->undo();
        }
    }

private:
    QVector<KUndo2Command *> m_children;
};

class ReverieFilterCommitCommand : public KUndo2Command
{
public:
    ReverieFilterCommitCommand(KisPaintDeviceSP dev, KisPaintDeviceSP backup, const QRect &rect)
        : KUndo2Command(), m_dev(dev), m_backup(backup), m_rect(rect)
    {
        if (dev) {
            m_filtered = new KisPaintDevice(dev->colorSpace());
            KisPainter::copyAreaOptimized(m_rect.topLeft(), m_dev, m_filtered, m_rect);
        }
    }
    void redo() override
    {
        if (m_dev && m_filtered) {
            KisPainter::copyAreaOptimized(m_rect.topLeft(), m_filtered, m_dev, m_rect);
            m_dev->setDirty(m_rect);
        }
    }
    void undo() override
    {
        if (m_dev && m_backup) {
            KisPainter::copyAreaOptimized(m_rect.topLeft(), m_backup, m_dev, m_rect);
            m_dev->setDirty(m_rect);
        }
    }

private:
    KisPaintDeviceSP m_dev;
    KisPaintDeviceSP m_backup;
    KisPaintDeviceSP m_filtered;
    QRect m_rect;
};

class ReverieNodeVisibleCommand : public KUndo2Command
{public:
    ReverieNodeVisibleCommand(KisNodeSP node, bool visible,
                              const KUndo2MagicString &text)
        : KUndo2Command(text)
        , m_node(node)
        , m_newVisible(visible)
        , m_oldVisible(node ? node->visible() : false)
    {
        // 变更矩形在**改属性之前**取一次缓存: 隐藏后节点内容边界不变, 但组节点的
        // 投影平面边界要遍历子层, 缓存下来可让 撤销/重做 两条路径共用同一块区域
        // (两端都覆盖 = 旧区域 ∪ 新区域, 与 Krita 的 `oldExtent | newExtent` 一致)。
        m_dirtyRect = nodeBounds(node);
    }

    void redo() override
    {
        if (m_node) {
            m_node->setVisible(m_newVisible);
            // 与桌面 Krita 的 KisNodePropertyListCommand::doUpdate 同款: 由节点自己
            // 标脏, 让调度器按 N_FILTHY / N_ABOVE_FILTHY 从它往父级传播。
            m_node->setDirty(m_dirtyRect);
        }
    }

    void undo() override
    {
        if (m_node) {
            m_node->setVisible(m_oldVisible);
            m_node->setDirty(m_dirtyRect);
        }
    }

private:
    static QRect nodeBounds(const KisNodeSP &node)
    {
        if (!node) {
            return QRect();
        }
        QRect rect;
        if (KisAbstractProjectionPlaneSP plane = node->projectionPlane()) {
            rect = plane->tightUserVisibleBounds();
        }
        if (rect.isEmpty()) {
            rect = node->extent();
        }
        return rect;
    }

    KisNodeSP m_node;
    bool m_newVisible;
    bool m_oldVisible;
    QRect m_dirtyRect;
};

class ReverieNodeClippingCommand : public KUndo2Command
{
public:
    ReverieNodeClippingCommand(KisLayerSP layer, bool clipped,
                              const KUndo2MagicString &text = KUndo2MagicString(),
                              KUndo2Command *parent = nullptr)
        : KUndo2Command(text, parent)
        , m_layer(layer)
        , m_newClipped(clipped)
        , m_oldClipped(layer ? layer->clippingEnabled() : false)
    {
    }

    void redo() override
    {
        if (m_layer) {
            m_layer->enableClippingLayer(m_newClipped);
        }
    }

    void undo() override
    {
        if (m_layer) {
            m_layer->enableClippingLayer(m_oldClipped);
        }
    }

private:
    KisLayerSP m_layer;
    bool m_newClipped;
    bool m_oldClipped;
};

class ReverieNodeAlphaInheritCommand : public KUndo2Command
{
public:
    ReverieNodeAlphaInheritCommand(KisLayerSP layer, bool disableAlpha,
                                  const KUndo2MagicString &text = KUndo2MagicString(),
                                  KUndo2Command *parent = nullptr)
        : KUndo2Command(text, parent)
        , m_layer(layer)
        , m_newDisabled(disableAlpha)
        , m_oldDisabled(layer ? layer->alphaChannelDisabled() : false)
    {
    }

    void redo() override
    {
        if (m_layer) {
            m_layer->disableAlphaChannel(m_newDisabled);
        }
    }

    void undo() override
    {
        if (m_layer) {
            m_layer->disableAlphaChannel(m_oldDisabled);
        }
    }

private:
    KisLayerSP m_layer;
    bool m_newDisabled;
    bool m_oldDisabled;
};

/**
 * 节点布尔开关 (透明度锁定 / 图层锁定) 的可撤销命令。
 *
 * 这两项在桌面 Krita 里是走 KisNodePropertyListCommand 的撤销步, 而
 * libkritaimage 没有导出可直接构造的"改单个属性"入口, 所以这里按
 * ReverieNodeClippingCommand 的同款写法自己实现: redo()/undo() 只翻属性,
 * 像素投影不受影响 (锁定只决定之后能不能落墨), 缩略图/图标由调用方在 push 后
 * 触发刷新即可。
 */
class ReverieNodeFlagCommand : public KUndo2Command
{
public:
    enum Flag {
        AlphaLocked,   // KisPaintLayer::alphaLocked (锁定透明度)
        UserLocked     // KisNode::userLocked (锁定图层)
    };

    ReverieNodeFlagCommand(KisNodeSP node, Flag flag, bool value,
                           const KUndo2MagicString &text = KUndo2MagicString(),
                           KUndo2Command *parent = nullptr)
        : KUndo2Command(text, parent)
        , m_node(node)
        , m_flag(flag)
        , m_newValue(value)
        , m_oldValue(readCurrent())
    {
    }

    void redo() override { apply(m_newValue); }
    void undo() override { apply(m_oldValue); }

private:
    KisPaintLayer *paintLayer()
    {
        return m_node ? dynamic_cast<KisPaintLayer *>(m_node.data()) : nullptr;
    }

    bool readCurrent()
    {
        if (m_flag == AlphaLocked) {
            KisPaintLayer *pl = paintLayer();
            return pl ? pl->alphaLocked() : false;
        }
        return m_node ? m_node->userLocked() : false;
    }

    void apply(bool value)
    {
        if (m_flag == AlphaLocked) {
            if (KisPaintLayer *pl = paintLayer()) {
                pl->setAlphaLocked(value);
            }
        } else if (m_node) {
            m_node->setUserLocked(value);
        }
    }

    KisNodeSP m_node;
    Flag m_flag;
    bool m_newValue;
    bool m_oldValue;
};

/** 图层颜色标签的可撤销命令 (Krita 的 colorLabelIndex 也是撤销步)。 */
class ReverieNodeColorLabelCommand : public KUndo2Command
{
public:
    ReverieNodeColorLabelCommand(KisNodeSP node, int label,
                                 const KUndo2MagicString &text = KUndo2MagicString())
        : KUndo2Command(text)
        , m_node(node)
        , m_newLabel(label)
        , m_oldLabel(node ? node->colorLabelIndex() : 0)
    {
    }

    void redo() override
    {
        if (m_node) m_node->setColorLabelIndex(m_newLabel);
    }

    void undo() override
    {
        if (m_node) m_node->setColorLabelIndex(m_oldLabel);
    }

private:
    KisNodeSP m_node;
    int m_newLabel;
    int m_oldLabel;
};

/**
 * 图层组"穿透"开关的可撤销命令。
 * 与锁定类属性不同, 穿透会改变整棵投影的合成结果, 所以 redo()/undo() 都要
 * 让图像重算投影 (KisImage::refreshGraphAsync, 与 Krita 属性命令同一做法)。
 */
class ReverieGroupPassThroughCommand : public KUndo2Command
{
public:
    ReverieGroupPassThroughCommand(KisImageSP image, KisGroupLayerSP group, bool passThrough,
                                   const KUndo2MagicString &text = KUndo2MagicString())
        : KUndo2Command(text)
        , m_image(image)
        , m_group(group)
        , m_newValue(passThrough)
        , m_oldValue(group ? group->passThroughMode() : false)
    {
    }

    void redo() override { apply(m_newValue); }
    void undo() override { apply(m_oldValue); }

private:
    void apply(bool value)
    {
        if (!m_group) return;
        m_group->setPassThroughMode(value);
        if (m_image) {
            m_image->refreshGraphAsync(m_group);
        }
    }

    KisImageSP m_image;
    KisGroupLayerSP m_group;
    bool m_newValue;
    bool m_oldValue;
};

/**
 * 动画帧率 (framerate) 的可撤销命令。
 *
 * 不用 Krita 自带的 KisImageAnimSettingCommand: 那个命令一次改"帧率 + 文档范围"
 * 两项 (documentPlaybackRange), 而本应用的文档范围由内容长度推导, 不该被一个改
 * 帧率的动作顺带改写。连续改帧率会合并进同一个撤销步 (同 id + mergeWith)。
 */
class ReverieAnimationFramerateCommand : public KUndo2Command
{
public:
    explicit ReverieAnimationFramerateCommand(KisImageSP image,
                                              int fps,
                                              const KUndo2MagicString &text = KUndo2MagicString())
        : KUndo2Command(text)
        , m_image(image)
        , m_newFps(fps)
        , m_oldFps(image && image->animationInterface()
                       ? image->animationInterface()->framerate()
                       : 0)
    {
    }

    void redo() override { apply(m_newFps); }
    void undo() override { apply(m_oldFps); }

    int id() const override { return 0x52564650; /* 'RVFP' */ }

    bool mergeWith(const KUndo2Command *other) override
    {
        const auto *next = dynamic_cast<const ReverieAnimationFramerateCommand *>(other);
        if (!next || next->m_image != m_image) return false;
        m_newFps = next->m_newFps;
        return true;
    }

private:
    void apply(int fps)
    {
        if (!m_image || !m_image->animationInterface() || fps <= 0) return;
        m_image->animationInterface()->setFramerate(fps);
    }

    KisImageSP m_image;
    int m_newFps;
    int m_oldFps;
};

/**
 * 动画播放范围 (activePlaybackRange) 的可撤销命令。
 *
 * 不用 Krita 自带的 KisImageAnimSettingCommand: 那个命令改的是"文档范围"
 * (documentPlaybackRange), 与时间轴上的播放范围不是同一个值。
 */
class ReverieAnimationRangeCommand : public KUndo2Command
{
public:
    ReverieAnimationRangeCommand(KisImageSP image, const KisTimeSpan &range,
                                 const KUndo2MagicString &text = KUndo2MagicString())
        : KUndo2Command(text)
        , m_image(image)
        , m_newRange(range)
        , m_oldRange(image && image->animationInterface()
                         ? image->animationInterface()->activePlaybackRange()
                         : KisTimeSpan())
    {
    }

    void redo() override { apply(m_newRange); }
    void undo() override { apply(m_oldRange); }

private:
    void apply(const KisTimeSpan &range)
    {
        if (!m_image || !m_image->animationInterface() || !range.isValid()) return;
        m_image->animationInterface()->setActivePlaybackRange(range);
    }

    KisImageSP m_image;
    KisTimeSpan m_newRange;
    KisTimeSpan m_oldRange;
};

/**
 * Undo/redo for selection changes, mirroring how Krita's selection tools
 * record edits: saves the previous selection object plus its pixel mask
 * bytes, restores them on undo, and re-applies the new selection on redo.
 */
class ReverieSelectionCommand : public KUndo2Command
{
public:
    ReverieSelectionCommand(ReverieCore *core, const KisSelectionSP &oldSel,
                            const QVector<quint8> &oldMask, int iw, int ih,
                            const KisSelectionSP &newSel)
        : KUndo2Command(kundo2_i18n("Selection"))
        , m_core(core)
        , m_oldSel(oldSel)
        , m_oldMask(oldMask)
        , m_iw(iw)
        , m_ih(ih)
        , m_newSel(newSel)
    {
    }

    void redo() override
    {
        if (m_core) {
            m_core->setSelection(m_newSel);
        }
    }

    void undo() override
    {
        if (!m_core) {
            return;
        }
        if (!m_oldSel) {
            // No selection before this edit
            m_core->setSelection(KisSelectionSP());
            return;
        }
        KisPixelSelectionSP ps = m_oldSel->pixelSelection();
        if (!m_oldMask.isEmpty()) {
            ps->writeBytes(m_oldMask.constData(), 0, 0, m_iw, m_ih);
        }
        m_core->setSelection(m_oldSel);
    }

private:
    ReverieCore *m_core;
    KisSelectionSP m_oldSel;
    QVector<quint8> m_oldMask;
    int m_iw;
    int m_ih;
    KisSelectionSP m_newSel;
};

// Snapshot the current selection's pixel mask (empty when there is none)
static inline QVector<quint8> readSelectionMaskBytes(const KisImageSP &image,
                                              const KisSelectionSP &sel)
{
    QVector<quint8> bytes;
    if (!image || !sel) {
        return bytes;
    }
    KisPixelSelectionSP ps = sel->pixelSelection();
    const int iw = image->width();
    const int ih = image->height();
    bytes.resize(size_t(iw) * ih);
    ps->readBytes(bytes.data(), 0, 0, iw, ih);
    return bytes;
}

// Extract raw 8-bit mask bytes from a QImage (handling 4-byte scanline alignment)
static inline QVector<quint8> qimageAlpha8ToMask(const QImage &img)
{
    const int iw = img.width();
    const int ih = img.height();
    QVector<quint8> mask(size_t(iw) * ih);
    const int bpl = img.bytesPerLine();
    if (bpl == iw) {
        memcpy(mask.data(), img.constBits(), size_t(iw) * ih);
    } else {
        const quint8 *src = img.constBits();
        quint8 *dst = mask.data();
        for (int y = 0; y < ih; ++y) {
            memcpy(dst + size_t(y) * iw, src + size_t(y) * bpl, size_t(iw));
        }
    }
    return mask;
}

// Blend destImg (filtered) with origImg (unfiltered) using selection pixel mask:
// pixels outside selection remain origImg, pixels inside selection become destImg,
// pixels with partial alpha (feathering/anti-aliasing) are linearly blended.
static inline void blendWithSelectionMask(QImage &destImg, const QImage &origImg,
                                          const KisSelectionSP &selection,
                                          int x, int y, int w, int h)
{
    if (!selection || w <= 0 || h <= 0) return;
    if (destImg.isNull() || origImg.isNull()) return;
    if (destImg.width() < w || destImg.height() < h || origImg.width() < w || origImg.height() < h) return;
    KisPixelSelectionSP ps = selection->pixelSelection();
    if (!ps) return;

    QVector<quint8> maskBytes(static_cast<size_t>(w) * h, 0);
    ps->readBytes(maskBytes.data(), x, y, w, h);

    for (int row = 0; row < h; ++row) {
        const quint8 *maskLine = maskBytes.constData() + row * w;
        const quint8 *origLine = origImg.constScanLine(row);
        quint8 *destLine = destImg.scanLine(row);
        for (int col = 0; col < w; ++col) {
            const quint8 m = maskLine[col];
            if (m == 0) {
                reinterpret_cast<quint32 *>(destLine)[col] = reinterpret_cast<const quint32 *>(origLine)[col];
            } else if (m < 255) {
                quint8 *fpx = destLine + col * 4;
                const quint8 *opx = origLine + col * 4;
                const int invM = 255 - m;
                fpx[0] = quint8((fpx[0] * m + opx[0] * invM + 127) / 255);
                fpx[1] = quint8((fpx[1] * m + opx[1] * invM + 127) / 255);
                fpx[2] = quint8((fpx[2] * m + opx[2] * invM + 127) / 255);
                fpx[3] = quint8((fpx[3] * m + opx[3] * invM + 127) / 255);
            }
        }
    }
}

// Krita's KisLsUtils::growSelectionUniform / applyGaussianWithTransaction are
// not exported from libkritaimage, but the filters they wrap are, so replicate
// the exact same calls (the logic Krita's layer styles use).
static inline QRect growSelectionUniformLocal(KisPixelSelectionSP selection, int growSize, const QRect &applyRect)
{
    QRect changeRect = applyRect;
    if (growSize > 0) {
        KisGrowSelectionFilter filter(growSize, growSize);
        changeRect = filter.changeRect(applyRect, selection->defaultBounds());
        filter.process(selection, applyRect);
    } else if (growSize < 0) {
        KisShrinkSelectionFilter filter(qAbs(growSize), qAbs(growSize), false);
        changeRect = filter.changeRect(applyRect, selection->defaultBounds());
        filter.process(selection, applyRect);
    }
    return changeRect;
}

static inline void applyGaussianLocal(KisPixelSelectionSP selection, const QRect &applyRect, qreal radius)
{
    KisGaussianKernel::applyGaussian(selection, applyRect, radius, radius,
                                     QBitArray(), 0, true, BORDER_IGNORE);
}

static KisSelectionSP selectionFromMask(const KisImageSP &image,
                                        const QVector<quint8> &mask,
                                        bool fullSelect = false);
static void setSelectionFromMask(ReverieCore *core, const KisImageSP &image,
                                 const QVector<quint8> &mask, int selMode);

// Morphological dilation: selected pixels spread out by 'radius' pixels
static inline void dilateMask(QVector<quint8> &mask, int w, int h, int radius)
{
    QVector<quint8> out = mask;
    for (int y = 0; y < h; ++y) {
        for (int x = 0; x < w; ++x) {
            if (mask[size_t(y) * w + x]) {
                const int x0 = qMax(0, x - radius), x1 = qMin(w - 1, x + radius);
                const int y0 = qMax(0, y - radius), y1 = qMin(h - 1, y + radius);
                for (int yy = y0; yy <= y1; ++yy) {
                    for (int xx = x0; xx <= x1; ++xx) {
                        out[size_t(yy) * w + xx] = 255;
                    }
                }
            }
        }
    }
    mask = out;
}

// Morphological erosion: deselect pixels within 'radius' of an unselected pixel
static inline void erodeMask(QVector<quint8> &mask, int w, int h, int radius)
{
    QVector<quint8> out = mask;
    for (int y = 0; y < h; ++y) {
        for (int x = 0; x < w; ++x) {
            if (!mask[size_t(y) * w + x]) {
                const int x0 = qMax(0, x - radius), x1 = qMin(w - 1, x + radius);
                const int y0 = qMax(0, y - radius), y1 = qMin(h - 1, y + radius);
                for (int yy = y0; yy <= y1; ++yy) {
                    for (int xx = x0; xx <= x1; ++xx) {
                        out[size_t(yy) * w + xx] = 0;
                    }
                }
            }
        }
    }
    mask = out;
}

// Chamfer 3-4 distance transform: dist[y][x] = min chamfer distance to any
// pixel where src[i]==255. O(w*h) two-pass; chamfer 3-4 approximates the
// Euclidean distance Krita's KisGrowSelectionFilter uses (its circular
// mask comes from computeBorder's sqrt formula)
static inline void chamferDist(const QVector<quint8> &src, QVector<qint32> &dist, int w, int h)
{
    const qint32 INF = 1 << 28;
    dist.fill(INF);
    for (size_t i = 0; i < src.size(); ++i) {
        if (src[i]) {
            dist[i] = 0;
        }
    }
    for (int y = 0; y < h; ++y) {
        for (int x = 0; x < w; ++x) {
            qint32 d = dist[size_t(y) * w + x];
            if (y > 0) {
                d = qMin(d, dist[size_t(y - 1) * w + x] + 3);
            }
            if (x > 0) {
                d = qMin(d, dist[size_t(y) * w + x - 1] + 3);
            }
            if (y > 0 && x > 0) {
                d = qMin(d, dist[size_t(y - 1) * w + x - 1] + 4);
            }
            if (y > 0 && x < w - 1) {
                d = qMin(d, dist[size_t(y - 1) * w + x + 1] + 4);
            }
            dist[size_t(y) * w + x] = d;
        }
    }
    for (int y = h - 1; y >= 0; --y) {
        for (int x = w - 1; x >= 0; --x) {
            qint32 d = dist[size_t(y) * w + x];
            if (y < h - 1) {
                d = qMin(d, dist[size_t(y + 1) * w + x] + 3);
            }
            if (x < w - 1) {
                d = qMin(d, dist[size_t(y) * w + x + 1] + 3);
            }
            if (y < h - 1 && x < w - 1) {
                d = qMin(d, dist[size_t(y + 1) * w + x + 1] + 4);
            }
            if (y < h - 1 && x > 0) {
                d = qMin(d, dist[size_t(y + 1) * w + x - 1] + 4);
            }
            dist[size_t(y) * w + x] = d;
        }
    }
}

// Circular grow matching KisGrowSelectionFilter's semantics (any selected
// pixel within the circular window selects the pixel) via a distance
// transform instead of the O(w*h*r) sliding window - O(w*h) total
static inline void dilateMaskFast(QVector<quint8> &mask, int w, int h, int radius)
{
    if (radius <= 0) {
        return;
    }
    QVector<qint32> dist(size_t(w) * h);
    chamferDist(mask, dist, w, h);
    const qint32 thr = 3 * radius;
    for (size_t i = 0; i < mask.size(); ++i) {
        mask[i] = (dist[i] <= thr) ? 255 : 0;
    }
}

// Circular erode: keep selected pixels whose distance to the nearest
// unselected pixel exceeds the radius (dual of grow)
static inline void erodeMaskFast(QVector<quint8> &mask, int w, int h, int radius)
{
    if (radius <= 0) {
        return;
    }
    QVector<quint8> inv(size_t(w) * h);
    for (size_t i = 0; i < mask.size(); ++i) {
        inv[i] = mask[i] ? 0 : 255;
    }
    QVector<qint32> dist(size_t(w) * h);
    chamferDist(inv, dist, w, h);
    const qint32 thr = 3 * radius;
    for (size_t i = 0; i < mask.size(); ++i) {
        mask[i] = (dist[i] > thr) ? 255 : 0;
    }
}

// Uniform (box) blur matching Krita's feather; per-axis normalization by actual
// clamped span avoids shrinking selections that touch canvas borders.
static inline void featherMask(QVector<quint8> &mask, int w, int h, int radius)
{
    if (radius <= 0 || w <= 0 || h <= 0) {
        return;
    }
    QVector<qreal> tmp(size_t(w) * h);
    QVector<int> ps(w + 1);
    for (int y = 0; y < h; ++y) {
        const quint8 *row = mask.constData() + size_t(y) * w;
        qreal *out = tmp.data() + size_t(y) * w;
        for (int x = 0; x < w; ++x) {
            ps[x + 1] = ps[x] + row[x];
        }
        for (int x = 0; x < w; ++x) {
            const int p0 = qBound(0, x - radius, w);
            const int p1 = qBound(0, x + radius + 1, w);
            const int cnt = qMax(1, p1 - p0);
            out[x] = qreal(ps[p1] - ps[p0]) / qreal(cnt);
        }
    }
    QVector<qreal> ps2(h + 1);
    for (int x = 0; x < w; ++x) {
        for (int y = 0; y < h; ++y) {
            ps2[y + 1] = ps2[y] + tmp[size_t(y) * w + x];
        }
        for (int y = 0; y < h; ++y) {
            const int p0 = qBound(0, y - radius, h);
            const int p1 = qBound(0, y + radius + 1, h);
            const int cnt = qMax(1, p1 - p0);
            const qreal v = (ps2[p1] - ps2[p0]) / qreal(cnt);
            mask[size_t(y) * w + x] = quint8(qBound<qreal>(0.0, v, 255.0) + 0.5);
        }
    }
}

static inline void applySelectionModifierPipeline(QVector<quint8> &mask, int w, int h,
                                                  int expandPx, int smoothRadius, int featherRadius)
{
    const int expClamped = qBound(-64, expandPx, 64);
    if (expClamped > 0) {
        dilateMaskFast(mask, w, h, expClamped);
    } else if (expClamped < 0) {
        erodeMaskFast(mask, w, h, -expClamped);
    }
    const int smClamped = qBound(0, smoothRadius, 32);
    if (smClamped > 0) {
        erodeMaskFast(mask, w, h, smClamped);
        dilateMaskFast(mask, w, h, smClamped);
    }
    const int fthClamped = qBound(0, featherRadius, 64);
    if (fthClamped > 0) {
        featherMask(mask, w, h, fthClamped);
    }
}


// Approximate Gaussian feather via repeated box blurs (radius iterations)
static inline void blurMask(QVector<quint8> &mask, int w, int h, int radius)
{
    QVector<quint8> tmp = mask;
    for (int pass = 0; pass < qMax(1, radius); ++pass) {
        // horizontal blur
        for (int y = 0; y < h; ++y) {
            for (int x = 0; x < w; ++x) {
                int sum = 0, cnt = 0;
                for (int xx = qMax(0, x - 1); xx <= qMin(w - 1, x + 1); ++xx) {
                    sum += mask[size_t(y) * w + xx];
                    ++cnt;
                }
                tmp[size_t(y) * w + x] = quint8(sum / cnt);
            }
        }
        mask = tmp;
        // vertical blur
        for (int x = 0; x < w; ++x) {
            for (int y = 0; y < h; ++y) {
                int sum = 0, cnt = 0;
                for (int yy = qMax(0, y - 1); yy <= qMin(h - 1, y + 1); ++yy) {
                    sum += mask[size_t(yy) * w + x];
                    ++cnt;
                }
                tmp[size_t(y) * w + x] = quint8(sum / cnt);
            }
        }
        mask = tmp;
    }
}

// Merge a freshly created selection mask into the existing one according to
// the selection mode (replace / add / subtract / intersect)
static inline QVector<quint8> combineSelectionMasks(const QVector<quint8> &existing,
                                             const QVector<quint8> &added,
                                             int mode)
{
    if (existing.isEmpty()) {
        if (mode == ReverieCore::SelAdd || mode == ReverieCore::SelReplace) {
            return added;
        }
        return QVector<quint8>(added.size(), 0);
    }
    if (added.isEmpty()) {
        if (mode == ReverieCore::SelAdd || mode == ReverieCore::SelSubtract) {
            return existing;
        }
        return QVector<quint8>(existing.size(), 0);
    }
    const int n = qMin(existing.size(), added.size());
    QVector<quint8> out(n, 0);
    for (int i = 0; i < n; ++i) {
        const quint8 a = existing[i];
        const quint8 b = added[i];
        switch (mode) {
        case ReverieCore::SelAdd:
            out[i] = qMax(a, b);
            break;
        case ReverieCore::SelSubtract:
            out[i] = quint8((int(a) * (255 - int(b)) + 127) / 255);
            break;
        case ReverieCore::SelIntersect:
            out[i] = qMin(a, b);
            break;
        default:
            out[i] = b;
            break;
        }
    }
    return out;
}
static inline void flipDevice(KisPaintDeviceSP dev, bool horizontal)
{
    // exactBounds = actual content bounds (extent() includes the 256px
    // default bounds with garbage beyond the document edge)
    const QRect ext = dev->exactBounds();
    if (ext.isEmpty()) {
        return;
    }
    // Krita readBytes returns device-native RGBA bytes; RGBA8888 matches
    // that byte order exactly (ARGB32_Premultiplied would swap R/B)
    QImage img(ext.size(), QImage::Format_ARGB32_Premultiplied);
    dev->readBytes(img.bits(), ext.x(), ext.y(), ext.width(), ext.height());
    img = horizontal ? img.mirrored(true, false) : img.mirrored(false, true);
    dev->writeBytes(img.constBits(), ext.x(), ext.y(), ext.width(), ext.height());
    dev->setDirty(ext);
}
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
// Scanline polygon fill: paint mask into a w*h mask buffer.
static inline void scanlineFillPolygon(const QVector<QPoint> &pts, int w, int h, QVector<bool> &mask)
{
    mask.fill(false, size_t(w) * h);
    if (pts.size() < 3) {
        return;
    }
    int ymin = INT_MAX, ymax = -INT_MAX;
    for (const QPoint &p : pts) {
        ymin = qMin(ymin, p.y());
        ymax = qMax(ymax, p.y());
    }
    ymin = qMax(0, ymin);
    ymax = qMin(h - 1, ymax);
    for (int y = ymin; y <= ymax; ++y) {
        // Collect x intersections with polygon edges
        QVector<int> xs;
        for (int i = 0; i < pts.size(); ++i) {
            const QPoint &a = pts[i];
            const QPoint &b = pts[(i + 1) % pts.size()];
            if ((a.y() <= y && b.y() > y) || (b.y() <= y && a.y() > y)) {
                const qreal t = qreal(y - a.y()) / qreal(b.y() - a.y());
                xs.append(int(a.x() + t * (b.x() - a.x())));
            }
        }
        std::sort(xs.begin(), xs.end());
        for (int i = 0; i + 1 < xs.size(); i += 2) {
            const int x0 = qMax(0, xs[i]);
            const int x1 = qMin(w - 1, xs[i + 1]);
            for (int x = x0; x <= x1; ++x) {
                mask[size_t(y) * w + x] = true;
            }
        }
    }
}


static inline QPointF centripetalCatmullRom(const QPointF &p0, const QPointF &p1,
                                     const QPointF &p2, const QPointF &p3,
                                     qreal u)
{
    const qreal t0 = 0.0;
    const qreal t1 = t0 + std::sqrt(QLineF(p0, p1).length());
    const qreal t2 = t1 + std::sqrt(QLineF(p1, p2).length());
    const qreal t3 = t2 + std::sqrt(QLineF(p2, p3).length());
    // Degenerate intervals: coincident control points (end segments use
    // P0=P1 / P3=P2, and duplicate samples can occur at high zoom) make a
    // parameter interval zero. The division then yields NaN dab positions,
    // and Krita's bezier subdivider (getBezierCurvePoints) recurses forever
    // on NaN -> stack overflow (SIGSEGV on arm64). Fall back to the plain
    // linear point instead.
    if (!(t1 > t0) || !(t2 > t1) || !(t3 > t2)) {
        return (u < 0.5) ? p1 : p2;
    }
    const qreal t = t1 + (t2 - t1) * u;
    const QPointF a1 = (t1 - t) / (t1 - t0) * p0 + (t - t0) / (t1 - t0) * p1;
    const QPointF a2 = (t2 - t) / (t2 - t1) * p1 + (t - t1) / (t2 - t1) * p2;
    const QPointF a3 = (t3 - t) / (t3 - t2) * p2 + (t - t2) / (t3 - t2) * p3;
    const QPointF b1 = (t2 - t) / (t2 - t0) * a1 + (t - t0) / (t2 - t0) * a2;
    const QPointF b2 = (t3 - t) / (t3 - t1) * a2 + (t - t1) / (t3 - t1) * a3;
    return (t2 - t) / (t2 - t1) * b1 + (t - t1) / (t2 - t1) * b2;
}
static inline QRect layerDiffRect(const quint8 *a, const quint8 *b, int w, int h)
{
    const int rowBytes = w * 4;
    int yMin = -1;
    int yMax = -1;
    const quint8 *pa = a;
    const quint8 *pb = b;
    for (int y = 0; y < h; ++y) {
        if (memcmp(pa, pb, rowBytes) != 0) {
            if (yMin < 0) yMin = y;
            yMax = y;
        }
        pa += rowBytes;
        pb += rowBytes;
    }
    if (yMin < 0) {
        return QRect();
    }
    int xMin = w;
    int xMax = -1;
    for (int y = yMin; y <= yMax; ++y) {
        const quint32 *a32 = reinterpret_cast<const quint32 *>(a + y * rowBytes);
        const quint32 *b32 = reinterpret_cast<const quint32 *>(b + y * rowBytes);
        for (int x = 0; x < w; ++x) {
            if (a32[x] != b32[x]) {
                if (x < xMin) xMin = x;
                if (x > xMax) xMax = x;
            }
        }
    }
    return (xMin >= w) ? QRect() : QRect(xMin, yMin, xMax - xMin + 1, yMax - yMin + 1);
}

// Copy only the (x,y,w,h) sub-region out of a full-document RGBA buffer and
// write it into the layer device, then mark exactly that region dirty so the
// projection recomposites locally instead of doing a full pass.
static inline void writeRegionToDevice(KisPaintDevice *dev, const quint8 *full,
                                int docW, int docH, const QRect &r)
{
    if (!dev || r.isNull()) return;
    const int rowBytes = docW * 4;
    QByteArray sub(r.width() * r.height() * 4, Qt::Uninitialized);
    quint8 *dst = reinterpret_cast<quint8 *>(sub.data());
    const quint8 *src = full + r.y() * rowBytes + r.x() * 4;
    for (int y = 0; y < r.height(); ++y) {
        memcpy(dst, src, r.width() * 4);
        dst += r.width() * 4;
        src += rowBytes;
    }
    dev->writeBytes(reinterpret_cast<const quint8 *>(sub.constData()),
                    r.x(), r.y(), r.width(), r.height());
    dev->setDirty(r);
}
static inline void blitBgraToRgbaFast(const quint8 *src, int srcStride, quint8 *dst, int dstStride, int width, int height)
{
#if defined(__aarch64__)
    static const uint8_t swapRBMask[16] = {
        2, 1, 0, 3,
        6, 5, 4, 7,
        10, 9, 8, 11,
        14, 13, 12, 15
    };
    const uint8x16_t mask = vld1q_u8(swapRBMask);

    for (int y = 0; y < height; ++y) {
        const uint8_t *s = src + y * srcStride;
        uint8_t *d = dst + y * dstStride;
        int x = 0;
        // 4x parallel unrolled loop: 16 pixels (64 bytes) per iteration
        for (; x <= width - 16; x += 16) {
            uint8x16_t p0 = vld1q_u8(s + (x + 0) * 4);
            uint8x16_t p1 = vld1q_u8(s + (x + 4) * 4);
            uint8x16_t p2 = vld1q_u8(s + (x + 8) * 4);
            uint8x16_t p3 = vld1q_u8(s + (x + 12) * 4);

            vst1q_u8(d + (x + 0) * 4, vqtbl1q_u8(p0, mask));
            vst1q_u8(d + (x + 4) * 4, vqtbl1q_u8(p1, mask));
            vst1q_u8(d + (x + 8) * 4, vqtbl1q_u8(p2, mask));
            vst1q_u8(d + (x + 12) * 4, vqtbl1q_u8(p3, mask));
        }
        // Single vector loop: 4 pixels (16 bytes) per iteration
        for (; x <= width - 4; x += 4) {
            uint8x16_t pix = vld1q_u8(s + x * 4);
            vst1q_u8(d + x * 4, vqtbl1q_u8(pix, mask));
        }
        // Scalar tail handling: remaining 1-3 pixels
        for (; x < width; ++x) {
            uint8_t b = s[x * 4 + 0];
            uint8_t g = s[x * 4 + 1];
            uint8_t r = s[x * 4 + 2];
            uint8_t a = s[x * 4 + 3];
            d[x * 4 + 0] = r;
            d[x * 4 + 1] = g;
            d[x * 4 + 2] = b;
            d[x * 4 + 3] = a;
        }
    }
#elif defined(__ARM_NEON) || defined(__ARM_NEON__)
    for (int y = 0; y < height; ++y) {
        const uint8_t *s = src + y * srcStride;
        uint8_t *d = dst + y * dstStride;
        int x = 0;
        for (; x <= width - 8; x += 8) {
            uint8x8x4_t bgra = vld4_u8(s + x * 4);
            uint8x8x4_t rgba;
            rgba.val[0] = bgra.val[2]; // R = B
            rgba.val[1] = bgra.val[1]; // G = G
            rgba.val[2] = bgra.val[0]; // B = R
            rgba.val[3] = bgra.val[3]; // A = A
            vst4_u8(d + x * 4, rgba);
        }
        for (; x < width; ++x) {
            uint8_t b = s[x * 4 + 0];
            uint8_t g = s[x * 4 + 1];
            uint8_t r = s[x * 4 + 2];
            uint8_t a = s[x * 4 + 3];
            d[x * 4 + 0] = r;
            d[x * 4 + 1] = g;
            d[x * 4 + 2] = b;
            d[x * 4 + 3] = a;
        }
    }
#else
    for (int y = 0; y < height; ++y) {
        const quint8 *s = src + y * srcStride;
        quint8 *d = dst + y * dstStride;
        for (int x = 0; x < width; ++x) {
            quint8 b = s[x * 4 + 0];
            quint8 g = s[x * 4 + 1];
            quint8 r = s[x * 4 + 2];
            quint8 a = s[x * 4 + 3];
            d[x * 4 + 0] = r;
            d[x * 4 + 1] = g;
            d[x * 4 + 2] = b;
            d[x * 4 + 3] = a;
        }
    }
#endif
}

static inline void blitBgraToRgbaPremultipliedFast(const quint8 *src, int srcStride, quint8 *dst, int dstStride, int width, int height)
{
#if defined(__ARM_NEON) || defined(__ARM_NEON__)
    const uint16x8_t v128 = vdupq_n_u16(128);
    for (int y = 0; y < height; ++y) {
        const uint8_t *s = src + y * srcStride;
        uint8_t *d = dst + y * dstStride;
        int x = 0;
        // 8 pixels (32 bytes) per iteration
        for (; x <= width - 8; x += 8) {
            uint8x8x4_t bgra = vld4_u8(s + x * 4);
            uint8x8_t b = bgra.val[0];
            uint8x8_t g = bgra.val[1];
            uint8x8_t r = bgra.val[2];
            uint8x8_t a = bgra.val[3];

            uint16x8_t r16 = vmull_u8(r, a);
            uint16x8_t g16 = vmull_u8(g, a);
            uint16x8_t b16 = vmull_u8(b, a);

            r16 = vaddq_u16(r16, v128);
            g16 = vaddq_u16(g16, v128);
            b16 = vaddq_u16(b16, v128);

            r16 = vaddq_u16(r16, vshrq_n_u16(r16, 8));
            g16 = vaddq_u16(g16, vshrq_n_u16(g16, 8));
            b16 = vaddq_u16(b16, vshrq_n_u16(b16, 8));

            uint8x8x4_t rgba;
            rgba.val[0] = vshrn_n_u16(r16, 8);
            rgba.val[1] = vshrn_n_u16(g16, 8);
            rgba.val[2] = vshrn_n_u16(b16, 8);
            rgba.val[3] = a;

            vst4_u8(d + x * 4, rgba);
        }
        for (; x < width; ++x) {
            uint8_t b = s[x * 4 + 0];
            uint8_t g = s[x * 4 + 1];
            uint8_t r = s[x * 4 + 2];
            uint8_t a = s[x * 4 + 3];
            d[x * 4 + 0] = (uint8_t)((uint16_t(r) * a + 127) / 255);
            d[x * 4 + 1] = (uint8_t)((uint16_t(g) * a + 127) / 255);
            d[x * 4 + 2] = (uint8_t)((uint16_t(b) * a + 127) / 255);
            d[x * 4 + 3] = a;
        }
    }
#else
    for (int y = 0; y < height; ++y) {
        const quint8 *s = src + y * srcStride;
        quint8 *d = dst + y * dstStride;
        for (int x = 0; x < width; ++x) {
            uint8_t b = s[x * 4 + 0];
            uint8_t g = s[x * 4 + 1];
            uint8_t r = s[x * 4 + 2];
            uint8_t a = s[x * 4 + 3];
            d[x * 4 + 0] = (uint8_t)((uint16_t(r) * a + 127) / 255);
            d[x * 4 + 1] = (uint8_t)((uint16_t(g) * a + 127) / 255);
            d[x * 4 + 2] = (uint8_t)((uint16_t(b) * a + 127) / 255);
            d[x * 4 + 3] = a;
        }
    }
#endif
}
static inline void clipEditToSelection(QImage &edited, const QImage &original,
                                const QByteArray &selMask,
                                int offsetX, int offsetY)
{
    if (selMask.isEmpty() || edited.size() != original.size()) {
        return;
    }
    const int iw = edited.width();
    const int ih = edited.height();
    for (int y = 0; y < ih; ++y) {
        const int my = offsetY + y;
        const int stride = iw + offsetX;  // document width
        const uchar *m = reinterpret_cast<const uchar *>(selMask.constData()) +
                         size_t(my) * stride + offsetX;
        const uchar *src = original.constScanLine(y);
        uchar *dst = edited.scanLine(y);
        for (int x = 0; x < iw; ++x) {
            if (!m[x]) {
                memcpy(dst + x * 4, src + x * 4, 4);
            }
        }
    }
}
static inline int colorDistance(const QRgb &a, const QRgb &b)
{
    const int dr = qRed(a) - qRed(b);
    const int dg = qGreen(a) - qGreen(b);
    const int db = qBlue(a) - qBlue(b);
    return dr * dr + dg * dg + db * db;
}
static inline void setSelectionFromMask(ReverieCore *core, const KisImageSP &image,
                                 const QVector<quint8> &mask,
                                 int selMode)
{
    RPC_LOG("RPC setSelectionFromMask mode=%d maskPixels=%d", selMode, (int)mask.size());
    QVector<quint8> finalMask = mask;
    QVector<quint8> existing(size_t(image->width()) * image->height(), 0);
    bool hasOld = false;
    if (core && core->hasSelection()) {
        KisPixelSelectionSP ps = core->currentSelectionPixelSelection();
        if (ps) {
            ps->readBytes(existing.data(), 0, 0, image->width(), image->height());
            for (quint8 b : existing) {
                if (b > 0) {
                    hasOld = true;
                    break;
                }
            }
        }
    }
    if (selMode != ReverieCore::SelReplace && hasOld) {
        finalMask = combineSelectionMasks(existing, mask, selMode);
    } else if (selMode == ReverieCore::SelSubtract || selMode == ReverieCore::SelIntersect) {
        if (!hasOld) {
            finalMask = QVector<quint8>(mask.size(), 0);
        }
    }
    core->setSelection(selectionFromMask(image, finalMask));
}

static inline KisSelectionSP selectionFromMask(const KisImageSP &image,
                                        const QVector<quint8> &mask,
                                        bool fullSelect)
{
    KisSelectionSP sel = new KisSelection(
        new KisSelectionDefaultBounds(image->projection()),
        toQShared(new KisImageResolutionProxy(image)));
    KisPixelSelectionSP ps = sel->pixelSelection();
    const int iw = image->width();
    const int ih = image->height();
    if (fullSelect) {
        // Fast path: the whole document is selected (e.g. a magic-wand tap
        // on a uniform background). One rect select instead of a per-row
        // span scan over all 2M pixels.
        ps->select(QRect(0, 0, iw, ih), OPACITY_OPAQUE_U8);
        return sel;
    }
    // Write the mask directly: KisPixelSelection's device is alpha8 (one
    // byte per pixel), so the 0/255 mask is already in device format - one
    // writeBytes replaces thousands of ps->select calls (~1.7ms each - they
    // build a KisFillPainter and invalidate the thumbnail), which cost
    // seconds on the phone for complex masks
    QElapsedTimer st;
    st.start();
    ps->writeBytes(mask.constData(), 0, 0, iw, ih);
    ps->setDirty(QRect(0, 0, iw, ih));
    RPC_LOG("RPC selFromMask writeBytes time=%ldms", long(st.elapsed()));
    return sel;
}

// FX filter preview cases (19-34); defined in ReverieCoreFilterPreviewFx.cpp
void applyFilterFxCases(QImage &img, int w, int h, int filterType,
                        double p1, double p2, double p3, double p4);

// Paintop registration hooks exported by the bundled kritadefaultpaintops_static lib
extern "C" {
void krita_register_default_paintops();
void krita_register_colorsmudge_paintop();
void krita_register_roundmarker_paintop();
void krita_register_spray_paintop();
void krita_register_sketch_paintop();
void krita_register_deform_paintop();
void krita_register_filter_paintop();
void krita_register_grid_paintop();
void krita_register_experiment_paintop();
void krita_register_particle_paintop();
void krita_register_curve_paintop();
void krita_register_tangentnormal_paintop();
void krita_register_hairy_paintop();
void krita_register_hatching_paintop();
void krita_register_mypaint_paintop();
void krita_mypaint_set_pigment_mixer(void (*)(float, float, float, float, float *, float *, float *));
void krita_register_colorspaces_extensions();
class KisPaintOpPreset;
KisPaintOpPreset* krita_create_mypaint_preset(const QString &fileName);
}

void registerPigmentMixing();
void applyPigmentComposite(QString &op, const KisPaintDeviceSP &device);
void registerCoreFilters();
void registerReverieRegistryFilters();
void registerReverieGenerators();

namespace reverie::ink { struct Drawing; struct Stroke; struct Region; }
reverie::ink::Region vectorSelectionRegion(KisSelectionSP selection, const QRect &canvas);
KUndo2Command *makeVectorSelectionCommand(KisNodeSP source, KisNodeSP dest, KisSelectionSP selection,
                                         const QRect &canvas, bool cut, bool &success);
bool renderVectorRegion(const reverie::ink::Drawing &drawing, KisPaintDeviceSP dev, const QRect &dirty);
std::shared_ptr<const reverie::ink::Drawing> finishVectorTrim(
    const std::shared_ptr<VectorBrushStroke> &live, const reverie::ink::Drawing &before,
    const float *samples, int count, float radius, QRect &dirty, bool localErase);
bool paintVectorBrush(reverie::ink::Stroke &line, bool bridge, const reverie::ink::Drawing &before,
                      const KisPaintOpPresetSP &preset, const KisResourcesInterfaceSP &resources,
                      KisImageSP image, float size, const QColor &secondary,
                      const std::shared_ptr<VectorBrushStroke> &live);
KisPaintOpPresetSP loadVectorPreset(const QByteArray &data, const KisResourcesInterfaceSP &resources);

// Vector metadata accompanies the same pixel command on both undo and redo.
KUndo2Command *makeVectorMirrorCommand(KisNodeSP node, bool horizontal, const QRect &bounds);
KUndo2Command *makeVectorRasterizeCommand(KisNodeSP node);

/** 新图层插入位置判定（定义于 ReverieCoreLayers.cpp，调整层等域复用） */
void currentInsertPosition(const QVector<ReverieCore::LayerEntry> &layers, int current,
                           KisNodeSP &above, KisNodeSP &parent, KisImageSP image);

/** 若新图层插入在"基底/剪切层"与"上方紧邻的剪切蒙版层"之间, 自动为其开启剪切蒙版,
 *  防止新层打断既有剪切蒙版链（定义于 ReverieCoreLayers.cpp，调整层等域复用） */
void applyAutoClipIfBetweenClipped(KisNodeSP newNode, const KisNodeSP &above);

class KisMaskingBrushRenderer;

// ---- 蒙版笔/试画板共享的笔画 job 执行与蒙版投影（定义见 ReverieCoreStroke.cpp）----

/** 保序并行笔刷 job 执行器（主画布 flushStrokeBatch 与试画板 scratchpadRunJobs 共用）:
 *  连续 CONCURRENT 条带 >= 3 条（或 2 条且 brushSize >= 96px）时在后台池 fork-join,
 *  其余按序串行; 跑完即 delete job。空列表零开销。 */
void reverieRunStrokeJobsBatch(const QVector<KisRunnableStrokeJobData *> &jobs, qreal brushSize = 0.0);

/** 蒙版笔脏区投影: 把 KisMaskedFreehandStrokePainter::takeDirtyRegion() 的矩形先做
 *  相交合并（上限 8 块, 规则见 DirtyRectList.h）再逐并集调一次
 *  KisMaskingBrushRenderer::updateProjection（上游实现是"copyAreaOptimized 整块覆盖
 *  笔画像素 + 重算蒙版合成"的幂等重算, 非增量叠加, 合并安全且省去重叠区域的重复
 *  合成）。返回重算区域并集供调用方标脏; renderer 为空/脏区为空返回空矩形。 */
QRect reverieMaskingBrushUpdateProjection(KisMaskingBrushRenderer *renderer,
                                          const QVector<QRect> &dirty,
                                          reverie::DirtyRectList *outCoalesced = nullptr);

/** 导出 .kra 时逐层内嵌的 sRGB ICC 档案（定义于 ReverieCoreIccData.cpp）。
 *  Android 侧色彩空间是 KoSimpleColorSpace，profile()->rawData() 恒为空，
 *  拿不到可写的 ICC，只能用这份内置数据。 */
const unsigned char *reverieDefaultSrgbIccData();
int reverieDefaultSrgbIccSize();

/** 上面那份 ICC 的 profile 名（ICP desc = "sRGB built-in"）。
 *  maindoc.xml 的 IMAGE profile 属性必须写同名值，桌面 Krita 才会让图像与
 *  图层落在同一个色彩空间上（桌面启动时注册了同名 lcms 内置 sRGB）。 */
const char *reverieDefaultSrgbIccName();

class KisResourcesInterface;

/** 掩膜设备是否退化为纯 alpha 语义 (Android 缺 lcms2/Gray ICC, GrayA 查询为空时
 *  回退 alpha8, 见 ReverieMaskingBrushRenderer.cpp 文件头)。两处蒙版预设创建点
 * (主画布/试画板) 在 createMaskingPreset 后用它决定是否做灰度适配。 */
bool reverieMaskingBrushMaskIsAlpha();

/** 构造用于目标设备的涂色 KoColor。alpha8 蒙版设备 (原生 KisTransparencyMask)
 *  按 gray*alpha 直接写单通道 (与 PixelAlpha::applyMaskModulation 因子一致):
 *  Android 无 GrayA/lcms2, RGBA8->ALPHA8 无色彩转换路径, 不能走 KoColor(QColor,cs)
 *  的 fromQColor (仅取 alpha, 不透明黑会反相成白)。非 alpha8 设备原样 KoColor(c,cs)。
 *  定义于 ReverieCoreLayerOps.cpp。 */
KoColor reveriePaintColorForDevice(const QColor &c, const KoColorSpace *cs);

/** alpha8 掩膜下的蒙版副笔刷灰度适配: IMAGESTAMP 副笔刷在 alpha8 的
 *  paintDevice→convertFromQImage 路径下 RGB 灰度被丢弃 (KoAlphaColorSpace::fromQColor
 *  只写 alpha), 形状全在灰度、alpha 恒 255 的笔尖会退化成 alpha=255 实心方块蒙版,
 *  把主笔画减空/切出硬边。本函数克隆副笔刷并把笔尖灰度 (qGray*alpha) 烘焙进 alpha
 *  通道 (白色 + 新 alpha, 与上游 GrayA 掩膜 preprocessMask = gray*alpha 语义一致),
 *  更换 filename+md5 指向克隆并注册进 resources, 再把 preset settings 的
 *  brush_definition 属性改指克隆 (brushApplication 显式保持 IMAGESTAMP, 见实现内
 *  注释)。非 alpha8 掩膜 / 非 IMAGESTAMP / 解析失败时原样返回 (走原有回退路径)。
 *  定义于 ReverieMaskingBrushRenderer.cpp。 */
KisPaintOpPresetSP adaptMaskingPresetForAlpha8Mask(KisPaintOpPresetSP maskingPreset,
                                                   bool maskIsAlpha,
                                                   KisResourcesInterface *resources);

class KisBrushBasedPaintOpSettings;
class KisBrush;
template <typename T> class QSharedPointer;
typedef QSharedPointer<KisBrush> KisBrushSP;

void clearReverieMaskingBrushCloneCache();

/** 将 kpp <Brush> 定义属性（spacing/autoSpacing/色彩调整/brushApplication）
 *  注入到 settings 绑定的运行时 KisBrush 对象。
 *  覆盖主预设与 createMaskingPreset() 创建的遮罩副预设。定义于 ReverieCoreBrush.cpp。 */
void injectBrushDefinitionProperties(KisBrushBasedPaintOpSettings *bs,
                                     const KisResourcesInterfaceSP &resources);

/** 保护后台并行/笔画任务调用: 捕获 C++ 异常并打日志, 防止跨越 QFuture/JNI 触发 std::terminate */
template <typename Fn>
inline void reverieCallSafely(const char *context, Fn &&fn)
{
    try {
        std::forward<Fn>(fn)();
    } catch (const std::exception &e) {
        qWarning("ReverieCore: %s threw exception: %s", context, e.what());
    } catch (...) {
        qWarning("ReverieCore: %s threw unknown exception", context);
    }
}

#endif // REVERIECORE_INTERNAL_H
