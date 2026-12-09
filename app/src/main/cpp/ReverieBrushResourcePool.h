// SPDX-License-Identifier: GPL-3.0-or-later
#ifndef REVERIE_BRUSH_RESOURCE_POOL_H
#define REVERIE_BRUSH_RESOURCE_POOL_H

#include <KisResourcesInterface.h>
#include <KoResource.h>
#include <QHash>
#include <QRecursiveMutex>
#include <QSet>
#include <QString>
#include <QStringList>
#include <QVector>
#include <QWeakPointer>
#include <list>

class KisBrush;
typedef QSharedPointer<KisBrush> KisBrushSP;

/**
 * Custom KisResourcesInterface implementation for ReveriePaint:
 * - Indexes brush/pattern directories lazily on startup without decoding images.
 * - Stores each decoded KisBrush/KoPattern as a SINGLE instance indexed by multiple
 *   aliases (no clone() duplication per alias).
 * - Enforces a byte-budgeted LRU cache and pins resources used by the active preset.
 */
class ReverieBrushResourcePool : public KisResourcesInterface
{
public:
    explicit ReverieBrushResourcePool(qint64 budgetBytes = 48LL * 1024 * 1024);
    ~ReverieBrushResourcePool() override;

    void setSelfWeak(const QWeakPointer<ReverieBrushResourcePool> &self) { m_selfWeak = self; }

    void setBudgetBytes(qint64 bytes);
    qint64 budgetBytes() const;
    qint64 totalBytes() const;
    int cachedCount() const;

    /** Index filenames in brushDir / patternDir without decoding any file. */
    int indexBrushDir(const QString &dirPath);
    int indexPatternDir(const QString &dirPath);

    /** Check whether a resource with matching alias or MD5 is already cached in memory. */
    bool hasResource(const QString &type, const QStringList &names, const QString &md5Hex = QString()) const;

    /** Add or deduplicate a single resource instance with optional aliases. */
    void addResource(const QString &type,
                     const KoResourceSP &res,
                     const QStringList &extraAliases = QStringList(),
                     const QString &md5Hex = QString(),
                     bool pin = false);

    /** Load (or hit cache for) a brush or pattern by name/path across indexed dirs. */
    bool loadResourceByName(const QString &baseName);

    /** Lookup helpers queried from PoolSourceAdapter & ReverieCoreBrush. */
    QVector<KoResourceSP> findByMd5(const QString &type, const QString &md5) const;
    QVector<KoResourceSP> findByFilename(const QString &type, const QString &filename) const;
    QVector<KoResourceSP> findByName(const QString &type, const QString &name) const;

    /** Signature rescue for injectBrushDefinitionProperties. Triggers lazy disk load if needed. */
    KisBrushSP findBrushBySignature(const QString &md5, const QString &filename) const;

    /** True if the exact KoResource pointer is currently owned by the pool. */
    bool containsPointer(const KoResourceSP &res) const;

    /** Pin active preset's resources against LRU eviction; unpins everything else. */
    void setPinnedResources(const QSet<const KoResource *> &ptrs);

    /** Pin cached entries matching active preset signatures without loading from disk. */
    void pinActiveSignatures(const QSet<const KoResource *> &ptrs,
                             const QStringList &brushMd5s,
                             const QStringList &brushFiles,
                             const QStringList &patternMd5s,
                             const QStringList &patternFiles);

    /** Trim cached resources: aggressive evicts all non-pinned; non-aggressive halves budget. */
    void trim(bool aggressive);

protected:
    ResourceSourceAdapter *createSourceImpl(const QString &type) const override;

private:
    class PoolSourceAdapter;

    struct Entry {
        quint64 id = 0;
        QString type;
        KoResourceSP resource;
        QStringList aliasKeys;
        QString md5Key;
        qint64 estimatedBytes = 0;
        bool pinned = false;
    };

    struct TypeMaps {
        QHash<QString, quint64> byAlias;
        QHash<QString, quint64> byMd5;
    };

    static QStringList buildAliasKeys(const QString &type, const QStringList &rawNames);
    static qint64 estimateResourceBytes(const QString &type, const KoResourceSP &res, qint64 fileBytesHint = 0);

    QString findDiskFileLocked(const QString &type, const QString &query) const;
    KoResourceSP loadDiskResourceLocked(const QString &type, const QString &fullPath, const QStringList &extraAliases) const;
    void addResourceLocked(const QString &type,
                           const KoResourceSP &res,
                           const QStringList &extraAliases,
                           const QString &md5Hex,
                           bool pin,
                           qint64 fileBytesHint) const;
    void touchLocked(quint64 entryId) const;
    void removeEntryLocked(quint64 entryId) const;
    void evictToLimitLocked(qint64 maxBytes) const;

    KisResourcesInterfaceSP selfInterface() const;

    QWeakPointer<ReverieBrushResourcePool> m_selfWeak;
    mutable QRecursiveMutex m_mutex;

    QString m_brushDir;
    QString m_patternDir;
    QHash<QString, QString> m_brushIndex;   // normalized alias -> full path
    QHash<QString, QString> m_patternIndex; // normalized alias -> full path

    mutable qint64 m_budgetBytes = 48LL * 1024 * 1024;
    mutable qint64 m_totalBytes = 0;
    mutable quint64 m_nextId = 1;
    mutable std::list<quint64> m_lruOrder; // front = MRU, back = LRU
    mutable QHash<quint64, std::list<quint64>::iterator> m_lruIter;
    mutable QHash<quint64, Entry> m_entries;
    mutable QHash<QString, TypeMaps> m_maps;
    mutable QHash<const KoResource *, quint64> m_byPtr;
};

#endif // REVERIE_BRUSH_RESOURCE_POOL_H
