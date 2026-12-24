/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * ReverieCoreAdjustment.cpp - 非破坏性调整图层 (真 KisAdjustmentLayer)
 *
 * 创建/配置编辑/配置回读。滤镜 ID 约定 reverie-f<type> (见 ReverieCoreFilterRegistry.cpp),
 * 配置属性 reverieType/p1..p4/lut(QByteArray, 仅曲线 LUT 与渐变映射使用)。
 */
#include "ReverieCoreInternal.h"
#include "RenderLockGate.h"

#include <filter/kis_filter.h>
#include <filter/kis_filter_registry.h>
#include <filter/kis_filter_configuration.h>
#include <KisResourcesInterface.h>
#include <KisGlobalResourcesInterface.h>
#include <kis_adjustment_layer.h>
#include <kis_image.h>
#include <QJsonDocument>
#include <QJsonObject>

KisFilterConfigurationSP ReverieCore::reverieMakeConfig(int filterType, double p1, double p2, double p3, double p4,
                                           const QByteArray &lut)
{
    KisFilterSP filter = KisFilterRegistry::instance()->get(QStringLiteral("reverie-f%1").arg(filterType));
    if (!filter) {
        return nullptr;
    }
    KisFilterConfigurationSP config = filter->factoryConfiguration(KisGlobalResourcesInterface::instance());
    if (!config) {
        return nullptr;
    }
    config->setProperty("reverieType", filterType);
    config->setProperty("p1", p1);
    config->setProperty("p2", p2);
    config->setProperty("p3", p3);
    config->setProperty("p4", p4);
    if (!lut.isEmpty()) {
        config->setProperty("lut", lut);
    }
    return config->cloneWithResourcesSnapshot();
}

bool ReverieCore::createAdjustmentLayer(const QString &name, int filterType,
                                        double p1, double p2, double p3, double p4,
                                        const QByteArray &lut, GroupInsertion insertion)
{
    KisImageSP image = m_document;
    if (!image || (m_collabActive && !m_collabSuppressEmit)) {
        return false;
    }
    if (!m_previewTransactions.isEmpty() || m_previewTransaction) {
        cancelTransformPreview();
    }
    const int count = m_layers.size();
    QString finalName = name;
    if (finalName.isEmpty()) {
        finalName = QString("调整图层 %1").arg(count);
    }
    KisFilterConfigurationSP config = reverieMakeConfig(filterType, p1, p2, p3, p4, lut);
    if (!config) {
        return false;
    }

    KisNodeSP above;
    KisNodeSP parent;
    currentInsertPosition(m_layers, m_currentLayer, above, parent, image, insertion);

    KisAdjustmentLayerSP node = new KisAdjustmentLayer(image, finalName, config, nullptr);
    applyAutoClipIfBetweenClipped(node, above);
    pushUndoCommand(new KisImageLayerAddCommand(image, node, parent, above));
    recompositeProjection();
    syncLayersFromImage();
    const int idx = indexOfNode(node.data());
    if (idx < 0) return false;
    m_currentLayer = idx;
    markDirty();
    return true;
}

namespace {
// 调整层配置变更的撤销命令: undo/redo 各自恢复旧/新配置并刷新投影。
class ReverieAdjustmentConfigCommand : public KUndo2Command
{
public:
    ReverieAdjustmentConfigCommand(KisImageWSP image, KisAdjustmentLayer *layer,
                                   KisFilterConfigurationSP oldCfg, KisFilterConfigurationSP newCfg)
        : KUndo2Command(kundo2_i18n("调整层配置"))
        , m_image(image)
        , m_layer(layer)
        , m_old(oldCfg)
        , m_new(newCfg)
        , m_firstRedo(true)
    {
    }

    void redo() override
    {
        // KUndo2QStack::push calls redo() while m_image->barrierLock() is held.
        // Calling waitForDone() during initial push causes an infinite deadlock.
        if (m_firstRedo) {
            m_firstRedo = false;
            return;
        }
        if (m_layer && m_new) {
            m_layer->setFilter(m_new);
            refresh();
        }
    }

    void undo() override
    {
        if (m_layer && m_old) {
            m_layer->setFilter(m_old);
            refresh();
        }
    }

private:
    void refresh()
    {
        if (m_image) {
            m_image->refreshGraphAsync();
            m_image->waitForDone();
        }
    }

    KisImageWSP m_image;
    QPointer<KisAdjustmentLayer> m_layer;
    KisFilterConfigurationSP m_old;
    KisFilterConfigurationSP m_new;
    bool m_firstRedo;
};
} // namespace

bool ReverieCore::setAdjustmentLayerConfig(int index, int filterType,
                                           double p1, double p2, double p3, double p4,
                                           const QByteArray &lut,
                                           bool recordUndo,
                                           const QString &origConfigJson)
{
    if (index < 0 || index >= m_layers.size()) {
        return false;
    }
    auto *layer = dynamic_cast<KisAdjustmentLayer *>(m_layers[index].node);
    if (!layer) {
        return false;
    }
    KisFilterConfigurationSP newCfg = reverieMakeConfig(filterType, p1, p2, p3, p4, lut);
    if (!newCfg) {
        return false;
    }
    KisFilterConfigurationSP oldCfg = layer->filter();

    const auto matchesNewConfig = [&](const KisFilterConfigurationSP &cfg) {
        return cfg && cfg->getProperty("reverieType").toInt() == filterType
            && qFuzzyCompare(cfg->getProperty("p1").toDouble(), p1)
            && qFuzzyCompare(cfg->getProperty("p2").toDouble(), p2)
            && qFuzzyCompare(cfg->getProperty("p3").toDouble(), p3)
            && qFuzzyCompare(cfg->getProperty("p4").toDouble(), p4)
            && cfg->getProperty("lut").toByteArray() == lut;
    };
    const bool previewMatches = matchesNewConfig(oldCfg);
    if (!recordUndo && previewMatches) {
        return true;
    }

    if (!recordUndo) {
        layer->setFilter(newCfg);
        layer->setDirty();
        // 锁住 (对称笔画撤销宏) 时只入队不等, 否则卡死 (见 RenderLockGate.h)。
        if (m_document && reverie::mayWaitForImage(m_document->locked())) {
            m_document->waitForDone();
        }
        markDirty();
        return true;
    }

    // 若给出了面板进入时的原始快照 JSON, 优先以该原始快照作为 undo 的 oldCfg,
    // 使得拖动滑块完成后的单个 Undo 能够直接完整回退到进入面板前的状态
    if (!origConfigJson.isEmpty()) {
        QJsonParseError err;
        QJsonDocument doc = QJsonDocument::fromJson(origConfigJson.toUtf8(), &err);
        if (err.error == QJsonParseError::NoError && doc.isObject()) {
            QJsonObject o = doc.object();
            const int oType = o["type"].toInt();
            const double op1 = o["p1"].toDouble();
            const double op2 = o["p2"].toDouble();
            const double op3 = o["p3"].toDouble();
            const double op4 = o["p4"].toDouble();
            QByteArray oLut;
            if (o.contains("lut")) {
                oLut = QByteArray::fromBase64(o["lut"].toString().toLatin1());
            }
            if (KisFilterConfigurationSP origCfg = reverieMakeConfig(oType, op1, op2, op3, op4, oLut)) {
                oldCfg = origCfg;
            }
        }
    }

    layer->setFilter(newCfg);
    // 预览已写入最终值时仍需记录撤销；返回原值时只恢复画面，不增加空撤销。
    if (!matchesNewConfig(oldCfg)) {
        pushUndoCommand(new ReverieAdjustmentConfigCommand(m_document, layer, oldCfg, newCfg));
    } else if (previewMatches) {
        return true;
    }
    if (m_document) {
        m_document->refreshGraphAsync();
        // 锁住 (对称笔画撤销宏) 时只入队不等, 否则卡死 (见 RenderLockGate.h)。
        if (reverie::mayWaitForImage(m_document->locked())) {
            m_document->waitForDone();
        }
    }
    syncLayersFromImage();
    markDirty();
    return true;
}

bool ReverieCore::previewAdjustmentLayerConfig(int index, int filterType,
                                               double p1, double p2, double p3, double p4,
                                               const QByteArray &lut)
{
    return setAdjustmentLayerConfig(index, filterType, p1, p2, p3, p4, lut, false);
}

QString ReverieCore::getAdjustmentLayerConfig(int index)
{
    if (index < 0 || index >= m_layers.size()) {
        return QString();
    }
    auto *layer = dynamic_cast<KisAdjustmentLayer *>(m_layers[index].node);
    if (!layer || !layer->filter()) {
        return QString();
    }
    const KisFilterConfigurationSP cfg = layer->filter();
    QJsonObject obj;
    obj["type"] = cfg->getProperty("reverieType").toInt();
    obj["p1"] = cfg->getProperty("p1").toDouble();
    obj["p2"] = cfg->getProperty("p2").toDouble();
    obj["p3"] = cfg->getProperty("p3").toDouble();
    obj["p4"] = cfg->getProperty("p4").toDouble();
    const QByteArray lut = cfg->getProperty("lut").toByteArray();
    if (!lut.isEmpty()) {
        obj["lut"] = QString::fromLatin1(lut.toBase64());
    }
    return QString::fromUtf8(QJsonDocument(obj).toJson(QJsonDocument::Compact));
}
