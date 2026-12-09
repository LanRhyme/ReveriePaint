// SPDX-License-Identifier: GPL-3.0-or-later

#include "ReverieBrushResourcePool.h"

#include <KisResourceTypes.h>
#include <KoPattern.h>
#include <kis_abr_brush.h>
#include <kis_abr_brush_collection.h>
#include <kis_brush.h>
#include <kis_gbr_brush.h>
#include <kis_imagepipe_brush.h>
#include <kis_png_brush.h>
#include <kis_svg_brush.h>

#include <QBuffer>
#include <QCryptographicHash>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QImage>
#include <QMutexLocker>
#include <QUrl>

#if defined(Q_OS_ANDROID)
#include <android/log.h>
#define RPOOL_LOG(...) __android_log_print(ANDROID_LOG_INFO, "ReverieCore", __VA_ARGS__)
#else
#include <cstdio>
#define RPOOL_LOG(...) do { std::fprintf(stderr, __VA_ARGS__); std::fprintf(stderr, "\n"); } while (0)
#endif

namespace {

constexpr qint64 kMinBudgetBytes = 16LL * 1024 * 1024;
constexpr qint64 kMaxBudgetBytes = 128LL * 1024 * 1024;
constexpr qint64 kMaxSingleDiskResourceBytes = 32LL * 1024 * 1024;

QStringList normalizedQueryKeys(const QString &type, const QString &raw)
{
    QStringList out;
    auto pushUnique = [&out](const QString &k) {
        const QString lower = k.trimmed().toLower();
        if (!lower.isEmpty() && !out.contains(lower)) {
            out.append(lower);
        }
    };

    const QString trimmed = raw.trimmed();
    if (trimmed.isEmpty()) return out;

    const QString clean = QUrl::fromPercentEncoding(trimmed.toUtf8());
    const QString bare = QFileInfo(clean).fileName();
    const QString bareRaw = QFileInfo(trimmed).fileName();
    const QString stem = QFileInfo(bare).completeBaseName();

    pushUnique(trimmed);
    pushUnique(clean);
    pushUnique(bareRaw);
    pushUnique(bare);
    pushUnique(stem);

    if (type == ResourceType::Patterns && !bare.isEmpty()) {
        if (bare.endsWith(QLatin1String(".pat"), Qt::CaseInsensitive)) {
            const QString noPat = bare.left(bare.length() - 4);
            pushUnique(noPat);
        } else {
            pushUnique(bare + QLatin1String(".pat"));
        }
    }
    return out;
}

bool looksLikeBrushExtension(const QString &name)
{
    return name.endsWith(QLatin1String(".gbr"), Qt::CaseInsensitive) ||
           name.endsWith(QLatin1String(".gih"), Qt::CaseInsensitive) ||
           name.endsWith(QLatin1String(".png"), Qt::CaseInsensitive) ||
           name.endsWith(QLatin1String(".svg"), Qt::CaseInsensitive) ||
           name.endsWith(QLatin1String(".abr"), Qt::CaseInsensitive);
}

} // namespace

class ReverieBrushResourcePool::PoolSourceAdapter final : public KisResourcesInterface::ResourceSourceAdapter
{
public:
    PoolSourceAdapter(const ReverieBrushResourcePool *pool, const QString &type)
        : KisResourcesInterface::ResourceSourceAdapter(type)
        , m_pool(pool)
        , m_type(type)
    {
    }

    QVector<KoResourceSP> resourcesForFilename(const QString &filename) const override
    {
        return m_pool ? m_pool->findByFilename(m_type, filename) : QVector<KoResourceSP>();
    }

    QVector<KoResourceSP> resourcesForName(const QString &name) const override
    {
        return m_pool ? m_pool->findByName(m_type, name) : QVector<KoResourceSP>();
    }

    QVector<KoResourceSP> resourcesForMD5(const QString &md5) const override
    {
        return m_pool ? m_pool->findByMd5(m_type, md5) : QVector<KoResourceSP>();
    }

    KoResourceSP fallbackResource() const override
    {
        return KoResourceSP();
    }

private:
    const ReverieBrushResourcePool *m_pool;
    QString m_type;
};

ReverieBrushResourcePool::ReverieBrushResourcePool(qint64 budgetBytes)
    : m_budgetBytes(qBound(kMinBudgetBytes, budgetBytes, kMaxBudgetBytes))
{
}

ReverieBrushResourcePool::~ReverieBrushResourcePool() = default;

KisResourcesInterface::ResourceSourceAdapter *ReverieBrushResourcePool::createSourceImpl(const QString &type) const
{
    return new PoolSourceAdapter(this, type);
}

KisResourcesInterfaceSP ReverieBrushResourcePool::selfInterface() const
{
    QSharedPointer<ReverieBrushResourcePool> strong = m_selfWeak.toStrongRef();
    return strong.staticCast<KisResourcesInterface>();
}

void ReverieBrushResourcePool::setBudgetBytes(qint64 bytes)
{
    QMutexLocker locker(&m_mutex);
    m_budgetBytes = qBound(kMinBudgetBytes, bytes, kMaxBudgetBytes);
    evictToLimitLocked(m_budgetBytes);
}

qint64 ReverieBrushResourcePool::budgetBytes() const
{
    QMutexLocker locker(&m_mutex);
    return m_budgetBytes;
}

qint64 ReverieBrushResourcePool::totalBytes() const
{
    QMutexLocker locker(&m_mutex);
    return m_totalBytes;
}

int ReverieBrushResourcePool::cachedCount() const
{
    QMutexLocker locker(&m_mutex);
    return m_entries.size();
}

int ReverieBrushResourcePool::indexBrushDir(const QString &dirPath)
{
    QMutexLocker locker(&m_mutex);
    m_brushDir = dirPath;
    m_brushIndex.clear();
    if (dirPath.isEmpty()) return 0;

    QDir dir(dirPath);
    if (!dir.exists()) return 0;

    const QStringList files = dir.entryList(
        QStringList() << QStringLiteral("*.gbr") << QStringLiteral("*.gih")
                      << QStringLiteral("*.png") << QStringLiteral("*.svg")
                      << QStringLiteral("*.jpg") << QStringLiteral("*.jpeg")
                      << QStringLiteral("*.abr"),
        QDir::Files, QDir::Name);
    for (const QString &base : files) {
        const QString fullPath = dir.filePath(base);
        const QString lower = base.toLower();
        m_brushIndex.insert(lower, fullPath);
        const QString stem = QFileInfo(base).completeBaseName().toLower();
        if (!stem.isEmpty() && !m_brushIndex.contains(stem)) {
            m_brushIndex.insert(stem, fullPath);
        }
    }
    RPOOL_LOG("RPOOL indexBrushDir dir=%s indexed=%d", dirPath.toUtf8().constData(), files.size());
    return files.size();
}

int ReverieBrushResourcePool::indexPatternDir(const QString &dirPath)
{
    QMutexLocker locker(&m_mutex);
    m_patternDir = dirPath;
    m_patternIndex.clear();
    if (dirPath.isEmpty()) return 0;

    QDir dir(dirPath);
    if (!dir.exists()) return 0;

    const QStringList files = dir.entryList(
        QStringList() << QStringLiteral("*.pat") << QStringLiteral("*.png")
                      << QStringLiteral("*.jpg") << QStringLiteral("*.jpeg")
                      << QStringLiteral("*.bmp") << QStringLiteral("*.webp")
                      << QStringLiteral("*.svg"),
        QDir::Files, QDir::Name);
    for (const QString &base : files) {
        const QString fullPath = dir.filePath(base);
        const QString lower = base.toLower();
        m_patternIndex.insert(lower, fullPath);
        const QString stem = QFileInfo(base).completeBaseName().toLower();
        if (!stem.isEmpty() && !m_patternIndex.contains(stem)) {
            m_patternIndex.insert(stem, fullPath);
        }
        if (lower.endsWith(QLatin1String(".pat"))) {
            const QString noPat = lower.left(lower.length() - 4);
            if (!noPat.isEmpty() && !m_patternIndex.contains(noPat)) {
                m_patternIndex.insert(noPat, fullPath);
            }
        } else {
            const QString withPat = lower + QLatin1String(".pat");
            if (!m_patternIndex.contains(withPat)) {
                m_patternIndex.insert(withPat, fullPath);
            }
        }
    }
    RPOOL_LOG("RPOOL indexPatternDir dir=%s indexed=%d", dirPath.toUtf8().constData(), files.size());
    return files.size();
}

QStringList ReverieBrushResourcePool::buildAliasKeys(const QString &type, const QStringList &rawNames)
{
    QStringList out;
    for (const QString &raw : rawNames) {
        const QStringList keys = normalizedQueryKeys(type, raw);
        for (const QString &k : keys) {
            if (!out.contains(k)) {
                out.append(k);
            }
        }
    }
    return out;
}

qint64 ReverieBrushResourcePool::estimateResourceBytes(const QString &type,
                                                       const KoResourceSP &res,
                                                       qint64 fileBytesHint)
{
    if (!res) return 4096;
    if (type == ResourceType::Patterns) {
        KoPatternSP pat = res.dynamicCast<KoPattern>();
        if (pat && pat->width() > 0 && pat->height() > 0) {
            const qint64 pxBytes = qint64(pat->width()) * qint64(pat->height()) * 4LL;
            return qMax<qint64>(4096, pxBytes);
        }
    } else {
        KisBrushSP brush = res.dynamicCast<KisBrush>();
        if (brush) {
            qint64 frames = 1;
            if (auto *pipe = dynamic_cast<KisImagePipeBrush *>(brush.data())) {
                frames = qMax<qint64>(1, pipe->brushes().size());
            }
            const qint64 w = qMax<qint64>(1, brush->width());
            const qint64 h = qMax<qint64>(1, brush->height());
            // Account for base tip pixels plus lazy pyramid / outline overhead (~1.33x)
            const qint64 est = (w * h * 4LL * frames * 4LL) / 3LL;
            return qMax<qint64>(4096, qMax(est, fileBytesHint));
        }
    }
    return qMax<qint64>(4096, fileBytesHint);
}

bool ReverieBrushResourcePool::hasResource(const QString &type,
                                           const QStringList &names,
                                           const QString &md5Hex) const
{
    QMutexLocker locker(&m_mutex);
    const TypeMaps &maps = m_maps[type];
    const QString md5Lower = md5Hex.trimmed().toLower();
    if (!md5Lower.isEmpty() && maps.byMd5.contains(md5Lower)) {
        return true;
    }
    for (const QString &n : names) {
        const QStringList keys = normalizedQueryKeys(type, n);
        for (const QString &k : keys) {
            if (maps.byAlias.contains(k)) {
                return true;
            }
        }
    }
    return false;
}

void ReverieBrushResourcePool::addResource(const QString &type,
                                           const KoResourceSP &res,
                                           const QStringList &extraAliases,
                                           const QString &md5Hex,
                                           bool pin)
{
    if (!res) return;
    QMutexLocker locker(&m_mutex);
    addResourceLocked(type, res, extraAliases, md5Hex, pin, 0);
}

void ReverieBrushResourcePool::addResourceLocked(const QString &type,
                                                 const KoResourceSP &res,
                                                 const QStringList &extraAliases,
                                                 const QString &md5Hex,
                                                 bool pin,
                                                 qint64 fileBytesHint) const
{
    if (!res) return;

    TypeMaps &maps = m_maps[type];
    const QString effectiveMd5 = (!md5Hex.trimmed().isEmpty() ? md5Hex.trimmed() : res->md5Sum().trimmed()).toLower();

    QStringList rawAliases = extraAliases;
    if (!res->filename().isEmpty()) rawAliases.append(res->filename());
    if (!res->name().isEmpty()) rawAliases.append(res->name());
    const QStringList aliasKeys = buildAliasKeys(type, rawAliases);

    // Check pointer first, then MD5 match (avoid duplicate resident instances)
    quint64 existingId = m_byPtr.value(res.data(), 0);
    if (existingId == 0 && !effectiveMd5.isEmpty()) {
        existingId = maps.byMd5.value(effectiveMd5, 0);
    }

    if (existingId != 0 && m_entries.contains(existingId)) {
        Entry &e = m_entries[existingId];
        for (const QString &k : aliasKeys) {
            if (!e.aliasKeys.contains(k)) {
                e.aliasKeys.append(k);
            }
            maps.byAlias.insert(k, existingId);
        }
        if (!effectiveMd5.isEmpty() && e.md5Key.isEmpty()) {
            e.md5Key = effectiveMd5;
            maps.byMd5.insert(effectiveMd5, existingId);
        }
        if (pin) e.pinned = true;
        touchLocked(existingId);
        return;
    }

    Entry entry;
    entry.id = m_nextId++;
    entry.type = type;
    entry.resource = res;
    entry.aliasKeys = aliasKeys;
    entry.md5Key = effectiveMd5;
    entry.estimatedBytes = estimateResourceBytes(type, res, fileBytesHint);
    entry.pinned = pin;

    m_lruOrder.push_front(entry.id);
    m_lruIter.insert(entry.id, m_lruOrder.begin());
    m_entries.insert(entry.id, entry);
    m_byPtr.insert(res.data(), entry.id);
    m_totalBytes += entry.estimatedBytes;

    if (!entry.md5Key.isEmpty()) {
        maps.byMd5.insert(entry.md5Key, entry.id);
    }
    for (const QString &k : entry.aliasKeys) {
        maps.byAlias.insert(k, entry.id);
    }

    evictToLimitLocked(m_budgetBytes);
}

void ReverieBrushResourcePool::touchLocked(quint64 entryId) const
{
    auto itIter = m_lruIter.find(entryId);
    if (itIter == m_lruIter.end()) return;
    if (itIter.value() == m_lruOrder.begin()) return;
    m_lruOrder.erase(itIter.value());
    m_lruOrder.push_front(entryId);
    itIter.value() = m_lruOrder.begin();
}

void ReverieBrushResourcePool::removeEntryLocked(quint64 entryId) const
{
    auto itEntry = m_entries.find(entryId);
    if (itEntry == m_entries.end()) return;

    const Entry entry = itEntry.value();
    m_entries.erase(itEntry);

    auto itIter = m_lruIter.find(entryId);
    if (itIter != m_lruIter.end()) {
        m_lruOrder.erase(itIter.value());
        m_lruIter.erase(itIter);
    }

    if (entry.resource && m_byPtr.value(entry.resource.data(), 0) == entryId) {
        m_byPtr.remove(entry.resource.data());
    }

    TypeMaps &maps = m_maps[entry.type];
    if (!entry.md5Key.isEmpty() && maps.byMd5.value(entry.md5Key, 0) == entryId) {
        maps.byMd5.remove(entry.md5Key);
    }
    for (const QString &k : entry.aliasKeys) {
        if (maps.byAlias.value(k, 0) == entryId) {
            maps.byAlias.remove(k);
        }
    }

    m_totalBytes = qMax<qint64>(0, m_totalBytes - entry.estimatedBytes);
}

void ReverieBrushResourcePool::evictToLimitLocked(qint64 maxBytes) const
{
    if (m_totalBytes <= maxBytes) return;

    // Walk backward from LRU tail, skipping pinned entries
    auto it = m_lruOrder.end();
    while (it != m_lruOrder.begin() && m_totalBytes > maxBytes) {
        --it;
        const quint64 id = *it;
        const auto entryIt = m_entries.constFind(id);
        if (entryIt != m_entries.cend() && entryIt->pinned) {
            continue;
        }
        // Advance iterator safely before erase inside removeEntryLocked
        auto nextIt = std::next(it);
        removeEntryLocked(id);
        it = nextIt;
    }
}

QString ReverieBrushResourcePool::findDiskFileLocked(const QString &type, const QString &query) const
{
    const QHash<QString, QString> &index =
        (type == ResourceType::Patterns) ? m_patternIndex : m_brushIndex;
    const QString &dir =
        (type == ResourceType::Patterns) ? m_patternDir : m_brushDir;

    const QStringList keys = normalizedQueryKeys(type, query);
    for (const QString &k : keys) {
        const QString hit = index.value(k);
        if (!hit.isEmpty() && QFile::exists(hit)) {
            return hit;
        }
    }

    // Fallback: direct relative / case-insensitive probe if file was created after dir indexing
    if (!dir.isEmpty()) {
        const QString clean = QUrl::fromPercentEncoding(query.trimmed().toUtf8());
        const QString bare = QFileInfo(clean).fileName();
        for (const QString &candidate : {query.trimmed(), clean, bare}) {
            if (candidate.isEmpty()) continue;
            const QString p = QDir(dir).filePath(candidate);
            if (QFile::exists(p)) {
                return p;
            }
        }
        if (!bare.isEmpty()) {
            QDir d(dir);
            const QStringList list = d.entryList(QDir::Files | QDir::NoDotAndDotDot);
            for (const QString &entry : list) {
                if (entry.compare(bare, Qt::CaseInsensitive) == 0) {
                    return d.filePath(entry);
                }
            }
        }
    }
    return QString();
}

KoResourceSP ReverieBrushResourcePool::loadDiskResourceLocked(const QString &type,
                                                              const QString &fullPath,
                                                              const QStringList &extraAliases) const
{
    if (fullPath.isEmpty() || !QFile::exists(fullPath)) return KoResourceSP();

    const QFileInfo fi(fullPath);
    if (fi.size() <= 0 || fi.size() > kMaxSingleDiskResourceBytes) {
        RPOOL_LOG("RPOOL skip oversized/empty resource %s size=%lld",
                  fullPath.toUtf8().constData(), static_cast<long long>(fi.size()));
        return KoResourceSP();
    }

    const QString bareName = fi.fileName();
    QStringList aliases = extraAliases;
    aliases.append(bareName);
    const QString stem = fi.completeBaseName();
    if (!stem.isEmpty()) aliases.append(stem);

    KisResourcesInterfaceSP selfIface = selfInterface();

    // Photoshop .abr brush collections
    if (type == ResourceType::Brushes && bareName.endsWith(QLatin1String(".abr"), Qt::CaseInsensitive)) {
        KisAbrBrushCollection coll(fullPath);
        if (!coll.load()) return KoResourceSP();
        const auto abrList = coll.brushes();
        if (abrList.isEmpty()) return KoResourceSP();
        KoResourceSP firstRes;
        for (int i = 0; i < abrList.size(); ++i) {
            KisAbrBrushSP b = abrList[i];
            if (!b) continue;
            KoResourceSP r = b.staticCast<KoResource>();
            if (i == 0) {
                firstRes = r;
                addResourceLocked(ResourceType::Brushes, r, aliases, b->md5Sum(), false, fi.size());
            } else {
                addResourceLocked(ResourceType::Brushes, r, QStringList(), b->md5Sum(), false, 0);
            }
        }
        RPOOL_LOG("RPOOL lazy ABR loaded %s (count=%d)",
                  bareName.toUtf8().constData(), static_cast<int>(abrList.size()));
        return firstRes;
    }

    if (type == ResourceType::Patterns) {
        QFile f(fullPath);
        if (!f.open(QIODevice::ReadOnly)) return KoResourceSP();
        const QByteArray fileBytes = f.readAll();
        f.seek(0);
        KoPattern *pat = new KoPattern(fullPath);
        if (!pat->loadFromDevice(&f, selfIface)) {
            delete pat;
            f.close();
            return KoResourceSP();
        }
        f.close();
        pat->setFilename(bareName);
        pat->setName(bareName);
        const QString md5Hex = QString::fromLatin1(
            QCryptographicHash::hash(fileBytes, QCryptographicHash::Md5).toHex());
        pat->setMD5Sum(md5Hex);
        KoResourceSP resSp(pat);
        addResourceLocked(ResourceType::Patterns, resSp, aliases, md5Hex, false, fileBytes.size());
        return resSp;
    }

    // Brush tip formats
    if (bareName.endsWith(QLatin1String(".jpg"), Qt::CaseInsensitive) ||
        bareName.endsWith(QLatin1String(".jpeg"), Qt::CaseInsensitive)) {
        QImage img(fullPath);
        if (img.isNull()) return KoResourceSP();
        QByteArray pngData;
        QBuffer buf(&pngData);
        buf.open(QIODevice::WriteOnly);
        if (!img.save(&buf, "PNG")) return KoResourceSP();
        buf.close();
        buf.open(QIODevice::ReadOnly);
        KisPngBrush *pngBrush = new KisPngBrush(bareName);
        if (!pngBrush->loadFromDevice(&buf, selfIface)) {
            delete pngBrush;
            return KoResourceSP();
        }
        pngBrush->setFilename(bareName);
        pngBrush->setName(bareName);
        QFile origFile(fullPath);
        QString md5Hex;
        if (origFile.open(QIODevice::ReadOnly)) {
            const QByteArray origBytes = origFile.readAll();
            origFile.close();
            if (!origBytes.isEmpty()) {
                md5Hex = QString::fromLatin1(
                    QCryptographicHash::hash(origBytes, QCryptographicHash::Md5).toHex());
                pngBrush->setMD5Sum(md5Hex);
            }
        }
        KoResourceSP resSp(pngBrush);
        addResourceLocked(ResourceType::Brushes, resSp, aliases, md5Hex, false, pngData.size());
        return resSp;
    }

    KoResource *rawRes = nullptr;
    if (bareName.endsWith(QLatin1String(".gbr"), Qt::CaseInsensitive)) {
        rawRes = new KisGbrBrush(bareName);
    } else if (bareName.endsWith(QLatin1String(".gih"), Qt::CaseInsensitive)) {
        rawRes = new KisImagePipeBrush(bareName);
    } else if (bareName.endsWith(QLatin1String(".png"), Qt::CaseInsensitive)) {
        rawRes = new KisPngBrush(bareName);
    } else if (bareName.endsWith(QLatin1String(".svg"), Qt::CaseInsensitive)) {
        rawRes = new KisSvgBrush(bareName);
    } else {
        return KoResourceSP();
    }

    QFile f(fullPath);
    if (!f.open(QIODevice::ReadOnly)) {
        delete rawRes;
        return KoResourceSP();
    }
    const QByteArray fileBytes = f.readAll();
    f.seek(0);
    if (!rawRes->loadFromDevice(&f, selfIface)) {
        delete rawRes;
        f.close();
        return KoResourceSP();
    }
    f.close();

    rawRes->setFilename(bareName);
    rawRes->setName(bareName);
    const QString md5Hex = QString::fromLatin1(
        QCryptographicHash::hash(fileBytes, QCryptographicHash::Md5).toHex());
    rawRes->setMD5Sum(md5Hex);
    KoResourceSP resSp(rawRes);
    addResourceLocked(ResourceType::Brushes, resSp, aliases, md5Hex, false, fileBytes.size());
    return resSp;
}

bool ReverieBrushResourcePool::loadResourceByName(const QString &baseName)
{
    const QString trimmed = baseName.trimmed();
    if (trimmed.isEmpty()) return false;

    QMutexLocker locker(&m_mutex);
    const QString cleanName = QUrl::fromPercentEncoding(trimmed.toUtf8());
    const QString bareName = QFileInfo(cleanName).fileName();

    const QString brushPath = findDiskFileLocked(ResourceType::Brushes, trimmed);
    const QString patPath = findDiskFileLocked(ResourceType::Patterns, trimmed);

    const bool preferBrush = !brushPath.isEmpty() ||
        (patPath.isEmpty() && looksLikeBrushExtension(bareName));
    const QString targetType = preferBrush ? ResourceType::Brushes : ResourceType::Patterns;
    const QString targetPath = preferBrush ? brushPath : patPath;

    // 1. Check in-memory pool first
    const QStringList keys = normalizedQueryKeys(targetType, trimmed);
    TypeMaps &maps = m_maps[targetType];
    for (const QString &k : keys) {
        const quint64 id = maps.byAlias.value(k, 0);
        if (id != 0 && m_entries.contains(id)) {
            touchLocked(id);
            return true;
        }
    }

    // 2. Also check the opposite type cache before hitting disk (e.g., .png inside patterns)
    const QString altType = (targetType == ResourceType::Brushes) ? ResourceType::Patterns : ResourceType::Brushes;
    const QStringList altKeys = normalizedQueryKeys(altType, trimmed);
    TypeMaps &altMaps = m_maps[altType];
    for (const QString &k : altKeys) {
        const quint64 id = altMaps.byAlias.value(k, 0);
        if (id != 0 && m_entries.contains(id)) {
            touchLocked(id);
            return true;
        }
    }

    // 3. Lazy disk decode
    if (!targetPath.isEmpty()) {
        return loadDiskResourceLocked(targetType, targetPath, {trimmed, cleanName, bareName}) != nullptr;
    }
    const QString altPath = preferBrush ? patPath : brushPath;
    if (!altPath.isEmpty()) {
        return loadDiskResourceLocked(altType, altPath, {trimmed, cleanName, bareName}) != nullptr;
    }
    return false;
}

QVector<KoResourceSP> ReverieBrushResourcePool::findByMd5(const QString &type, const QString &md5) const
{
    QVector<KoResourceSP> result;
    const QString key = md5.trimmed().toLower();
    if (key.isEmpty()) return result;

    QMutexLocker locker(&m_mutex);
    const quint64 id = m_maps[type].byMd5.value(key, 0);
    if (id != 0 && m_entries.contains(id)) {
        touchLocked(id);
        result.append(m_entries[id].resource);
    }
    return result;
}

QVector<KoResourceSP> ReverieBrushResourcePool::findByFilename(const QString &type, const QString &filename) const
{
    QVector<KoResourceSP> result;
    if (filename.trimmed().isEmpty()) return result;

    QMutexLocker locker(&m_mutex);
    const QStringList keys = normalizedQueryKeys(type, filename);
    const TypeMaps &maps = m_maps[type];
    for (const QString &k : keys) {
        const quint64 id = maps.byAlias.value(k, 0);
        if (id != 0 && m_entries.contains(id)) {
            touchLocked(id);
            result.append(m_entries[id].resource);
            return result;
        }
    }

    // Cache miss -> lazy load from indexed directory on demand
    const QString fullPath = findDiskFileLocked(type, filename);
    if (!fullPath.isEmpty()) {
        KoResourceSP loaded = loadDiskResourceLocked(type, fullPath, {filename});
        if (loaded) {
            result.append(loaded);
        }
    }
    return result;
}

QVector<KoResourceSP> ReverieBrushResourcePool::findByName(const QString &type, const QString &name) const
{
    return findByFilename(type, name);
}

KisBrushSP ReverieBrushResourcePool::findBrushBySignature(const QString &md5, const QString &filename) const
{
    if (!md5.trimmed().isEmpty()) {
        const auto byMd5 = findByMd5(ResourceType::Brushes, md5);
        for (const KoResourceSP &r : byMd5) {
            KisBrushSP b = r.dynamicCast<KisBrush>();
            if (b) return b;
        }
    }
    if (!filename.trimmed().isEmpty()) {
        const auto byFile = findByFilename(ResourceType::Brushes, filename);
        for (const KoResourceSP &r : byFile) {
            KisBrushSP b = r.dynamicCast<KisBrush>();
            if (b) return b;
        }
    }
    return KisBrushSP();
}

bool ReverieBrushResourcePool::containsPointer(const KoResourceSP &res) const
{
    if (!res) return false;
    QMutexLocker locker(&m_mutex);
    return m_byPtr.contains(res.data());
}

void ReverieBrushResourcePool::setPinnedResources(const QSet<const KoResource *> &ptrs)
{
    QMutexLocker locker(&m_mutex);
    for (auto it = m_entries.begin(); it != m_entries.end(); ++it) {
        const bool shouldPin = it->resource && ptrs.contains(it->resource.data());
        it->pinned = shouldPin;
        if (shouldPin) {
            touchLocked(it.key());
        }
    }
    evictToLimitLocked(m_budgetBytes);
}

void ReverieBrushResourcePool::pinActiveSignatures(const QSet<const KoResource *> &ptrs,
                                                   const QStringList &brushMd5s,
                                                   const QStringList &brushFiles,
                                                   const QStringList &patternMd5s,
                                                   const QStringList &patternFiles)
{
    QMutexLocker locker(&m_mutex);
    QSet<quint64> pinIds;
    for (const KoResource *p : ptrs) {
        if (!p) continue;
        const quint64 id = m_byPtr.value(p, 0);
        if (id != 0) pinIds.insert(id);
    }
    auto collectMatches = [&](const QString &type, const QStringList &md5s, const QStringList &files) {
        const TypeMaps &maps = m_maps[type];
        for (const QString &m : md5s) {
            const QString key = m.trimmed().toLower();
            if (key.isEmpty()) continue;
            const quint64 id = maps.byMd5.value(key, 0);
            if (id != 0) pinIds.insert(id);
        }
        for (const QString &f : files) {
            const QStringList keys = normalizedQueryKeys(type, f);
            for (const QString &k : keys) {
                const quint64 id = maps.byAlias.value(k, 0);
                if (id != 0) {
                    pinIds.insert(id);
                    break;
                }
            }
        }
    };
    collectMatches(ResourceType::Brushes, brushMd5s, brushFiles);
    collectMatches(ResourceType::Patterns, patternMd5s, patternFiles);

    for (auto it = m_entries.begin(); it != m_entries.end(); ++it) {
        const bool shouldPin = pinIds.contains(it.key());
        it->pinned = shouldPin;
        if (shouldPin) {
            touchLocked(it.key());
        }
    }
    evictToLimitLocked(m_budgetBytes);
}

void ReverieBrushResourcePool::trim(bool aggressive)
{
    QMutexLocker locker(&m_mutex);
    const qint64 beforeBytes = m_totalBytes;
    const int beforeCount = m_entries.size();
    const qint64 target = aggressive ? 0 : (m_budgetBytes / 2);
    evictToLimitLocked(target);
    RPOOL_LOG("RPOOL trim aggressive=%d count=%d->%d bytes=%lld->%lld",
              aggressive ? 1 : 0,
              beforeCount, m_entries.size(),
              static_cast<long long>(beforeBytes),
              static_cast<long long>(m_totalBytes));
}
