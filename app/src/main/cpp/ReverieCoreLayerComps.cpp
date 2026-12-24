/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
#include "ReverieCoreInternal.h"
#include <QScopeGuard>
#include <memory>
#include <vector>

namespace {
struct Change {
    int index;
    bool visible;
    quint8 opacity;
    QString blend;
};

// Keys are project UUIDs. Missing layers were created after the comp without auto-add.
// Validate the entire change set before touching any node, including animated opacity.
bool resolve(const QVector<ReverieCore::LayerEntry> &layers, const QString &json,
             const KoColorSpace *cs, QVector<Change> &changes)
{
    const auto states = QJsonDocument::fromJson(json.toUtf8()).object();
    bool matched = false;
    for (int i = 0; i < layers.size(); ++i) {
        const auto &entry = layers[i];
        if (!entry.node || entry.uuid.isEmpty()) return false;
        const auto value = states.value(entry.uuid);
        matched |= !value.isUndefined();
        Change target{i, value.toBool(false), entry.node->opacity(), entry.node->compositeOpId()};
        if (value.isArray()) {
            const auto props = value.toArray();
            const int opacity = props.at(1).toInt(-1);
            const QString blend = props.at(2).toString();
            if (props.size() != 3 || !props.at(0).isBool() || opacity < 0 || opacity > 255) return false;
            target.visible = props.at(0).toBool();
            if (!entry.background) {
                target.opacity = quint8(opacity);
                if (blend != target.blend && !cs->hasCompositeOp(blend)) return false;
                target.blend = blend;
            }
        } else if (!value.isBool() && !value.isUndefined()) {
            return false;
        }
        if (target.visible != entry.visible || target.opacity != entry.node->opacity() ||
            target.blend != entry.node->compositeOpId()) {
            changes.append(target);
        }
    }
    return matched;
}

// The same Krita commands drive both paths. Only an explicit switch pushes to the undo store.
template<typename Submit>
void changeProperties(QVector<ReverieCore::LayerEntry> &layers, const QVector<Change> &changes,
                      KisImageSP image, const QColor &background, Submit submit)
{
    for (const auto &target : changes) {
        auto &entry = layers[target.index];
        KisNodeSP node(entry.node);
        if (entry.visible != target.visible) {
            submit(new ReverieNodeVisibleCommand(node, target.visible, kundo2_i18n("Layer Visibility")));
            entry.visible = target.visible;
            if (entry.background) {
                image->setDefaultProjectionColor(KoColor(target.visible ? background : QColor(Qt::transparent),
                                                         image->colorSpace()));
            }
        }
        if (node->opacity() != target.opacity) submit(new KisNodeOpacityCommand(node, target.opacity));
        if (node->compositeOpId() != target.blend) submit(new KisNodeCompositeOpCommand(node, target.blend));
    }
}
} // namespace

int ReverieCore::applyLayerComp(const QString &states, const QString &label)
{
    if (!m_document || m_document->locked() || m_drawing || m_collabActive || soloActive() ||
        isTransformPreviewOpen() || !m_undoCaptureEnabled || m_macroDepth != 0) return -1;
    QVector<Change> changes;
    if (!resolve(m_layers, states, m_document->colorSpace(), changes)) return -1;
    if (changes.isEmpty()) return 0;
    beginUndoMacro(label);
    {
        const auto close = qScopeGuard([&] { endUndoMacro(); });
        std::lock_guard<std::mutex> lock(m_layerMirrorMutex);
        changeProperties(m_layers, changes, m_document, m_backgroundColor,
                         [&](KUndo2Command *cmd) { pushUndoCommand(cmd); });
    }
    recompositeProjection();
    markDirty();
    return 1;
}

bool ReverieCore::renderLayerCompPng(const QString &states, const QString &path, int maxEdge)
{
    if (!m_document || m_document->locked() || m_drawing || m_collabActive || soloActive() ||
        isTransformPreviewOpen() || m_macroDepth != 0 || path.isEmpty() || maxEdge < 0) return false;
    QVector<Change> changes;
    if (!resolve(m_layers, states, m_document->colorSpace(), changes)) return false;
    // The book only needs a screen-sized page. Sample straight from the projection
    // instead of allocating a second full-canvas buffer for every page.
    auto render = [&]() -> QImage {
        if (m_infiniteCanvas) return renderInfiniteComposite(maxEdge, true);
        const QSize size(m_document->width(), m_document->height());
        if (maxEdge == 0 || qMax(size.width(), size.height()) <= maxEdge) return renderMergedQImage();
        const QSize scaled = size.scaled(maxEdge, maxEdge, Qt::KeepAspectRatio).expandedTo(QSize(1, 1));
        QImage page(scaled, QImage::Format_RGBA8888_Premultiplied);
        if (page.isNull()) return {};
        page.fill(Qt::transparent);
        if (!renderDocumentThumb(page.width(), page.height(), page.bits(), page.bytesPerLine())) return {};
        return page;
    };
    QImage img;
    if (changes.isEmpty()) {
        img = render();
    } else {
        std::vector<std::unique_ptr<KUndo2Command>> commands;
        commands.reserve(3 * changes.size());
        const auto background = m_document->defaultProjectionColor();
        {
            std::lock_guard<std::mutex> lock(m_layerMirrorMutex);
            m_layerCompMirror.reserve(m_layers.size());
            for (const auto &e : m_layers) {
                m_layerCompMirror.append({e.visible, e.node->opacity(), e.node->compositeOpId()});
            }
        }
        // Never hold the snapshot mutex over projection, encoding or disk I/O.
        const auto restore = qScopeGuard([&] {
            m_document->barrierLock();
            for (auto it = commands.rbegin(); it != commands.rend(); ++it) (*it)->undo();
            for (const auto &change : changes) {
                m_layers[change.index].visible = m_layerCompMirror.at(change.index).visible;
            }
            m_document->setDefaultProjectionColor(background);
            m_document->unlock();
            {
                std::lock_guard<std::mutex> lock(m_layerMirrorMutex);
                m_layerCompMirror.clear();
            }
            recompositeProjection();
        });
        {
            m_document->barrierLock();
            const auto unlock = qScopeGuard([&] { m_document->unlock(); });
            changeProperties(m_layers, changes, m_document, m_backgroundColor, [&](KUndo2Command *cmd) {
                commands.emplace_back(cmd);
                cmd->redo();
            });
        }
        recompositeProjection();
        img = render();
    }
    return writePng(std::move(img), path);
}
