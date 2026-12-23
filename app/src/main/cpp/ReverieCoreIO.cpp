/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

/* ============================================================
 * ReverieCoreIO.cpp - File I/O: PSD save/load, thumbnails, project serialization
 * (part of the ReverieCore module split; shared helpers live in
 * ReverieCoreInternal.h, public API in ReverieCore.h)
 * ============================================================ */
#include "ReverieCoreInternal.h"
#include "RevpSparseDevice.h"
#include "ReverieCoreLayerExtras.h"
#include "ReverieCoreUndoStore.h"
#include "PixelAlpha.h"
#include <QVector>
#include <QXmlStreamReader>
#include <QXmlStreamWriter>
#include <QBitArray>
#include <QDomDocument>
#include <QDomElement>
#include <QStack>
#include <vector>
#include <utility>
#include <functional>
#include <mutex>
#include <condition_variable>
#include <memory>
#include <kis_store_paintdevice_writer.h>
#include <kis_group_layer.h>
#include <kis_paint_layer.h>
#include <kis_transparency_mask.h>
#include <KoColorConversionTransformation.h>
#include <QUuid>
#include <QBuffer>
#include <QThread>
#include <QtConcurrent/QtConcurrentMap>
#include <unistd.h>
#include <fcntl.h>
#include <sys/stat.h>
#include <sys/types.h>

void ReverieCore::setAuthorProfile(const QString &jsonStr)
{
    m_authorProfile = AuthorProfile();
    if (jsonStr.trimmed().isEmpty()) {
        return;
    }
    QJsonDocument doc = QJsonDocument::fromJson(jsonStr.toUtf8());
    if (!doc.isObject()) {
        return;
    }
    QJsonObject obj = doc.object();
    m_authorProfile.enabled = obj.value("enabled").toBool(true);
    m_authorProfile.name = obj.value("name").toString();
    m_authorProfile.nickname = obj.value("nickname").toString();
    m_authorProfile.organization = obj.value("organization").toString();
    m_authorProfile.email = obj.value("email").toString();
    m_authorProfile.website = obj.value("website").toString();
    m_authorProfile.copyright = obj.value("copyright").toString();
}

QImage ReverieCore::renderMergedQImage()
{
    KisImageSP image = m_document ? m_document : KisImageSP();
    if (!image) {
        return QImage();
    }
    KisPaintDeviceSP dev = mergedProjectionDevice();
    if (!dev) {
        return QImage();
    }
    return reverieDeviceToQImage(dev, 0, 0, image->width(), image->height());
}

bool ReverieCore::savePng(const QString &path)
{
    return writePng(renderMergedQImage(), path);
}

bool ReverieCore::writePng(QImage img, const QString &path) const
{
    if (img.isNull()) {
        return false;
    }
    if (m_authorProfile.enabled && !m_authorProfile.isEmpty()) {
        QString author = m_authorProfile.name.trimmed();
        if (author.isEmpty()) author = m_authorProfile.nickname.trimmed();
        if (!author.isEmpty()) {
            img.setText("Author", author);
            img.setText("Artist", author);
        }
        if (!m_authorProfile.copyright.trimmed().isEmpty()) {
            img.setText("Copyright", m_authorProfile.copyright.trimmed());
        }
        if (!m_authorProfile.organization.trimmed().isEmpty()) {
            img.setText("Organization", m_authorProfile.organization.trimmed());
        }
        QString contact;
        if (!m_authorProfile.website.trimmed().isEmpty()) contact += m_authorProfile.website.trimmed();
        if (!m_authorProfile.email.trimmed().isEmpty()) {
            if (!contact.isEmpty()) contact += " | ";
            contact += m_authorProfile.email.trimmed();
        }
        if (!contact.isEmpty()) {
            img.setText("Contact", contact);
        }
        img.setText("Software", "ReveriePaint");
        img.setText("Creation Time", QDateTime::currentDateTime().toString(Qt::ISODate));
    }
    return img.save(path, "PNG");
}

bool ReverieCore::exportJpg(const QString &path, int quality)
{
    const QImage img = renderMergedQImage();
    if (img.isNull()) {
        return false;
    }
    // Solid background for JPEG (composite on white if has transparent regions)
    QImage rgbImg(img.size(), QImage::Format_RGB32);
    rgbImg.fill(Qt::white);
    QPainter p(&rgbImg);
    p.drawImage(0, 0, img);
    p.end();
    if (m_authorProfile.enabled && !m_authorProfile.isEmpty()) {
        QString author = m_authorProfile.name.trimmed();
        if (author.isEmpty()) author = m_authorProfile.nickname.trimmed();
        if (!author.isEmpty()) {
            rgbImg.setText("Author", author);
            rgbImg.setText("Artist", author);
        }
        if (!m_authorProfile.copyright.trimmed().isEmpty()) {
            rgbImg.setText("Copyright", m_authorProfile.copyright.trimmed());
        }
        rgbImg.setText("Software", "ReveriePaint");
    }
    return rgbImg.save(path, "JPEG", qBound(1, quality, 100));
}

bool ReverieCore::exportPsd(const QString &path)
{
    KisImageSP image = m_document ? m_document : KisImageSP();
    if (!image) {
        return false;
    }
    QFile file(path);
    if (!file.open(QIODevice::WriteOnly)) {
        return false;
    }

    const bool haveLayers = m_layers.size() > 1;

    // 1. Header
    PSDHeader header;
    header.signature = "8BPS";
    header.version = 1;
    header.nChannels = haveLayers ? 4 : 3;
    header.width = image->width();
    header.height = image->height();
    header.colormode = RGB;
    header.channelDepth = 8;

    if (!header.write(file)) {
        return false;
    }

    // 2. Color mode block
    PSDColorModeBlock colorModeBlock(header.colormode);
    if (!colorModeBlock.write(file)) {
        return false;
    }

    // 3. Image resources section
    PSDImageResourceSection resourceSection;
    {
        RESN_INFO_1005 *resInfo = new RESN_INFO_1005;
        const qreal xRes = image->xRes() > 0 ? (image->xRes() * 72.0) : 72.0;
        const qreal yRes = image->yRes() > 0 ? (image->yRes() * 72.0) : 72.0;
        resInfo->hRes = xRes;
        resInfo->vRes = yRes;
        PSDResourceBlock *block = new PSDResourceBlock;
        block->identifier = PSDImageResourceSection::RESN_INFO;
        block->resource = resInfo;
        resourceSection.resources[PSDImageResourceSection::RESN_INFO] = block;
    }
    const bool resourceOk = resourceSection.write(file);
    delete resourceSection.resources.take(PSDImageResourceSection::RESN_INFO);
    if (!resourceOk) {
        return false;
    }

    // 4. Layer & mask section
    if (haveLayers && image->rootLayer()) {
        for (int i = 0; i < m_layers.size(); ++i) {
            const LayerEntry &e = m_layers[i];
            if (e.node) {
                e.node->setVisible(e.visible);
                e.node->setOpacity(qBound(0, int(layerOpacity(i) * 255.0 + 0.5), 255));
                QString blend = layerBlendMode(i).trimmed();
                if (!blend.isEmpty()) {
                    e.node->setCompositeOpId(blend);
                }
            }
        }
        PSDLayerMaskSection layerSection(header);
        layerSection.hasTransparency = true;
        if (!layerSection.write(file, image->rootLayer(), psd_compression_type::RLE)) {
            return false;
        }
    } else {
        psdwrite(file, (quint32)0);
    }

    // 5. Image data (merged projection composite)
    KisPaintDeviceSP merged = mergedProjectionDevice(QRect(), /*refreshNative=*/true);
    if (!merged) {
        return false;
    }
    PSDImageData imagedata(&header);
    if (!imagedata.write(file, merged, haveLayers, psd_compression_type::RLE)) {
        return false;
    }

    return true;
}

#include <thread>
#include <atomic>
#if defined(Q_OS_ANDROID)
#include <android/log.h>
#endif

namespace {

// 上一次 .revp 保存的阶段耗时与产物体积, 供 UI 侧"性能标尺"(PerfTrace HUD) 显示 ——
// 保存慢时必须能一眼看出慢在快照、PNG 编码还是写盘, 否则只能盲改。
// 写入方可能是引擎线程(同步保存)或写盘线程(异步保存), 读取方是引擎线程
// (标尺每秒取一次) ⇒ 用原子量。
std::atomic<qint64> s_revpStats[ReverieCore::RevpStatCount];

struct RevpDetailedStats {
    qint64 totalMs = 0;
    qint64 snapshotMs = 0;
    qint64 encodeNs = 0;
    qint64 writeNs = 0;
    qint64 pngCount = 0;
    qint64 pngBytes = 0;
    qint64 fileBytes = 0;
    bool async = false;
    qint64 compositeMs = 0;
    qint64 layerCloneMs = 0;
    qint64 selMaskMs = 0;
    qint64 convertNs = 0;
    qint64 pngDeflateNs = 0;
    qint64 zipWriteNs = 0;
    qint64 closeNs = 0;
    qint64 reusedEntries = 0;
    qint64 reusedBytes = 0;
};

void publishRevpStats(const RevpDetailedStats &d)
{
    s_revpStats[ReverieCore::StatTotal].store(d.totalMs, std::memory_order_relaxed);
    s_revpStats[ReverieCore::StatSnapshot].store(d.snapshotMs, std::memory_order_relaxed);
    s_revpStats[ReverieCore::StatEncode].store(d.encodeNs / 1000000, std::memory_order_relaxed);
    s_revpStats[ReverieCore::StatWrite].store(d.writeNs / 1000000, std::memory_order_relaxed);
    s_revpStats[ReverieCore::StatPngCount].store(d.pngCount, std::memory_order_relaxed);
    s_revpStats[ReverieCore::StatPngBytes].store(d.pngBytes, std::memory_order_relaxed);
    s_revpStats[ReverieCore::StatFileBytes].store(d.fileBytes, std::memory_order_relaxed);
    s_revpStats[ReverieCore::StatAsync].store(d.async ? 1 : 0, std::memory_order_relaxed);
    s_revpStats[ReverieCore::StatComposite].store(d.compositeMs, std::memory_order_relaxed);
    s_revpStats[ReverieCore::StatLayerClone].store(d.layerCloneMs, std::memory_order_relaxed);
    s_revpStats[ReverieCore::StatSelMask].store(d.selMaskMs, std::memory_order_relaxed);
    s_revpStats[ReverieCore::StatConvert].store(d.convertNs / 1000000, std::memory_order_relaxed);
    s_revpStats[ReverieCore::StatPngDeflate].store(d.pngDeflateNs / 1000000, std::memory_order_relaxed);
    s_revpStats[ReverieCore::StatZipWrite].store(d.zipWriteNs / 1000000, std::memory_order_relaxed);
    s_revpStats[ReverieCore::StatClose].store(d.closeNs / 1000000, std::memory_order_relaxed);
    s_revpStats[ReverieCore::StatReusedEntries].store(d.reusedEntries, std::memory_order_relaxed);
    s_revpStats[ReverieCore::StatReusedBytes].store(d.reusedBytes, std::memory_order_relaxed);

    const double mb = static_cast<double>(d.fileBytes) / (1024.0 * 1024.0);
#if defined(Q_OS_ANDROID)
    __android_log_print(ANDROID_LOG_INFO, "RP_IO",
        "save profile: total=%lldms snapshot(composite=%lld,clone=%lld,sel=%lld) "
        "convert=%lld png=%lld zip=%lld close=%lld entries=%lld(reused=%lld,reusedBytes=%lld) file=%.2fMB%s",
        (long long)d.totalMs, (long long)d.compositeMs, (long long)d.layerCloneMs, (long long)d.selMaskMs,
        (long long)(d.convertNs / 1000000), (long long)(d.pngDeflateNs / 1000000),
        (long long)(d.zipWriteNs / 1000000), (long long)(d.closeNs / 1000000),
        (long long)d.pngCount, (long long)d.reusedEntries, (long long)d.reusedBytes,
        mb, d.async ? " (async)" : "");
#else
    qInfo("RP_IO save profile: total=%lldms snapshot(composite=%lld,clone=%lld,sel=%lld) "
          "convert=%lld png=%lld zip=%lld close=%lld entries=%lld(reused=%lld,reusedBytes=%lld) file=%.2fMB%s",
          (long long)d.totalMs, (long long)d.compositeMs, (long long)d.layerCloneMs, (long long)d.selMaskMs,
          (long long)(d.convertNs / 1000000), (long long)(d.pngDeflateNs / 1000000),
          (long long)(d.zipWriteNs / 1000000), (long long)(d.closeNs / 1000000),
          (long long)d.pngCount, (long long)d.reusedEntries, (long long)d.reusedBytes,
          mb, d.async ? " (async)" : "");
#endif
}

// 一轮 PNG 写入的累计统计 (编码 / 写盘耗时, 条目数与字节数)
struct RevpPngStats {
    qint64 encodeNs = 0;
    qint64 convertNs = 0;
    qint64 deflateNs = 0;
    qint64 writeNs = 0;
    qint64 zipWriteNs = 0;
    qint64 closeNs = 0;
    qint64 count = 0;
    qint64 bytes = 0;
    qint64 reusedEntries = 0;
    qint64 reusedBytes = 0;
};

// 图层 -> 栅格关键帧通道 (与 ReverieCoreAnimation.cpp 的 rasterChannelOf 同义,
// 这里自带一份避免跨翻译单元依赖)。create=true 即"开启动画", 幂等安全;
// 仅 KisPaintLayer 支持 Raster 通道, 其余图层类型返回空指针。
KisRasterKeyframeChannel *revpRasterChannel(KisNode *node, bool create)
{
    if (!node) return nullptr;
    if (!dynamic_cast<KisPaintLayer *>(node)) return nullptr;
    return dynamic_cast<KisRasterKeyframeChannel *>(
        node->getKeyframeChannel(KisKeyframeChannel::Raster.id(), create));
}

// ---------------------------------------------------------------------------
// .revp 容器内的 PNG 条目: 编码档位 + 并行编码
// ---------------------------------------------------------------------------
// 档位依据宿主基准实测 (见 docs/architecture/RENDER-OPTIMIZATION.md §3.2):
// Qt 的 quality=-1 (默认) 等价于 q=30, 在噪声/厚涂型内容上恰好是**最慢**的一档
// (2048² 噪点图 1032ms/10.6MB), 而 q=70 只要 235ms/9.0MB —— 又快又小; 线稿型
// 内容 (透明底 + 笔迹) 393ms → 149ms, 体积 +7%。产物仍是标准 PNG, 旧版本照读,
// 新版本读到的像素与改动前逐字节一致 (PNG 无损)。
const int kRevpPngQualityDefault = 70;

int revpPngQuality()
{
    int q = kRevpPngQualityDefault;
    // 真机 A/B 用: setprop debug.reverie.pngq <1..89>
#if defined(Q_OS_ANDROID)
    char value[PROP_VALUE_MAX] = {0};
    if (__system_property_get("debug.reverie.pngq", value) > 0 && value[0]) {
        q = QByteArray(value).toInt();
    }
#else
    const QByteArray env = qgetenv("REVERIE_PNGQ");
    if (!env.isEmpty()) q = env.toInt();
#endif
    // 90 以上 Qt 直接写"不压缩"的 PNG (体积暴涨到原始大小), 上界压在 89
    return qBound(1, q, 89);
}

int revpPreviewMaxDim()
{
    int maxDim = 2048;
#if defined(Q_OS_ANDROID)
    char value[PROP_VALUE_MAX] = {0};
    if (__system_property_get("debug.reverie.previewmax", value) > 0 && value[0]) {
        maxDim = QByteArray(value).toInt();
    }
#else
    const QByteArray env = qgetenv("REVERIE_PREVIEWMAX");
    if (!env.isEmpty()) maxDim = env.toInt();
#endif
    return maxDim;
}

// ---- PNG 编码器 (debug.reverie.pngenc) --------------------------------------
// Qt 的 PNG 写出固定用默认 filter 启发式 (逐行试 5 种 filter), zlib 档位由 quality
// 反推 (q70 -> level 2): 4096² 图层 1904ms/1.394MB (实测)。绘画内容里大量整行平坦/
// 全透明区域, 启发式在这里几乎是纯开销, 于是改为默认走 libpng 直写:
//   level 6 + filter none -> 598ms/0.373MB (同一份工程, 快 3.2x, 小 3.7x)
//   level 3 + filter none -> 253ms/1.36MB (最快档, 体积与 Qt 持平)
// 产物同样是标准 PNG, 解码后逐像素一致 (A/B 已验), 旧版本照读。
//   debug.reverie.pngenc=qt|libpng   默认 libpng
//   debug.reverie.pnglevel=<1..9>    libpng 的 zlib 档位, 默认 6
//   debug.reverie.pngfilter=none|sub|all   默认 none
enum RevpPngEncoder { RevpPngEncoderQt = 0, RevpPngEncoderLibpng = 1 };

RevpPngEncoder revpPngEncoder()
{
#if defined(Q_OS_ANDROID)
    char value[PROP_VALUE_MAX] = {0};
    if (__system_property_get("debug.reverie.pngenc", value) > 0 && value[0]) {
        return QByteArray(value).trimmed() == QByteArrayLiteral("qt") ? RevpPngEncoderQt
                                                                     : RevpPngEncoderLibpng;
    }
#else
    const QByteArray env = qgetenv("REVERIE_PNGENC");
    if (!env.isEmpty()) {
        return env.trimmed() == QByteArrayLiteral("qt") ? RevpPngEncoderQt : RevpPngEncoderLibpng;
    }
#endif
    return RevpPngEncoderLibpng;
}

int revpLibpngLevel()
{
    int level = 6;
#if defined(Q_OS_ANDROID)
    char value[PROP_VALUE_MAX] = {0};
    if (__system_property_get("debug.reverie.pnglevel", value) > 0 && value[0]) {
        level = QByteArray(value).toInt();
    }
#else
    const QByteArray env = qgetenv("REVERIE_PNGLEVEL");
    if (!env.isEmpty()) level = env.toInt();
#endif
    return qBound(1, level, 9);
}

int revpLibpngFilter()
{
    QByteArray mode = "none";
#if defined(Q_OS_ANDROID)
    char value[PROP_VALUE_MAX] = {0};
    if (__system_property_get("debug.reverie.pngfilter", value) > 0 && value[0]) {
        mode = QByteArray(value).trimmed();
    }
#else
    const QByteArray env = qgetenv("REVERIE_PNGFILTER");
    if (!env.isEmpty()) mode = env.trimmed();
#endif
    if (mode == QByteArrayLiteral("sub")) return PNG_FILTER_SUB;
    if (mode == QByteArrayLiteral("all")) return PNG_ALL_FILTERS;
    return PNG_FILTER_NONE;
}

static void revpPngWriteCallback(png_structp png, png_bytep data, png_size_t length)
{
    auto *out = static_cast<QByteArray *>(png_get_io_ptr(png));
    if (out && length > 0) out->append(reinterpret_cast<const char *>(data), int(length));
}

// libpng 直写: QImage::Format_ARGB32 的内存序是 B,G,R,A, 用 png_set_bgr 让 libpng
// 直接按这个顺序读, 省掉一次整幅 RGBA 行重排; 预乘图先解预乘 (PNG 存的是直通 alpha)。
// 灰度图 (存储选区的掩码条目) 保持 1 字节/像素写成 grayscale PNG, 不放大成 RGBA。
QByteArray encodePngLibpng(const QImage &src, int level, int filter)
{
    if (src.isNull()) return QByteArray();
    QImage img = src;
    const bool gray = (img.format() == QImage::Format_Grayscale8);
    if (!gray && img.format() != QImage::Format_ARGB32) {
        img = img.convertToFormat(QImage::Format_ARGB32);
        if (img.isNull()) return QByteArray();
    }
    QByteArray out;
    png_structp png = png_create_write_struct(PNG_LIBPNG_VER_STRING, nullptr, nullptr, nullptr);
    if (!png) return QByteArray();
    png_infop info = png_create_info_struct(png);
    if (!info) {
        png_destroy_write_struct(&png, nullptr);
        return QByteArray();
    }
    if (setjmp(png_jmpbuf(png))) {
        png_destroy_write_struct(&png, &info);
        return QByteArray();
    }
    png_set_write_fn(png, &out, revpPngWriteCallback, nullptr);
    png_set_compression_level(png, level);
    png_set_IHDR(png, info, img.width(), img.height(), 8,
                 gray ? PNG_COLOR_TYPE_GRAY : PNG_COLOR_TYPE_RGBA,
                 PNG_INTERLACE_NONE, PNG_COMPRESSION_TYPE_DEFAULT, PNG_FILTER_TYPE_DEFAULT);
    if (!gray) png_set_bgr(png);
    png_set_filter(png, PNG_FILTER_TYPE_BASE, filter);
    png_write_info(png, info);
    for (int y = 0; y < img.height(); ++y) {
        png_write_row(png, img.constScanLine(y));
    }
    png_write_end(png, nullptr);
    png_destroy_write_struct(&png, &info);
    return out;
}

QByteArray encodePngBytes(const QImage &img, int quality)
{
    if (revpPngEncoder() == RevpPngEncoderLibpng) {
        return encodePngLibpng(img, revpLibpngLevel(), revpLibpngFilter());
    }
    QByteArray bytes;
    QBuffer buf(&bytes);
    buf.open(QIODevice::WriteOnly);
    if (!img.save(&buf, "PNG", quality)) {
        bytes.clear();
    }
    return bytes;
}

// 一个 PNG 条目, 二选一地携带数据源:
//   - img:     调用方已物化好的图 (预览 / 选区掩码这类"整份只有一张"的条目)
//   - produce: 在工作线程"现取现编码"的工厂
// 工厂的意义是**流式**: 图层/关键帧的整幅 QImage 不再全部常驻内存 —— 旧实现先给每个
// 图层造一张 ARGB32 (4096 画幅单张 64MB, 15 图层就是 960MB) 再统一编码, 大项目保存
// 的瓶颈根本不是 PNG 压缩, 而是这一坨分配与内存流量。改成按块
// "生成→编码→写盘→释放"。
// 工厂跑在工作线程上, 所以只能碰"该时刻不会被并发写"的数据: 同步保存时渲染线程
// 正阻塞在保存调用里; 异步保存用引擎线程克隆/复制出的快照设备 (见 appendSnapshotLayerJob)。
struct RevpPngJob {
    QString name;
    QImage img;                                     // 拥有的快照 (可为空)
    std::function<QByteArray(int quality, qint64 *outConvertNs, qint64 *outDeflateNs)> produce; // 或: 工作线程现取现编码
    mutable std::atomic<qint64> convertNs{0};
    mutable std::atomic<qint64> deflateNs{0};
    bool isReused = false;
    int seq = -1;

    RevpPngJob() = default;
    RevpPngJob(RevpPngJob &&o) noexcept
        : name(std::move(o.name))
        , img(std::move(o.img))
        , produce(std::move(o.produce))
        , convertNs(o.convertNs.load(std::memory_order_relaxed))
        , deflateNs(o.deflateNs.load(std::memory_order_relaxed))
        , isReused(o.isReused)
        , seq(o.seq)
    {}
    RevpPngJob &operator=(RevpPngJob &&o) noexcept {
        if (this != &o) {
            name = std::move(o.name);
            img = std::move(o.img);
            produce = std::move(o.produce);
            convertNs.store(o.convertNs.load(std::memory_order_relaxed), std::memory_order_relaxed);
            deflateNs.store(o.deflateNs.load(std::memory_order_relaxed), std::memory_order_relaxed);
            isReused = o.isReused;
            seq = o.seq;
        }
        return *this;
    }
    RevpPngJob(const RevpPngJob &o)
        : name(o.name)
        , img(o.img)
        , produce(o.produce)
        , convertNs(o.convertNs.load(std::memory_order_relaxed))
        , deflateNs(o.deflateNs.load(std::memory_order_relaxed))
        , isReused(o.isReused)
        , seq(o.seq)
    {}
    RevpPngJob &operator=(const RevpPngJob &o) {
        if (this != &o) {
            name = o.name;
            img = o.img;
            produce = o.produce;
            convertNs.store(o.convertNs.load(std::memory_order_relaxed), std::memory_order_relaxed);
            deflateNs.store(o.deflateNs.load(std::memory_order_relaxed), std::memory_order_relaxed);
            isReused = o.isReused;
            seq = o.seq;
        }
        return *this;
    }
};

// 并行编码 + 串行写入 (zip 条目只能按顺序写) + 逐块释放。
// 峰值内存 ≈ min(线程数, 条目数) × 单图 (Krita 转换临时缓冲 + QImage + PNG 字节),


// 已经是压缩格式的资源 (音频/视频/图片) 再塞进 zip 里 deflate 一遍, 体积几乎不变、
// 纯白烧 CPU; 大项目里这类资产可达几十 MB。只对确定已压缩的扩展名关闭容器压缩。
bool isPrecompressedAsset(const QString &fileName)
{
    const QString ext = fileName.section(QLatin1Char('.'), -1).toLower();
    static const char *kExts[] = {"mp4", "m4v", "mov", "mkv", "webm", "avi", "mp3", "m4a",
                                  "aac", "ogg", "opus", "flac", "jpg", "jpeg", "png", "gif",
                                  "webp", "zip", "gz", "apk"};
    for (const char *e : kExts) {
        if (ext == QLatin1String(e)) return true;
    }
    return false;
}

// 图层快照: 引擎线程上做瓦片级 COW 克隆 (makeCloneFrom → fastBitBlt 只搬指针),
// 真正昂贵的 readBytes + convertPixelsTo + PNG 编码留给工作线程并行做。
// 稀疏层优化: 取 exactBounds() 与画布交集，稀疏层仅转换有效矩形再贴入整幅画布，大幅降低大画幅下的内存带宽。
RevpPngJob makeSnapshotLayerJob(const QString &name, const KisPaintDeviceSP &dev, int docW, int docH)
{
    RevpPngJob job;
    job.name = name;
    if (!dev) return job;
    const QRect docRect(0, 0, docW, docH);
    const QRect bounds = dev->exactBounds().intersected(docRect);
    const bool isAlphaMask = (dev->pixelSize() == 1);
    const quint8 defAlpha = isAlphaMask ? *dev->defaultPixel().data() : 0;
    KisPaintDeviceSP snap = new KisPaintDevice(dev->colorSpace());
    if (isAlphaMask) {
        snap->setDefaultPixel(dev->defaultPixel());
    }
    if (!bounds.isEmpty()) {
        snap->makeCloneFrom(dev, bounds);
    }
    job.produce = [snap, bounds, docW, docH, docRect, isAlphaMask, defAlpha](int quality, qint64 *outConvertNs, qint64 *outDeflateNs) {
        QElapsedTimer t;
        t.start();
        QImage img;
        if (bounds.isEmpty()) {
            img = QImage(1, 1, QImage::Format_ARGB32_Premultiplied);
            if (isAlphaMask && defAlpha != 255) {
                img.fill(QColor(defAlpha, defAlpha, defAlpha, 255));
            } else {
                img.fill(Qt::transparent);
            }
        } else if (bounds == docRect) {
            img = reverieDeviceToQImage(snap, 0, 0, docW, docH);
            if (img.isNull()) {
                img = QImage(1, 1, QImage::Format_ARGB32_Premultiplied);
                img.fill(Qt::transparent);
            }
        } else {
            // 稀疏: 只转换有效区域，避免 24MP 全画幅无效色彩转换与临时内存分配
            QImage part = reverieDeviceToQImage(snap, bounds.x(), bounds.y(), bounds.width(), bounds.height());
            if (part.isNull()) {
                img = QImage(1, 1, QImage::Format_ARGB32_Premultiplied);
                img.fill(Qt::transparent);
            } else {
                if (part.format() != QImage::Format_ARGB32_Premultiplied) {
                    part = part.convertToFormat(QImage::Format_ARGB32_Premultiplied);
                }
                img = QImage(docW, docH, QImage::Format_ARGB32_Premultiplied);
                if (isAlphaMask) {
                    img.fill(QColor(defAlpha, defAlpha, defAlpha, 255));
                } else {
                    img.fill(Qt::transparent);
                }
                const int lineBytes = bounds.width() * 4;
                const int bx = bounds.x();
                const int by = bounds.y();
                for (int y = 0; y < bounds.height(); ++y) {
                    uchar *dst = img.scanLine(by + y) + bx * 4;
                    const uchar *src = part.constScanLine(y);
                    memcpy(dst, src, lineBytes);
                }
            }
        }
        if (outConvertNs) *outConvertNs = t.nsecsElapsed();
        t.start();
        QByteArray bytes = encodePngBytes(img, quality);
        if (outDeflateNs) *outDeflateNs = t.nsecsElapsed();
        return bytes;
    };
    return job;
}

// 动画关键帧快照: writeToDevice 把该帧像素拷进独立设备 (引擎线程, 瓦片级),
// 转换 + 编码在工作线程。
RevpPngJob makeKeyframePngJob(const QString &name, KisRasterKeyframeChannel *ch,
                              const KisPaintDeviceSP &dev, int time, int docW, int docH)
{
    RevpPngJob job;
    job.name = name;
    if (!ch || !dev) return job;
    KisPaintDeviceSP frameDev = new KisPaintDevice(dev->colorSpace());
    ch->writeToDevice(time, frameDev);
    const QRect docRect(0, 0, docW, docH);
    const QRect bounds = frameDev->exactBounds().intersected(docRect);
    job.produce = [frameDev, bounds, docW, docH, docRect](int quality, qint64 *outConvertNs, qint64 *outDeflateNs) {
        QElapsedTimer t;
        t.start();
        QImage img;
        if (bounds.isEmpty()) {
            img = QImage(1, 1, QImage::Format_ARGB32_Premultiplied);
            img.fill(Qt::transparent);
        } else if (bounds == docRect) {
            img = reverieDeviceToQImage(frameDev, 0, 0, docW, docH);
            if (img.isNull()) return QByteArray();
        } else {
            QImage part = reverieDeviceToQImage(frameDev, bounds.x(), bounds.y(), bounds.width(), bounds.height());
            if (part.isNull()) return QByteArray();
            if (part.format() != QImage::Format_ARGB32_Premultiplied) {
                part = part.convertToFormat(QImage::Format_ARGB32_Premultiplied);
            }
            img = QImage(docW, docH, QImage::Format_ARGB32_Premultiplied);
            img.fill(Qt::transparent);
            const int lineBytes = bounds.width() * 4;
            const int bx = bounds.x();
            const int by = bounds.y();
            for (int y = 0; y < bounds.height(); ++y) {
                uchar *dst = img.scanLine(by + y) + bx * 4;
                const uchar *src = part.constScanLine(y);
                memcpy(dst, src, lineBytes);
            }
        }
        if (outConvertNs) *outConvertNs = t.nsecsElapsed();
        if (img.isNull()) return QByteArray();
        t.start();
        QByteArray bytes = encodePngBytes(img, quality);
        if (outDeflateNs) *outDeflateNs = t.nsecsElapsed();
        return bytes;
    };
    return job;
}

struct SaveError {
    QString stage;
    int errNo = 0;
    QString detail;
};

static std::mutex s_saveErrorMutex;
static SaveError s_lastSaveError;

static void setLastSaveError(const SaveError &err) {
    std::lock_guard<std::mutex> lock(s_saveErrorMutex);
    s_lastSaveError = err;
}

static SaveError getLastSaveErrorInternal() {
    std::lock_guard<std::mutex> lock(s_saveErrorMutex);
    return s_lastSaveError;
}

bool verifyAndCommitTmp(const QString &tmpPath, const QString &dstPath, SaveError *errOut = nullptr)
{
    // 1. 验证写入后的临时文件非空且具备基础 ZIP 尺寸 (ZIP EOCD 记录最小 22 字节)
    QFile tmpFile(tmpPath);
    if (!tmpFile.exists()) {
        qWarning() << "verifyAndCommitTmp: tmp file does not exist:" << tmpPath;
        if (errOut) *errOut = {"tmp_missing", errno, QString("Temporary file does not exist: %1").arg(tmpPath)};
        return false;
    }
    if (tmpFile.size() < 22) {
        qWarning() << "verifyAndCommitTmp: tmp file invalid or truncated, size=" << tmpFile.size();
        if (errOut) *errOut = {"tmp_truncated", errno, QString("Temporary file truncated or too small (%1 bytes): %2").arg(tmpFile.size()).arg(tmpPath)};
        tmpFile.remove();
        return false;
    }

    // 2. 校验 ZIP 尾部 EOCD (End of Central Directory 签名 0x06054b50)
    if (!tmpFile.open(QIODevice::ReadOnly)) {
        qWarning() << "verifyAndCommitTmp: failed to open tmp file for verification:" << tmpPath;
        if (errOut) *errOut = {"tmp_open_read", errno, QString("Failed to open tmp file for verification (errno=%1): %2").arg(errno).arg(tmpPath)};
        tmpFile.remove();
        return false;
    }
    const qint64 fileSize = tmpFile.size();
    const qint64 searchLen = qMin<qint64>(fileSize, 1024);
    if (!tmpFile.seek(fileSize - searchLen)) {
        if (errOut) *errOut = {"seek_failed", errno, QString("Failed to seek tmp file: %1").arg(tmpPath)};
        tmpFile.close();
        tmpFile.remove();
        return false;
    }
    const QByteArray tail = tmpFile.read(searchLen);
    tmpFile.close();

    const char eocdMagic[] = {0x50, 0x4b, 0x05, 0x06};
    if (tail.indexOf(QByteArray::fromRawData(eocdMagic, 4)) < 0) {
        qWarning() << "verifyAndCommitTmp: missing ZIP EOCD magic, file corrupted during write:" << tmpPath;
        if (errOut) *errOut = {"eocd_corrupt", 0, QString("Missing ZIP EOCD magic in %1, archive corrupted during write").arg(tmpPath)};
        QFile::remove(tmpPath);
        return false;
    }

    // 3. fsync 强制物理落盘 (防断电/掉电导致闪存空洞)
    int fd = ::open(tmpPath.toUtf8().constData(), O_RDONLY);
    if (fd >= 0) {
        if (::fsync(fd) != 0) {
            qWarning() << "fsync failed on tmp file, errno=" << errno;
        }
        ::close(fd);
    }

    // 4. POSIX 原子替换覆盖已有目标 (Linux ::rename 具备原子替换语义，杜绝提前 remove 造成的无文件窗口期)
    const QByteArray srcUtf8 = tmpPath.toUtf8();
    const QByteArray dstUtf8 = dstPath.toUtf8();
    if (::rename(srcUtf8.constData(), dstUtf8.constData()) != 0) {
        const int renameErr = errno;
        qWarning() << "verifyAndCommitTmp: atomic ::rename failed, errno=" << renameErr << ", falling back to copy replacement";
        QFile::remove(dstPath);
        if (!QFile::rename(tmpPath, dstPath)) {
            if (!QFile::copy(tmpPath, dstPath)) {
                if (errOut) *errOut = {"commit_failed", renameErr, QString("Both rename and copy failed to commit tmp to %1 (errno=%2)").arg(dstPath).arg(renameErr)};
                QFile::remove(tmpPath);
                return false;
            }
            QFile::remove(tmpPath);
        }
    }

    QFile f(dstPath);
    const bool valid = f.exists() && f.size() > 0;
    if (!valid && errOut) {
        *errOut = {"commit_verify", errno, QString("Destination file missing or empty after commit: %1").arg(dstPath)};
    }
    return valid;
}

// 快照 || 编码/写盘 流水线:
// 引擎线程按序投递条目 (meta, xml, preview, layers, assets, recording)，
// 工作线程池并行编码 PNG，专用写盘线程严格按顺序开包写入。
// 峰值在飞编码任务数受限于池线程数 × 2，有效避免大画幅多图层下的内存暴涨。
class RevpSavePipeline {
public:
    struct Entry {
        QString name;
        QByteArray data;
        bool isPng = false;
        bool isCompressed = true;
        bool reused = false;
        KisPaintDeviceSP tiles;
        std::atomic<bool> ready{false};
        qint64 convertNs = 0;
        qint64 deflateNs = 0;
    };

    RevpSavePipeline(const QString &path, RevpPngStats *stats = nullptr)
        : m_path(path), m_tmpPath(path + ".tmp"), m_externalStats(stats)
    {
        m_pool = reverieBackgroundPool();
        m_quality = revpPngQuality();
        m_maxInFlight = qMax(2, m_pool->maxThreadCount() * 2);
    }

    ~RevpSavePipeline() {
        if (m_writerThread.joinable()) {
            m_writerThread.join();
        }
        drainInFlightTasks();
    }

    void startWriter() {
        m_writerThread = std::thread([this]() {
            runWriter();
        });
    }

    // Detach the tile map on the engine thread. Pixel data remains shared until the next edit.
    void addTiles(const QString &name, KisPaintDeviceSP dev) {
        if (m_abort.load(std::memory_order_acquire)) return;
        auto entry = std::make_shared<Entry>();
        entry->name = name;
        entry->tiles = new KisPaintDevice(*dev);
        entry->ready.store(true, std::memory_order_release);
        {
            std::lock_guard<std::mutex> lock(m_mutex);
            m_entries.push_back(entry);
        }
        m_cvWriter.notify_one();
    }

    void addRawEntry(const QString &name, const QByteArray &data, bool isPng, bool isCompressed) {
        if (m_abort.load(std::memory_order_acquire)) return;
        auto entry = std::make_shared<Entry>();
        entry->name = name;
        entry->data = data;
        entry->isPng = isPng;
        entry->isCompressed = isCompressed;
        entry->ready.store(true, std::memory_order_release);

        {
            std::lock_guard<std::mutex> lock(m_mutex);
            m_entries.push_back(entry);
        }
        m_cvWriter.notify_one();
    }

    // 增量保存: 直接沿用上次产物里的 PNG 字节 (不转换、不 deflate)
    void addReusedPng(const QString &name, const QByteArray &data) {
        if (m_abort.load(std::memory_order_acquire)) return;
        auto entry = std::make_shared<Entry>();
        entry->name = name;
        entry->data = data;
        entry->isPng = true;
        entry->isCompressed = false;
        entry->reused = true;
        entry->ready.store(true, std::memory_order_release);
        {
            std::lock_guard<std::mutex> lock(m_mutex);
            m_entries.push_back(entry);
        }
        m_cvWriter.notify_one();
    }

    void enqueueJob(RevpPngJob &&job) {
        if (m_abort.load(std::memory_order_acquire)) return;
        auto entry = std::make_shared<Entry>();
        entry->name = job.name;
        entry->isPng = true;
        entry->isCompressed = false;

        {
            std::unique_lock<std::mutex> lock(m_mutex);
            m_cvProducer.wait(lock, [this]() {
                return m_abort.load(std::memory_order_acquire) ||
                       (m_inFlight.load(std::memory_order_relaxed) < m_maxInFlight);
            });
            if (m_abort.load(std::memory_order_acquire)) return;
            m_entries.push_back(entry);
            m_inFlight.fetch_add(1, std::memory_order_relaxed);
        }

        // 任务一旦 start 就一定要跑完并递减计数；drain 靠它判断 this 还能不能被析构。
        // 先加计数再 start：即使写盘线程恰好在两步之间 abort，任务也会被执行（开头读 abort 后空转）。
        m_liveTasks.fetch_add(1, std::memory_order_release);
        try {
            m_pool->start([this, entry, job = std::move(job)]() mutable {
                if (!m_abort.load(std::memory_order_acquire)) {
                    qint64 cNs = 0, dNs = 0;
                    if (job.produce) {
                        entry->data = job.produce(m_quality, &cNs, &dNs);
                    } else if (!job.img.isNull()) {
                        QElapsedTimer t;
                        t.start();
                        entry->data = encodePngBytes(job.img, m_quality);
                        dNs = t.nsecsElapsed();
                    }
                    entry->convertNs = cNs;
                    entry->deflateNs = dNs;
                }
                entry->ready.store(true, std::memory_order_release);

                m_inFlight.fetch_sub(1, std::memory_order_relaxed);
                m_cvProducer.notify_one();
                m_cvWriter.notify_one();

                // 任务内最后一次触碰 pipeline 成员：计数器递减必须排在上面所有访问之后，
                // notify 放在锁内 —— drain 观察到 0 时，任务已经不会再访问 this。
                std::lock_guard<std::mutex> drainLock(m_drainMutex);
                m_liveTasks.fetch_sub(1, std::memory_order_release);
                m_drainCv.notify_all();
            });
        } catch (...) {
            // 投递失败（分配 OOM 等）：回滚计数并中止整次保存，避免 waitDone 永久等待一个不会执行的任务
            qWarning() << "RevpSavePipeline: failed to enqueue encode task, aborting save";
            m_abort.store(true, std::memory_order_release);
            m_cvProducer.notify_all();
            m_cvWriter.notify_all();
            std::lock_guard<std::mutex> drainLock(m_drainMutex);
            m_liveTasks.fetch_sub(1, std::memory_order_release);
            m_drainCv.notify_all();
        }
    }

    void finishProduction() {
        {
            std::lock_guard<std::mutex> lock(m_mutex);
            m_productionFinished = true;
        }
        m_cvWriter.notify_one();
    }

    bool waitDone() {
        if (m_writerThread.joinable()) {
            m_writerThread.join();
        }
        // 写盘线程可能先于在飞编码任务退出（写盘失败 abort / ready 已置但任务还差最后几条指令），
        // 不 drain 就返回会让调用方随即析构对象，任务再摸 this 就是 use-after-free。
        drainInFlightTasks();
        if (m_externalStats) {
            *m_externalStats = m_stats;
        }
        return m_success;
    }

    const RevpPngStats &stats() const { return m_stats; }
    const SaveError &error() const { return m_error; }

private:
    // 等所有已 start 的编码任务真正结束。任务由进程级、永不析构的线程池执行，
    // 且 enqueueJob 在投递失败时会回滚计数，所以这里可以无超时等待；超时后放行反而会留下 UAF。
    void drainInFlightTasks() {
        std::unique_lock<std::mutex> lock(m_drainMutex);
        m_drainCv.wait(lock, [this]() {
            return m_liveTasks.load(std::memory_order_acquire) == 0;
        });
    }

    void runWriter() {
        QScopedPointer<KoStore> store(KoStore::createStore(m_tmpPath, KoStore::Write, "application/x-reveriepaint", KoStore::Zip));
        if (!store || store->bad()) {
            m_error = {"create_store", errno, QString("Failed to create KoStore zip archive at %1 (errno=%2)").arg(m_tmpPath).arg(errno)};
            m_success = false;
            m_abort.store(true, std::memory_order_release);
            m_cvProducer.notify_all();
            return;
        }

        size_t nextIndex = 0;
        QElapsedTimer writeTimer;

        while (true) {
            std::shared_ptr<Entry> entry;
            {
                std::unique_lock<std::mutex> lock(m_mutex);
                m_cvWriter.wait(lock, [this, nextIndex]() {
                    if (m_abort.load(std::memory_order_acquire)) return true;
                    if (nextIndex < m_entries.size()) {
                        return m_entries[nextIndex]->ready.load(std::memory_order_acquire);
                    }
                    return m_productionFinished;
                });

                if (m_abort.load(std::memory_order_acquire)) break;

                if (nextIndex < m_entries.size()) {
                    if (m_entries[nextIndex]->ready.load(std::memory_order_acquire)) {
                        entry = m_entries[nextIndex];
                        nextIndex++;
                    }
                } else if (m_productionFinished) {
                    break;
                }
            }

            if (!entry) continue;

            m_stats.convertNs += entry->convertNs;
            m_stats.deflateNs += entry->deflateNs;
            m_stats.encodeNs += (entry->convertNs + entry->deflateNs);

            if (entry->tiles) {
                writeTimer.start();
                const bool ok = reverie::sparse::writeDevice(store.data(), entry->name, entry->tiles);
                entry->tiles = nullptr;
                if (!ok) {
                    m_error = {"write_tiles", errno, QString("Failed to write raster %1").arg(entry->name)};
                    m_abort.store(true, std::memory_order_release);
                    m_cvProducer.notify_all();
                    break;
                }
                m_stats.writeNs += writeTimer.nsecsElapsed();
            } else if (!entry->data.isEmpty()) {
                if (entry->isPng) {
                    m_stats.count++;
                    m_stats.bytes += entry->data.size();
                }
                if (entry->reused) {
                    m_stats.reusedEntries++;
                    m_stats.reusedBytes += entry->data.size();
                }
                writeTimer.start();

                store->setCompressionEnabled(entry->isCompressed);
                if (!store->open(entry->name)) {
                    m_error = {"open_entry", errno, QString("Failed to open zip entry %1 (errno=%2)").arg(entry->name).arg(errno)};
                    m_abort.store(true, std::memory_order_release);
                    m_cvProducer.notify_all();
                    break;
                }
                const qint64 written = store->write(entry->data);
                if (written != entry->data.size()) {
                    m_error = {"write_entry", errno, QString("Failed to write zip entry %1: wrote %2 of %3 bytes (errno=%4)").arg(entry->name).arg(written).arg(entry->data.size()).arg(errno)};
                    store->close();
                    m_abort.store(true, std::memory_order_release);
                    m_cvProducer.notify_all();
                    break;
                }
                if (!store->close()) {
                    m_error = {"close_entry", errno, QString("Failed to close zip entry %1 (errno=%2)").arg(entry->name).arg(errno)};
                    m_abort.store(true, std::memory_order_release);
                    m_cvProducer.notify_all();
                    break;
                }

                const qint64 w = writeTimer.nsecsElapsed();
                m_stats.zipWriteNs += w;
                m_stats.writeNs += w;
            } else if (entry->isPng && !entry->reused) {
                m_error = {"png_encode", 0, QString("PNG encode returned empty data for %1").arg(entry->name)};
                m_abort.store(true, std::memory_order_release);
                m_cvProducer.notify_all();
                break;
            }
            entry->data.clear();
        }

        if (m_abort.load(std::memory_order_acquire)) {
            // abort 可能来自写盘错误，也可能来自后续新增的取消来源（如任务投递失败）:
            // 只要 abort 就不能继续 commit 半截 zip，没有 stage 时补一个默认原因。
            if (m_error.stage.isEmpty()) {
                m_error = {"aborted", 0, QStringLiteral("Save pipeline aborted before commit")};
            }
            store.reset();
            QFile::remove(m_tmpPath);
            m_success = false;
            return;
        }

        QElapsedTimer closeTimer;
        closeTimer.start();
        store.reset(); // 关闭并落盘 zip

        m_success = verifyAndCommitTmp(m_tmpPath, m_path, &m_error);

        const qint64 c = closeTimer.nsecsElapsed();
        m_stats.closeNs += c;
        m_stats.writeNs += c;
    }

    QString m_path;
    QString m_tmpPath;
    SaveError m_error;
    RevpPngStats *m_externalStats = nullptr;
    RevpPngStats m_stats;
    QThreadPool *m_pool = nullptr;
    int m_quality = 70;
    int m_maxInFlight = 8;
    std::atomic<int> m_inFlight{0};
    std::atomic<bool> m_abort{false};
    // 已投递到线程池、尚未结束的编码任务数（含排队中）；析构前必须归零
    std::atomic<int> m_liveTasks{0};
    std::mutex m_drainMutex;
    std::condition_variable m_drainCv;
    bool m_productionFinished = false;
    bool m_success = false;

    std::vector<std::shared_ptr<Entry>> m_entries;
    std::mutex m_mutex;
    std::condition_variable m_cvWriter;
    std::condition_variable m_cvProducer;
    std::thread m_writerThread;
};

// ---- 增量保存: 未改动的图层沿用上次同路径产物里的 PNG 字节 ----
// 判据: node 指针 + 图层名 + KisPaintDevice::sequenceNumber() 均未变, 且旧文件 size+mtime
// 与上次保存完成时一致。任一不满足就退回全量编码, 绝不因缓存让保存失败。
// seq 必须在引擎线程快照时刻采集 (异步保存时引擎线程仍在绘制)。
// 默认开启; 需要整体关掉时 `setprop debug.reverie.saveincr 0` (按次读属性, 立即生效)。
// 复用条目像素自检 `debug.reverie.saveverify 1` 保持不变 (默认关, 只用于压测)。
struct SavedLayerEntry {
    quintptr node = 0;
    QString layerName;
    int seq = -1;
};
struct SavedFileIndex {
    qint64 size = 0;
    qint64 mtimeMs = 0;
    QHash<QString, SavedLayerEntry> entries;
};
std::mutex s_incrMutex;
QHash<QString, SavedFileIndex> s_incrCache;

struct RevpIncrCtx {
    bool enabled = false;
    bool verify = false;
    QString path;
    std::shared_ptr<KoStore> old;
    QHash<QString, SavedLayerEntry> oldEntries;
    QHash<QString, SavedLayerEntry> newEntries;
};

std::shared_ptr<RevpIncrCtx> revpIncrBegin(const QString &path)
{
    auto ctx = std::make_shared<RevpIncrCtx>();
    ctx->path = path;
    ctx->enabled = rpDebugFlag("debug.reverie.saveincr", "REVERIE_SAVEINCR", true);
    ctx->verify = rpDebugFlag("debug.reverie.saveverify", "REVERIE_SAVEVERIFY", false);
    if (!ctx->enabled) return ctx;
    {
        std::lock_guard<std::mutex> lock(s_incrMutex);
        auto it = s_incrCache.constFind(path);
        if (it != s_incrCache.constEnd()) {
            const QFileInfo fi(path);
            if (fi.exists() && fi.size() == it->size
                && fi.lastModified().toMSecsSinceEpoch() == it->mtimeMs) {
                ctx->oldEntries = it->entries;
            } else {
                s_incrCache.remove(path);
            }
        }
    }
    if (!ctx->oldEntries.isEmpty()) {
        KoStore *st = KoStore::createStore(path, KoStore::Read, "", KoStore::Zip);
        if (st && !st->bad()) {
            ctx->old.reset(st);
        } else {
            delete st;
            ctx->oldEntries.clear();
        }
    }
    return ctx;
}

// 命中则返回旧 PNG 字节 (已校验 PNG 魔数), 否则空
QByteArray revpIncrLookup(RevpIncrCtx &ctx, const QString &name, const SavedLayerEntry &cur)
{
    auto it = ctx.oldEntries.constFind(name);
    if (it == ctx.oldEntries.constEnd() || !ctx.old) return QByteArray();
    if (it->node != cur.node || it->layerName != cur.layerName || it->seq != cur.seq) return QByteArray();
    if (!ctx.old->open(name)) return QByteArray();
    QByteArray data = ctx.old->read(ctx.old->size());
    ctx.old->close();
    static const char kMagic[] = "\x89PNG\r\n\x1a\n";
    if (data.size() < 8 || memcmp(data.constData(), kMagic, 8) != 0) return QByteArray();
    return data;
}

void revpIncrEnqueueLayer(RevpSavePipeline *pipeline, RevpIncrCtx &ctx, const QString &name,
                          const QString &layerName, KisNode *node, KisPaintDeviceSP dev,
                          bool eligible, int docW, int docH)
{
    if (!ctx.enabled || !eligible) {
        pipeline->enqueueJob(makeSnapshotLayerJob(name, dev, docW, docH));
        return;
    }
    SavedLayerEntry cur;
    cur.node = reinterpret_cast<quintptr>(node);
    cur.layerName = layerName;
    cur.seq = dev->sequenceNumber(); // 快照时刻 (引擎线程), 先于克隆
    ctx.newEntries.insert(name, cur);
    const QByteArray old = revpIncrLookup(ctx, name, cur);
    if (!old.isEmpty() && !ctx.verify) {
        pipeline->addReusedPng(name, old);
        return;
    }
    RevpPngJob job = makeSnapshotLayerJob(name, dev, docW, docH);
    if (!old.isEmpty() && ctx.verify) {
        // 自检: 同像素同档位的 PNG 编码结果应逐字节一致, 不一致说明漏了 setDirty
        auto inner = job.produce;
        job.produce = [inner, old, name](int q, qint64 *c, qint64 *d) {
            QByteArray fresh = inner(q, c, d);
            if (fresh != old) {
                RPC_LOG("saveverify MISMATCH %s: reused entry differs from fresh encode",
                        name.toUtf8().constData());
            }
            return fresh;
        };
    }
    pipeline->enqueueJob(std::move(job));
}

// 保存成功后登记: 只记录本次实际写进产物的条目
void revpIncrCommit(RevpIncrCtx &ctx, bool ok)
{
    if (!ctx.enabled) return;
    std::lock_guard<std::mutex> lock(s_incrMutex);
    if (!ok) {
        s_incrCache.remove(ctx.path);
        return;
    }
    const QFileInfo fi(ctx.path);
    if (!fi.exists()) {
        s_incrCache.remove(ctx.path);
        return;
    }
    if (s_incrCache.size() >= 4 && !s_incrCache.contains(ctx.path)) {
        s_incrCache.erase(s_incrCache.begin());
    }
    SavedFileIndex idx;
    idx.size = fi.size();
    idx.mtimeMs = fi.lastModified().toMSecsSinceEpoch();
    idx.entries = ctx.newEntries;
    s_incrCache.insert(ctx.path, idx);
}

void writeSparseMetadata(const ReverieCore &core, QJsonObject &meta, const QSize &size)
{
    if (!core.isInfiniteCanvas()) {
        meta.remove("infiniteCanvas");
        return;
    }
    // Version 1 loaders reject zero width/height before replacing the current document.
    meta["version"] = 2;
    meta["infiniteCanvas"] = true;
    meta["canvasWidth"] = size.width();
    meta["canvasHeight"] = size.height();
    meta["width"] = 0;
    meta["height"] = 0;
    meta["backgroundArgb"] = double(core.backgroundColor().rgba());
}

QString selectionFileName(int i, bool sparse)
{
    return (sparse ? QStringLiteral("selections/selection_%1.tiles") : QStringLiteral("selections/selection_%1.png"))
        .arg(i, 3, 10, QChar('0'));
}

QImage revpComposite(ReverieCore &core, const QSize &canvasSize)
{
    if (!core.isInfiniteCanvas()) return core.renderMergedQImage();
    const QSize size = canvasSize.scaled(400, 400, Qt::KeepAspectRatio).expandedTo(QSize(1, 1));
    QImage comp(size, QImage::Format_RGBA8888_Premultiplied);
    if (comp.isNull()) return {};
    comp.fill(Qt::transparent);
    if (!core.renderDocumentThumb(size.width(), size.height(), comp.bits(), comp.bytesPerLine())) return {};
    return comp;
}

void writeVectorInk(RevpSavePipeline &pipeline, const QVector<ReverieCore::LayerEntry> &layers)
{
    for (int i = 0; i < layers.size(); ++i) {
        if (layers[i].nodeType != ReverieCore::NodeTypeVector) continue;
        if (const auto ink = reverie::vectorInk(layers[i].node)) {
            pipeline.addRawEntry(QStringLiteral("ink/%1.bin").arg(i), reverie::ink::encode(*ink), false, true);
        }
    }
}

bool writeRevpStore(const QString &path,
                    const QJsonObject &meta,
                    const QString &layersXml,
                    QVector<RevpPngJob> pngJobs,
                    const QMap<QString, QByteArray> &assets,
                    const QByteArray &recordingBlob,
                    QVector<RevpPngJob> selectionPngJobs,
                    RevpPngStats *outStats = nullptr)
{
    RevpSavePipeline pipeline(path, outStats);
    pipeline.startWriter();
    QJsonDocument doc(meta);
    pipeline.addRawEntry("meta.json", doc.toJson(QJsonDocument::Indented), false, true);
    if (!layersXml.isEmpty()) {
        pipeline.addRawEntry("layers.xml", layersXml.toUtf8(), false, true);
    }
    for (RevpPngJob &job : pngJobs) {
        pipeline.enqueueJob(std::move(job));
    }
    for (auto it = assets.constBegin(); it != assets.constEnd(); ++it) {
        pipeline.addRawEntry("assets/" + it.key(), it.value(), false, !isPrecompressedAsset(it.key()));
    }
    for (RevpPngJob &job : selectionPngJobs) {
        pipeline.enqueueJob(std::move(job));
    }
    if (!recordingBlob.isEmpty()) {
        pipeline.addRawEntry("recording", recordingBlob, false, true);
    }
    pipeline.finishProduction();
    return pipeline.waitDone();
}

static std::atomic<bool> s_savingRevpAsync{false};

} // namespace

void revpClearSaveCache()
{
    std::lock_guard<std::mutex> lock(s_incrMutex);
    s_incrCache.clear();
}

bool ReverieCore::saveRevp(const QString &path, const QString &extraMetaJson, const QByteArray &recordingBlob)
{
    // Preview transactions temporarily remove the transformed pixels from their layers.
    if (isTransformPreviewOpen()) {
        setLastSaveError({"busy", 0, "Transform preview in progress"});
        return false;
    }
    KisImageSP image = m_document ? m_document : KisImageSP();
    if (!image) {
        setLastSaveError({"no_document", 0, "No active document image"});
        return false;
    }

    // 阶段计时: [保存开始, 调用 writeRevpStore) = 引擎线程上的快照工作 (元数据 + 预览
    // 转换 + 图层/关键帧快照 + 选区掩码读取); 之后的耗时由 writeRevpStore 回填编码/写盘
    const qint64 saveStartMs = QDateTime::currentMSecsSinceEpoch();

    syncLayersFromImage();

    // 1. Meta / Manifest JSON
    QJsonObject meta;
    meta["version"] = 1;
    meta["appName"] = "ReveriePaint";
    meta["width"] = image->width();
    meta["height"] = image->height();
    meta["colorMode"] = "RGB";
    meta["colorDepth"] = 8;
    meta["xRes"] = image->xRes();
    meta["yRes"] = image->yRes();
    meta["createdTime"] = QDateTime::currentDateTime().toString(Qt::ISODate);
    meta["modifiedTime"] = QDateTime::currentDateTime().toString(Qt::ISODate);

    // Merge in extra metadata passed from Java/Kotlin (stroke count, draw duration, etc.)
    if (!extraMetaJson.isEmpty()) {
        QJsonDocument extraDoc = QJsonDocument::fromJson(extraMetaJson.toUtf8());
        if (extraDoc.isObject()) {
            QJsonObject extraObj = extraDoc.object();
            for (auto it = extraObj.begin(); it != extraObj.end(); ++it) {
                meta[it.key()] = it.value();
            }
        }
    }

    writeSparseMetadata(*this, meta, image->size());
    meta["pigment_mixing"] = m_pigmentMixing;
    if (referenceLayerIndex() >= 0) meta["reference_layer_uuid"] = m_referenceLayerUuid;
    meta["pigment_version"] = 1;

    // Author metadata
    if (!meta.contains("author") && m_authorProfile.enabled && !m_authorProfile.isEmpty()) {
        QJsonObject authorObj;
        authorObj["name"] = m_authorProfile.name;
        authorObj["nickname"] = m_authorProfile.nickname;
        authorObj["organization"] = m_authorProfile.organization;
        authorObj["email"] = m_authorProfile.email;
        authorObj["website"] = m_authorProfile.website;
        authorObj["copyright"] = m_authorProfile.copyright;
        meta["author"] = authorObj;
    }

    if (!meta.contains("selectedLayerIndex")) {
        meta["selectedLayerIndex"] = m_currentLayer;
    }

    // Layer metadata array
    QJsonArray layersArray;
    for (int i = 0; i < m_layers.size(); ++i) {
        const LayerEntry &e = m_layers[i];
        QJsonObject layerObj;
        layerObj["index"] = i;
        layerObj["name"] = e.name;
        layerObj["visible"] = e.visible;
        layerObj["opacity"] = layerOpacity(i);
        layerObj["blendMode"] = layerBlendMode(i);
        layerObj["locked"] = e.locked;
        layerObj["alphaLocked"] = e.alphaLocked;
        layerObj["clipped"] = e.clipped;
        layerObj["alphaInherited"] = e.alphaInherited;
        layerObj["isGroup"] = e.isGroup;
        if (e.isGroup) {
            const KisGroupLayer *grp = dynamic_cast<const KisGroupLayer *>(e.node);
            layerObj["passThrough"] = grp && grp->passThroughMode();
        }
        layerObj["depth"] = e.depth;
        layerObj["colorLabel"] = e.colorLabel;
        layerObj["background"] = e.background;
        layerObj["isStrokeLayer"] = e.isStrokeLayer;
        layerObj["strokeSize"] = e.strokeSize;
        layerObj["strokeColor"] = static_cast<double>(e.strokeColor);
        layerObj["strokePosition"] = e.strokePosition;
        layerObj["strokeOpacity"] = e.strokeOpacity;
        layerObj["nodeType"] = e.nodeType;

        // 动画轨道: 记录关键帧时间列表 (时间轴画廊标识也依赖它)
        KisRasterKeyframeChannel *kfCh = revpRasterChannel(e.node, false);
        if (kfCh) {
            QList<int> times = kfCh->allKeyframeTimes().values();
            std::sort(times.begin(), times.end());
            if (!times.isEmpty()) {
                layerObj["animated"] = true;
                QJsonArray kArr;
                for (int t : times) kArr.append(t);
                layerObj["keyframes"] = kArr;
            }
        }
        // 洋葱皮开关: per-paint-layer 属性, 单独持久化 (重进画布后需还原)
        if (const KisPaintLayer *pl = dynamic_cast<const KisPaintLayer *>(e.node)) {
            // 抑制窗口 (播放) 里 node property 已被压掉, 序列化走逻辑状态,
            // 否则播放中的 autosave 会把各层洋葱皮永久存成 false
            if (onionSkinLogicalEnabled(pl)) {
                layerObj["onionskin"] = true;
            }
        }
        layersArray.append(layerObj);
    }
    meta["layers"] = layersArray;

    // 动画元信息 (以引擎为唯一真身; 无动画文档这里只有默认帧率, 无害)
    {
        QJsonObject animObj;
        animObj["framerate"] = animationFramerate();
        int pbStart = 0;
        int pbEnd = 0;
        animationPlaybackRange(&pbStart, &pbEnd);
        animObj["playbackStart"] = pbStart;
        animObj["playbackEnd"] = pbEnd;
        animObj["currentTime"] = animationCurrentTime();

        // 关键帧色标与末帧保持时长
        QJsonArray tagsArr;
        for (auto it = m_keyframeTags.constBegin(); it != m_keyframeTags.constEnd(); ++it) {
            QJsonObject tagObj;
            tagObj["layer"] = int(quint32(it.key() >> 32));
            tagObj["time"] = int(quint32(it.key() & 0xFFFFFFFFULL));
            tagObj["tag"] = it.value();
            tagsArr.append(tagObj);
        }
        animObj["keyframeTags"] = tagsArr;

        QJsonObject holdsObj;
        for (auto it = m_lastFrameHold.constBegin(); it != m_lastFrameHold.constEnd(); ++it) {
            holdsObj[QString::number(it.key())] = it.value();
        }
        animObj["lastFrameHolds"] = holdsObj;

        meta["animation"] = animObj;
    }

    if (m_isCollabProject) {
        meta["isCollab"] = true;
        if (!m_collabRoomCode.isEmpty()) {
            meta["collabRoomCode"] = m_collabRoomCode;
        }
    }

    QJsonArray assetNames;
    for (auto it = m_revAssets.constBegin(); it != m_revAssets.constEnd(); ++it) {
        assetNames.append(it.key());
    }
    if (!assetNames.isEmpty()) {
        meta["assets"] = assetNames;
    }

    if (!m_storedSelections.isEmpty()) {
        QJsonArray selArr;
        for (int i = 0; i < m_storedSelections.size(); ++i) {
            const StoredSelection &item = m_storedSelections[i];
            const QString fileName = selectionFileName(i, m_infiniteCanvas);
            QJsonObject sObj;
            sObj["id"] = item.id;
            sObj["name"] = item.name;
            sObj["file"] = fileName;
            selArr.append(sObj);
        }
        meta["storedSelections"] = selArr;
    }

    QString xml;
    writeLayersXml(&xml);

    RevpPngStats pngStats;
    auto incr = revpIncrBegin(path);
    RevpSavePipeline pipeline(path, &pngStats);
    pipeline.startWriter();

    QJsonDocument doc(meta);
    pipeline.addRawEntry(QStringLiteral("meta.json"), doc.toJson(QJsonDocument::Indented), false, true);
    if (!xml.isEmpty()) {
        pipeline.addRawEntry(QStringLiteral("layers.xml"), xml.toUtf8(), false, true);
        writeVectorInk(pipeline, m_layers);
    }

    // 预览/缩略图: 只有这一项需要整幅物化 (缩略图要从它缩放), 其余条目全部流式
    // 取图走 renderMergedQImage() (上游 1.3.3): 有描边图层时合成后才是正确画面
    QElapsedTimer stageTimer;
    stageTimer.start();
    const QImage comp = revpComposite(*this, image->size());
    const int docW = image->width();
    const int docH = image->height();

    if (!comp.isNull()) {
        const int maxDim = revpPreviewMaxDim();
        QImage previewImg = comp;
        if (maxDim > 0 && (previewImg.width() > maxDim || previewImg.height() > maxDim)) {
            previewImg = previewImg.scaled(maxDim, maxDim, Qt::KeepAspectRatio, Qt::SmoothTransformation);
        }
        RevpPngJob preview;
        preview.name = QStringLiteral("preview.png");
        preview.img = previewImg; // 共享引用 (不复制像素), 写完即释放
        pipeline.enqueueJob(std::move(preview));

        RevpPngJob thumb;
        thumb.name = QStringLiteral("thumbnail.png");
        thumb.produce = [comp](int quality, qint64 *outConvertNs, qint64 *outDeflateNs) {
            QElapsedTimer t;
            t.start();
            const QImage tImg = comp.scaled(400, 400, Qt::KeepAspectRatio, Qt::SmoothTransformation);
            if (outConvertNs) *outConvertNs = t.nsecsElapsed();
            t.start();
            QByteArray bytes = encodePngBytes(tImg, quality);
            if (outDeflateNs) *outDeflateNs = t.nsecsElapsed();
            return bytes;
        };
        pipeline.enqueueJob(std::move(thumb));
    }
    const qint64 compositeMs = stageTimer.elapsed();

    // 图层: 引擎线程只做瓦片级克隆 (指针拷贝), 转换 + PNG 编码由 RevpSavePipeline 并行流水线处理
    stageTimer.restart();
    for (int i = 0; i < m_layers.size(); ++i) {
        const LayerEntry &e = m_layers[i];
        if (e.isGroup || e.nodeType == NodeTypeAdjustment) continue;
        KisPaintDeviceSP dev = layerPaintDeviceFor(e);
        if (!dev) continue;
        if (m_infiniteCanvas) {
            pipeline.addTiles(QString("layer_%1.tiles").arg(i, 3, 10, QChar('0')), dev);
            continue;
        }
        revpIncrEnqueueLayer(&pipeline, *incr, QString("layer_%1.png").arg(i, 3, 10, QChar('0')),
                             e.name, e.node, dev, !e.isStrokeLayer, docW, docH);
    }

    // 动画关键帧画面: 每个动画图层的每个关键帧整幅画布导出 (同样流式)
    for (int i = 0; i < m_layers.size(); ++i) {
        const LayerEntry &e = m_layers[i];
        if (e.isGroup || e.nodeType == NodeTypeAdjustment) continue;
        KisRasterKeyframeChannel *kfCh = revpRasterChannel(e.node, false);
        if (!kfCh) continue;
        KisPaintDeviceSP dev = layerPaintDeviceFor(e);
        if (!dev) continue;
        QList<int> times = kfCh->allKeyframeTimes().values();
        std::sort(times.begin(), times.end());
        for (int t : times) {
            if (m_infiniteCanvas) {
                KisPaintDeviceSP frame = new KisPaintDevice(dev->colorSpace());
                kfCh->writeToDevice(t, frame);
                pipeline.addTiles(QString("frame_%1_%2.tiles")
                    .arg(i, 3, 10, QChar('0')).arg(t, 5, 10, QChar('0')), frame);
                continue;
            }
            pipeline.enqueueJob(makeKeyframePngJob(
                QString("frame_%1_%2.png").arg(i, 3, 10, QChar('0')).arg(t, 5, 10, QChar('0')),
                kfCh, dev, t, docW, docH));
        }
    }
    const qint64 layerCloneMs = stageTimer.elapsed();

    for (auto it = m_revAssets.constBegin(); it != m_revAssets.constEnd(); ++it) {
        pipeline.addRawEntry("assets/" + it.key(), it.value(), false, !isPrecompressedAsset(it.key()));
    }

    stageTimer.restart();
    if (!m_storedSelections.isEmpty()) {
        for (int i = 0; i < m_storedSelections.size(); ++i) {
            const StoredSelection &item = m_storedSelections[i];
            if (item.selection) {
                const QString fileName = selectionFileName(i, m_infiniteCanvas);
                if (m_infiniteCanvas) {
                    pipeline.addTiles(fileName, item.selection->pixelSelection());
                    continue;
                }
                // 掩码读取必须在引擎线程 (选区设备), PNG 编码交给工作线程
                const QVector<quint8> mask = readSelectionMaskBytes(image, item.selection);
                QImage mImg(image->width(), image->height(), QImage::Format_Grayscale8);
                for (int y = 0; y < image->height(); ++y) {
                    memcpy(mImg.scanLine(y), mask.constData() + size_t(y) * image->width(), image->width());
                }
                RevpPngJob job;
                job.name = fileName;
                job.img = mImg;
                pipeline.enqueueJob(std::move(job));
            }
        }
    }
    const qint64 selMaskMs = stageTimer.elapsed();

    if (!recordingBlob.isEmpty()) {
        pipeline.addRawEntry(QStringLiteral("recording"), recordingBlob, false, true);
    }

    const qint64 snapshotMs = QDateTime::currentMSecsSinceEpoch() - saveStartMs;
    pipeline.finishProduction();
    const bool ok = pipeline.waitDone();
    if (!ok) {
        setLastSaveError(pipeline.error());
    } else {
        setLastSaveError({"none", 0, ""});
    }
    revpIncrCommit(*incr, ok);

    QFile out(path);
    RevpDetailedStats d;
    d.totalMs = QDateTime::currentMSecsSinceEpoch() - saveStartMs;
    d.snapshotMs = snapshotMs;
    d.encodeNs = pngStats.encodeNs;
    d.writeNs = pngStats.writeNs;
    d.pngCount = pngStats.count;
    d.pngBytes = pngStats.bytes;
    d.fileBytes = out.exists() ? out.size() : 0;
    d.async = false;
    d.compositeMs = compositeMs;
    d.layerCloneMs = layerCloneMs;
    d.selMaskMs = selMaskMs;
    d.convertNs = pngStats.convertNs;
    d.pngDeflateNs = pngStats.deflateNs;
    d.zipWriteNs = pngStats.zipWriteNs;
    d.closeNs = pngStats.closeNs;
    d.reusedEntries = pngStats.reusedEntries;
    d.reusedBytes = pngStats.reusedBytes;
    publishRevpStats(d);
    return ok;
}

bool ReverieCore::saveRevpAsync(const QString &path, const QString &extraMetaJson, const QByteArray &recordingBlob)
{
    return saveRevpAsyncImpl(path, extraMetaJson, recordingBlob, {});
}

bool ReverieCore::saveRevpAsyncImpl(const QString &path, const QString &extraMetaJson,
                                    const QByteArray &recordingBlob, std::function<void(bool)> snapshotDone)
{
    if (isTransformPreviewOpen()) {
        if (!snapshotDone) setLastSaveError({"busy", 0, "Transform preview in progress"});
        return false;
    }
    if (s_savingRevpAsync.load()) {
        if (!snapshotDone) qDebug() << "saveRevpAsync: previous async save still running, skip";
        if (!snapshotDone) setLastSaveError({"busy", 0, "Previous async save still running"});
        return false;
    }

    KisImageSP image = m_document ? m_document : KisImageSP();
    if (!image) {
        if (!snapshotDone) setLastSaveError({"no_document", 0, "No active document image"});
        return false;
    }

    const qint64 saveStartMs = QDateTime::currentMSecsSinceEpoch();

    syncLayersFromImage();

    // 1. Meta / Manifest JSON
    QJsonObject meta;
    meta["version"] = 1;
    meta["appName"] = "ReveriePaint";
    meta["width"] = image->width();
    meta["height"] = image->height();
    meta["colorMode"] = "RGB";
    meta["colorDepth"] = 8;
    meta["xRes"] = image->xRes();
    meta["yRes"] = image->yRes();
    meta["createdTime"] = QDateTime::currentDateTime().toString(Qt::ISODate);
    meta["modifiedTime"] = QDateTime::currentDateTime().toString(Qt::ISODate);

    if (!extraMetaJson.isEmpty()) {
        QJsonDocument extraDoc = QJsonDocument::fromJson(extraMetaJson.toUtf8());
        if (extraDoc.isObject()) {
            QJsonObject extraObj = extraDoc.object();
            for (auto it = extraObj.begin(); it != extraObj.end(); ++it) {
                meta[it.key()] = it.value();
            }
        }
    }

    writeSparseMetadata(*this, meta, image->size());
    meta["pigment_mixing"] = m_pigmentMixing;
    if (referenceLayerIndex() >= 0) meta["reference_layer_uuid"] = m_referenceLayerUuid;
    meta["pigment_version"] = 1;

    // Author metadata
    if (!meta.contains("author") && m_authorProfile.enabled && !m_authorProfile.isEmpty()) {
        QJsonObject authorObj;
        authorObj["name"] = m_authorProfile.name;
        authorObj["nickname"] = m_authorProfile.nickname;
        authorObj["organization"] = m_authorProfile.organization;
        authorObj["email"] = m_authorProfile.email;
        authorObj["website"] = m_authorProfile.website;
        authorObj["copyright"] = m_authorProfile.copyright;
        meta["author"] = authorObj;
    }

    if (!meta.contains("selectedLayerIndex")) {
        meta["selectedLayerIndex"] = m_currentLayer;
    }

    QJsonArray layersArray;
    for (int i = 0; i < m_layers.size(); ++i) {
        const LayerEntry &e = m_layers[i];
        QJsonObject layerObj;
        layerObj["index"] = i;
        layerObj["name"] = e.name;
        layerObj["visible"] = e.visible;
        layerObj["opacity"] = layerOpacity(i);
        layerObj["blendMode"] = layerBlendMode(i);
        layerObj["locked"] = e.locked;
        layerObj["alphaLocked"] = e.alphaLocked;
        layerObj["clipped"] = e.clipped;
        layerObj["alphaInherited"] = e.alphaInherited;
        layerObj["isGroup"] = e.isGroup;
        layerObj["depth"] = e.depth;
        layerObj["colorLabel"] = e.colorLabel;
        layerObj["background"] = e.background;
        layerObj["isStrokeLayer"] = e.isStrokeLayer;
        layerObj["strokeSize"] = e.strokeSize;
        layerObj["strokeColor"] = static_cast<double>(e.strokeColor);
        layerObj["strokePosition"] = e.strokePosition;
        layerObj["strokeOpacity"] = e.strokeOpacity;
        layerObj["nodeType"] = e.nodeType;

        // 动画轨道: 关键帧时间列表
        KisRasterKeyframeChannel *kfCh = revpRasterChannel(e.node, false);
        if (kfCh) {
            QList<int> times = kfCh->allKeyframeTimes().values();
            std::sort(times.begin(), times.end());
            if (!times.isEmpty()) {
                layerObj["animated"] = true;
                QJsonArray kArr;
                for (int t : times) kArr.append(t);
                layerObj["keyframes"] = kArr;
            }
        }
        // 洋葱皮开关: per-paint-layer 属性, 单独持久化 (重进画布后需还原)
        if (const KisPaintLayer *pl = dynamic_cast<const KisPaintLayer *>(e.node)) {
            // 抑制窗口 (播放) 里 node property 已被压掉, 序列化走逻辑状态,
            // 否则播放中的 autosave 会把各层洋葱皮永久存成 false
            if (onionSkinLogicalEnabled(pl)) {
                layerObj["onionskin"] = true;
            }
        }
        layersArray.append(layerObj);
    }
    meta["layers"] = layersArray;

    // 动画元信息 (引擎为真身)
    {
        QJsonObject animObj;
        animObj["framerate"] = animationFramerate();
        int pbStart = 0;
        int pbEnd = 0;
        animationPlaybackRange(&pbStart, &pbEnd);
        animObj["playbackStart"] = pbStart;
        animObj["playbackEnd"] = pbEnd;
        animObj["currentTime"] = animationCurrentTime();

        // 关键帧色标与末帧保持时长
        QJsonArray tagsArr;
        for (auto it = m_keyframeTags.constBegin(); it != m_keyframeTags.constEnd(); ++it) {
            QJsonObject tagObj;
            tagObj["layer"] = int(quint32(it.key() >> 32));
            tagObj["time"] = int(quint32(it.key() & 0xFFFFFFFFULL));
            tagObj["tag"] = it.value();
            tagsArr.append(tagObj);
        }
        animObj["keyframeTags"] = tagsArr;

        QJsonObject holdsObj;
        for (auto it = m_lastFrameHold.constBegin(); it != m_lastFrameHold.constEnd(); ++it) {
            holdsObj[QString::number(it.key())] = it.value();
        }
        animObj["lastFrameHolds"] = holdsObj;

        meta["animation"] = animObj;
    }

    if (m_isCollabProject) {
        meta["isCollab"] = true;
        if (!m_collabRoomCode.isEmpty()) {
            meta["collabRoomCode"] = m_collabRoomCode;
        }
    }

    QJsonArray assetNames;
    for (auto it = m_revAssets.constBegin(); it != m_revAssets.constEnd(); ++it) {
        assetNames.append(it.key());
    }
    if (!assetNames.isEmpty()) {
        meta["assets"] = assetNames;
    }

    if (!m_storedSelections.isEmpty()) {
        QJsonArray selArr;
        for (int i = 0; i < m_storedSelections.size(); ++i) {
            const StoredSelection &item = m_storedSelections[i];
            const QString fileName = selectionFileName(i, m_infiniteCanvas);
            QJsonObject sObj;
            sObj["id"] = item.id;
            sObj["name"] = item.name;
            sObj["file"] = fileName;
            selArr.append(sObj);
        }
        meta["storedSelections"] = selArr;
    }

    QString xml;
    writeLayersXml(&xml);

    s_savingRevpAsync.store(true);
    auto incr = snapshotDone ? std::make_shared<RevpIncrCtx>() : revpIncrBegin(path);
    auto pipeline = std::make_shared<RevpSavePipeline>(path);
    pipeline->startWriter();

    QJsonDocument doc(meta);
    pipeline->addRawEntry(QStringLiteral("meta.json"), doc.toJson(QJsonDocument::Indented), false, true);
    if (!xml.isEmpty()) {
        pipeline->addRawEntry(QStringLiteral("layers.xml"), xml.toUtf8(), false, true);
        writeVectorInk(*pipeline, m_layers);
    }

    // 预览/缩略图: 只有这一项需要整幅物化 (缩略图要从它缩放), 其余条目全部流式
    // 取图走 renderMergedQImage() (上游 1.3.3): 有描边图层时合成后才是正确画面
    QElapsedTimer stageTimer;
    stageTimer.start();
    // Joining peers reconstruct sparse layers directly and never need gallery images.
    const QImage comp = snapshotDone && m_infiniteCanvas ? QImage() : revpComposite(*this, image->size());
    const int docW = image->width();
    const int docH = image->height();

    if (!comp.isNull()) {
        const int maxDim = revpPreviewMaxDim();
        QImage previewImg = comp;
        if (maxDim > 0 && (previewImg.width() > maxDim || previewImg.height() > maxDim)) {
            previewImg = previewImg.scaled(maxDim, maxDim, Qt::KeepAspectRatio, Qt::SmoothTransformation);
        }
        RevpPngJob preview;
        preview.name = QStringLiteral("preview.png");
        preview.img = previewImg;
        pipeline->enqueueJob(std::move(preview));

        RevpPngJob thumb;
        thumb.name = QStringLiteral("thumbnail.png");
        thumb.produce = [comp](int quality, qint64 *outConvertNs, qint64 *outDeflateNs) {
            QElapsedTimer t;
            t.start();
            const QImage tImg = comp.scaled(400, 400, Qt::KeepAspectRatio, Qt::SmoothTransformation);
            if (outConvertNs) *outConvertNs = t.nsecsElapsed();
            t.start();
            QByteArray bytes = encodePngBytes(tImg, quality);
            if (outDeflateNs) *outDeflateNs = t.nsecsElapsed();
            return bytes;
        };
        pipeline->enqueueJob(std::move(thumb));
    }
    const qint64 compositeMs = stageTimer.elapsed();

    // 图层: 引擎线程只做瓦片级克隆 (指针拷贝), 转换 + PNG 编码由 RevpSavePipeline 并行流水线处理
    stageTimer.restart();
    for (int i = 0; i < m_layers.size(); ++i) {
        const LayerEntry &e = m_layers[i];
        if (e.isGroup || e.nodeType == NodeTypeAdjustment) continue;
        KisPaintDeviceSP dev = layerPaintDeviceFor(e);
        if (!dev) continue;
        if (m_infiniteCanvas) {
            pipeline->addTiles(QString("layer_%1.tiles").arg(i, 3, 10, QChar('0')), dev);
            continue;
        }
        revpIncrEnqueueLayer(pipeline.get(), *incr, QString("layer_%1.png").arg(i, 3, 10, QChar('0')),
                             e.name, e.node, dev, !e.isStrokeLayer, docW, docH);
    }

    // 关键帧: 同样只做瓦片拷贝 (writeToDevice 到独立设备), 转换 + 编码在写盘流水线
    for (int i = 0; i < m_layers.size(); ++i) {
        const LayerEntry &e = m_layers[i];
        if (e.isGroup || e.nodeType == NodeTypeAdjustment) continue;
        KisRasterKeyframeChannel *kfCh = revpRasterChannel(e.node, false);
        if (!kfCh) continue;
        KisPaintDeviceSP dev = layerPaintDeviceFor(e);
        if (!dev) continue;
        QList<int> times = kfCh->allKeyframeTimes().values();
        std::sort(times.begin(), times.end());
        for (int t : times) {
            if (m_infiniteCanvas) {
                KisPaintDeviceSP frame = new KisPaintDevice(dev->colorSpace());
                kfCh->writeToDevice(t, frame);
                pipeline->addTiles(QString("frame_%1_%2.tiles")
                    .arg(i, 3, 10, QChar('0')).arg(t, 5, 10, QChar('0')), frame);
                continue;
            }
            pipeline->enqueueJob(makeKeyframePngJob(
                QString("frame_%1_%2.png").arg(i, 3, 10, QChar('0')).arg(t, 5, 10, QChar('0')),
                kfCh, dev, t, docW, docH));
        }
    }
    const qint64 layerCloneMs = stageTimer.elapsed();

    for (auto it = m_revAssets.constBegin(); it != m_revAssets.constEnd(); ++it) {
        pipeline->addRawEntry("assets/" + it.key(), it.value(), false, !isPrecompressedAsset(it.key()));
    }

    stageTimer.restart();
    if (!m_storedSelections.isEmpty()) {
        for (int i = 0; i < m_storedSelections.size(); ++i) {
            const StoredSelection &item = m_storedSelections[i];
            if (item.selection) {
                const QString fileName = selectionFileName(i, m_infiniteCanvas);
                if (m_infiniteCanvas) {
                    pipeline->addTiles(fileName, item.selection->pixelSelection());
                    continue;
                }
                // 掩码读取必须在引擎线程 (选区设备), PNG 编码交给工作线程
                const QVector<quint8> mask = readSelectionMaskBytes(image, item.selection);
                QImage mImg(image->width(), image->height(), QImage::Format_Grayscale8);
                for (int y = 0; y < image->height(); ++y) {
                    memcpy(mImg.scanLine(y), mask.constData() + size_t(y) * image->width(), image->width());
                }
                RevpPngJob job;
                job.name = fileName;
                job.img = mImg;
                pipeline->enqueueJob(std::move(job));
            }
        }
    }
    const qint64 selMaskMs = stageTimer.elapsed();

    if (!recordingBlob.isEmpty()) {
        pipeline->addRawEntry(QStringLiteral("recording"), recordingBlob, false, true);
    }

    const qint64 snapshotMs = QDateTime::currentMSecsSinceEpoch() - saveStartMs;
    pipeline->finishProduction();

    std::thread([pipeline, incr, path, saveStartMs, snapshotMs, compositeMs, layerCloneMs, selMaskMs,
                 snapshotDone = std::move(snapshotDone)]() {
        const bool ok = pipeline->waitDone();
        if (snapshotDone) {
            s_savingRevpAsync.store(false);
            snapshotDone(ok);
            return;
        }
        if (!ok) {
            setLastSaveError(pipeline->error());
        } else {
            setLastSaveError({"none", 0, ""});
        }
        revpIncrCommit(*incr, ok);
        QFile out(path);
        const RevpPngStats &pngStats = pipeline->stats();
        RevpDetailedStats d;
        d.totalMs = QDateTime::currentMSecsSinceEpoch() - saveStartMs;
        d.snapshotMs = snapshotMs;
        d.encodeNs = pngStats.encodeNs;
        d.writeNs = pngStats.writeNs;
        d.pngCount = pngStats.count;
        d.pngBytes = pngStats.bytes;
        d.fileBytes = out.exists() ? out.size() : 0;
        d.async = true;
        d.compositeMs = compositeMs;
        d.layerCloneMs = layerCloneMs;
        d.selMaskMs = selMaskMs;
        d.convertNs = pngStats.convertNs;
        d.pngDeflateNs = pngStats.deflateNs;
        d.zipWriteNs = pngStats.zipWriteNs;
        d.closeNs = pngStats.closeNs;
        d.reusedEntries = pngStats.reusedEntries;
        d.reusedBytes = pngStats.reusedBytes;
        publishRevpStats(d);
        s_savingRevpAsync.store(false);
        qDebug() << "saveRevpAsync finished, result=" << ok << "path=" << path;
    }).detach();

    return true;
}

QString ReverieCore::lastSaveErrorJson() const
{
    const SaveError err = getLastSaveErrorInternal();
    QJsonObject obj;
    const bool ok = (err.stage.isEmpty() || err.stage == "none");
    obj["ok"] = ok;
    obj["stage"] = err.stage;
    obj["errno"] = err.errNo;
    obj["detail"] = err.detail;
    obj["timestamp"] = QDateTime::currentMSecsSinceEpoch();
    return QString::fromUtf8(QJsonDocument(obj).toJson(QJsonDocument::Compact));
}

void ReverieCore::revpSaveStats(qint64 *out)
{
    if (!out) return;
    for (int i = 0; i < RevpStatCount; ++i) {
        out[i] = s_revpStats[i].load(std::memory_order_relaxed);
    }
}

static QByteArray readAllStoreBytes(KoStore *store)
{
    QByteArray data;
    const qint64 total = store->size();
    if (total > 0) {
        data = store->read(total);
        if (data.size() == total) {
            return data;
        }
    }
    // Fallback: read in chunks up to 64MB if size is -1, 0, or incomplete
    char buf[65536];
    while (true) {
        qint64 n = store->read(buf, sizeof(buf));
        if (n <= 0) break;
        data.append(buf, int(n));
        if (data.size() > 64 * 1024 * 1024) break;
    }
    return data;
}

// ---- LayerPixelLoader: 见 ReverieCoreInternal.h 的结构说明 ----

namespace {
// stage 累计字节的自动 flush 阈值: 降低至 48MB, 避免多层大工程积压大量 PNG 压缩字节
constexpr qint64 kLayerPixelFlushBytes = 48LL * 1024 * 1024;
constexpr int kLayerPixelFlushMaxJobs = 8;

int layerPixelChunk()
{
    // 每块并行解码的层数。限制在 2~3 个并发线程，避免瞬时并发解码 4~6 个未压缩 RGBA 大图导致内存爆表
    static const int chunk = qBound(2, QThread::idealThreadCount() / 2, 3);
    return chunk;
}
} // namespace

LayerPixelLoader::~LayerPixelLoader()
{
    // 兜底: 调用方漏 flush 时设备也能拿到像素 (正常路径显式 flush)
    flush();
}

void LayerPixelLoader::stage(PendingLayerPixels job)
{
    if (!job.dev) return;
    m_stagedBytes += job.pngBytes.size() + job.defaultPixel.size();
    m_jobs.append(job);
    if (m_stagedBytes >= kLayerPixelFlushBytes || m_jobs.size() >= kLayerPixelFlushMaxJobs) {
        flush();
    }
}

/**
 * 快速检测图层位图的非完全透明像素边界外接矩形 (向外扩充对齐至 64 像素 Krita 瓦片网格)。
 *
 * 解决大画幅 (4000x6000) 线稿/局部图层内存爆炸的核心算法：
 * Krita 采用 64x64 稀疏瓦片存储，直接将全画幅 QImage 写入会导致全图数万个空白瓦片全部分配 (1.3GB+)，
 * 严重压垮 4GB 内存设备的软硬上限并触发持续磁盘 Swap 颠簸。
 * 通过检测非透明区域并按边界切片写入，透明区保持 0 瓦片分配，显存开销从 1.3GB 骤降至数十 MB。
 */
static QRect nonTransparentBounds(const QImage &img)
{
    if (img.isNull() || img.width() <= 0 || img.height() <= 0) return QRect();
    if (!img.hasAlphaChannel()) return img.rect();

    const bool isDirectFormat = (img.format() == QImage::Format_ARGB32 ||
                                 img.format() == QImage::Format_ARGB32_Premultiplied ||
                                 img.format() == QImage::Format_RGBA8888 ||
                                 img.format() == QImage::Format_RGBA8888_Premultiplied);
    const QImage argb = isDirectFormat ? img : img.convertToFormat(QImage::Format_ARGB32);

    const int w = argb.width();
    const int h = argb.height();
    int top = -1;
    int bottom = -1;
    int left = w;
    int right = -1;

    for (int y = 0; y < h; ++y) {
        const quint32 *line = reinterpret_cast<const quint32 *>(argb.constScanLine(y));
        const quint64 *line64 = reinterpret_cast<const quint64 *>(line);
        const int w64 = w / 2;
        bool rowHasAlpha = false;

        // 64 位整字快速判空：两个像素一组检测最高位 Alpha 字节
        for (int i = 0; i < w64; ++i) {
            if (line64[i] & 0xFF000000FF000000ULL) {
                rowHasAlpha = true;
                break;
            }
        }
        if (!rowHasAlpha && (w & 1)) {
            if (line[w - 1] & 0xFF000000u) {
                rowHasAlpha = true;
            }
        }
        if (!rowHasAlpha) continue;

        if (top < 0) top = y;
        bottom = y;

        // 该行存在非透明像素，仅扫描当前 [0, left) 与 (right, w-1] 边界
        for (int i = 0; i < left; ++i) {
            if (line[i] & 0xFF000000u) {
                left = i;
                break;
            }
        }
        for (int i = w - 1; i > right; --i) {
            if (line[i] & 0xFF000000u) {
                right = i;
                break;
            }
        }
    }

    if (top < 0 || right < left) return QRect();

    // 向上取整外扩到 64 像素 Krita 瓦片网格边界，确保 convertFromQImage 写入精确对齐瓦片
    const int alignedLeft = (left / 64) * 64;
    const int alignedTop = (top / 64) * 64;
    const int alignedRight = std::min(w - 1, ((right + 63) / 64) * 64 + 63);
    const int alignedBottom = std::min(h - 1, ((bottom + 63) / 64) * 64 + 63);

    return QRect(alignedLeft, alignedTop, alignedRight - alignedLeft + 1, alignedBottom - alignedTop + 1);
}

void LayerPixelLoader::flush()
{
    if (m_jobs.isEmpty()) return;
    QElapsedTimer timer;
    timer.start();
    const int chunk = layerPixelChunk();
    while (!m_jobs.isEmpty()) {
        const int count = qMin(chunk, m_jobs.size());
        // 取出本块 (从队头消费, 队列持续收缩), 多核并行解码 + 并行非透明区域检测。
        // QImage::fromData 与 nonTransparentBounds 各自独立, 线程安全。
        QVector<PendingLayerPixels> batch;
        batch.reserve(count);
        for (int i = 0; i < count; ++i) {
            batch.append(m_jobs[i]);
        }
        m_jobs.erase(m_jobs.begin(), m_jobs.begin() + count);

        reverieCallSafely("blockingMap in PendingLayerPixels", [&batch]() {
            QtConcurrent::blockingMap(batch, [](PendingLayerPixels &j) {
                reverieCallSafely("decode layer PNG", [&j]() {
                    if (j.hasPng && !j.pngBytes.isEmpty()) {
                        if (j.decoded.loadFromData(j.pngBytes, "PNG")) {
                            j.bbox = nonTransparentBounds(j.decoded);
                        }
                    }
                });
            });
        });
        // 串行写回: Krita tile 分配/写入不并发; 写完立即释放字节缓冲
        for (int i = 0; i < count; ++i) {
            PendingLayerPixels &j = batch[i];
            KisPaintDeviceSP dev = j.dev;
            if (dev) {
                if (!j.decoded.isNull()) {
                    dev->clear();
                    if (dev->pixelSize() == 1) {
                        // 原生 alpha8 蒙版:
                        // 1x1 sentinel: 全透明=默认全白(255), 非透明=常值 defaultPixel (如反转全黑蒙版)
                        // 整幅/局部 PNG: 按 gray*alpha 写单通道; 全为 255 (全白) 时不分配瓦片
                        // dev->clear() 是 KisPixelSelection 的虚函数覆盖, 会把 defaultPixel 置 0 (全遮挡),
                        // 因此不写瓦片的两种情况必须显式回写 255, 否则重载后蒙版整片变黑。
                        KoColor defWhite(dev->colorSpace());
                        *defWhite.data() = 255;
                        if (j.decoded.size() == QSize(1, 1)) {
                            if (!j.bbox.isEmpty()) {
                                const QRgb px = j.decoded.convertToFormat(QImage::Format_ARGB32).pixel(0, 0);
                                const quint8 defV = PixelAlpha::maskValueFromQColor(qRed(px), qGreen(px), qBlue(px), qAlpha(px));
                                KoColor defPix(dev->colorSpace());
                                *defPix.data() = defV;
                                dev->setDefaultPixel(defPix);
                            } else {
                                dev->setDefaultPixel(defWhite);
                            }
                        } else if (!j.bbox.isEmpty()) {
                            QImage img = (j.bbox == j.decoded.rect())
                                ? j.decoded : j.decoded.copy(j.bbox);
                            img = img.convertToFormat(QImage::Format_ARGB32);
                            const int iw = img.width();
                            const int ih = img.height();
                            QByteArray a8(size_t(iw) * ih, 0);
                            bool allWhite = true;
                            for (int y = 0; y < ih; ++y) {
                                const QRgb *line = reinterpret_cast<const QRgb *>(img.constScanLine(y));
                                quint8 *dst = reinterpret_cast<quint8 *>(a8.data()) + size_t(y) * iw;
                                for (int x = 0; x < iw; ++x) {
                                    const QRgb px = line[x];
                                    const quint8 v = PixelAlpha::maskValueFromQColor(qRed(px), qGreen(px), qBlue(px), qAlpha(px));
                                    dst[x] = v;
                                    if (v != 255) allWhite = false;
                                }
                            }
                            if (!allWhite) {
                                const int ox = (j.bbox == j.decoded.rect()) ? 0 : j.bbox.x();
                                const int oy = (j.bbox == j.decoded.rect()) ? 0 : j.bbox.y();
                                dev->writeBytes(reinterpret_cast<const quint8 *>(a8.constData()), ox, oy, iw, ih);
                            } else {
                                dev->setDefaultPixel(defWhite);
                            }
                        }
                    } else if (j.bbox.isEmpty()) {
                        // 全透明空图层：仅置默认透明像素，不分配任何物理瓦片 (0 内存)
                        dev->setDefaultPixel(KoColor(Qt::transparent, dev->colorSpace()));
                    } else if (j.bbox == j.decoded.rect()) {
                        // 覆盖全画布的整层内容：直接原样写回
                        dev->convertFromQImage(j.decoded, nullptr, 0, 0);
                    } else {
                        // 局部线稿/稀疏内容：裁剪后写入对应偏移位置，非透明区外的空白瓦片零分配
                        const QImage cropped = j.decoded.copy(j.bbox);
                        dev->convertFromQImage(cropped, nullptr, j.bbox.x(), j.bbox.y());
                    }
                    dev->setDirty();
                } else if (j.hasData && !j.hasPng && !j.pngBytes.isEmpty()) {
                    // 非 PNG (Krita 原生 gbr/逐层格式): 慢路径
                    QBuffer buf(&j.pngBytes);
                    buf.open(QIODevice::ReadOnly);
                    if (dev->read(&buf)) {
                        dev->setDirty();
                    } else {
                        qWarning() << "LayerPixelLoader: dev->read failed";
                    }
                }
                if (!j.defaultPixel.isEmpty()) {
                    KoColor defColor(reinterpret_cast<const quint8 *>(j.defaultPixel.constData()), dev->colorSpace());
                    dev->setDefaultPixel(defColor);
                }
            }
            j.decoded = QImage();
            j.pngBytes.clear();
            j.defaultPixel.clear();
        }
    }
    m_jobs.clear();
    m_stagedBytes = 0;
    qDebug() << "LayerPixelLoader flush took" << timer.elapsed() << "ms";
}

// stage 模式的图层像素加载: 在候选文件名循环里只读字节并交给 loader
// (PNG 解码延迟到 flush 时多核并行)。store 交互全部留在调用线程。
static bool stageLayerDataFromStore(KoStore *store, LayerPixelLoader *loader, KisPaintDeviceSP dev, const QString &docName, const QString &filename, int index)
{
    if (!store || !loader || !dev) return false;

    QStringList candidates;
    if (!docName.isEmpty() && !filename.isEmpty()) {
        candidates << QString("%1/layers/%2").arg(docName, filename);
        candidates << QString("%1/layers/%2.png").arg(docName, filename);
        candidates << QString("%1/layers/%2.data").arg(docName, filename);
    }
    if (!filename.isEmpty()) {
        candidates << QString("layers/%1").arg(filename);
        candidates << QString("layers/%1.png").arg(filename);
        candidates << QString("layers/%1.data").arg(filename);
        candidates << filename;
        candidates << QString("%1.png").arg(filename);
        candidates << QString("%1.data").arg(filename);
    }
    candidates << QString("layer_%1.png").arg(index, 3, 10, QChar('0'));
    candidates << QString("layer%1.png").arg(index);
    candidates << QString("layer_%1.data").arg(index, 3, 10, QChar('0'));
    candidates << QString("layer%1.data").arg(index);

    const QStringList dirList = store->directoryList();
    for (const QString &d : dirList) {
        if (!d.isEmpty() && d != docName && !filename.isEmpty()) {
            candidates << QString("%1/layers/%2").arg(d, filename);
            candidates << QString("%1/layers/%2.png").arg(d, filename);
            candidates << QString("%1/layers/%2.data").arg(d, filename);
        }
    }

    for (const QString &cand : candidates) {
        if (store->open(cand)) {
            QByteArray data = readAllStoreBytes(store);
            store->close();
            if (data.isEmpty()) {
                continue;
            }
            PendingLayerPixels job;
            job.dev = dev;
            job.pngBytes = data;
            job.hasPng = (data.size() >= 8 && memcmp(data.constData(), "\x89PNG\r\n\x1a\n", 8) == 0);
            job.hasData = true;

            // Check if defaultpixel exists (.defaultpixel or .data.defaultpixel)
            auto tryReadDefaultPixel = [&](const QString &p) -> bool {
                if (store->open(p)) {
                    const int pxSize = dev->colorSpace()->pixelSize();
                    QByteArray dp = readAllStoreBytes(store);
                    store->close();
                    if (dp.size() == pxSize) {
                        job.defaultPixel = dp;
                        return true;
                    }
                }
                return false;
            };
            if (!tryReadDefaultPixel(cand + ".defaultpixel")) {
                if (cand.endsWith(QLatin1String(".data"))) {
                    tryReadDefaultPixel(cand.left(cand.length() - 5) + ".defaultpixel");
                }
            }
            // PNG 解码延迟到 loader->flush() 多核并行 (KoStore 交互仍在此串行)
            loader->stage(job);
            return true;
        }
    }
    return false;
}

// Krita 原生透明度蒙版: 蒙版像素选择存为 <docName>/layers/<filename>.pixelselection,
// 内容是 ALPHA8 的 Krita tile 流。转换口径与导出完全对称: 255=透光 -> 白色+alpha=255,
// 0=遮挡 -> alpha=0 (引擎 applyMaskModulation 的 factor = gray * alpha / 255)。
static bool loadKraMaskPixelSelection(KoStore *store, const QString &docName,
                                      const QString &filename, KisImageSP image,
                                      KisPaintDeviceSP targetDev)
{
    if (!store || !image || !targetDev || filename.isEmpty()) return false;
    QStringList candidates;
    if (!docName.isEmpty()) {
        candidates << QStringLiteral("%1/layers/%2.pixelselection").arg(docName, filename);
    }
    candidates << QStringLiteral("layers/%1.pixelselection").arg(filename);
    candidates << QStringLiteral("%1.pixelselection").arg(filename);

    QByteArray data;
    for (const QString &cand : candidates) {
        if (!store->open(cand)) continue;
        data = readAllStoreBytes(store);
        store->close();
        if (!data.isEmpty()) break;
    }
    if (data.isEmpty()) return false;

    const KoColorSpace *alphaCs = KoColorSpaceRegistry::instance()->alpha8();
    if (!alphaCs) return false;

    // 原生 alpha8 蒙版设备: .pixelselection 本身就是 ALPHA8 tile 流, 直接读入 (无损)
    if (targetDev->pixelSize() == 1) {
        QBuffer buf;
        buf.setData(data);
        buf.open(QIODevice::ReadOnly);
        if (!targetDev->read(&buf)) {
            qWarning() << "loadKraMaskPixelSelection: failed to read tile stream for" << filename;
            return false;
        }
        targetDev->setDirty();
        return true;
    }

    KisPaintDeviceSP alphaDev(new KisPaintDevice(alphaCs));
    if (!alphaDev) return false;
    alphaDev->setDefaultPixel(KoColor::createTransparent(alphaCs));
    QBuffer buf;
    buf.setData(data);
    buf.open(QIODevice::ReadOnly);
    if (!alphaDev->read(&buf)) {
        qWarning() << "loadKraMaskPixelSelection: failed to read tile stream for" << filename;
        return false;
    }

    const int w = image->width();
    const int h = image->height();
    if (w <= 0 || h <= 0) return false;
    const int stripRows = qMin(256, h);
    QVector<quint8> alpha(size_t(w) * size_t(stripRows));
    QVector<quint8> rgba(size_t(w) * size_t(stripRows) * 4);
    for (int y = 0; y < h; y += stripRows) {
        const int rows = qMin(stripRows, h - y);
        alphaDev->readBytes(alpha.data(), 0, y, w, rows);
        const int count = w * rows;
        for (int i = 0; i < count; ++i) {
            rgba[i * 4 + 0] = 255;
            rgba[i * 4 + 1] = 255;
            rgba[i * 4 + 2] = 255;
            rgba[i * 4 + 3] = alpha[i];
        }
        targetDev->writeBytes(rgba.constData(), 0, y, w, rows);
    }
    targetDev->setDirty();
    return true;
}

static bool loadKraNodesDom(const QDomElement &parentElem,
                            KisImageSP image,
                            KisNodeSP parentNode,
                            KoStore *store,
                            const QString &docName,
                            int &layerIndexCounter,
                            bool *bgVisible,
                            LayerPixelLoader *loader)
{
    if (parentElem.isNull() || !image || !parentNode || !store) return false;

    QVector<QDomElement> layerElements;
    for (QDomElement child = parentElem.firstChildElement(); !child.isNull(); child = child.nextSiblingElement()) {
        const QString tag = child.tagName().toLower();
        if (tag == "layer" || tag == "mask") {
            layerElements.append(child);
        }
    }

    const KoColorSpace *cs = image->colorSpace();
    bool any = false;

    // Bottom-to-top traversal: in maindoc.xml, layers are listed top-to-bottom.
    // Iterating in reverse adds bottom-most layers first into parentNode.
    for (int i = layerElements.size() - 1; i >= 0; --i) {
        const QDomElement &el = layerElements[i];
        const QString nodeType = el.attribute("nodetype", el.attribute("layertype", "paintlayer")).toLower();
        QString name = el.attribute("name");
        if (name.isEmpty()) {
            name = (nodeType == "grouplayer") ? QStringLiteral("图层组") : QStringLiteral("图层");
        }
        const int opacity = qBound(0, el.attribute("opacity", "255").toInt(), 255);
        KisNodeSP node;
        const bool isGroup = (nodeType == "grouplayer");
        // paintlayer 分支已在 stage 前应用过 x/y, 避免重复设置
        bool offsetApplied = false;

        const bool isMask = (el.tagName().toLower() == "mask") ||
                            (nodeType == "transparencymask") ||
                            (nodeType.contains("mask"));

        if (isGroup) {
            node = new KisGroupLayer(image, name, opacity, cs);
        } else {
            KisPaintLayerSP pl = new KisPaintLayer(image, name, opacity, cs);
            if (isMask) {
                reverie::setLayerProperty(&*pl, "reverie_is_transparency_mask", true);
            }
            // offset 必须先于像素写回生效: LayerPixelLoader 用画布坐标写像素
            // (convertFromQImage), 若 offset 晚到, 内容会被再平移一次 (见 t35 实证)。
            pl->setX(el.attribute("x", "0").toInt());
            pl->setY(el.attribute("y", "0").toInt());
            offsetApplied = true;
            const QString fn = el.attribute("filename");
            const bool loaded = stageLayerDataFromStore(store, loader, pl->paintDevice(), docName, fn, layerIndexCounter++);
            if (isMask && !loaded) {
                pl->paintDevice()->fill(QRect(0, 0, image->width(), image->height()), KoColor(Qt::white, cs));
            }
            node = pl;
        }

        if (node) {
            const bool visible = el.attribute("visible", "1") != "0";
            node->setVisible(visible);
            node->setOpacity(quint8(opacity));
            node->setUserLocked(el.attribute("locked", "0") == "1");
            const int colorLabel = el.attribute("colorlabel", el.attribute("color_label", "0")).toInt();
            node->setColorLabelIndex(colorLabel);
            if (!offsetApplied) {
                node->setX(el.attribute("x", "0").toInt());
                node->setY(el.attribute("y", "0").toInt());
            }
            if (isMask) {
                reverie::setLayerProperty(&*node, "reverie_is_transparency_mask", true);
            }

            if (KisLayer *l = dynamic_cast<KisLayer *>(node.data())) {
                const bool isClipped = (el.attribute("clipped", "0") == "1") ||
                                       (el.attribute("clipping", "0") == "1");
                bool inheritAlpha = (el.attribute("inherit-alpha", "0") == "1") ||
                                    (el.attribute("inherit_alpha", "0") == "1");
                if (!inheritAlpha && el.hasAttribute("channelflags")) {
                    const QString cf = el.attribute("channelflags");
                    const KoColorSpace *layerCs = l->colorSpace() ? l->colorSpace() : cs;
                    if (layerCs && !cf.isEmpty()) {
                        QBitArray cfBits(cf.length());
                        for (int b = 0; b < cf.length(); ++b) {
                            cfBits.setBit(b, cf[b] != '0');
                        }
                        const QBitArray alphaFlags = layerCs->channelFlags(false, true) & cfBits;
                        if (alphaFlags.count(true) == 0) {
                            inheritAlpha = true;
                        }
                    }
                }
                if (isClipped) {
                    l->enableClippingLayer(true);
                } else if (inheritAlpha) {
                    l->disableAlphaChannel(true);
                }
                const QString op = el.attribute("compositeop").trimmed();
                if (!op.isEmpty()) {
                    if (op.compare("pass_through", Qt::CaseInsensitive) == 0 ||
                        op.compare("pass through", Qt::CaseInsensitive) == 0) {
                        l->setCompositeOpId(QStringLiteral("normal"));
                    } else {
                        l->setCompositeOpId(op);
                    }
                }
                if (KisGroupLayer *g = dynamic_cast<KisGroupLayer *>(node.data())) {
                    const QString ptAttr = el.attribute("passthrough", el.attribute("pass_through", "0")).toLower();
                    const bool passThrough = (ptAttr == "1" || ptAttr == "true") ||
                                             (op.compare("pass_through", Qt::CaseInsensitive) == 0 ||
                                              op.compare("pass through", Qt::CaseInsensitive) == 0);
                    g->setPassThroughMode(passThrough);
                }
                if (KisPaintLayer *pl = dynamic_cast<KisPaintLayer *>(l)) {
                    bool lockAlpha = (el.attribute("lockalpha", "0") == "1") ||
                                     (el.attribute("alpha_locked", "0") == "1");
                    if (!lockAlpha && el.hasAttribute("channellockflags")) {
                        const QString clf = el.attribute("channellockflags");
                        const KoColorSpace *layerCs = pl->paintDevice() && pl->paintDevice()->colorSpace()
                            ? pl->paintDevice()->colorSpace() : (l->colorSpace() ? l->colorSpace() : cs);
                        if (layerCs && !clf.isEmpty()) {
                            QBitArray clfBits(clf.length());
                            for (int b = 0; b < clf.length(); ++b) {
                                clfBits.setBit(b, clf[b] != '0');
                            }
                            const QBitArray alphaFlags = layerCs->channelFlags(false, true) & clfBits;
                            if (alphaFlags.count(true) == 0) {
                                lockAlpha = true;
                            }
                        }
                    }
                    pl->setAlphaLocked(lockAlpha);
                }
            }

            if (bgVisible && (el.attribute("background") == "1" || name == "背景" || name == "Background")) {
                *bgVisible = visible;
            }

            image->addNode(node, parentNode);
            any = true;

            if (isGroup) {
                QDomElement subLayers = el.firstChildElement("layers");
                if (subLayers.isNull()) subLayers = el.firstChildElement("LAYERS");
                if (!subLayers.isNull()) {
                    loadKraNodesDom(subLayers, image, node, store, docName, layerIndexCounter, bgVisible, loader);
                }
            }

            // 加载内嵌蒙版: 现代 Krita 写在 <masks><mask/> 里, 旧格式直接挂在 layer 下。
            // 组和颜料层都可以有蒙版, 统一在这里处理 (#217 反向导入)。
            if (!isMask) {
                auto loadMaskElement = [&](const QDomElement &childMask) {
                    const QString cType = childMask.attribute("nodetype", childMask.attribute("layertype")).toLower();
                    if (childMask.tagName().toLower() != "mask" && !cType.contains("mask")) return;
                    QString mName = childMask.attribute("name");
                    if (mName.isEmpty()) mName = QStringLiteral("蒙版");
                    const int mOpacity = qBound(0, childMask.attribute("opacity", "255").toInt(), 255);
                    // 原生 KisTransparencyMask: 作为宿主子节点挂载 (alpha8)
                    KisTransparencyMaskSP tmask = new KisTransparencyMask(image, mName);
                    KisLayerSP hostLayer = dynamic_cast<KisLayer *>(node.data());
                    if (hostLayer) tmask->initSelection(hostLayer);
                    const QString mFn = childMask.attribute("filename");
                    const int maskIndex = layerIndexCounter++;
                    // 先按既有 PNG/旧式数据路径加载 (loader 对 alpha8 设备按 gray*alpha 写回)
                    bool mLoaded = stageLayerDataFromStore(store, loader, tmask->paintDevice(), docName, mFn, maskIndex);
                    // 桌面 Krita 的 ALPHA8 pixelselection: 直接读入原生蒙版设备 (无损)
                    if (!mLoaded) {
                        mLoaded = loadKraMaskPixelSelection(store, docName, mFn, image, tmask->paintDevice());
                    }
                    // 无数据: 空蒙版按 defaultPixel(白) 全透光, 无需铺白底
                    tmask->setVisible(childMask.attribute("visible", "1") != "0");
                    tmask->setOpacity(quint8(mOpacity));
                    tmask->setUserLocked(childMask.attribute("locked", "0") == "1");
                    if (hostLayer) {
                        image->addNode(tmask, hostLayer);
                    }
                };
                for (QDomElement child = el.firstChildElement(); !child.isNull(); child = child.nextSiblingElement()) {
                    const QString cTag = child.tagName().toLower();
                    if (cTag == "masks") {
                        for (QDomElement m = child.firstChildElement(); !m.isNull(); m = m.nextSiblingElement()) {
                            loadMaskElement(m);
                        }
                    } else {
                        loadMaskElement(child);
                    }
                }
            }
        }
    }
    return any;
}

bool ReverieCore::loadKraTree(const QByteArray &maindocBytes, KisImageSP image, KoStore *store, const QString &docName, bool *bgVisible)
{
    if (maindocBytes.isEmpty() || !image || !store) return false;
    QDomDocument doc;
    if (!doc.setContent(maindocBytes)) return false;
    QDomElement rootElem = doc.documentElement();
    QDomElement imgElem = rootElem.firstChildElement("IMAGE");
    if (imgElem.isNull()) imgElem = rootElem.firstChildElement("image");
    if (imgElem.isNull()) imgElem = rootElem;

    QDomElement layersElem = imgElem.firstChildElement("layers");
    if (layersElem.isNull()) layersElem = imgElem.firstChildElement("LAYERS");
    if (layersElem.isNull()) return false;

    int counter = 0;
    LayerPixelLoader loader;
    const bool ok = loadKraNodesDom(layersElem, image, image->rootLayer(), store, docName, counter, bgVisible, &loader);
    // 树构建完成后统一并行解码 + 写回 (大批 PNG 解码是多核并行的大头)
    loader.flush();
    return ok;
}

bool ReverieCore::loadRevp(const QString &path)
{
    m_lastLoadHealed = false;
    revpClearSaveCache();
    qWarning() << "ReverieCore::loadRevp START:" << path;
    QScopedPointer<KoStore> store(KoStore::createStore(path, KoStore::Read, "", KoStore::Zip));
    if (!store) {
        qWarning() << "ReverieCore::loadRevp createStore returned null";
        return false;
    }
    if (store->bad()) {
        qWarning() << "ReverieCore::loadRevp store->bad() is true";
        return false;
    }

    QByteArray metaData;
    if (store->open("meta.json")) {
        metaData = readAllStoreBytes(store.data());
        store->close();
        qWarning() << "ReverieCore::loadRevp read meta.json size:" << metaData.size();
    } else {
        qWarning() << "ReverieCore::loadRevp failed to open meta.json";
    }
    bool isKraFallback = false;
    QImage kraMergedImg;
    int kraW = 0;
    int kraH = 0;
    QByteArray kraMaindocBytes;
    QString kraDocName = QStringLiteral("Artwork");
    reverie::PerfTimer loadPerf("loadRevp");
    if (metaData.isEmpty()) {
        if (store->open("maindoc.xml")) {
            kraMaindocBytes = readAllStoreBytes(store.data());
            store->close();
            if (!kraMaindocBytes.isEmpty()) {
                QDomDocument doc;
                if (doc.setContent(kraMaindocBytes)) {
                    QDomElement rootElem = doc.documentElement();
                    QDomElement imgElem = rootElem.firstChildElement("IMAGE");
                    if (imgElem.isNull()) imgElem = rootElem.firstChildElement("image");
                    if (!imgElem.isNull()) {
                        kraW = imgElem.attribute("width").toInt();
                        kraH = imgElem.attribute("height").toInt();
                        if (imgElem.hasAttribute("name") && !imgElem.attribute("name").isEmpty()) {
                            kraDocName = imgElem.attribute("name");
                        }
                    }
                }
            }
        }
        if (kraW <= 0 || kraH <= 0) {
            bool hasMerged = store->open("mergedimage.png");
            if (!hasMerged) {
                hasMerged = store->open("preview.png");
            }
            if (hasMerged) {
                QByteArray imgData = readAllStoreBytes(store.data());
                store->close();
                if (!imgData.isEmpty() && kraMergedImg.loadFromData(imgData, "PNG")) {
                    kraW = kraMergedImg.width();
                    kraH = kraMergedImg.height();
                }
            }
        } else {
            if (store->open("mergedimage.png")) {
                QByteArray imgData = readAllStoreBytes(store.data());
                store->close();
                if (!imgData.isEmpty()) {
                    kraMergedImg.loadFromData(imgData, "PNG");
                }
            }
        }
        if (kraW > 0 && kraH > 0) {
            isKraFallback = true;
        } else {
            qWarning() << "ReverieCore::loadRevp metaData is empty and no fallback image found";
            return false;
        }
    }

    int w = 1080;
    int h = 1920;
    QJsonObject meta;
    if (isKraFallback) {
        w = kraW;
        h = kraH;
    } else {
        QJsonDocument metaDoc = QJsonDocument::fromJson(metaData);
        if (!metaDoc.isObject()) {
            qWarning() << "ReverieCore::loadRevp metaDoc is not object";
            return false;
        }
        meta = metaDoc.object();
        w = meta["width"].toInt(m_docWidth > 0 ? m_docWidth : 1080);
        h = meta["height"].toInt(m_docHeight > 0 ? m_docHeight : 1920);
    }
    const bool sparse = meta["infiniteCanvas"].toBool();
    if (sparse && meta["version"].toInt() != 2) return false;
    if (sparse) {
        w = meta["canvasWidth"].toInt();
        h = meta["canvasHeight"].toInt();
    }
    qWarning() << "ReverieCore::loadRevp w:" << w << "h:" << h;

    if (w <= 0 || h <= 0) {
        return false;
    }

    // Sparse projects have no PNG fallback. Keep the active image until the tile tree is complete.
    auto releasePreviousImage = [&]() {
        m_canvasClipboard = nullptr;
        waitForDocumentTasks();
        cancelVectorPreview();
        m_document.clear();
        m_undoStore = nullptr;
        m_selection = KisSelectionSP();
        m_renderBufW = -1;
        m_renderBufH = -1;
        clearDirtyRegions();
        invalidateStaticUnderlay();
        m_bitmapInited = false;
        m_lastDirty = QRect();
        endStrokeBatch();
        m_strokeDevice = nullptr;
        m_strokeSamples.clear();
        m_strokeHadMove = false;
        m_strokeBatchOpen = false;
        m_drawing = false;
        m_snapshotPending = false;
        delete m_strokeTxn;
        m_strokeTxn = nullptr;
        m_strokeTxnActive = false;
    };
    if (!sparse) releasePreviousImage();

    const KoColorSpace *cs = KoColorSpaceRegistry::instance()->rgb8();
    if (!cs) return false;
    auto *undoStore = new ReverieUndoStore();
    undoStore->setUndoLimit(m_undoLimit);
    KisImageSP image = new KisImage(undoStore, w, h, cs, QStringLiteral("Untitled"));
    image->setUndoStore(undoStore);
    image->setResolution(1.0, 1.0);
    // 载入期间屏蔽逐层脏请求 (否则每解码完一层都会触发一轮到根投影的合并, 22 层 =
    // 根投影被重写 22 遍); 载入结束后一次性整树重合成。
    ScopedDirtyRequestsBlock dirtyBlock(image);

    QJsonArray layersArray = meta["layers"].toArray();
    bool bgLayerVisible = false;

    // 新格式优先: layers.xml 节点树 (含调整层/蒙版等非破坏结构); 无则回退平铺路径
    QByteArray layersXml;
    if (store->open(QStringLiteral("layers.xml"))) {
        layersXml = readAllStoreBytes(store.data());
        store->close();
    }
    bool treeLoaded = false;
    bool treeBgVisible = false;
    bool treeHealed = false;
    loadPerf.phase("meta");
    if (!layersXml.isEmpty()) {
        if (sparse) {
            QXmlStreamReader root(layersXml);
            if (!root.readNextStartElement() || root.attributes().value("raster") != QLatin1String("tiles-v1")) {
                return false;
            }
        }
        treeLoaded = loadLayersXmlTree(layersXml, image, store.data(), &treeBgVisible, &treeHealed);
        loadPerf.phase("tree");
        if (treeLoaded) {
            bgLayerVisible = treeBgVisible;
            if (treeHealed) {
                m_lastLoadHealed = true;
            }
        }
    }

    if (sparse && (!treeLoaded || treeHealed)) return false;
    if (!treeLoaded && !kraMaindocBytes.isEmpty()) {
        treeLoaded = loadKraTree(kraMaindocBytes, image, store.data(), kraDocName, &treeBgVisible);
        if (treeLoaded) {
            bgLayerVisible = treeBgVisible;
            m_lastLoadHealed = true;
        }
    }

    if (isKraFallback && !treeLoaded) {
        m_lastLoadHealed = true;
        KisPaintLayerSP bg = new KisPaintLayer(image, QStringLiteral("背景"), 255, cs);
        KoColor white(QColor(Qt::white), cs);
        bg->original()->fill(QRect(0, 0, w, h), white);
        bg->original()->setDirty();
        bg->setUserLocked(true);
        bg->setAlphaLocked(true);
        image->addNode(bg, image->rootLayer());
        bgLayerVisible = true;

        KisPaintLayerSP paint = new KisPaintLayer(image, QStringLiteral("画作"), 255, cs);
        if (!kraMergedImg.isNull()) {
            paint->original()->convertFromQImage(kraMergedImg, 0);
            paint->original()->setDirty();
        }
        image->addNode(paint, image->rootLayer());
    } else if (!treeLoaded) {
    if (layersArray.isEmpty()) {
        KisPaintLayerSP bg = new KisPaintLayer(image, QStringLiteral("背景"), 255, cs);
        KoColor white(QColor(Qt::white), cs);
        bg->original()->fill(QRect(0, 0, w, h), white);
        bg->original()->setDirty();
        bg->setUserLocked(true);
        bg->setAlphaLocked(true);
        image->addNode(bg, image->rootLayer());
        bgLayerVisible = true;

        // 自愈降级恢复：若无图层元数据但 ZIP 包含预览/缩略图，拯救为恢复画作图层
        QImage fallbackImg;
        if (store->open(QStringLiteral("preview.png")) || store->open(QStringLiteral("thumbnail.png")) || store->open(QStringLiteral("mergedimage.png"))) {
            QByteArray imgData = readAllStoreBytes(store.data());
            store->close();
            if (!imgData.isEmpty()) {
                fallbackImg.loadFromData(imgData, "PNG");
            }
        }

        KisPaintLayerSP paint = new KisPaintLayer(image, fallbackImg.isNull() ? QStringLiteral("颜料图层 1") : QStringLiteral("恢复画作"), 255, cs);
        if (!fallbackImg.isNull()) {
            if (fallbackImg.size() != QSize(w, h)) {
                fallbackImg = fallbackImg.scaled(w, h, Qt::KeepAspectRatio, Qt::SmoothTransformation);
            }
            paint->original()->convertFromQImage(fallbackImg, 0);
            paint->original()->setDirty();
            m_lastLoadHealed = true;
        } else {
            paint->original()->fill(QRect(0, 0, w, h), KoColor(Qt::transparent, cs));
            paint->original()->setDirty();
        }
        image->addNode(paint, image->rootLayer());
    } else {
        LayerPixelLoader loader;
        for (int i = 0; i < layersArray.size(); ++i) {
            QJsonObject layerObj = layersArray[i].toObject();
            const QString name = layerObj["name"].toString(i == 0 ? QStringLiteral("背景") : QString("图层 %1").arg(i));
            const bool isBg = (i == 0 || layerObj["background"].toBool(false));
            if (isBg) {
                bgLayerVisible = layerObj["visible"].toBool(true);
            }

            KisPaintLayerSP layer = new KisPaintLayer(image, name, 255, cs);
            if (!layer) continue;

            const double opacity = layerObj["opacity"].toDouble(1.0);
            layer->setOpacity(qBound(0, int(opacity * 255.0 + 0.5), 255));
            layer->setVisible(layerObj["visible"].toBool(true));
            const QString blend = layerObj["blendMode"].toString("normal");
            layer->setCompositeOpId(blend);
            layer->setUserLocked(layerObj["locked"].toBool(isBg));
            layer->setAlphaLocked(layerObj["alphaLocked"].toBool(isBg));
            if (!layerObj.contains("alphaInherited")) {
                // 向后兼容旧版本 REVP (旧版将继承透明度保存在 clipped 字段中)
                const bool oldInherited = layerObj["clipped"].toBool(false);
                if (oldInherited) {
                    layer->disableAlphaChannel(true);
                }
            } else {
                const bool isClipped = layerObj["clipped"].toBool(false);
                const bool isInherited = layerObj["alphaInherited"].toBool(false);
                if (isClipped) {
                    layer->enableClippingLayer(true);
                } else if (isInherited) {
                    layer->disableAlphaChannel(true);
                }
            }

            const QString layerFileName = QString("layer_%1.png").arg(i, 3, 10, QChar('0'));
            bool loadedPixelData = false;
            if (store->open(layerFileName)) {
                QByteArray lData = readAllStoreBytes(store.data());
                store->close();
                if (!lData.isEmpty()) {
                    PendingLayerPixels job;
                    job.dev = layer->paintDevice();
                    job.pngBytes = lData;
                    job.hasPng = true;
                    job.hasData = true;
                    // PNG 解码延迟到 loader.flush() 多核并行
                    loader.stage(job);
                    loadedPixelData = true;
                }
            }
            if (!loadedPixelData && isBg) {
                KoColor white(QColor(Qt::white), cs);
                layer->original()->fill(QRect(0, 0, w, h), white);
                layer->original()->setDirty();
            }

            image->addNode(layer, image->rootLayer());
        }
        loader.flush();
    }
    } // !treeLoaded

    if (sparse) releasePreviousImage();
    m_undoStore = undoStore;
    m_redoCount = 0;
    m_isCollabProject = meta["isCollab"].toBool(false);
    m_collabRoomCode = meta["collabRoomCode"].toString();
    setInfiniteCanvas(sparse);
    m_backgroundColor = sparse ? QColor::fromRgba(meta["backgroundArgb"].toVariant().toUInt()) : QColor(Qt::white);
    if (bgLayerVisible) {
        image->setDefaultProjectionColor(KoColor(m_backgroundColor, cs));
    } else {
        image->setDefaultProjectionColor(KoColor(Qt::transparent, cs));
    }

    m_document = image.data();
    setupDocumentConnections(image);
    {
        std::lock_guard<std::mutex> lock(m_layerMirrorMutex);
        m_referenceLayerUuid = meta.value("reference_layer_uuid").toString();
    }
    m_pigmentMixing = meta.value("pigment_version").toInt(1) == 1 &&
                       meta.value("pigment_mixing").toBool(false);
    m_docWidth = w;
    m_docHeight = h;
    syncLayersFromImage();
    loadPerf.phase("syncLayers");
    loadPerf.note("layers", m_layers.size());

    // 恢复描边图层属性
    if (meta.contains("layers")) {
        const QJsonArray layersMeta = meta["layers"].toArray();
        for (int i = 0; i < layersMeta.size(); ++i) {
            QJsonObject layerObj = layersMeta[i].toObject();
            const bool isStrokeMeta = layerObj["isStrokeLayer"].toBool(false);
            const QString layerName = layerObj["name"].toString();
            if (isStrokeMeta) {
                int targetIdx = -1;
                if (i < m_layers.size() && m_layers[i].name == layerName) {
                    targetIdx = i;
                } else {
                    for (int j = 0; j < m_layers.size(); ++j) {
                        if (m_layers[j].name == layerName) {
                            targetIdx = j;
                            break;
                        }
                    }
                    if (targetIdx == -1 && i < m_layers.size()) {
                        targetIdx = i;
                    }
                }
                if (targetIdx >= 0 && targetIdx < m_layers.size()) {
                    m_layers[targetIdx].isStrokeLayer = true;
                    m_layers[targetIdx].nodeType = NodeTypeStroke;
                    m_layers[targetIdx].strokeSize = layerObj.contains("strokeSize") ? layerObj["strokeSize"].toInt(6) : 6;
                    m_layers[targetIdx].strokeColor = layerObj.contains("strokeColor") ? static_cast<quint32>(layerObj["strokeColor"].toDouble(0xFF000000)) : 0xFF000000u;
                    m_layers[targetIdx].strokePosition = layerObj.contains("strokePosition") ? layerObj["strokePosition"].toInt(0) : 0;
                    m_layers[targetIdx].strokeOpacity = layerObj.contains("strokeOpacity") ? layerObj["strokeOpacity"].toInt(100) : 100;
                    if (m_layers[targetIdx].node) {
                        reverie::setLayerProperty(&*m_layers[targetIdx].node, "reverie_is_stroke", true);
                        reverie::setLayerProperty(&*m_layers[targetIdx].node, "reverie_stroke_size", m_layers[targetIdx].strokeSize);
                        reverie::setLayerProperty(&*m_layers[targetIdx].node, "reverie_stroke_color", m_layers[targetIdx].strokeColor);
                        reverie::setLayerProperty(&*m_layers[targetIdx].node, "reverie_stroke_pos", m_layers[targetIdx].strokePosition);
                        reverie::setLayerProperty(&*m_layers[targetIdx].node, "reverie_stroke_opacity", m_layers[targetIdx].strokeOpacity);
                    }
                }
            }
        }
    }

    // ---- 动画恢复: 帧率/播放范围/关键帧通道 (仅 revp 新格式) ----
    // 必须在图层已挂到 image 之后创建通道 (keyframeChannelHasBeenAdded
    // 依赖 graphListener), 此处 addNode 均已完成
    if (!isKraFallback && meta.contains("animation")) {
        QJsonObject animObj = meta["animation"].toObject();
        const int fps = animObj["framerate"].toInt(0);
        const int pbStart = animObj["playbackStart"].toInt(0);
        const int pbEnd = animObj["playbackEnd"].toInt(0);
        const int curTime = animObj["currentTime"].toInt(0);

        const QJsonArray layersMeta = meta["layers"].toArray();
        for (int i = 0; i < layersMeta.size(); ++i) {
            QJsonObject layerObj = layersMeta[i].toObject();
            if (!layerObj["animated"].toBool(false)) continue;
            const QJsonArray timesArr = layerObj["keyframes"].toArray();
            if (timesArr.isEmpty()) continue;

            // layers.xml 树加载时索引可能与 meta 错位, 优先按图层名匹配
            const QString name = layerObj["name"].toString();
            int layerIdx = -1;
            for (int j = 0; j < m_layers.size(); ++j) {
                if (m_layers[j].name == name) {
                    layerIdx = j;
                    break;
                }
            }
            if (layerIdx < 0) layerIdx = layerObj["index"].toInt(i);
            KisNode *node = (layerIdx >= 0 && layerIdx < m_layers.size())
                                ? m_layers[layerIdx].node : nullptr;
            if (!node) continue;
            KisRasterKeyframeChannel *channel = revpRasterChannel(node, true);
            if (!channel) continue;

            const int metaIdx = layerObj["index"].toInt(i);
            for (int k = 0; k < timesArr.size(); ++k) {
                const int t = timesArr[k].toInt();
                if (t < 0) continue;
                if (t > 0 && !channel->keyframeAt(t)) {
                    // 加载期不需要撤销记录 (undo store 尚为空)
                    channel->addKeyframe(t, nullptr);
                }
                if (sparse) {
                    const QString fn = QString("frame_%1_%2.tiles")
                        .arg(metaIdx, 3, 10, QChar('0')).arg(t, 5, 10, QChar('0'));
                    KisPaintDeviceSP frame = new KisPaintDevice(cs);
                    KisRasterKeyframeSP key = channel->keyframeAt<KisRasterKeyframe>(t);
                    if (!key || !reverie::sparse::readDevice(store.data(), fn, frame)) {
                        m_lastLoadHealed = true;
                        continue;
                    }
                    channel->paintDevice()->framesInterface()->uploadFrame(key->frameID(), frame);
                    channel->paintDevice()->setDirty();
                    continue;
                }
                const QString fn = QString("frame_%1_%2.png")
                                       .arg(metaIdx, 3, 10, QChar('0'))
                                       .arg(t, 5, 10, QChar('0'));
                if (!store->open(fn)) continue;
                QByteArray fData = readAllStoreBytes(store.data());
                store->close();
                QImage fImg;
                if (fData.isEmpty() || !fImg.loadFromData(fData, "PNG")) continue;

                KisRasterKeyframeSP key = channel->keyframeAt<KisRasterKeyframe>(t);
                if (!key) continue;
                KisPaintDeviceSP tmp = new KisPaintDevice(cs);
                tmp->convertFromQImage(fImg, nullptr);
                channel->paintDevice()->framesInterface()->uploadFrame(key->frameID(), tmp);
                channel->paintDevice()->setDirty();
            }

            // 洋葱皮开关还原 (per-paint-layer; 全局配置走 KisImageConfig)
            if (layerObj["onionskin"].toBool(false)) {
                if (KisPaintLayer *pl = dynamic_cast<KisPaintLayer *>(node)) {
                    if (!pl->onionSkinEnabled()) {
                        pl->setOnionSkinEnabled(true);
                        pl->setDirty(KisOnionSkinCompositor::instance()->calculateExtent(pl->paintDevice()));
                    }
                }
            }
        }

        // 还原关键帧色标与末帧保持时长
        m_keyframeTags.clear();
        const QJsonArray tagsArr = animObj["keyframeTags"].toArray();
        for (int k = 0; k < tagsArr.size(); ++k) {
            QJsonObject tagObj = tagsArr[k].toObject();
            loadKeyframeTag(tagObj["layer"].toInt(), tagObj["time"].toInt(), tagObj["tag"].toInt());
        }

        m_lastFrameHold.clear();
        const QJsonObject holdsObj = animObj["lastFrameHolds"].toObject();
        for (auto it = holdsObj.constBegin(); it != holdsObj.constEnd(); ++it) {
            loadLastFrameHold(it.key().toInt(), it.value().toInt(1));
        }

        // 载入工程不产生撤销步: 帧率/播放范围是文档状态, 还原时就地生效
        const bool prevUndoCapture = m_undoCaptureEnabled;
        m_undoCaptureEnabled = false;
        if (fps > 0) setAnimationFramerate(fps);
        if (pbEnd > pbStart) setAnimationPlaybackRange(pbStart, pbEnd);
        m_undoCaptureEnabled = prevUndoCapture;
        if (curTime > 0) setAnimationCurrentTime(curTime, false);
        bumpKeyframeThumbGen();
    }

    // ---- 导入资源还原: assets/<name> -> m_revAssets (随下次保存写回) ----
    if (!isKraFallback) {
        m_revAssets.clear();
        const QJsonArray assetArr = meta["assets"].toArray();
        for (int i = 0; i < assetArr.size(); ++i) {
            const QString assetName = assetArr[i].toString();
            if (assetName.isEmpty()) continue;
            if (!store->open("assets/" + assetName)) continue;
            const QByteArray aData = readAllStoreBytes(store.data());
            store->close();
            if (!aData.isEmpty()) {
                m_revAssets[assetName] = aData;
            }
        }
    }

    // ---- 存储选区还原: selections/selection_*.png -> m_storedSelections ----
    m_storedSelections.clear();
    if (!isKraFallback && meta.contains("storedSelections")) {
        const QJsonArray selArr = meta["storedSelections"].toArray();
        for (int i = 0; i < selArr.size(); ++i) {
            const QJsonObject sObj = selArr[i].toObject();
            const QString sId = sObj["id"].toString();
            const QString sName = sObj["name"].toString();
            const QString sFile = sObj["file"].toString();
            if (sparse) {
                StoredSelection item;
                item.id = sId;
                item.name = sName;
                item.selection = new KisSelection(new KisSelectionDefaultBounds(image->projection()),
                                                  toQShared(new KisImageResolutionProxy(image)));
                if (!reverie::sparse::readDevice(store.data(), sFile, item.selection->pixelSelection())) {
                    m_lastLoadHealed = true;
                    continue;
                }
                m_storedSelections.append(item);
                continue;
            }
            if (sFile.isEmpty() || !store->open(sFile)) continue;
            const QByteArray pData = readAllStoreBytes(store.data());
            store->close();
            if (pData.isEmpty()) continue;
            QImage img;
            if (img.loadFromData(pData, "PNG")) {
                img = img.convertToFormat(QImage::Format_Grayscale8);
                QVector<quint8> mask(size_t(w) * h, 0);
                const int copyW = qMin(w, img.width());
                const int copyH = qMin(h, img.height());
                for (int y = 0; y < copyH; ++y) {
                    memcpy(mask.data() + size_t(y) * w, img.constScanLine(y), copyW);
                }
                KisSelectionSP sel = selectionFromMask(image, mask);
                StoredSelection item;
                item.id = sId.isEmpty() ? QUuid::createUuid().toString(QUuid::WithoutBraces) : sId;
                item.name = sName.isEmpty() ? QStringLiteral("选区 %1").arg(i + 1) : sName;
                item.selection = sel;
                m_storedSelections.append(item);
            }
        }
    }

    // 载入后构建首帧投影: 先放行脏请求, 再做**一次**整树重合成 —— 载入期间攒下的
    // 逐层脏请求已经被闸门丢弃, 不会再有 22 遍根投影重写 (issue #139)。
    dirtyBlock.release();
    recompositeProjection();
    m_redoCount = 0;
    int targetLayer = 1;
    if (meta.contains("selectedLayerIndex")) {
        targetLayer = meta["selectedLayerIndex"].toInt(1);
    } else if (meta.contains("currentLayerIndex")) {
        targetLayer = meta["currentLayerIndex"].toInt(1);
    } else if (meta.contains("activeLayerIndex")) {
        targetLayer = meta["activeLayerIndex"].toInt(1);
    }
    m_currentLayer = qBound(0, targetLayer, m_layers.size() - 1);
    markDirty();
    return true;
}

bool ReverieCore::loadPsd(const QString &path)
{
    qWarning() << "ReverieCore::loadPsd START:" << path;
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly)) {
        qWarning() << "ReverieCore::loadPsd failed to open file:" << path;
        return false;
    }

    PSDHeader header;
    if (!header.read(file)) {
        qWarning() << "ReverieCore::loadPsd failed reading header:" << header.error;
        return false;
    }

    const int w = header.width;
    const int h = header.height;
    if (w <= 0 || h <= 0) {
        qWarning() << "ReverieCore::loadPsd invalid dimensions w:" << w << "h:" << h;
        return false;
    }

    PSDColorModeBlock colorModeBlock(header.colormode);
    if (!colorModeBlock.read(file)) {
        qWarning() << "ReverieCore::loadPsd failed reading colormode block:" << colorModeBlock.error;
        return false;
    }

    PSDImageResourceSection resourceSection;
    if (!resourceSection.read(file)) {
        qWarning() << "ReverieCore::loadPsd failed reading resource section:" << resourceSection.error;
        qDeleteAll(resourceSection.resources);
        resourceSection.resources.clear();
        return false;
    }

    // Reset pipeline & stroke batch state
    m_canvasClipboard = nullptr;
    waitForDocumentTasks();
    cancelVectorPreview();
    m_document.clear();
    m_undoStore = nullptr;
    m_selection = KisSelectionSP();
    m_renderBufW = -1;
    m_renderBufH = -1;
    clearDirtyRegions();
    invalidateStaticUnderlay();
    m_bitmapInited = false;
    m_lastDirty = QRect();
    endStrokeBatch();
    m_strokeDevice = nullptr;
    m_strokeSamples.clear();
    m_strokeHadMove = false;
    m_strokeBatchOpen = false;
    m_drawing = false;
    m_snapshotPending = false;
    delete m_strokeTxn;
    m_strokeTxn = nullptr;
    m_strokeTxnActive = false;
    m_undoStore = new ReverieUndoStore();
    m_undoStore->setUndoLimit(m_undoLimit);
    m_redoCount = 0;

    const KoColorSpace *cs = KoColorSpaceRegistry::instance()->rgb8();
    if (!cs) {
        qDeleteAll(resourceSection.resources);
        resourceSection.resources.clear();
        return false;
    }

    KisImageSP image = new KisImage(m_undoStore, w, h, cs, QStringLiteral("Untitled"));
    image->setUndoStore(m_undoStore);

    // 与 loadRevp 同款: 载入期间屏蔽逐层脏请求, 结束后一次性整树重合成 (issue #139)
    ScopedDirtyRequestsBlock dirtyBlock(image);

    // Read resolution from resourceSection if present
    double xRes = 1.0;
    double yRes = 1.0;
    if (resourceSection.resources.contains(PSDImageResourceSection::RESN_INFO)) {
        RESN_INFO_1005 *resInfo = dynamic_cast<RESN_INFO_1005*>(resourceSection.resources[PSDImageResourceSection::RESN_INFO]->resource);
        if (resInfo && resInfo->hRes > 0 && resInfo->vRes > 0) {
            xRes = static_cast<qreal>(resInfo->hRes) / 72.0;
            yRes = static_cast<qreal>(resInfo->vRes) / 72.0;
        }
    }
    image->setResolution(xRes, yRes);

    qDeleteAll(resourceSection.resources);
    resourceSection.resources.clear();

    // ReveriePaint standard white background layer at index 0
    KisPaintLayerSP bg = new KisPaintLayer(image, QStringLiteral("背景"), 255, cs);
    KoColor white(QColor(Qt::white), cs);
    bg->original()->fill(QRect(0, 0, w, h), white);
    bg->original()->setDirty();
    bg->setUserLocked(true);
    bg->setAlphaLocked(true);
    image->addNode(bg, image->rootLayer());

    PSDLayerMaskSection layerSection(header);
    const bool hasLayerSection = layerSection.read(file);

    int loadedLayersCount = 0;
    QStack<KisGroupLayerSP> groupStack;
    groupStack.push(image->rootLayer());
    KisNodeSP lastAddedLayer;

    if (hasLayerSection && !layerSection.layers.isEmpty()) {
        // PSD 图层/图层组蒙版: mask channel (channelId < -1) 导入为原生
        // KisTransparencyMask 子节点 (alpha8), 支持普通图层与图层组 (issue #223 / #238)。
        auto importPsdMasks = [&](PSDLayerRecord *rec, KisLayerSP hostLayer, const QString &hostName) {
            if (!rec || !hostLayer) return;
            const KoColorSpace *alphaCs = KoColorSpaceRegistry::instance()->alpha8();
            if (!alphaCs) return;
            for (ChannelInfo *maskChannel : rec->channelInfoRecords) {
                if (!maskChannel || maskChannel->channelId >= -1) continue;
                const QRect maskRect = rec->channelRect(maskChannel).intersected(QRect(0, 0, w, h));
                KisPaintDeviceSP maskDev;
                if (!maskRect.isEmpty()) {
                    maskDev = new KisPaintDevice(alphaCs);
                    maskDev->setDefaultBounds(new KisDefaultBounds(image));
                    if (!rec->readMask(file, maskDev, maskChannel)) {
                        qWarning() << "loadPsd: failed to read mask for" << hostName;
                        continue;
                    }
                }
                KisTransparencyMaskSP maskLayer = new KisTransparencyMask(
                    image, QStringLiteral("蒙版 %1").arg(hostName));
                maskLayer->initSelection(hostLayer);
                KisPaintDeviceSP mDev = maskLayer->paintDevice();
                int defaultAlpha = qBound(0, int(rec->layerMask.defaultColor), 255);
                if (rec->layerMask.invertLayerMaskWhenBlending) {
                    defaultAlpha = 255 - defaultAlpha;
                }
                KoColor defPix(alphaCs);
                *defPix.data() = quint8(defaultAlpha);
                mDev->setDefaultPixel(defPix);
                if (maskDev && !maskRect.isEmpty()) {
                    const int stripRows = qMin(256, maskRect.height());
                    QVector<quint8> alphaBytes(maskRect.width() * stripRows);
                    for (int my = 0; my < maskRect.height(); my += stripRows) {
                        const int rows = qMin(stripRows, maskRect.height() - my);
                        maskDev->readBytes(alphaBytes.data(), maskRect.x(), maskRect.y() + my,
                                           maskRect.width(), rows);
                        if (rec->layerMask.invertLayerMaskWhenBlending) {
                            const int count = maskRect.width() * rows;
                            for (int pi = 0; pi < count; ++pi) {
                                alphaBytes[pi] = quint8(255 - alphaBytes[pi]);
                            }
                        }
                        mDev->writeBytes(alphaBytes.constData(), maskRect.x(), maskRect.y() + my,
                                         maskRect.width(), rows);
                    }
                    mDev->setDirty(maskRect);
                } else {
                    mDev->setDirty();
                }
                maskLayer->setVisible(!rec->layerMask.disabled);
                maskLayer->setColorLabelIndex(rec->labelColor);
                image->addNode(maskLayer, hostLayer);
                break;
            }
        };

        for (int i = 0; i < layerSection.layers.size(); ++i) {
            PSDLayerRecord *rec = layerSection.layers[i];
            if (!rec) continue;

            // Handle folder/section dividers (lsct block)
            if (rec->infoBlocks.keys.contains("lsct") &&
                rec->infoBlocks.sectionDividerType != psd_other) {

                if (rec->infoBlocks.sectionDividerType == psd_bounding_divider && !groupStack.isEmpty()) {
                    KisGroupLayerSP groupLayer = new KisGroupLayer(image, QStringLiteral("temp"), 255, cs);
                    image->addNode(groupLayer, groupStack.top());
                    groupStack.push(groupLayer);
                    lastAddedLayer = groupLayer;
                }
                else if ((rec->infoBlocks.sectionDividerType == psd_open_folder ||
                          rec->infoBlocks.sectionDividerType == psd_closed_folder) &&
                         (groupStack.size() > 1 || (lastAddedLayer && !groupStack.isEmpty()))) {
                    KisGroupLayerSP groupLayer;
                    if (groupStack.size() <= 1) {
                        groupLayer = new KisGroupLayer(image, QStringLiteral("temp"), 255, cs);
                        image->addNode(groupLayer, groupStack.top());
                        image->moveNode(lastAddedLayer, groupLayer, KisNodeSP());
                    } else {
                        groupLayer = groupStack.pop();
                    }

                    QString name = rec->layerName.trimmed();
                    if (name.isEmpty() || name == QStringLiteral("UNINITIALIZED")) {
                        name = QStringLiteral("图层组");
                    }
                    groupLayer->setName(name);
                    groupLayer->setVisible(rec->visible);
                    groupLayer->setOpacity(rec->opacity);
                    groupLayer->setColorLabelIndex(rec->labelColor);

                    QString compositeOp = psd_blendmode_to_composite_op(rec->infoBlocks.sectionDividerBlendMode);
                    if (compositeOp == COMPOSITE_PASS_THROUGH) {
                        compositeOp = COMPOSITE_OVER;
                        groupLayer->setPassThroughMode(true);
                    }
                    if (!compositeOp.isEmpty()) {
                        groupLayer->setCompositeOpId(compositeOp);
                    }
                    importPsdMasks(rec, groupLayer, name);
                    lastAddedLayer = groupLayer;
                    loadedLayersCount++;
                }
                continue;
            }

            QString name = rec->layerName.trimmed();
            if (name.isEmpty() || name == QStringLiteral("UNINITIALIZED")) {
                name = QString("图层 %1").arg(loadedLayersCount + 1);
            }

            KisPaintLayerSP layer = new KisPaintLayer(image, name, rec->opacity, cs);
            if (!layer) continue;

            if (rec->readPixelData(file, layer->paintDevice())) {
                QString op = psd_blendmode_to_composite_op(rec->blendModeKey);
                if (!op.isEmpty()) {
                    layer->setCompositeOpId(op);
                }
                layer->setVisible(rec->visible);
                layer->enableClippingLayer(rec->clipping > 0);
                layer->setAlphaLocked(rec->transparencyProtected);
                layer->setColorLabelIndex(rec->labelColor);
                image->addNode(layer, groupStack.isEmpty() ? image->rootLayer() : groupStack.top());

                importPsdMasks(rec, layer, name);

                lastAddedLayer = layer;
                loadedLayersCount++;
            }
        }
    }

    // Fallback if no individual layers could be read: read flattened composite
    if (loadedLayersCount == 0) {
        KisPaintLayerSP flatLayer = new KisPaintLayer(image, QStringLiteral("画作"), 255, cs);
        PSDImageData imageData(&header);
        if (imageData.read(file, flatLayer->paintDevice())) {
            image->addNode(flatLayer, image->rootLayer());
            loadedLayersCount++;
        }
    }

    if (loadedLayersCount == 0) {
        qWarning() << "ReverieCore::loadPsd failed: no pixel data read";
        return false;
    }

    m_backgroundColor = Qt::white;
    m_infiniteCanvas = false;
    m_document = image.data();
    setupDocumentConnections(image);
    m_docWidth = w;
    m_docHeight = h;
    syncLayersFromImage();
    dirtyBlock.release();
    recompositeProjection();
    m_redoCount = 0;
    m_currentLayer = qBound(0, 1, m_layers.size() - 1);
    markDirty();
    qWarning() << "ReverieCore::loadPsd SUCCESS: layers=" << m_layers.size() << "w=" << w << "h=" << h;
    return true;
}

// "继承透明度" (Inherit Alpha) 在 .kra 里不是 "inherit-alpha" 属性 —— 上游那个
// 字符串只是图层属性图标的 id (KisLayerPropertiesIcons::inheritAlpha,
// libs/image/kis_layer_properties_icons.cpp:26), 载入侧根本不读它。
//
// 真正落盘的是 channelflags: KisLayer::alphaChannelDisabled() 的语义就是
// "channelFlags 里 alpha 位被清掉" (libs/image/kis_layer.cc:334), 而
// kis_kra_loader.cpp:1031 读 channelflags 后 setChannelFlags(), 继承透明度
// 就自然恢复了。编码与 KRA::flagsToString() 一致: 每通道一个字符, '1'=启用,
// '0'=禁用。
static QString kraChannelFlagsString(const KoColorSpace *cs, bool alphaDisabled)
{
    if (!cs || cs->channelCount() == 0) return QString();
    // channelFlags(true, false) 恰好只有 alpha 位是 0, 用它定位 alpha,
    // 这样不依赖 RGBA 的通道排列顺序
    const QBitArray alphaOff = cs->channelFlags(true, false);
    QString s;
    s.reserve(int(cs->channelCount()));
    for (int i = 0; i < int(cs->channelCount()); ++i) {
        const bool isAlpha = (i < alphaOff.count()) && !alphaOff.testBit(i);
        s += QChar((alphaDisabled && isAlpha) ? QLatin1Char('0') : QLatin1Char('1'));
    }
    return s;
}

// 透明度蒙版导出 KRA 时写成宿主 <layer> 内嵌的 <masks><mask nodetype="transparencymask">
// 子节点 + ALPHA8 pixelselection。原生 KisTransparencyMask 已是宿主子节点 (alpha8);
// 旧式 Layer-as-Mask 是宿主上方的同级标记颜料层, 两者都识别 (#217)。
static bool isTransparencyMaskNode(const KisNodeSP &node)
{
    return node && (dynamic_cast<const KisTransparencyMask *>(node.data()) ||
                    reverie::layerProperty(&*node, "reverie_is_transparency_mask").toBool());
}

static QVector<KisNodeSP> attachedTransparencyMasks(const KisNodeSP &host)
{
    QVector<KisNodeSP> masks;
    if (!host) return masks;
    // 原生蒙版: 宿主的直接子节点
    for (KisNodeSP child = host->firstChild(); child; child = child->nextSibling()) {
        if (dynamic_cast<const KisTransparencyMask *>(child.data())) {
            masks.append(child);
        }
    }
    // 旧式蒙版: 宿主上方紧邻的同级标记颜料层
    for (KisNodeSP sib = host->nextSibling(); sib && reverie::layerProperty(&*sib, "reverie_is_transparency_mask").toBool(); sib = sib->nextSibling()) {
        masks.append(sib);
    }
    return masks;
}

static void writeKraMaskElements(QXmlStreamWriter &xml, const QVector<KisNodeSP> &masks,
                                 int &maskCounter, QStringList &outFileNames)
{
    if (masks.isEmpty()) return;
    xml.writeStartElement(QStringLiteral("masks"));
    for (KisNodeSP maskNode : masks) {
        const QString fileName = QStringLiteral("mask%1").arg(maskCounter++);
        outFileNames.append(fileName);
        xml.writeStartElement(QStringLiteral("mask"));
        xml.writeAttribute(QStringLiteral("name"), maskNode->name());
        xml.writeAttribute(QStringLiteral("visible"), maskNode->visible() ? QStringLiteral("1") : QStringLiteral("0"));
        xml.writeAttribute(QStringLiteral("locked"), maskNode->userLocked() ? QStringLiteral("1") : QStringLiteral("0"));
        xml.writeAttribute(QStringLiteral("nodetype"), QStringLiteral("transparencymask"));
        xml.writeAttribute(QStringLiteral("filename"), fileName);
        xml.writeAttribute(QStringLiteral("x"), QString::number(maskNode->x()));
        xml.writeAttribute(QStringLiteral("y"), QString::number(maskNode->y()));
        xml.writeAttribute(QStringLiteral("uuid"), QUuid::createUuid().toString());
        xml.writeAttribute(QStringLiteral("colorlabel"), QString::number(maskNode->colorLabelIndex()));
        xml.writeEndElement(); // mask
    }
    xml.writeEndElement(); // masks
}

// 蒙版像素 -> Krita 透明度蒙版的像素选择 (ALPHA8, 255=透光)。原生蒙版设备本身就是
// ALPHA8, 直接无损写出; 旧式 RGBA 蒙版 (白=透光 黑/空=遮挡) 按 factor=gray*alpha/255 转换。
static bool writeKraTransparencyMaskData(KoStore *store, const QString &docName,
                                         const QString &maskFileName, KisNodeSP maskNode,
                                         KisImageSP image)
{
    if (!store || !maskNode || !image) return false;
    const KoColorSpace *alphaCs = KoColorSpaceRegistry::instance()->alpha8();
    if (!alphaCs) return false;
    const int w = image->width();
    const int h = image->height();
    if (w <= 0 || h <= 0) return false;

    KisPaintDeviceSP outDev;
    if (KisMask *nativeMask = dynamic_cast<KisMask *>(maskNode.data())) {
        // 原生 alpha8 蒙版: 直接写其像素选择设备
        outDev = nativeMask->paintDevice();
        if (!outDev) return false;
    } else if (KisPaintLayer *maskLayer = dynamic_cast<KisPaintLayer *>(maskNode.data())) {
        if (!maskLayer->paintDevice()) return false;
        KisPaintDeviceSP maskDev(new KisPaintDevice(alphaCs));
        if (!maskDev) return false;
        maskDev->setDefaultPixel(KoColor::createTransparent(alphaCs));
        const int stripRows = qMin(256, h);
        QVector<quint8> rgba(size_t(w) * size_t(stripRows) * 4);
        QVector<quint8> alpha(size_t(w) * size_t(stripRows));
        for (int y = 0; y < h; y += stripRows) {
            const int rows = qMin(stripRows, h - y);
            maskLayer->paintDevice()->readBytes(rgba.data(), 0, y, w, rows);
            const int count = w * rows;
            for (int i = 0; i < count; ++i) {
                const quint8 a = rgba[i * 4 + 3];
                const quint8 gray = a ? quint8((rgba[i * 4] * 11 + rgba[i * 4 + 1] * 59 + rgba[i * 4 + 2] * 30 + 50) / 100) : 0;
                alpha[i] = quint8((unsigned(gray) * unsigned(a) + 127) / 255);
            }
            maskDev->writeBytes(alpha.constData(), 0, y, w, rows);
        }
        outDev = maskDev;
    } else {
        return false;
    }

    const QString loc = QStringLiteral("%1/layers/%2.pixelselection").arg(docName, maskFileName);
    if (!store->open(loc)) return false;
    KisStorePaintDeviceWriter writer(store);
    outDev->write(writer);
    return store->close();
}

static void writeKraNodesXml(QXmlStreamWriter &xml,
                             KisNodeSP parentNode,
                             const QString &docName,
                             KoStore *store,
                             int &layerCounter,
                             int &maskCounter,
                             KisImageSP image)
{
    if (!parentNode) return;

    for (KisNodeSP node = parentNode->lastChild(); node; node = node->prevSibling()) {
        // 透明度蒙版作为宿主的 <masks> 子元素导出，不再单独成层 (#217)
        if (isTransparencyMaskNode(node)) continue;
        KisLayer *layer = dynamic_cast<KisLayer *>(node.data());
        if (!layer) continue;

        const bool isGroup = dynamic_cast<KisGroupLayer *>(layer) != nullptr;
        const QString name = layer->name();
        const int opacityVal = layer->opacity();
        QString blend = layer->compositeOpId().trimmed();
        if (blend.isEmpty()) blend = QStringLiteral("normal");

        const QString visibleStr = layer->visible() ? QStringLiteral("1") : QStringLiteral("0");
        const QString lockedStr = layer->userLocked() ? QStringLiteral("1") : QStringLiteral("0");
        const QString inheritAlphaStr = layer->alphaChannelDisabled() ? QStringLiteral("1") : QStringLiteral("0");
        const QString clippingStr = layer->clippingEnabled() ? QStringLiteral("1") : QStringLiteral("0");

        if (isGroup) {
            const KisGroupLayer *grp = dynamic_cast<const KisGroupLayer *>(layer);
            const bool passThrough = grp && grp->passThroughMode();
            xml.writeStartElement(QStringLiteral("layer"));
            xml.writeAttribute(QStringLiteral("name"), name);
            xml.writeAttribute(QStringLiteral("opacity"), QString::number(opacityVal));
            xml.writeAttribute(QStringLiteral("compositeop"), blend);
            xml.writeAttribute(QStringLiteral("visible"), visibleStr);
            xml.writeAttribute(QStringLiteral("locked"), lockedStr);
            xml.writeAttribute(QStringLiteral("inherit-alpha"), inheritAlphaStr);
            xml.writeAttribute(QStringLiteral("clipping"), clippingStr);
            xml.writeAttribute(QStringLiteral("channelflags"),
                               kraChannelFlagsString(layer->colorSpace(), layer->alphaChannelDisabled()));
            xml.writeAttribute(QStringLiteral("passthrough"), passThrough ? QStringLiteral("1") : QStringLiteral("0"));
            xml.writeAttribute(QStringLiteral("colorspacename"), QStringLiteral("RGBA"));
            xml.writeAttribute(QStringLiteral("nodetype"), QStringLiteral("grouplayer"));
            xml.writeAttribute(QStringLiteral("uuid"), QUuid::createUuid().toString());
            xml.writeAttribute(QStringLiteral("colorlabel"), QStringLiteral("0"));
            xml.writeAttribute(QStringLiteral("collapsed"), QStringLiteral("0"));
            xml.writeAttribute(QStringLiteral("x"), QString::number(layer->x()));
            xml.writeAttribute(QStringLiteral("y"), QString::number(layer->y()));

            xml.writeStartElement(QStringLiteral("layers"));
            writeKraNodesXml(xml, node, docName, store, layerCounter, maskCounter, image);
            xml.writeEndElement(); // layers

            // 组也可以挂透明度蒙版 (分格裁剪等)
            const QVector<KisNodeSP> groupMasks = attachedTransparencyMasks(node);
            QStringList groupMaskFiles;
            writeKraMaskElements(xml, groupMasks, maskCounter, groupMaskFiles);
            xml.writeEndElement(); // layer
            for (int i = 0; i < groupMasks.size(); ++i) {
                if (!writeKraTransparencyMaskData(store, docName, groupMaskFiles.value(i), groupMasks[i], image)) {
                    qWarning() << "saveKra: failed to write transparency mask data for" << groupMasks[i]->name();
                }
            }
        } else if (KisPaintLayer *pl = dynamic_cast<KisPaintLayer *>(layer)) {
            const QString layerFileName = QString("layer%1").arg(layerCounter++);
            const QString alphaLockedStr = pl->alphaLocked() ? QStringLiteral("1") : QStringLiteral("0");
            const QString csName = (pl->paintDevice() && pl->paintDevice()->colorSpace())
                ? pl->paintDevice()->colorSpace()->id() : QStringLiteral("RGBA");

            xml.writeStartElement(QStringLiteral("layer"));
            xml.writeAttribute(QStringLiteral("name"), name);
            xml.writeAttribute(QStringLiteral("opacity"), QString::number(opacityVal));
            xml.writeAttribute(QStringLiteral("compositeop"), blend);
            xml.writeAttribute(QStringLiteral("visible"), visibleStr);
            xml.writeAttribute(QStringLiteral("locked"), lockedStr);
            xml.writeAttribute(QStringLiteral("lockalpha"), alphaLockedStr);
            xml.writeAttribute(QStringLiteral("inherit-alpha"), inheritAlphaStr);
            xml.writeAttribute(QStringLiteral("clipping"), clippingStr);
            xml.writeAttribute(QStringLiteral("channelflags"),
                               kraChannelFlagsString(pl->paintDevice() ? pl->paintDevice()->colorSpace() : nullptr,
                                                     layer->alphaChannelDisabled()));
            xml.writeAttribute(QStringLiteral("channellockflags"),
                               kraChannelFlagsString(pl->paintDevice() ? pl->paintDevice()->colorSpace() : nullptr,
                                                     pl->alphaLocked()));
            xml.writeAttribute(QStringLiteral("filename"), layerFileName);
            xml.writeAttribute(QStringLiteral("colorspacename"), csName);
            xml.writeAttribute(QStringLiteral("nodetype"), QStringLiteral("paintlayer"));
            xml.writeAttribute(QStringLiteral("uuid"), QUuid::createUuid().toString());
            xml.writeAttribute(QStringLiteral("colorlabel"), QString::number(layer->colorLabelIndex()));
            xml.writeAttribute(QStringLiteral("collapsed"), QStringLiteral("0"));
            xml.writeAttribute(QStringLiteral("x"), QString::number(layer->x()));
            xml.writeAttribute(QStringLiteral("y"), QString::number(layer->y()));

            const QVector<KisNodeSP> layerMasks = attachedTransparencyMasks(node);
            QStringList layerMaskFiles;
            writeKraMaskElements(xml, layerMasks, maskCounter, layerMaskFiles);
            xml.writeEndElement(); // layer

            // Write Krita tile data to <docName>/layers/<layerFileName>
            const QString tileLoc = QString("%1/layers/%2").arg(docName, layerFileName);
            if (store->open(tileLoc)) {
                KisStorePaintDeviceWriter writer(store);
                pl->paintDevice()->write(writer);
                store->close();
            }
            if (store->open(tileLoc + ".defaultpixel")) {
                const int pxSize = pl->paintDevice()->colorSpace()->pixelSize();
                store->write(reinterpret_cast<const char*>(pl->paintDevice()->defaultPixel().data()), pxSize);
                store->close();
            }
            // 逐层写 <tile>.icc。
            //
            // Krita 载入每个 paint layer 时都会无条件调 loadProfile()
            // (kis_kra_load_visitor.cpp:194 -> :626), 文件缺失或无法解析就返回
            // nullptr, 于是报 "Could not load profile: <path>" —— 中文即
            // "无法加载色彩特性文件: Untitled/layers/layerN.icc"。
            //
            // 官方模板也是这么写的: 抽查 krita/data/templates 下 33 个 .kra,
            // 132 个图层数据文件里有 120 个带同名 .icc。
            //
            // 注意不能照搬上游的 profile()->rawData(): Android 侧色彩空间全是
            // KoSimpleColorSpace (KoSimpleColorSpaceFactory::createColorProfile()
            // 返回 0), 而 KoColorProfile::rawData() 只有返回空数组的默认实现,
            // 无子类覆写 (libs/pigment/KoColorProfile.h:208) —— 直接用它等于一个
            // 字节都不写。故优先用色彩空间自带的档案, 拿不到就回落到内置的那份
            // sRGB ICC (见 ReverieCoreIccData.cpp)。
            if (pl->paintDevice() && pl->paintDevice()->colorSpace()) {
                const KoColorProfile *profile = pl->paintDevice()->colorSpace()->profile();
                QByteArray icc = profile ? profile->rawData() : QByteArray();
                if (icc.isEmpty()) {
                    icc = QByteArray::fromRawData(
                        reinterpret_cast<const char *>(reverieDefaultSrgbIccData()),
                        reverieDefaultSrgbIccSize());
                }
                if (!icc.isEmpty() && store->open(tileLoc + ".icc")) {
                    store->write(icc);
                    store->close();
                }
            }
            for (int i = 0; i < layerMasks.size(); ++i) {
                if (!writeKraTransparencyMaskData(store, docName, layerMaskFiles.value(i), layerMasks[i], image)) {
                    qWarning() << "saveKra: failed to write transparency mask data for" << layerMasks[i]->name();
                }
            }
        } else {
            const QString layerFileName = QString("layer%1").arg(layerCounter++);
            xml.writeStartElement(QStringLiteral("layer"));
            xml.writeAttribute(QStringLiteral("name"), name);
            xml.writeAttribute(QStringLiteral("opacity"), QString::number(opacityVal));
            xml.writeAttribute(QStringLiteral("compositeop"), blend);
            xml.writeAttribute(QStringLiteral("visible"), visibleStr);
            xml.writeAttribute(QStringLiteral("locked"), lockedStr);
            xml.writeAttribute(QStringLiteral("inherit-alpha"), inheritAlphaStr);
            xml.writeAttribute(QStringLiteral("clipping"), clippingStr);
            xml.writeAttribute(QStringLiteral("filename"), layerFileName);
            xml.writeAttribute(QStringLiteral("colorspacename"), QStringLiteral("RGBA"));
            xml.writeAttribute(QStringLiteral("nodetype"), QStringLiteral("paintlayer"));
            xml.writeAttribute(QStringLiteral("uuid"), QUuid::createUuid().toString());
            xml.writeAttribute(QStringLiteral("colorlabel"), QStringLiteral("0"));
            xml.writeAttribute(QStringLiteral("collapsed"), QStringLiteral("0"));
            xml.writeAttribute(QStringLiteral("x"), QString::number(layer->x()));
            xml.writeAttribute(QStringLiteral("y"), QString::number(layer->y()));
            const QVector<KisNodeSP> layerMasks = attachedTransparencyMasks(node);
            QStringList layerMaskFiles;
            writeKraMaskElements(xml, layerMasks, maskCounter, layerMaskFiles);
            xml.writeEndElement();
            for (int i = 0; i < layerMasks.size(); ++i) {
                if (!writeKraTransparencyMaskData(store, docName, layerMaskFiles.value(i), layerMasks[i], image)) {
                    qWarning() << "saveKra: failed to write transparency mask data for" << layerMasks[i]->name();
                }
            }
        }
    }
}

bool ReverieCore::saveKra(const QString &path)
{
    KisImageSP image = m_document ? m_document : KisImageSP();
    if (!image) {
        return false;
    }

    QScopedPointer<KoStore> store(KoStore::createStore(path, KoStore::Write, "application/x-krita", KoStore::Zip));
    if (!store || store->bad()) {
        return false;
    }

    // 1. mimetype: KoQuaZipStore::init automatically writes uncompressed "application/x-krita"
    // as the first entry in createStore. Do not write manually to avoid duplicate entries.

    const QString docName = image->objectName().isEmpty() ? QStringLiteral("Artwork") : image->objectName();

    // 2. maindoc.xml - standard Krita XML specification with layer hierarchies, inherit-alpha & blend modes
    QByteArray maindocBytes;
    {
        QXmlStreamWriter xml(&maindocBytes);
        xml.setAutoFormatting(true);
        xml.writeStartDocument(QStringLiteral("1.0"), true);
        xml.writeDTD(QStringLiteral("<!DOCTYPE DOC PUBLIC '-//KDE//DTD krita 2.0//EN' 'http://www.calligra.org/DTD/krita-2.0.dtd'>"));
        xml.writeStartElement(QStringLiteral("DOC"));
        xml.writeAttribute(QStringLiteral("xmlns"), QStringLiteral("http://www.calligra.org/DTD/krita"));
        xml.writeAttribute(QStringLiteral("syntaxVersion"), QStringLiteral("2.0"));
        xml.writeAttribute(QStringLiteral("kritaVersion"), QStringLiteral("5.0.0"));
        xml.writeAttribute(QStringLiteral("editor"), QStringLiteral("Krita"));

        xml.writeStartElement(QStringLiteral("IMAGE"));
        xml.writeAttribute(QStringLiteral("name"), docName);
        xml.writeAttribute(QStringLiteral("width"), QString::number(image->width()));
        xml.writeAttribute(QStringLiteral("height"), QString::number(image->height()));
        xml.writeAttribute(QStringLiteral("mime"), QStringLiteral("application/x-kra"));
        xml.writeAttribute(QStringLiteral("colorspacename"), image->colorSpace() ? image->colorSpace()->id() : QStringLiteral("RGBA"));
        // IMAGE 级写 `profile` 属性，值 = 逐层内嵌 ICC 的名字（"sRGB built-in"）。
        //
        // 桌面 Krita 载入 .kra 时按**名字**查色彩空间:
        //     cs = KoColorSpaceRegistry::colorSpace(model, depth, profileName)
        // 不写 profile 属性时它走默认 profile —— RGBA/U8 的默认是
        // "sRGB-elle-V2-srgbtrc.icc" (RgbU8ColorSpace.h:105)，而我们逐层内嵌的
        // ICC 是 lcms 内置 sRGB (desc = "sRGB built-in")，两者名字对不上 →
        // Krita 弹 "图层的色彩空间与图像的色彩空间不统一…操作可能较慢"。
        //
        // "sRGB built-in" 在桌面 Krita 启动时就有注册
        // (LcmsEnginePlugin.cpp:166 直接 cmsCreate_sRGBProfile() 后 addProfile，
        // :328 还把旧名 "sRGB built-in - (lcms internal)" 别名到它)，所以按名
        // 解析能命中；loadProfile 从图层 ICC 字节造 profile 时也按名字查重
        // (KoColorSpaceRegistry.cpp:1017) 返回同一个已注册实例 → 图像与图层
        // 落在**同一个缓存色彩空间**上，警告消失、无转换开销。
        //
        // 就算某桌面版没注册这个名字也不会崩：profileForCsIdWithFallbackImpl
        // (KoColorSpaceRegistry.cpp:414) 查不到时回落到工厂默认 profile，
        // 退化成旧行为（弹提示）而已。
        xml.writeAttribute(QStringLiteral("profile"),
                           QString::fromLatin1(reverieDefaultSrgbIccName()));
        xml.writeAttribute(QStringLiteral("description"), QString());
        const double xResDpi = image->xRes() > 0 ? image->xRes() * 72.0 : 72.0;
        const double yResDpi = image->yRes() > 0 ? image->yRes() * 72.0 : 72.0;
        xml.writeAttribute(QStringLiteral("x-res"), QString::number(xResDpi));
        xml.writeAttribute(QStringLiteral("y-res"), QString::number(yResDpi));

        xml.writeStartElement(QStringLiteral("layers"));
        int layerCounter = 0;
        int maskCounter = 0;
        writeKraNodesXml(xml, image->rootLayer(), docName, store.data(), layerCounter, maskCounter, image);
        xml.writeEndElement(); // layers

        xml.writeEndElement(); // IMAGE
        xml.writeEndElement(); // DOC
        xml.writeEndDocument();
    }

    if (store->open("maindoc.xml")) {
        store->write(maindocBytes);
        store->close();
    }

    // 2.1 documentinfo.xml - Calligra / Krita Dublin Core metadata (required by Krita)
    {
        const QString docTitle = image->objectName().isEmpty() ? QStringLiteral("Artwork") : image->objectName();
        const QString nowIso = QDateTime::currentDateTime().toString(Qt::ISODate);
        const bool hasAuthor = m_authorProfile.enabled && !m_authorProfile.isEmpty();
        const QString creator = hasAuthor
            ? (m_authorProfile.nickname.isEmpty() ? m_authorProfile.name : m_authorProfile.nickname)
            : QStringLiteral("ReveriePaint");
        const QString authorName = hasAuthor ? m_authorProfile.name : QStringLiteral("ReveriePaint");
        const QString copyright = hasAuthor ? m_authorProfile.copyright : QString();
        const QString org = hasAuthor ? m_authorProfile.organization : QString();
        const QString email = hasAuthor ? m_authorProfile.email : QString();
        const QString web = hasAuthor ? m_authorProfile.website : QString();

        auto escapeXml = [](QString s) -> QString {
            return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;");
        };

        const QString docInfo = QStringLiteral(
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
            "<!DOCTYPE document-info PUBLIC \"-//KDE//DTD document-info 1.0//EN\" \"http://www.calligra.org/DTD/document-info-1.0.dtd\">\n"
            "<document-info xmlns=\"http://www.calligra.org/DTD/document-info\">\n"
            " <about>\n"
            "  <title>%1</title>\n"
            "  <description></description>\n"
            "  <subject></subject>\n"
            "  <abstract></abstract>\n"
            "  <keyword></keyword>\n"
            "  <initial-creator>%2</initial-creator>\n"
            "  <editing-cycles>1</editing-cycles>\n"
            "  <editing-time>0</editing-time>\n"
            "  <date>%3</date>\n"
            "  <creation-date>%4</creation-date>\n"
            "  <license>%5</license>\n"
            " </about>\n"
            " <author>\n"
            "  <full-name>%6</full-name>\n"
            "  <creator>%7</creator>\n"
            "  <position></position>\n"
            "  <company>%8</company>\n"
            "  <email>%9</email>\n"
            "  <telephone></telephone>\n"
            "  <contact>%10</contact>\n"
            " </author>\n"
            "</document-info>\n"
        ).arg(escapeXml(docTitle))
         .arg(escapeXml(creator))
         .arg(nowIso)
         .arg(nowIso)
         .arg(escapeXml(copyright))
         .arg(escapeXml(authorName))
         .arg(escapeXml(creator))
         .arg(escapeXml(org))
         .arg(escapeXml(email))
         .arg(escapeXml(web));

        if (store->open("documentinfo.xml")) {
            store->write(docInfo.toUtf8());
            store->close();
        }
    }

    // 3. Merged Preview & mergedimage.png
    const QImage comp = renderMergedQImage();
    if (!comp.isNull()) {
        if (store->open("preview.png")) {
            QByteArray thumbBytes;
            QBuffer tbuf(&thumbBytes);
            tbuf.open(QIODevice::WriteOnly);
            const QImage thumb = comp.scaled(400, 400, Qt::KeepAspectRatio, Qt::SmoothTransformation);
            thumb.save(&tbuf, "PNG");
            store->write(thumbBytes);
            store->close();
        }
        if (store->open("mergedimage.png")) {
            QByteArray compBytes;
            QBuffer cbuf(&compBytes);
            cbuf.open(QIODevice::WriteOnly);
            comp.save(&cbuf, "PNG");
            store->write(compBytes);
            store->close();
        }
    }

    store->finalize();
    store.reset();
    QFile f(path);
    return f.exists() && f.size() > 0;
}

bool ReverieCore::loadPng(const QString &path)
{
    QImage img(path);
    if (img.isNull()) {
        return false;
    }
    if (!newDocument(img.width(), img.height())) {
        return false;
    }
    KisImageSP image = m_document;
    if (!image || m_layers.size() < 2) {
        return false;
    }
    const LayerEntry &dest = m_layers[m_layers.size() - 1];
    KisPaintDeviceSP dev = dest.isGroup ? KisPaintDeviceSP()
                                        : layerPaintDeviceFor(dest);
    if (!dev) {
        return false;
    }
    const QImage conv = img.convertToFormat(QImage::Format_ARGB32_Premultiplied);
    const int iw = conv.width();
    const int ih = conv.height();
    QVector<quint8> bytes(size_t(iw) * ih * 4);
    memcpy(bytes.data(), conv.constBits(), size_t(iw) * ih * 4);
    dev->writeBytes(reinterpret_cast<const quint8 *>(bytes.constData()), 0, 0, iw, ih);
    dev->setDirty();
    if (m_undoStore) {
        m_undoStore->clear();
    }
    m_redoCount = 0;
    recompositeProjection();
    markDirty();
    return true;
}

bool ReverieCore::renderLayerThumb(int index, int w, int h, void *dstPixels, int dstStride)
{
    if (!m_document || index < 0 || index >= m_layers.size() || !dstPixels || w <= 0 || h <= 0 || dstStride < w * 4) {
        return false;
    }
    reverie::PerfTimer perf("layerThumb");
    if (m_layers[index].nodeType == NodeTypeAdjustment) {
        return false;
    }
    KisPaintDeviceSP dev = layerPaintDeviceFor(m_layers[index]);
    if (!dev) {
        return false;
    }
    const QRect ext = dev->extent();

    // Thumbnail cache: while the layer's content generation and extent
    // are unchanged (and the requested size matches), re-blit the
    // tiny cached thumb instead of regenerating it.
    ThumbCache &cache = m_thumbCache[m_layers[index].node];
    if (cache.imgGen == cache.gen && cache.bounds == ext && cache.img.size() == QSize(w, h)) {
        perf.note("idx", index);
        perf.note("hit", 1);
        const int copyH = qMin(h, cache.img.height());
        for (int y = 0; y < copyH; ++y) {
            memcpy(static_cast<char *>(dstPixels) + size_t(y) * dstStride,
                   cache.img.constScanLine(y), size_t(w) * 4);
        }
        return true;
    }

    QImage out(w, h, QImage::Format_RGBA8888_Premultiplied);
    out.fill(Qt::transparent);
    perf.note("idx", index);
    perf.note("hit", 0);

    const LayerEntry &entry = m_layers[index];
    const bool isMask = entry.nodeType >= NodeTypeTransparencyMask && entry.nodeType <= NodeTypeSelectionMask;

    if (isMask && dev->pixelSize() == 1) {
        // 原生 alpha8 蒙版缩略图: 固定按整幅画布比例缩放并直接读单通道转不透明灰度
        // (白=透光 黑=遮挡), 与 Procreate 一致。不使用 createThumbnail (Indexed8
        // 转换后 qAlpha 恒 255 且 extent() 会放大单笔局部区域)。
        const int docW = qMax(1, m_document->width());
        const int docH = qMax(1, m_document->height());
        const QRect docRect(0, 0, docW, docH);
        QSize thumbSize = docRect.size().scaled(w, h, Qt::KeepAspectRatio);
        const int tw = qMax(1, thumbSize.width());
        const int th = qMax(1, thumbSize.height());
        const int ox = (w - tw) / 2;
        const int oy = (h - th) / 2;
        if (ext.isEmpty()) {
            const quint8 defV = *dev->defaultPixel().data();
            QPainter p(&out);
            p.fillRect(ox, oy, tw, th, QColor(defV, defV, defV, 255));
            p.end();
        } else {
            bool drew = false;
            try {
                KisPaintDeviceSP mt = dev->createThumbnailDevice(tw, th, docRect, QRect());
                if (mt) {
                    QByteArray a8(size_t(tw) * th, 0);
                    mt->readBytes(reinterpret_cast<quint8 *>(a8.data()), 0, 0, tw, th);
                    QImage gray(tw, th, QImage::Format_RGBA8888_Premultiplied);
                    const quint8 *src = reinterpret_cast<const quint8 *>(a8.constData());
                    for (int y = 0; y < th; ++y) {
                        QRgb *d = reinterpret_cast<QRgb *>(gray.scanLine(y));
                        const quint8 *row = src + size_t(y) * tw;
                        for (int x = 0; x < tw; ++x) {
                            const int v = row[x];
                            d[x] = qRgba(v, v, v, 255);
                        }
                    }
                    QPainter p(&out);
                    p.drawImage(ox, oy, gray);
                    p.end();
                    drew = true;
                }
            } catch (...) {
            }
            if (!drew) {
                const quint8 defV = *dev->defaultPixel().data();
                QPainter p(&out);
                p.fillRect(ox, oy, tw, th, QColor(defV, defV, defV, 255));
                p.end();
            }
        }
    } else if (!ext.isEmpty()) {
        try {
            QImage thumb = dev->createThumbnail(w, h, Qt::KeepAspectRatio, KisThumbnailBoundsMode::Coarse);
            if (!thumb.isNull()) {
                // 宿主颜料层带可见透明度蒙版子节点时, 缩略图按蒙版调制 alpha
                // (Procreate 式: 宿主缩略图反映蒙版合成结果)。组宿主走 projection
                // 已含蒙版, 无需此处再调制。
                if (index + 1 < m_layers.size() &&
                    m_layers[index + 1].nodeType == NodeTypeTransparencyMask &&
                    m_layers[index + 1].visible && m_layers[index + 1].node &&
                    m_layers[index + 1].depth == entry.depth + 1) {
                    KisPaintDeviceSP maskDev = layerPaintDeviceFor(m_layers[index + 1]);
                    const int tw = thumb.width();
                    const int th = thumb.height();
                    if (maskDev && tw > 0 && th > 0) {
                        KisPaintDeviceSP mt = maskDev->createThumbnailDevice(tw, th, ext, QRect());
                        if (mt) {
                            const int mPx = maskDev->pixelSize();
                            QByteArray mb(size_t(tw) * th * mPx, 0);
                            mt->readBytes(reinterpret_cast<quint8 *>(mb.data()), 0, 0, tw, th);
                            const quint8 *m = reinterpret_cast<const quint8 *>(mb.constData());
                            if (thumb.format() != QImage::Format_ARGB32_Premultiplied) {
                                thumb = thumb.convertToFormat(QImage::Format_ARGB32_Premultiplied);
                            }
                            for (int y = 0; y < th; ++y) {
                                QRgb *line = reinterpret_cast<QRgb *>(thumb.scanLine(y));
                                for (int x = 0; x < tw; ++x) {
                                    int f;
                                    if (mPx == 1) {
                                        f = m[y * tw + x];
                                    } else {
                                        const quint8 *mp = m + (size_t(y) * tw + x) * 4;
                                        const int gray = (mp[0] * 11 + mp[1] * 59 + mp[2] * 30 + 50) / 100;
                                        f = (gray * mp[3] + 127) / 255;
                                    }
                                    if (f == 255) continue;
                                    const QRgb px = line[x];
                                    line[x] = qRgba(qRed(px) * f / 255, qGreen(px) * f / 255,
                                                    qBlue(px) * f / 255, qAlpha(px) * f / 255);
                                }
                            }
                        }
                    }
                }
                QPainter p(&out);
                p.drawImage(QPointF((w - thumb.width()) / 2.0, (h - thumb.height()) / 2.0), thumb);
                p.end();
            }
        } catch (...) {
            // Fallback to transparent thumbnail if creation throws
        }
    }
    cache.img = out;
    cache.imgGen = cache.gen;
    cache.bounds = ext;

    const int copyH = qMin(h, out.height());
    for (int y = 0; y < copyH; ++y) {
        memcpy(static_cast<char *>(dstPixels) + size_t(y) * dstStride,
               out.constScanLine(y), size_t(w) * 4);
    }
    return true;
}

bool ReverieCore::renderLayerCanvas(int index, int w, int h, void *dstPixels, int dstStride)
{
    if (!m_document || index < 0 || index >= m_layers.size() || !dstPixels || w <= 0 || h <= 0 || dstStride < w * 4) {
        return false;
    }
    memset(dstPixels, 0, size_t(dstStride) * h);
    if (m_layers[index].nodeType == NodeTypeAdjustment) {
        return false;
    }
    KisPaintDeviceSP dev = layerPaintDeviceFor(m_layers[index]);
    if (!dev) {
        return false;
    }
    const QRect ext = dev->exactBounds().intersected(QRect(0, 0, m_docWidth, m_docHeight));
    if (ext.isEmpty()) {
        return true;
    }

    try {
        const QImage img = reverieDeviceToQImage(dev, 0, 0, m_docWidth, m_docHeight);
        if (img.isNull()) {
            return false;
        }

        const QImage scaled = (img.width() == w && img.height() == h)
            ? img.convertToFormat(QImage::Format_RGBA8888_Premultiplied)
            : img.scaled(w, h, Qt::IgnoreAspectRatio, Qt::SmoothTransformation)
                  .convertToFormat(QImage::Format_RGBA8888_Premultiplied);

        const int copyH = qMin(h, scaled.height());
        const int copyW = qMin(w, scaled.width());
        for (int y = 0; y < copyH; ++y) {
            memcpy(static_cast<char *>(dstPixels) + size_t(y) * dstStride,
                   scaled.constScanLine(y), size_t(copyW) * 4);
        }
        return true;
    } catch (...) {
        return false;
    }
}

int ReverieCore::docWidth() const
{
    return m_docWidth;
}

int ReverieCore::docHeight() const
{
    return m_docHeight;
}

// 缩略图快路径: 逐行**连续**读 + 最近邻抽样 + 直接写 RGBA 显示格式。
//
// 为什么: Krita 的 createThumbnailUncached 走 createThumbnailDeviceInternal —— 按**输出**
// 像素做随机 tile 访问 (每像素一次 moveTo), 之后还要建一张小设备再做一次 color management。
// 真机实测 (OPD2413/Android16) 端到端:
//   | 文档        | 抓帧尺寸   | 输出    | 实测      |
//   | 6400x10240 | 675x1080  | 0.73MP | 90~95 ms  |
//   | 2048x2048  | 1080x1080 | 1.17MP | 110~117ms |
// 成本只看输出像素, 与画布大小无关; 而它跑在渲染线程上, 延时摄影默认"每笔抬笔抓一帧 +
// 200ms 节流" ⇒ 每画一笔画布冻 ~0.1 秒。逐段实测把 90ms 拆成三份:
//   随机 tile 抽样 ~35ms + 小设备构造/写回 ~3ms + convertToQImage 的转换 ~50ms。
//
// 这里做两件事:
//  1. 每条输出行只 readBytes 一条源行 (tile 内连续, 一次顺序 memcpy), 按列索引抽样;
//  2. 用画布同一条 PixelAlpha::toDisplay (NEON) 把设备像素 (BGRA, 直通 alpha) 直接转成
//     **RGBA 预乘** —— Android Bitmap 要的就是这个格式 (画布上屏也是这么转的), 于是完全
//     不需要 QImage 与颜色管理转换 (后者实测 50ms, 是本条路径的大头)。
// 只对 8bit 且 profile 与目标 sRGB 一致 (最常见情况) 走快路径; 其余 (16bit / 自定义 ICC)
// 回退 Krita 原路径, 保持原来那套颜色管理语义。
bool ReverieCore::sampleThumbnailToRgba(const KisPaintDeviceSP &dev, int w, int h,
                                        const QRect &rect, quint8 *dstPixels, int dstStride)
{
    if (!dev || !dstPixels || w <= 0 || h <= 0 || dstStride < w * 4) {
        return false;
    }
    const KoColorSpace *dstCs = KoColorSpaceRegistry::instance()->rgb8();
    const KoColorSpace *srcCs = dev->colorSpace();
    if (!srcCs || !dstCs || srcCs->pixelSize() != 4 || dstCs->pixelSize() != 4) {
        return false;
    }
    // 只处理"8bit + 与目标同一 profile"的情况; 自定义 ICC / 16bit 交给 Krita 原路径
    if (srcCs->profile() && dstCs->profile() &&
        srcCs->profile()->name() != dstCs->profile()->name()) {
        return false;
    }

    const QRect srcRect = rect.isValid() ? rect : dev->exactBounds();
    const int srcW = srcRect.width();
    const int srcH = srcRect.height();
    if (srcW <= 0 || srcH <= 0) {
        return false;
    }
    // 与 Krita 的 thumbnail 语义一致: 不放大
    const int outW = qMin(w, srcW);
    const int outH = qMin(h, srcH);
    if (outW <= 0 || outH <= 0) {
        return false;
    }

    QVector<quint8> rowBuf;
    try {
        rowBuf.resize(srcW * 4);
    } catch (...) {
        return false;
    }

    // 1:1 尺寸直通快路径: 无需抽样与逐像素拷贝, 逐行顺序 readBytes + NEON 直转显示格式
    if (outW == srcW && outH == srcH) {
        try {
            for (int y = 0; y < outH; ++y) {
                dev->readBytes(rowBuf.data(), srcRect.x(), srcRect.y() + y, srcW, 1);
                PixelAlpha::toDisplay(rowBuf.constData(),
                                      dstPixels + size_t(y) * size_t(dstStride),
                                      size_t(outW));
            }
            return true;
        } catch (...) {
            return false;
        }
    }

    QVector<quint8> outRow;
    QVector<int> colIndex;
    try {
        outRow.resize(outW * 4);
        colIndex.resize(outW);
    } catch (...) {
        return false;
    }
    for (int x = 0; x < outW; ++x) {
        colIndex[x] = qBound(0, int(qint64(x) * srcW / outW), srcW - 1);
    }

    try {
        for (int y = 0; y < outH; ++y) {
            const int sy = srcRect.y() + qBound(0, int(qint64(y) * srcH / outH), srcH - 1);
            dev->readBytes(rowBuf.data(), srcRect.x(), sy, srcW, 1);
            const quint8 *srcRow = rowBuf.constData();
            quint8 *dst = outRow.data();
            for (int x = 0; x < outW; ++x, dst += 4) {
                memcpy(dst, srcRow + size_t(colIndex[x]) * 4, 4);
            }
            // 设备 BGRA (直通 alpha) -> 显示 RGBA 预乘 (与画布 1:1 路径同一个函数)
            PixelAlpha::toDisplay(outRow.constData(), dstPixels + size_t(y) * size_t(dstStride), size_t(outW));
        }
        return true;
    } catch (...) {
        return false;
    }
}

bool ReverieCore::renderDocumentThumb(int w, int h, void *dstPixels, int dstStride)
{
    KisImageSP image = m_document ? m_document : KisImageSP();
    if (!image || !dstPixels || w <= 0 || h <= 0 || dstStride < w * 4) {
        return false;
    }
    reverie::PerfTimer perf("renderDocumentThumb");
    const QRect docRect(0, 0, image->width(), image->height());
    KisPaintDeviceSP dev = mergedProjectionDevice(docRect);
    if (!dev) {
        return false;
    }
    // 8bit 同 profile 一律优先走 NEON 快路径 (降采样与 1:1 直通);
    // 仅快路径不适用 (16bit / 自定义 ICC) 时回退 Krita 原路径, 保持原来的颜色管理语义。
    const bool wroteFast = sampleThumbnailToRgba(dev, w, h, docRect,
                                                 static_cast<quint8 *>(dstPixels), dstStride);
    perf.phase("thumb");
    if (wroteFast) {
        return true;
    }
    QImage thumb;
    try {
        thumb = dev->createThumbnailUncached(w, h, docRect);
    } catch (...) {
        return false;
    }
    if (thumb.isNull()) {
        return false;
    }
    QImage rgbImg = (thumb.format() == QImage::Format_RGBA8888_Premultiplied)
        ? thumb
        : thumb.convertToFormat(QImage::Format_RGBA8888_Premultiplied);
    const int copyH = qMin(h, rgbImg.height());
    const int copyW = qMin(w, rgbImg.width());
    for (int y = 0; y < copyH; ++y) {
        memcpy(static_cast<char *>(dstPixels) + size_t(y) * dstStride,
               rgbImg.constScanLine(y), size_t(copyW) * 4);
    }
    return true;
}

