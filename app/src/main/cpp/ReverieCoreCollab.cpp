/*
 * ReverieCoreCollab - P2P 茶绘协同引擎 (EasyTier + Framed Socket + 多路 StrokeSession + 独立图层撤销)
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

#include "ReverieCoreInternal.h"
#include "ScopedImageBarrierLock.h"
#include "ReverieCoreCollab.h"
#include "ReverieCoreCollabLayers.h"
#include "CollabUndoWatermarks.h"
#include "CollabSnapshot.h"
#include "ReverieCoreLayerExtras.h"
#include "StrokePaintInfo.h"
#include "PaintOpTraits.h"

#include <utility>
#include <KisRegion.h>
#include <QRegion>
#include <arpa/inet.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <netdb.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <poll.h>
#include <sys/eventfd.h>
#include <sys/socket.h>
#include <unistd.h>

#include <QCryptographicHash>
#include <QDataStream>
#include <QDateTime>
#include <QDir>
#include <QFile>
#include <QIODevice>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QUuid>
#include <QtEndian>
#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstring>
#include <deque>
#include <memory>
#include <thread>
#include <vector>

namespace {

QString extractHostFromUri(const QString &uri)
{
    QString s = uri.trimmed();
    const int schemeIdx = s.indexOf(QStringLiteral("://"));
    if (schemeIdx >= 0) {
        s = s.mid(schemeIdx + 3);
    }
    const int slashIdx = s.indexOf(QLatin1Char('/'));
    if (slashIdx >= 0) {
        s = s.left(slashIdx);
    }
    if (s.startsWith(QLatin1Char('['))) {
        const int closeBracket = s.indexOf(QLatin1Char(']'));
        if (closeBracket > 1) {
            return s.mid(1, closeBracket - 1).toLower();
        }
    }
    const int colonIdx = s.lastIndexOf(QLatin1Char(':'));
    if (colonIdx > 0) {
        return s.left(colonIdx).toLower();
    }
    return s.toLower();
}

void resolveRelayIpMap(
    const QStringList &relayPeers,
    QHash<QString, QString> &ipToHost,
    QSet<QString> &configuredHosts)
{
    ipToHost.clear();
    configuredHosts.clear();
    for (const QString &uri : relayPeers) {
        const QString host = extractHostFromUri(uri);
        if (host.isEmpty()) continue;
        configuredHosts.insert(host);
        ipToHost.insert(host, host);

        struct addrinfo hints {};
        hints.ai_family = AF_UNSPEC;
        hints.ai_socktype = SOCK_STREAM;
        struct addrinfo *res = nullptr;
        const QByteArray hostBytes = host.toUtf8();
        if (getaddrinfo(hostBytes.constData(), nullptr, &hints, &res) == 0 && res != nullptr) {
            char buf[INET6_ADDRSTRLEN] = {};
            for (struct addrinfo *p = res; p != nullptr; p = p->ai_next) {
                const void *addrPtr = nullptr;
                if (p->ai_family == AF_INET) {
                    addrPtr = &reinterpret_cast<const struct sockaddr_in *>(p->ai_addr)->sin_addr;
                } else if (p->ai_family == AF_INET6) {
                    addrPtr = &reinterpret_cast<const struct sockaddr_in6 *>(p->ai_addr)->sin6_addr;
                }
                if (addrPtr && inet_ntop(p->ai_family, addrPtr, buf, sizeof(buf))) {
                    ipToHost.insert(QString::fromLatin1(buf).toLower(), host);
                }
            }
            freeaddrinfo(res);
        }
    }
}

constexpr quint32 kCollabProtoVersion = 2; // signed tiles and sparse snapshots
constexpr int kReceiveWindow = 1024 * 1024;
constexpr int kQueuedEditLimit = 72 * 1024 * 1024; // allow one 64 MiB patch + framing
constexpr int kBrushChunkBytes = 16 * 1024;
constexpr int kCtrlLargeChunkBytes = 48 * 1024;
constexpr int kStarMaxPeers = 10;
constexpr int kUndoCap = 120;
constexpr qint64 kLocalUndoMaxBytes = 48 * 1024 * 1024;
constexpr int kHistoryCap = 512;
constexpr qint64 kHistoryMaxBytes = 128 * 1024 * 1024;
constexpr int kHostSeqHistoryLimit = 512;
constexpr int kHostSeqHistoryBytes = 16 * 1024 * 1024;

enum WireMsgType : quint8 {
    MsgCursor = 0x01,
    MsgStrokeDelta = 0x02,

    MsgHello = 0x10,
    MsgSeqWrap = 0x11,
    MsgSnapshotBegin = 0x12,
    MsgSnapshotChunk = 0x13,
    MsgStrokeBegin = 0x14,
    MsgStrokeCommit = 0x15,
    MsgStrokeCancel = 0x16,
    MsgBrushReq = 0x17,
    MsgBrushChunk = 0x18,
    MsgLayerOp = 0x19,
    MsgTilePatch = 0x1A,
    MsgTopologyRelay = 0x1B,
    MsgUndoReq = 0x1C,
    MsgUndoPatch = 0x1D,
    MsgLargeChunk = 0x1E,
};

struct InboundPacket {
    QString fromPeerId;
    QByteArray data;
    bool isLiveChannel = false;
    bool disconnected = false;
};

struct CursorEntry {
    QString peerId;
    QString name;
    float docX = 0.0f;
    float docY = 0.0f;
    float brushSize = 20.0f;
    quint32 colorArgb = 0xFF000000u;
    bool isDrawing = false;
    qint64 updatedAtMs = 0;
};

struct EtKeyValuePair {
    const char *key;
    const char *value;
};

class EasyTierApi {
public:
    using FnRunNetworkInstance = int (*)(const char *cfg_str);
    using FnRetainNetworkInstance = int (*)(const char *const *inst_names, size_t length);
    using FnDeleteNetworkInstance = int (*)(const char *const *inst_names, size_t length);
    using FnCollectNetworkInfos = int (*)(EtKeyValuePair *infos, size_t max_length);
    using FnCallJsonRpc = int (*)(const char *service_name, const char *method_name,
                                  const char *domain_name, const char *payload_json,
                                  const char **out_response_json);
    using FnGetErrorMsg = void (*)(const char **out);
    using FnFreeString = void (*)(const char *s);

    FnRunNetworkInstance runNetworkInstance = nullptr;
    FnRetainNetworkInstance retainNetworkInstance = nullptr;
    FnDeleteNetworkInstance deleteNetworkInstance = nullptr;
    FnCollectNetworkInfos collectNetworkInfos = nullptr;
    FnCallJsonRpc callJsonRpc = nullptr;
    FnGetErrorMsg getErrorMsg = nullptr;
    FnFreeString freeString = nullptr;

    static EasyTierApi &instance()
    {
        static EasyTierApi api;
        return api;
    }

    bool ensureLoaded(QString *errOut = nullptr)
    {
        std::lock_guard<std::mutex> lock(m_loadMutex);
        if (m_loaded) return true;
        if (!m_handle) {
            m_handle = dlopen("libeasytier_ffi.so", RTLD_NOW | RTLD_LOCAL);
            if (!m_handle) {
                const char *err = dlerror();
                m_loadError = QString::fromUtf8(err ? err : "dlopen libeasytier_ffi.so failed");
                if (errOut) *errOut = m_loadError;
                return false;
            }
        }
        runNetworkInstance = reinterpret_cast<FnRunNetworkInstance>(dlsym(m_handle, "run_network_instance"));
        retainNetworkInstance = reinterpret_cast<FnRetainNetworkInstance>(dlsym(m_handle, "retain_network_instance"));
        deleteNetworkInstance = reinterpret_cast<FnDeleteNetworkInstance>(dlsym(m_handle, "delete_network_instance"));
        collectNetworkInfos = reinterpret_cast<FnCollectNetworkInfos>(dlsym(m_handle, "collect_network_infos"));
        callJsonRpc = reinterpret_cast<FnCallJsonRpc>(dlsym(m_handle, "call_json_rpc"));
        getErrorMsg = reinterpret_cast<FnGetErrorMsg>(dlsym(m_handle, "get_error_msg"));
        freeString = reinterpret_cast<FnFreeString>(dlsym(m_handle, "free_string"));

        if (!runNetworkInstance || !retainNetworkInstance || !deleteNetworkInstance ||
            !collectNetworkInfos || !getErrorMsg || !freeString) {
            m_loadError = QStringLiteral("libeasytier_ffi.so missing required FFI symbols");
            if (errOut) *errOut = m_loadError;
            return false;
        }
        m_loaded = true;
        m_loadError.clear();
        return true;
    }

    QString lastErrorMessage() const
    {
        if (!getErrorMsg) return m_loadError;
        const char *msg = nullptr;
        getErrorMsg(&msg);
        if (!msg) return m_loadError;
        QString out = QString::fromUtf8(msg);
        if (freeString) freeString(msg);
        return out;
    }

private:
    EasyTierApi() = default;
    std::mutex m_loadMutex;
    void *m_handle = nullptr;
    bool m_loaded = false;
    QString m_loadError;
};

struct EasyTierTransportConfig {
    QString networkName;
    QString networkSecret;
    QString selfVirtualIp;
    QString hostVirtualIp;
    int hostMeshPort = 39500;
    QStringList relayPeers;
    QStringList stunServers;
    QStringList stunServersV6;
    bool enableKcpProxy = true;
    bool latencyFirst = true;
    bool forceRelay = false;
};

struct PeerLink {
    QString peerId;
    QString name;
    QString virtualIp;
    bool isHostPeer = false;
    bool ctrlOpen = false;
    bool liveOpen = false;
    bool snapshotSent = false;
    bool isRelayChild = false;
    QString relayViaPeerId;
    qint64 ctrlOpenedAtMs = 0;
    qint64 lastSnapshotReqAtMs = 0;
};

struct IncomingSnapshotAssembly {
    quint64 docSeq = 0;
    std::unique_ptr<collab_snapshot::Sink> sink;
    // Older hosts could prioritize edits over snapshot chunks.
    QVector<InboundPacket> deferred;
    qint64 deferredBytes = 0;
};

struct IncomingBrushAssembly {
    QString presetMd5;
    quint32 totalBytes = 0;
    quint32 totalChunks = 0;
    QVector<QByteArray> chunks;
    quint32 receivedChunks = 0;
};

struct IncomingLargeAssembly {
    quint32 totalChunks = 0;
    QVector<QByteArray> chunks;
    quint32 receivedChunks = 0;
};

struct SuppressEmitGuard {
    bool &flag;
    bool prev;
    explicit SuppressEmitGuard(bool &f) : flag(f), prev(f) { flag = true; }
    ~SuppressEmitGuard() { flag = prev; }
};

QByteArray packMsgHeader(quint8 type)
{
    QByteArray buf;
    buf.reserve(64);
    buf.append(char(type));
    return buf;
}

void writeUtf8(QDataStream &ds, const QString &s)
{
    ds << s.toUtf8();
}

QString readUtf8(QDataStream &ds)
{
    QByteArray b;
    ds >> b;
    return QString::fromUtf8(b);
}

QByteArray wrapWithSeq(quint64 seq, const QByteArray &inner)
{
    QByteArray out = packMsgHeader(MsgSeqWrap);
    QDataStream ds(&out, QIODevice::Append);
    ds.setByteOrder(QDataStream::LittleEndian);
    ds << seq << inner;
    return out;
}

constexpr int kMaxWireFrameBytes = 16 * 1024 * 1024;
constexpr const char *kEasyTierInstanceName = "reverie_collab";

QString tomlEscape(const QString &raw)
{
    QString out;
    out.reserve(raw.size() + 4);
    for (QChar ch : raw) {
        if (ch == QLatin1Char('\\')) out += QLatin1String("\\\\");
        else if (ch == QLatin1Char('"')) out += QLatin1String("\\\"");
        else if (ch == QLatin1Char('\n')) out += QLatin1String("\\n");
        else if (ch == QLatin1Char('\r')) out += QLatin1String("\\r");
        else if (ch == QLatin1Char('\t')) out += QLatin1String("\\t");
        else out += ch;
    }
    return out;
}

QString sanitizeStunHost(const QString &raw)
{
    QString s = raw.trimmed();
    if (s.startsWith(QLatin1String("stun:"), Qt::CaseInsensitive)) {
        s = s.mid(5);
    }
    while (s.startsWith(QLatin1Char('/'))) {
        s = s.mid(1);
    }
    if (s.endsWith(QLatin1String(":3478")) && !s.startsWith(QLatin1Char('['))) {
        s.chop(5);
    }
    return s;
}

EasyTierTransportConfig parseEasyTierConfig(const QString &jsonStr,
                                            const QString &roomCode,
                                            const QString &selfPeerId,
                                            const QString &hostPeerId)
{
    EasyTierTransportConfig cfg;
    const QJsonDocument doc = QJsonDocument::fromJson(jsonStr.toUtf8());
    if (doc.isObject()) {
        const QJsonObject obj = doc.object();
        cfg.networkName = obj.value(QStringLiteral("networkName")).toString();
        cfg.networkSecret = obj.value(QStringLiteral("networkSecret")).toString();
        cfg.selfVirtualIp = obj.value(QStringLiteral("selfVirtualIp")).toString();
        cfg.hostVirtualIp = obj.value(QStringLiteral("hostVirtualIp")).toString();
        const int fallbackPort = obj.value(QStringLiteral("meshPort")).toInt(39500);
        cfg.hostMeshPort = obj.value(QStringLiteral("hostMeshPort")).toInt(fallbackPort);
        cfg.forceRelay = obj.value(QStringLiteral("forceRelay")).toBool(false);
        cfg.enableKcpProxy = cfg.forceRelay ? false : obj.value(QStringLiteral("enableKcpProxy")).toBool(true);
        cfg.latencyFirst = cfg.forceRelay ? false : obj.value(QStringLiteral("latencyFirst")).toBool(true);

        const QJsonArray relays = obj.value(QStringLiteral("relayPeers")).toArray();
        for (const QJsonValue &v : relays) {
            const QString u = v.toString().trimmed();
            if (u.isEmpty()) continue;
            if (cfg.forceRelay && u.startsWith(QLatin1String("udp://"), Qt::CaseInsensitive)) continue;
            if (!cfg.relayPeers.contains(u)) cfg.relayPeers.append(u);
        }
        const QJsonArray stuns = obj.value(QStringLiteral("stunServers")).toArray();
        for (const QJsonValue &v : stuns) {
            const QString u = sanitizeStunHost(v.toString());
            if (!u.isEmpty() && !cfg.stunServers.contains(u)) cfg.stunServers.append(u);
        }
        const QJsonArray stunsV6 = obj.value(QStringLiteral("stunServersV6")).toArray();
        for (const QJsonValue &v : stunsV6) {
            const QString u = v.toString().trimmed();
            if (!u.isEmpty() && !cfg.stunServersV6.contains(u)) cfg.stunServersV6.append(u);
        }
    }

    auto deriveIp = [](const QString &room, const QString &peer) -> QString {
        auto fnv = [](const QString &s) -> quint32 {
            quint32 h = 2166136261u;
            const QByteArray b = s.toUtf8();
            for (char ch : b) {
                h ^= quint8(ch);
                h *= 16777619u;
            }
            return h;
        };
        const quint32 sb = 10u + (fnv(room) % 240u);
        const quint32 hb = 10u + (fnv(peer) % 240u);
        return QStringLiteral("10.144.%1.%2").arg(sb).arg(hb);
    };

    if (cfg.networkName.isEmpty()) {
        cfg.networkName = QStringLiteral("rvp-") + roomCode;
    }
    if (cfg.networkSecret.isEmpty()) {
        const QByteArray digest = QCryptographicHash::hash(
            (QStringLiteral("reverie-mesh-v1:") + roomCode).toUtf8(),
            QCryptographicHash::Sha256);
        cfg.networkSecret = QString::fromLatin1(digest.toHex().left(24));
    }
    if (cfg.selfVirtualIp.isEmpty() && !selfPeerId.isEmpty()) {
        cfg.selfVirtualIp = deriveIp(roomCode, selfPeerId);
    }
    if (cfg.hostVirtualIp.isEmpty() && !hostPeerId.isEmpty()) {
        cfg.hostVirtualIp = deriveIp(roomCode, hostPeerId);
    }
    if (cfg.hostMeshPort <= 1024 || cfg.hostMeshPort > 65535) {
        quint32 h = 2166136261u;
        const QByteArray b = roomCode.toUtf8();
        for (char ch : b) {
            h ^= quint8(ch);
            h *= 16777619u;
        }
        cfg.hostMeshPort = 39000 + int(h % 10000u);
    }
    if (cfg.stunServers.isEmpty()) {
        cfg.stunServers = {
            QStringLiteral("stun.hitv.com"),
            QStringLiteral("stun.miwifi.com"),
            QStringLiteral("stun.chat.bilibili.com"),
            QStringLiteral("txt:stun.easytier.cn"),
        };
    }
    if (cfg.stunServersV6.isEmpty()) {
        cfg.stunServersV6 = {QStringLiteral("txt:stun-v6.easytier.cn")};
    }
    return cfg;
}

bool setSocketNonBlocking(int fd)
{
    const int flags = fcntl(fd, F_GETFL, 0);
    if (flags < 0) return false;
    return fcntl(fd, F_SETFL, flags | O_NONBLOCK) == 0;
}

void configureCollabTcpSocket(int fd)
{
    int one = 1;
    setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, &one, sizeof(one));
    setsockopt(fd, SOL_SOCKET, SO_KEEPALIVE, &one, sizeof(one));
    int idle = 5;
    int intvl = 2;
    int cnt = 3;
    setsockopt(fd, IPPROTO_TCP, TCP_KEEPIDLE, &idle, sizeof(idle));
    setsockopt(fd, IPPROTO_TCP, TCP_KEEPINTVL, &intvl, sizeof(intvl));
    setsockopt(fd, IPPROTO_TCP, TCP_KEEPCNT, &cnt, sizeof(cnt));
}

int allocateFreeLoopbackPort()
{
    const int fd = socket(AF_INET, SOCK_STREAM, 0);
    if (fd < 0) return 0;
    int one = 1;
    setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, &one, sizeof(one));
    sockaddr_in addr{};
    addr.sin_family = AF_INET;
    addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    addr.sin_port = 0;
    int port = 0;
    if (bind(fd, reinterpret_cast<const sockaddr *>(&addr), sizeof(addr)) == 0) {
        sockaddr_in bound{};
        socklen_t len = sizeof(bound);
        if (getsockname(fd, reinterpret_cast<sockaddr *>(&bound), &len) == 0) {
            port = ntohs(bound.sin_port);
        }
    }
    close(fd);
    return port;
}

bool extractHelloPeerId(const QByteArray &raw, QString *peerIdOut)
{
    if (raw.size() < 5 || quint8(raw.at(0)) != MsgHello) return false;
    QDataStream ds(raw);
    ds.setByteOrder(QDataStream::LittleEndian);
    quint8 msgType = 0;
    ds >> msgType;
    if (msgType != MsgHello) return false;
    quint32 len = 0;
    ds >> len;
    if (ds.status() != QDataStream::Ok || len == 0 || len > 128) return false;
    if (ds.device()->bytesAvailable() < qint64(len)) return false;
    QByteArray utf8(int(len), Qt::Uninitialized);
    if (ds.readRawData(utf8.data(), int(len)) != int(len)) return false;
    const QString id = QString::fromUtf8(utf8);
    if (id.isEmpty()) return false;
    if (peerIdOut) *peerIdOut = id;
    return true;
}

/** 计算两个同格式绘图层之间真实发生变化的最小包围盒 (64 行带宽 memcmp 快速跳过未变行) */
QRect computeDeviceDiffRect(const KisPaintDeviceSP &beforeDev,
                            const KisPaintDeviceSP &afterDev,
                            const QRect &searchRect)
{
    if (!beforeDev || !afterDev || searchRect.isEmpty()) return QRect();
    const int ps = int(afterDev->pixelSize());
    if (ps <= 0 || int(beforeDev->pixelSize()) != ps) return searchRect;

    const int x0 = searchRect.x();
    const int y0 = searchRect.y();
    const int w = searchRect.width();
    const int h = searchRect.height();
    const int rowBytes = w * ps;
    if (rowBytes <= 0) return QRect();

    constexpr int kBandRows = 64;
    QByteArray bBuf(rowBytes * kBandRows, Qt::Uninitialized);
    QByteArray aBuf(rowBytes * kBandRows, Qt::Uninitialized);

    int minX = w;
    int maxX = -1;
    int minY = h;
    int maxY = -1;

    for (int ry = 0; ry < h; ry += kBandRows) {
        const int rows = qMin(kBandRows, h - ry);
        beforeDev->readBytes(reinterpret_cast<quint8 *>(bBuf.data()), x0, y0 + ry, w, rows);
        afterDev->readBytes(reinterpret_cast<quint8 *>(aBuf.data()), x0, y0 + ry, w, rows);
        const quint8 *bp = reinterpret_cast<const quint8 *>(bBuf.constData());
        const quint8 *ap = reinterpret_cast<const quint8 *>(aBuf.constData());
        for (int r = 0; r < rows; ++r) {
            const quint8 *br = bp + qint64(r) * rowBytes;
            const quint8 *ar = ap + qint64(r) * rowBytes;
            if (std::memcmp(br, ar, size_t(rowBytes)) == 0) continue;
            const int cy = ry + r;
            if (cy < minY) minY = cy;
            if (cy > maxY) maxY = cy;

            for (int col = 0; col < minX; ++col) {
                if (std::memcmp(br + col * ps, ar + col * ps, size_t(ps)) != 0) {
                    minX = col;
                    break;
                }
            }
            for (int col = w - 1; col > maxX; --col) {
                if (std::memcmp(br + col * ps, ar + col * ps, size_t(ps)) != 0) {
                    maxX = col;
                    break;
                }
            }
        }
    }
    if (maxX < minX || maxY < minY) return QRect();
    return QRect(x0 + minX, y0 + minY, maxX - minX + 1, maxY - minY + 1);
}

QByteArray buildChangedMaskCompressed(const QByteArray &rawBefore,
                                      const QByteArray &rawAfter,
                                      int pixelCount,
                                      int ps)
{
    if (pixelCount <= 0 || ps <= 0 ||
        rawBefore.size() < pixelCount * ps || rawAfter.size() < pixelCount * ps) {
        return QByteArray();
    }
    QByteArray mask(pixelCount, 0);
    const quint8 *b = reinterpret_cast<const quint8 *>(rawBefore.constData());
    const quint8 *a = reinterpret_cast<const quint8 *>(rawAfter.constData());
    quint8 *m = reinterpret_cast<quint8 *>(mask.data());
    if (ps == 4) {
        const quint32 *b32 = reinterpret_cast<const quint32 *>(b);
        const quint32 *a32 = reinterpret_cast<const quint32 *>(a);
        for (int i = 0; i < pixelCount; ++i) {
            m[i] = (b32[i] != a32[i]) ? 1 : 0;
        }
    } else {
        for (int i = 0; i < pixelCount; ++i) {
            m[i] = (std::memcmp(b + qint64(i) * ps, a + qint64(i) * ps, size_t(ps)) != 0) ? 1 : 0;
        }
    }
    return qCompress(mask, 4);
}

} // namespace

namespace reverie {

struct CollabHistoryOp {
    quint64 seq = 0;
    QString authorPeerId;
    quint32 clientOpId = 0;
    QString layerUuid;
    QRect rect;
    bool undone = false;

    bool hasStrokeReplay = false;
    bool nonStrokeEraserLike = false;
    bool strokeAlphaLocked = false;
    QString presetMd5;
    quint32 seed = 0;
    QRgb color = 0;
    float brushSize = 10.0f;
    float opacity = 1.0f;
    int toolMode = 0;
    QVector<CollabSample> samples;

    QByteArray beforeCompressed;
    QByteArray afterCompressed;
    QByteArray nonStrokeMaskCompressed;

    qint64 approxBytes() const
    {
        return beforeCompressed.size() + afterCompressed.size() + nonStrokeMaskCompressed.size()
               + qint64(samples.size()) * qint64(sizeof(CollabSample)) + 128;
    }
};

struct CollabLocalSubOp {
    QString layerUuid;
    qint64 bytes = 0;

    // Authoritative before/after data stays in the selective history, which
    // is updated when another stroke is replayed over this operation.
    explicit CollabLocalSubOp(const CollabHistoryOp &op)
        : layerUuid(op.layerUuid), bytes(op.beforeCompressed.size() + op.afterCompressed.size() + 64) {}
};

struct CollabLocalStep {
    quint32 clientOpId = 0;
    QVector<CollabLocalSubOp> ops;
    std::shared_ptr<CollabLayerHistory> layers;
};

struct PendingUndoReq {
    QString requesterPeerId;
    quint32 clientOpId = 0;
    bool isRedo = false;
};

RemoteStrokeSession::~RemoteStrokeSession()
{
    op = nullptr;
    delete painter;
    painter = nullptr;
    delete distance;
    distance = nullptr;
}

class CollabRuntime {
public:
    explicit CollabRuntime(ReverieCore *core) : m_core(core) {}
    ~CollabRuntime() { stop(); }

    const QString &selfPeerId() const { return m_selfPeerId; }
    bool isHost() const { return m_isHost; }
    bool canManageRoom() const { return m_isHost && !m_voting; }

    // Signaling is authoritative. Never turn this into undoable or outbound layer operations.
    void applyModeration(bool voting, const QString &removedPeerIds)
    {
        m_voting = voting;
        for (const auto &id : removedPeerIds.split(QLatin1Char(','), Qt::SkipEmptyParts)) {
            if (id == m_selfPeerId || m_removedPeers.contains(id)) continue;
            {
                // The signaling connection may have missed peer_left while the data socket survived.
                std::lock_guard<std::mutex> lock(m_netMutex);
                m_removedPeers.insert(id);
            }
            onPeerLeft(id);
        }
        shareRemovedLayers();
    }

    void shareRemovedLayers()
    {
        if (m_removedPeers.isEmpty() || !m_hasLoadedSnapshot) return;
        bool changed = false;
        {
            std::lock_guard<std::mutex> lock(m_core->m_layerMirrorMutex);
            for (auto &layer : m_core->m_layers) {
                if (!layer.node || layer.background || !m_removedPeers.contains(layer.ownerPeerId)) continue;
                layer.ownerPeerId.clear();
                layer.collabPermission = 0;
                layer.locked = false;
                layer.node->setUserLocked(false);
                reverie::setLayerProperty(layer.node, "reverie_owner", QString());
                reverie::setLayerProperty(layer.node, "reverie_collab_perm", 0);
                changed = true;
            }
        }
        if (changed) {
            if (m_encoding) m_encoding->reusable = false;
            m_lastSnapshot.reset();
            pushUiEvent(QJsonObject{{"type", QStringLiteral("layers_changed")}});
        }
    }
    bool documentReady() const { return m_hasLoadedSnapshot; }
    bool isActive() const { return m_active; }

    bool start(const QString &roomCode,
               const QString &selfPeerId,
               const QString &selfName,
               const QString &hostPeerId,
               const QString &transportConfigJson,
               const QString &cacheDir)
    {
        stop();

        m_voting = false;
        m_removedPeers.clear();
        m_roomCode = roomCode;
        m_selfPeerId = selfPeerId;
        m_selfName = selfName;
        m_hostPeerId = hostPeerId;
        m_isHost = (selfPeerId == hostPeerId);
        m_transportConfigJson = transportConfigJson;
        m_etConfig = parseEasyTierConfig(transportConfigJson, roomCode, selfPeerId, hostPeerId);
        m_cacheDir = cacheDir;
        m_brushCacheDir = cacheDir + QStringLiteral("/brushes");
        m_snapshotTempPath = cacheDir + QStringLiteral("/snapshot_tmp.revp");
        QDir().mkpath(m_brushCacheDir);

        m_hostGlobalSeq = 0;
        m_lastAppliedSeq = 0;
        m_localStrokeSeq = 0;
        m_nextLocalOpId = 0;
        m_hasLoadedSnapshot = m_isHost;
        m_snapshotRequested = false;
        m_encoding.reset();
        m_lastSnapshot.reset();
        m_lastWatchdogMs = 0;
        m_seqHistory.clear();
        m_seqHistoryBytes = 0;
        m_myUndoSteps.clear();
        m_myUndoCursor = 0;
        m_historyOps.clear();
        m_nextHistorySeq = 0;
        m_historyBytes = 0;
        m_pendingLocalStrokeOp = CollabHistoryOp{};
        m_localStrokeLiveMuted = false;
        m_localStrokeUsePatch = false;
        m_optimisticUndoWatermarks.clear();
        {
            std::lock_guard<std::mutex> slock(m_netStatusMutex);
            m_cachedNetStatusJson = QStringLiteral("{\"ready\":false,\"easytierRunning\":false}");
        }

        m_wakeFd = eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC);
        m_stopNetRequested = false;
        m_needRestartEasyTier = true;
        m_nextDialMs = 0;
        m_dialRetryCount = 0;
        m_consecutiveDialFailures = 0;
        m_selfNatDifficulty = 0;
        m_autoRelayEscalated = false;
        m_addedRemoteEndpoints.clear();
        m_pendingRemoteEndpoints.clear();
        m_lastBroadcastEndpoints.clear();

        m_active = true;
        m_core->m_isCollabProject = true;
        m_core->m_collabRoomCode = roomCode;

        m_netThread = std::thread([this]() { runNetworkLoop(); });
        return true;
    }

    void stop()
    {
        m_active = false;
        m_stopNetRequested = true;
        wakeNetThread();
        if (m_netThread.joinable()) {
            m_netThread.join();
        }
        if (m_wakeFd >= 0) {
            close(m_wakeFd);
            m_wakeFd = -1;
        }

        clearDocumentBoundState();

        {
            std::lock_guard<std::mutex> lock(m_netMutex);
            m_peers.clear();
            m_peerConns.clear();
            m_relayChildren.clear();
            m_relayForwarderId.clear();
        }

        {
            std::lock_guard<std::mutex> lock(m_inMutex);
            m_inboundQueue.clear();
            m_inboundBytes = 0;
        }
        {
            std::lock_guard<std::mutex> lock(m_uiMutex);
            m_uiEvents.clear();
        }
        {
            std::lock_guard<std::mutex> lock(m_cursorMutex);
            m_cursors.clear();
        }
        m_presetCache.clear();
        m_presetBytesCache.clear();
        m_uploadedBrushMd5s.clear();
        m_incomingBrushes.clear();
        {
            std::lock_guard<std::mutex> lock(m_largeMutex);
            m_incomingLarge.clear();
        }
    }

    void clearDocumentBoundState(bool preserveOperationIds = false)
    {
        m_layerEdit = {};
        m_layerEditDepth = 0;
        qDeleteAll(m_remoteStrokes);
        m_remoteStrokes.clear();
        m_localBeforeDev = nullptr;
        m_localBeforeLayerUuid.clear();
        m_localStrokeActive = false;
        m_localStrokeLiveMuted = false;
        m_localStrokeUsePatch = false;
        m_pendingLocalStrokeOp = CollabHistoryOp{};
        m_myUndoSteps.clear();
        m_myUndoCursor = 0;
        // A full resync replaces the document, but the host still knows this
        // peer's previous operation IDs. Reusing one could undo the wrong edit.
        if (!preserveOperationIds) m_nextLocalOpId = 0;
        m_localStrokeLayerUuid.clear();
        m_localSentSampleCount = 0;
        m_historyOps.clear();
        m_nextHistorySeq = 0;
        m_historyBytes = 0;
        m_pendingUndoReqs.clear();
        m_optimisticUndoWatermarks.clear();
        m_incomingSnapshot = IncomingSnapshotAssembly{};
    }

    void onPeerJoined(const QString &peerId, const QString &name, bool isHostPeer)
    {
        if (!m_active || peerId.isEmpty() || peerId == m_selfPeerId || m_removedPeers.contains(peerId)) return;

        {
            std::lock_guard<std::mutex> lock(m_netMutex);
            if (!m_peers.contains(peerId)) {
                PeerLink link;
                link.peerId = peerId;
                link.name = name;
                link.isHostPeer = isHostPeer;
                m_peers.insert(peerId, std::move(link));
            } else {
                m_peers[peerId].name = name;
                m_peers[peerId].isHostPeer = isHostPeer;
            }
        }
        wakeNetThread();
        if (m_isHost) {
            recomputeTopologyIfNeeded();
        }
    }

    void onPeerLeft(const QString &peerId)
    {
        if (peerId.isEmpty()) return;
        {
            std::lock_guard<std::mutex> lock(m_netMutex);
            m_peers.remove(peerId);
            auto cit = m_peerConns.find(peerId);
            if (cit != m_peerConns.end()) {
                if (cit->fd >= 0) close(cit->fd);
                m_peerConns.erase(cit);
            }
        }
        wakeNetThread();
        {
            std::lock_guard<std::mutex> lock(m_cursorMutex);
            m_cursors.remove(peerId);
        }
        if (peerId == m_hostPeerId) m_incomingSnapshot = {};
        cancelRemoteStrokesForPeer(peerId);
        purgeIncomingLargeForPeer(peerId);
        if (m_isHost) {
            recomputeTopologyIfNeeded();
        }
    }

    void onHostChanged(const QString &newHostPeerId)
    {
        if (!m_active || newHostPeerId.isEmpty()) return;
        m_incomingSnapshot = {};
        m_snapshotRequested = false;
        m_encoding.reset();
        m_lastSnapshot.reset();
        m_seqHistory.clear();
        m_seqHistoryBytes = 0;
        const bool wasHost = m_isHost;
        m_hostPeerId = newHostPeerId;
        m_isHost = (m_selfPeerId == newHostPeerId);

        QString newHostVip;
        {
            std::lock_guard<std::mutex> lock(m_netMutex);
            auto it = m_peers.constFind(newHostPeerId);
            if (it != m_peers.constEnd() && !it->virtualIp.isEmpty()) {
                newHostVip = it->virtualIp;
            }
            for (auto pit = m_peers.begin(); pit != m_peers.end(); ++pit) {
                pit->isHostPeer = (pit.key() == newHostPeerId);
                pit->ctrlOpen = false;
                pit->liveOpen = false;
            }
            for (auto cit = m_peerConns.begin(); cit != m_peerConns.end(); ++cit) {
                if (cit->fd >= 0) close(cit->fd);
            }
            m_peerConns.clear();
        }

        if (!newHostVip.isEmpty()) {
            std::lock_guard<std::mutex> lock(m_netMutex);
            m_etConfig.hostVirtualIp = newHostVip;
        } else {
            const EasyTierTransportConfig fallback = parseEasyTierConfig(
                m_transportConfigJson, m_roomCode, m_selfPeerId, newHostPeerId);
            std::lock_guard<std::mutex> lock(m_netMutex);
            m_etConfig.hostVirtualIp = fallback.hostVirtualIp;
        }

        {
            std::lock_guard<std::mutex> lock(m_netMutex);
            m_needRestartEasyTier = true;
            m_dialRetryCount = 0;
            m_nextDialMs = 0;
        }
        m_uploadedBrushMd5s.clear();
        wakeNetThread();

        if (m_isHost && !wasHost) {
            if (!documentReady()) {
                // Neither the placeholder nor the previous document is an
                // authoritative baseline. Wait for a different host or exit.
                failSnapshot(QStringLiteral("host_not_ready"));
                return;
            }
            m_hostGlobalSeq = m_lastAppliedSeq;
            pushUiEvent(QJsonObject{
                {QStringLiteral("type"), QStringLiteral("host_migrated")},
                {QStringLiteral("hostPeerId"), newHostPeerId},
            });
        }
    }

    void onRemoteSignal(const QString &fromPeerId, const QString &payloadJson)
    {
        if (!m_active || fromPeerId.isEmpty() || fromPeerId == m_selfPeerId || m_removedPeers.contains(fromPeerId)) return;
        const QJsonDocument doc = QJsonDocument::fromJson(payloadJson.toUtf8());
        if (!doc.isObject()) return;
        const QJsonObject obj = doc.object();
        const QString kind = obj.value(QStringLiteral("kind")).toString();
        if (kind == QLatin1String("et_endpoints")) {
            const QJsonArray uris = obj.value(QStringLiteral("uris")).toArray();
            if (uris.isEmpty()) return;
            std::lock_guard<std::mutex> lock(m_netMutex);
            if (m_etConfig.forceRelay) return;
            for (const QJsonValue &v : uris) {
                const QString u = v.toString().trimmed();
                if (!u.isEmpty() && !m_addedRemoteEndpoints.contains(u) &&
                    !m_pendingRemoteEndpoints.contains(u) && m_pendingRemoteEndpoints.size() < 32) {
                    m_pendingRemoteEndpoints.append(u);
                }
            }
            wakeNetThread();
        } else if (kind == QLatin1String("et_host_port")) {
            const int port = obj.value(QStringLiteral("port")).toInt(0);
            if (!m_isHost && fromPeerId == m_hostPeerId && port > 1024 && port <= 65535) {
                bool changed = false;
                {
                    std::lock_guard<std::mutex> lock(m_netMutex);
                    if (m_etConfig.hostMeshPort != port) {
                        m_etConfig.hostMeshPort = port;
                        m_needRestartEasyTier = true;
                        m_dialRetryCount = 0;
                        m_nextDialMs = 0;
                        changed = true;
                    }
                }
                if (changed) wakeNetThread();
            }
        }
    }

    void sendLocalCursor(float docX, float docY, bool isDrawing)
    {
        if (!m_active) return;
        QByteArray pkt = packMsgHeader(MsgCursor);
        QDataStream ds(&pkt, QIODevice::Append);
        ds.setByteOrder(QDataStream::LittleEndian);
        ds.setFloatingPointPrecision(QDataStream::SinglePrecision);
        writeUtf8(ds, m_selfPeerId);
        ds << docX << docY << float(m_core->brushSize())
           << quint32(m_core->brushColor().rgba()) << quint8(isDrawing ? 1 : 0);
        sendLivePacket(pkt);
    }

    void onLocalStrokeBegin(int seed)
    {
        if (!m_active || !m_core->m_document) return;
        const int idx = m_core->m_currentLayer;
        if (!m_core->collabCanEditLayer(idx)) return;
        const QString layerUuid = m_core->m_layers[idx].uuid;
        if (layerUuid.isEmpty()) return;

        KisPaintDeviceSP dev = m_core->layerPaintDeviceFor(m_core->m_layers[idx]);
        if (dev) {
            m_localBeforeDev = new KisPaintDevice(*dev);
            m_localBeforeLayerUuid = layerUuid;
        }
        KisPaintLayer *pl = dynamic_cast<KisPaintLayer *>(m_core->m_layers[idx].node);

        m_nextLocalOpId++;
        m_localStrokeSeq = m_nextLocalOpId;
        m_localStrokeActive = true;
        m_localStrokeLayerUuid = layerUuid;
        m_localSentSampleCount = 0;

        // 根据引擎与预设实时判定是否擦除 (与 ReverieCoreStroke::flushStrokeBatch 一致)
        bool isEraserPreset = false;
        if (m_core->m_presetIsEraserOverride >= 0) {
            isEraserPreset = (m_core->m_presetIsEraserOverride == 1);
        } else if (m_core->m_brushPreset) {
            const QString pname = m_core->m_brushPreset->name();
            isEraserPreset = pname.startsWith(QLatin1String("a)_Eraser"), Qt::CaseInsensitive) ||
                             pname.contains(QLatin1String("Eraser"), Qt::CaseInsensitive);
        }
        const bool localErasing = (m_core->m_toolMode == ReverieCore::ToolEraser) ||
                                  ((m_core->m_toolMode != ReverieCore::ToolSmudge) && isEraserPreset);
        const int effectiveToolMode = localErasing ? int(ReverieCore::ToolEraser) : int(m_core->m_toolMode);

        // Pigment mixing is locked at pen-down and isn't part of the serialized preset.
        // Send the actual pixels so older peers and selective redo see the same colours.
        m_localStrokeUsePatch = m_core->m_strokePigmentMixing && !localErasing;
        m_localStrokeLiveMuted = m_core->hasSelection() || m_localStrokeUsePatch;
        if (m_localStrokeUsePatch) return;

        QString presetMd5;
        QByteArray kppBytes;
        serializeCurrentPreset(presetMd5, kppBytes);

        const QPointF startPos = m_core->m_strokeSamples.isEmpty()
            ? m_core->m_strokeStartImg
            : m_core->m_strokeSamples.first().imgPos;

        m_pendingLocalStrokeOp = CollabHistoryOp{};
        m_pendingLocalStrokeOp.authorPeerId = m_selfPeerId;
        m_pendingLocalStrokeOp.clientOpId = m_localStrokeSeq;
        m_pendingLocalStrokeOp.layerUuid = layerUuid;
        m_pendingLocalStrokeOp.hasStrokeReplay = true;
        m_pendingLocalStrokeOp.strokeAlphaLocked = (pl && pl->alphaLocked());
        m_pendingLocalStrokeOp.presetMd5 = presetMd5;
        m_pendingLocalStrokeOp.seed = quint32(seed);
        m_pendingLocalStrokeOp.color = m_core->m_strokeColor.rgba();
        m_pendingLocalStrokeOp.brushSize = float(m_core->m_brushSize);
        m_pendingLocalStrokeOp.opacity = float(m_core->m_strokeOpacity);
        m_pendingLocalStrokeOp.toolMode = effectiveToolMode;

        if (m_localStrokeLiveMuted) {
            return;
        }

        // 首次使用该笔刷时主动将 .kpp 发给房主，避免房主收到 commit 后再回发 MsgBrushReq 等候
        if (!m_isHost && !presetMd5.isEmpty() && !kppBytes.isEmpty() &&
            !m_uploadedBrushMd5s.contains(presetMd5) && hasOpenHostCtrl()) {
            m_uploadedBrushMd5s.insert(presetMd5);
            sendBrushChunks(m_hostPeerId, presetMd5, kppBytes);
        }

        QByteArray pkt = packMsgHeader(MsgStrokeBegin);
        QDataStream ds(&pkt, QIODevice::Append);
        ds.setByteOrder(QDataStream::LittleEndian);
        ds.setFloatingPointPrecision(QDataStream::SinglePrecision);
        writeUtf8(ds, m_selfPeerId);
        ds << quint32(m_localStrokeSeq);
        writeUtf8(ds, layerUuid);
        writeUtf8(ds, presetMd5);
        ds << quint32(seed)
           << quint32(m_core->m_strokeColor.rgba())
           << float(m_core->m_brushSize)
           << float(m_core->m_strokeOpacity)
           << quint8(effectiveToolMode)
           << float(startPos.x()) << float(startPos.y())
           << float(m_core->m_lastPressure)
           << float(m_core->m_lastTiltX)
           << float(m_core->m_lastTiltY)
           << float(m_core->m_lastRotation);
        emitCtrlAction(pkt, /*orderedWithHostSeq=*/true);
    }

    void onLocalStrokeFlushed()
    {
        if (!m_active || !m_localStrokeActive) return;
        const int total = m_core->m_collabPendingSamples.size();
        if (total <= m_localSentSampleCount) return;

        const int startIdx = m_localSentSampleCount;
        const int count = total - startIdx;
        m_localSentSampleCount = total;
        if (m_localStrokeLiveMuted) return;

        QByteArray pkt = packMsgHeader(MsgStrokeDelta);
        QDataStream ds(&pkt, QIODevice::Append);
        ds.setByteOrder(QDataStream::LittleEndian);
        ds.setFloatingPointPrecision(QDataStream::SinglePrecision);
        writeUtf8(ds, m_selfPeerId);
        ds << quint32(m_localStrokeSeq) << quint32(startIdx) << quint16(count);
        for (int i = startIdx; i < total; ++i) {
            const ReverieCore::StrokeSample &s = m_core->m_collabPendingSamples.at(i);
            ds << float(s.imgPos.x()) << float(s.imgPos.y()) << float(s.pressure)
               << float(s.tiltX) << float(s.tiltY) << float(s.rotation) << float(s.time);
        }
        sendLivePacket(pkt);
    }

    void onLocalStrokeEnd(const QRect &dirtyRect)
    {
        if (!m_active || !m_localStrokeActive) {
            m_localBeforeDev = nullptr;
            m_localBeforeLayerUuid.clear();
            return;
        }
        onLocalStrokeFlushed();

        const bool hadSymmetry = m_core->m_mirrorLiveStarted;
        const bool usePatchOnly = m_localStrokeLiveMuted || hadSymmetry;
        const QRect docRect = m_core->paintingBounds();
        const int idx = m_core->layerIndexByUuid(m_localBeforeLayerUuid);
        if (m_core->isInfiniteCanvas() && (hadSymmetry || dirtyRect.isEmpty() ||
            qint64(dirtyRect.width()) * dirtyRect.height() > 4 * 1024 * 1024)) {
            // A mirrored or long diagonal stroke can span miles of unpainted pixels.
            // Cancel the preview, then send only changed blocks under one undo ID.
            const auto before = m_localBeforeDev;
            const auto strokeId = m_localStrokeSeq;
            onLocalStrokeCancel();
            m_core->m_collabPendingSamples.clear();
            recordLocalToolBatch({{idx, before}}, {hadSymmetry ? QRect() : dirtyRect}, false, strokeId);
            return;
        }
        if (m_localStrokeUsePatch) {
            // Bound each diff even for long diagonal strokes (>64 MiB bounding box).
            // The batch drops unchanged tiles and shares one undo ID across all patches.
            const QRect area = (hadSymmetry || dirtyRect.isEmpty()) ? docRect : dirtyRect.intersected(docRect);
            constexpr int tile = 512;
            QVector<QPair<int, KisPaintDeviceSP>> before;
            QVector<QRect> hints;
            for (int y = area.top(); y <= area.bottom(); y += tile) {
                for (int x = area.left(); x <= area.right(); x += tile) {
                    before.append(qMakePair(idx, m_localBeforeDev));
                    hints.append(QRect(x, y, tile, tile).intersected(area));
                }
            }
            recordLocalToolBatch(before, hints, /*isEraserLike=*/false, m_localStrokeSeq);
            m_core->m_collabPendingSamples.clear();
            onLocalStrokeCancel(); // Muted stroke: release local state without sending a cancel.
            return;
        }
        QRect exactRect;
        CollabHistoryOp op = m_pendingLocalStrokeOp;
        QVector<CollabSample> strokeSamples;
        strokeSamples.reserve(m_core->m_collabPendingSamples.size());
        for (const ReverieCore::StrokeSample &s : m_core->m_collabPendingSamples) {
            strokeSamples.append(CollabSample{
                float(s.imgPos.x()), float(s.imgPos.y()), float(s.pressure),
                float(s.tiltX), float(s.tiltY), float(s.rotation), float(s.time)
            });
        }

        if (m_localBeforeDev && idx >= 0 && idx < m_core->m_layers.size()) {
            KisPaintDeviceSP afterDev = m_core->layerPaintDeviceFor(m_core->m_layers[idx]);
            if (afterDev) {
                const QRect searchRect = (hadSymmetry || dirtyRect.isEmpty())
                    ? docRect
                    : dirtyRect.intersected(docRect);
                exactRect = computeDeviceDiffRect(m_localBeforeDev, afterDev, searchRect);
                if (!exactRect.isEmpty()) {
                    const int pxSize = int(afterDev->pixelSize());
                    const qint64 byteCount = qint64(exactRect.width()) * exactRect.height() * pxSize;
                    if (byteCount > 0 && byteCount <= 64LL * 1024 * 1024) {
                        QByteArray rawBefore(int(byteCount), 0);
                        QByteArray rawAfter(int(byteCount), 0);
                        m_localBeforeDev->readBytes(reinterpret_cast<quint8 *>(rawBefore.data()),
                                                    exactRect.x(), exactRect.y(), exactRect.width(), exactRect.height());
                        afterDev->readBytes(reinterpret_cast<quint8 *>(rawAfter.data()),
                                            exactRect.x(), exactRect.y(), exactRect.width(), exactRect.height());
                        op.rect = exactRect;
                        op.beforeCompressed = qCompress(rawBefore, 4);
                        op.afterCompressed = qCompress(rawAfter, 4);
                        op.nonStrokeEraserLike = (op.toolMode == ReverieCore::ToolEraser);
                        if (usePatchOnly) {
                            op.hasStrokeReplay = false;
                            op.samples.clear();
                            op.nonStrokeMaskCompressed = buildChangedMaskCompressed(
                                rawBefore, rawAfter, exactRect.width() * exactRect.height(), pxSize);
                        } else {
                            op.hasStrokeReplay = true;
                            op.samples = strokeSamples;
                        }
                        pushMyUndoStep(op.clientOpId, {CollabLocalSubOp(op)});
                        appendHistoryOp(op);
                    }
                }
            }
        }
        m_localBeforeDev = nullptr;
        m_localBeforeLayerUuid.clear();
        m_pendingLocalStrokeOp = CollabHistoryOp{};
        const bool wasMuted = m_localStrokeLiveMuted;
        const quint32 endedSeq = m_localStrokeSeq;
        m_localStrokeLiveMuted = false;
        m_localStrokeUsePatch = false;
        m_localStrokeActive = false;

        if (exactRect.isEmpty()) {
            m_core->m_collabPendingSamples.clear();
            if (!wasMuted) {
                QByteArray cancelPkt = packMsgHeader(MsgStrokeCancel);
                QDataStream cds(&cancelPkt, QIODevice::Append);
                cds.setByteOrder(QDataStream::LittleEndian);
                writeUtf8(cds, m_selfPeerId);
                cds << endedSeq;
                emitCtrlAction(cancelPkt, /*orderedWithHostSeq=*/false);
            }
            return;
        }

        if (usePatchOnly) {
            m_core->m_collabPendingSamples.clear();
            if (!wasMuted) {
                QByteArray cancelPkt = packMsgHeader(MsgStrokeCancel);
                QDataStream cds(&cancelPkt, QIODevice::Append);
                cds.setByteOrder(QDataStream::LittleEndian);
                writeUtf8(cds, m_selfPeerId);
                cds << endedSeq;
                emitCtrlAction(cancelPkt, /*orderedWithHostSeq=*/false);
            }
            emitTilePatchPacket(op.layerUuid, exactRect, op.afterCompressed, op.clientOpId, op.nonStrokeEraserLike);
            return;
        }

        // Commit 包附带整笔完整采样点 (兜底不可靠通道万一丢失的片段)
        const int total = m_core->m_collabPendingSamples.size();
        QByteArray pkt = packMsgHeader(MsgStrokeCommit);
        QDataStream ds(&pkt, QIODevice::Append);
        ds.setByteOrder(QDataStream::LittleEndian);
        ds.setFloatingPointPrecision(QDataStream::SinglePrecision);
        writeUtf8(ds, m_selfPeerId);
        ds << quint32(endedSeq) << quint32(total);
        for (int i = 0; i < total; ++i) {
            const ReverieCore::StrokeSample &s = m_core->m_collabPendingSamples.at(i);
            ds << float(s.imgPos.x()) << float(s.imgPos.y()) << float(s.pressure)
               << float(s.tiltX) << float(s.tiltY) << float(s.rotation) << float(s.time);
        }
        m_core->m_collabPendingSamples.clear();
        emitCtrlAction(pkt, /*orderedWithHostSeq=*/true);
    }

    void onLocalStrokeCancel()
    {
        m_localBeforeDev = nullptr;
        m_localBeforeLayerUuid.clear();
        m_pendingLocalStrokeOp = CollabHistoryOp{};
        const bool wasMuted = m_localStrokeLiveMuted;
        m_localStrokeLiveMuted = false;
        m_localStrokeUsePatch = false;
        if (!m_active || !m_localStrokeActive) return;
        m_localStrokeActive = false;
        if (wasMuted) return;
        QByteArray pkt = packMsgHeader(MsgStrokeCancel);
        QDataStream ds(&pkt, QIODevice::Append);
        ds.setByteOrder(QDataStream::LittleEndian);
        writeUtf8(ds, m_selfPeerId);
        ds << quint32(m_localStrokeSeq);
        emitCtrlAction(pkt, /*orderedWithHostSeq=*/false);
    }

    void beginLayerEdit(bool macroOnly)
    {
        if (!documentReady()) return;
        ++m_layerEditDepth;
        if (macroOnly || m_layerEdit.layers) return;
        m_layerEdit.layers = std::make_shared<CollabLayerHistory>();
        m_layerEdit.layers->before = CollabLayerHistory::capture(*m_core);
    }

    void endLayerEdit()
    {
        if (!m_layerEditDepth || --m_layerEditDepth || !m_layerEdit.layers) return;
        CollabLocalStep step = std::move(m_layerEdit);
        m_layerEdit = {};
        step.layers->finish(*m_core);
        if (step.layers->empty()) step.layers.reset();
        if (!step.layers && step.ops.isEmpty()) return;
        if (!step.clientOpId) step.clientOpId = ++m_nextLocalOpId;
        pushMyUndoStep(step.clientOpId, step.ops, std::move(step.layers));
    }

    void recordLocalToolBatch(const QVector<QPair<int, KisPaintDeviceSP>> &beforeList,
                              const QVector<QRect> &hintRects,
                              bool isEraserLike,
                              quint32 clientOpId = 0)
    {
        if (!m_active || !documentReady() || !m_core->m_document || beforeList.isEmpty()) return;
        const QRect docRect = m_core->paintingBounds();
        if (docRect.isEmpty()) return;

        const bool compound = m_layerEdit.layers && !clientOpId;
        if (compound && !m_layerEdit.clientOpId) m_layerEdit.clientOpId = ++m_nextLocalOpId;
        if (!clientOpId) clientOpId = compound ? m_layerEdit.clientOpId : ++m_nextLocalOpId;
        QVector<CollabLocalSubOp> localSubs;
        QVector<CollabHistoryOp> historyOps;

        for (int i = 0; i < beforeList.size(); ++i) {
            const int idx = beforeList[i].first;
            const KisPaintDeviceSP &beforeDev = beforeList[i].second;
            if (!beforeDev || idx < 0 || idx >= m_core->m_layers.size()) continue;
            const QString layerUuid = m_core->m_layers[idx].uuid;
            if (layerUuid.isEmpty()) continue;
            KisPaintDeviceSP afterDev = m_core->layerPaintDeviceFor(m_core->m_layers[idx]);
            if (!afterDev) continue;

            QRect searchRect = (i < hintRects.size() && hintRects[i].isValid() && !hintRects[i].isEmpty())
                ? hintRects[i].intersected(docRect)
                : (beforeDev->exactBounds() | afterDev->exactBounds()).intersected(docRect);
            if (searchRect.isEmpty()) {
                if (m_core->isInfiniteCanvas()) continue;
                searchRect = docRect;
            }
            // A large merge can exceed the single-patch limit. Keep its tiles
            // under one operation ID so the layer removal is never recorded alone.
            const int pxSize = int(afterDev->pixelSize());
            if (pxSize <= 0 || int(beforeDev->pixelSize()) != pxSize) continue;
            // A layer created inside this macro carries its final pixels with
            // the retained node. Undo removes it, so it cannot be a patch target.
            const bool initial = compound && std::none_of(
                m_layerEdit.layers->before.items.cbegin(), m_layerEdit.layers->before.items.cend(),
                [&](const auto &item) { return item.uuid == layerUuid; });
            auto recordRect = [&](const QRect &region) {
                const QRect diffRect = computeDeviceDiffRect(beforeDev, afterDev, region);
                if (diffRect.isEmpty()) return;
                const qint64 byteCount = qint64(diffRect.width()) * diffRect.height() * pxSize;
                if (byteCount <= 0 || byteCount > 64LL * 1024 * 1024) return;

                QByteArray rawAfter(int(byteCount), 0);
                afterDev->readBytes(reinterpret_cast<quint8 *>(rawAfter.data()),
                                    diffRect.x(), diffRect.y(), diffRect.width(), diffRect.height());
                if (initial) {
                    emitTilePatchPacket(layerUuid, diffRect, qCompress(rawAfter, 4), 0, isEraserLike);
                    return;
                }
                QByteArray rawBefore(int(byteCount), 0);
                beforeDev->readBytes(reinterpret_cast<quint8 *>(rawBefore.data()),
                                     diffRect.x(), diffRect.y(), diffRect.width(), diffRect.height());

                CollabHistoryOp op;
                op.authorPeerId = m_selfPeerId;
                op.clientOpId = clientOpId;
                op.layerUuid = layerUuid;
                op.rect = diffRect;
                op.hasStrokeReplay = false;
                op.nonStrokeEraserLike = isEraserLike;
                op.beforeCompressed = qCompress(rawBefore, 4);
                op.afterCompressed = qCompress(rawAfter, 4);
                op.nonStrokeMaskCompressed = buildChangedMaskCompressed(
                    rawBefore, rawAfter, diffRect.width() * diffRect.height(), pxSize);

                localSubs.append(CollabLocalSubOp(op));
                historyOps.append(std::move(op));
            };
            if (m_core->isInfiniteCanvas() && qint64(searchRect.width()) * searchRect.height() > 1024 * 1024) {
                const auto occupied = (beforeDev->region().toQRegion() | afterDev->region().toQRegion())
                                          .intersected(searchRect);
                for (const auto &part : occupied) {
                    for (int y = part.top(); y <= part.bottom(); y += 512) {
                        for (int x = part.left(); x <= part.right(); x += 512) {
                            recordRect(QRect(x, y, 512, 512).intersected(part));
                        }
                    }
                }
            } else if (qint64(searchRect.width()) * searchRect.height() * pxSize <= 64LL * 1024 * 1024) {
                recordRect(searchRect);
            } else {
                constexpr int kTile = 1024;
                for (int y = searchRect.top(); y <= searchRect.bottom(); y += kTile) {
                    for (int x = searchRect.left(); x <= searchRect.right(); x += kTile) {
                        recordRect(QRect(x, y, kTile, kTile).intersected(searchRect));
                    }
                }
            }
        }

        if (localSubs.isEmpty()) return;
        if (compound) m_layerEdit.ops += localSubs;
        else pushMyUndoStep(clientOpId, localSubs);
        for (CollabHistoryOp &op : historyOps) {
            appendHistoryOp(op);
            emitTilePatchPacket(op.layerUuid, op.rect, op.afterCompressed, clientOpId, isEraserLike);
        }
    }

    void emitLayerOp(int opKind, int index, const QString &extraStr, double extraVal, int extraInt)
    {
        if (!m_active || !documentReady()) return;

        // 协同模式下新建图层自动设定本人为默认拥有者 (Magma 专属图层默认值)
        QString targetUuid;
        QString ownerId = m_selfPeerId;
        int perm = 1; // OwnerOnly
        QString aboveUuid;
        if (m_replayingLayers && (opKind == ReverieCore::CollabLayerAddPaint ||
            opKind == ReverieCore::CollabLayerAddGroup || opKind == ReverieCore::CollabLayerAddFill ||
            opKind == ReverieCore::CollabLayerAddMask)) {
            if (index <= 0 || index >= m_core->m_layers.size()) return;
            const auto &entry = m_core->m_layers[index];
            targetUuid = entry.uuid;
            ownerId = entry.ownerPeerId;
            perm = entry.collabPermission;
            aboveUuid = m_core->m_layers[index - 1].uuid;
        } else if (opKind == ReverieCore::CollabLayerAddPaint ||
            opKind == ReverieCore::CollabLayerAddGroup ||
            opKind == ReverieCore::CollabLayerAddFill) {
            if (index >= 0 && index < m_core->m_layers.size() && m_core->m_layers[index].node) {
                std::lock_guard<std::mutex> mirrorLock(m_core->m_layerMirrorMutex);
                m_core->m_layers[index].ownerPeerId = m_selfPeerId;
                m_core->m_layers[index].collabPermission = 1;
                reverie::setLayerProperty(m_core->m_layers[index].node, "reverie_owner", m_selfPeerId);
                reverie::setLayerProperty(m_core->m_layers[index].node, "reverie_collab_perm", 1);
                targetUuid = m_core->m_layers[index].uuid;
            }
            if (index > 0 && index - 1 < m_core->m_layers.size()) {
                aboveUuid = m_core->m_layers[index - 1].uuid;
            }
        } else if (opKind == ReverieCore::CollabLayerAddMask) {
            if (index > 0 && index < m_core->m_layers.size() && m_core->m_layers[index].node) {
                const int hostIdx = index - 1;
                const int hostPerm = m_core->m_layers[hostIdx].collabPermission;
                const QString &hostOwner = m_core->m_layers[hostIdx].ownerPeerId;
                ownerId = hostOwner.isEmpty() ? m_selfPeerId : hostOwner;
                perm = (hostPerm == 0) ? 0 : 1;
                std::lock_guard<std::mutex> mirrorLock(m_core->m_layerMirrorMutex);
                m_core->m_layers[index].ownerPeerId = ownerId;
                m_core->m_layers[index].collabPermission = perm;
                reverie::setLayerProperty(m_core->m_layers[index].node, "reverie_owner", ownerId);
                reverie::setLayerProperty(m_core->m_layers[index].node, "reverie_collab_perm", perm);
                targetUuid = m_core->m_layers[index].uuid;
                aboveUuid = m_core->m_layers[hostIdx].uuid;
            }
        } else if (opKind == ReverieCore::CollabLayerRemove || opKind == ReverieCore::CollabLayerRemoveMask) {
            targetUuid = extraStr;
        } else if (index >= 0 && index < m_core->m_layers.size()) {
            targetUuid = m_core->m_layers[index].uuid;
            ownerId = m_core->m_layers[index].ownerPeerId;
            perm = m_core->m_layers[index].collabPermission;
            if (opKind == ReverieCore::CollabLayerMoveRelative && m_core->m_layers[index].node) {
                if (m_layerEdit.layers) m_layerEdit.layers->moved.insert(targetUuid);
                KisNode *prevSib = m_core->m_layers[index].node->prevSibling().data();
                if (prevSib) {
                    const int pSibIdx = m_core->indexOfNode(prevSib);
                    if (pSibIdx >= 0 && pSibIdx < m_core->m_layers.size()) {
                        aboveUuid = m_core->m_layers[pSibIdx].uuid;
                    }
                }
            }
        }
        if (targetUuid.isEmpty()) return;

        QByteArray pkt = packMsgHeader(MsgLayerOp);
        QDataStream ds(&pkt, QIODevice::Append);
        ds.setByteOrder(QDataStream::LittleEndian);
        ds.setFloatingPointPrecision(QDataStream::SinglePrecision);
        writeUtf8(ds, m_selfPeerId);
        ds << quint8(opKind);
        writeUtf8(ds, targetUuid);
        writeUtf8(ds, extraStr);
        ds << extraVal << qint32(extraInt);
        writeUtf8(ds, ownerId);
        ds << quint8(perm);
        writeUtf8(ds, aboveUuid);

        emitCtrlAction(pkt, /*orderedWithHostSeq=*/true);
    }

    void emitLayerPixelsInitial(int index)
    {
        if (!m_active || !m_core->m_document || index <= 0 || index >= m_core->m_layers.size()) return;
        const auto &e = m_core->m_layers[index];
        if (e.uuid.isEmpty() || e.isGroup || e.background) return;
        KisPaintDeviceSP dev = m_core->layerPaintDeviceFor(e);
        if (!dev) return;
        const QRect docRect = m_core->paintingBounds();
        const bool isMask = (e.nodeType == ReverieCore::NodeTypeTransparencyMask);
        // A fully black mask can have empty alpha bounds. Its zeroes must still
        // replace the receiver's white defaults when undo restores the mask.
        QRect ext = isMask ? dev->extent() : dev->exactBounds();
        if (isMask && dev->defaultPixel().data()[0] != 0xff)
            ext |= QRect(0, 0, m_core->m_docWidth, m_core->m_docHeight);
        ext = ext.intersected(docRect);
        if (ext.isEmpty()) return;
        const quint8 defaultByte = isMask ? 0xFF : 0x00;
        const int pxSize = int(dev->pixelSize());
        constexpr int kTile = 512;
        QRegion regions(ext);
        if (m_core->isInfiniteCanvas()) {
            regions = dev->region().toQRegion().intersected(docRect);
            if (isMask && dev->defaultPixel().data()[0] != 0xff)
                regions += QRect(0, 0, m_core->m_docWidth, m_core->m_docHeight);
        }
        for (const QRect &part : regions) {
            for (int ty = part.top(); ty <= part.bottom(); ty += kTile) {
                const int h = qMin(kTile, part.bottom() - ty + 1);
                for (int tx = part.left(); tx <= part.right(); tx += kTile) {
                    const int w = qMin(kTile, part.right() - tx + 1);
                    const QRect tileRect(tx, ty, w, h);
                    const qint64 byteCount = qint64(w) * h * pxSize;
                    if (byteCount <= 0 || byteCount > 64LL * 1024 * 1024) continue;
                    QByteArray raw(int(byteCount), 0);
                    dev->readBytes(reinterpret_cast<quint8 *>(raw.data()), tx, ty, w, h);
                    bool differsFromDefault = false;
                    const quint8 *ptr = reinterpret_cast<const quint8 *>(raw.constData());
                    for (qint64 i = 0; i < byteCount; ++i) {
                        if (ptr[i] != defaultByte) {
                            differsFromDefault = true;
                            break;
                        }
                    }
                    if (!differsFromDefault) continue;
                    emitTilePatchPacket(e.uuid, tileRect, qCompress(raw, 4), /*clientOpId=*/0, /*isEraserLike=*/false);
                }
            }
        }
    }

    bool canUndo() const { return undoCount() > 0; }
    bool canRedo() const { return redoCount() > 0; }
    int undoCount() const { return documentReady() ? m_myUndoCursor : 0; }
    int redoCount() const { return documentReady() ? m_myUndoSteps.size() - m_myUndoCursor : 0; }

    bool undo() { return replayLocalStep(false); }
    bool redo() { return replayLocalStep(true); }

    bool replayLocalStep(bool redo)
    {
        if (m_layerEditDepth || (redo ? !canRedo() : !canUndo())) return false;
        const int i = m_myUndoCursor - (redo ? 0 : 1);
        const CollabLocalStep step = m_myUndoSteps.at(i);
        if (step.layers) {
            if (!step.layers->canReplay(*m_core, redo)) return false;
            // An opaque merge target may have changed pixels only. Check its
            // current permissions before restoring or broadcasting any nodes.
            for (const auto &op : step.ops) {
                const int index = m_core->layerIndexByUuid(op.layerUuid);
                if (index < 0 && !redo && step.layers->wouldRemove(op.layerUuid, true)) continue;
                if (!m_core->collabCanEditLayer(index)) return false;
            }
            for (const auto *stroke : std::as_const(m_remoteStrokes)) {
                if (stroke && step.layers->wouldRemove(stroke->layerUuid, redo)) return false;
            }
        }
        SuppressEmitGuard replay(m_replayingLayers);
        // Restore a removed source before targeting its pixels. For redo send pixel
        // changes before the removal, in the same order as the original merge.
        if (step.layers && !redo) step.layers->replay(*m_core, false);
        if (!step.ops.isEmpty()) {
            // A stale raw patch could overwrite a later collaborator's stroke.
            if (!executeSelectiveUndoRedo(m_selfPeerId, step.clientOpId, redo, m_isHost)) {
                if (step.layers && !redo) step.layers->replay(*m_core, true);
                return false;
            }
            if (!m_isHost && hasOpenHostCtrl()) {
                m_optimisticUndoWatermarks.record(step.clientOpId, redo, m_nextLocalOpId, step.ops.size());
                emitUndoReq(step.clientOpId, redo);
            }
        }
        if (step.layers && redo) step.layers->replay(*m_core, true);
        if (step.layers) shareRemovedLayers();
        m_myUndoCursor += redo ? 1 : -1;
        return true;
    }

    void syncOnReconnect(const QString &newHostPeerId, const QString &transportConfigJson, const QString &peersJson)
    {
        if (!m_active) return;
        bool configChanged = false;
        if (!transportConfigJson.isEmpty() && transportConfigJson != QLatin1String("[]") &&
            transportConfigJson != QLatin1String("{}")) {
            if (m_transportConfigJson != transportConfigJson) {
                m_transportConfigJson = transportConfigJson;
                EasyTierTransportConfig parsed = parseEasyTierConfig(
                    transportConfigJson, m_roomCode, m_selfPeerId,
                    newHostPeerId.isEmpty() ? m_hostPeerId : newHostPeerId);
                std::lock_guard<std::mutex> lock(m_netMutex);
                if (m_autoRelayEscalated && !parsed.forceRelay) {
                    parsed.forceRelay = true;
                    parsed.enableKcpProxy = false;
                    parsed.latencyFirst = false;
                }
                if (parsed.networkName != m_etConfig.networkName ||
                    parsed.networkSecret != m_etConfig.networkSecret ||
                    parsed.selfVirtualIp != m_etConfig.selfVirtualIp ||
                    parsed.hostVirtualIp != m_etConfig.hostVirtualIp ||
                    parsed.hostMeshPort != m_etConfig.hostMeshPort ||
                    parsed.relayPeers != m_etConfig.relayPeers ||
                    parsed.enableKcpProxy != m_etConfig.enableKcpProxy ||
                    parsed.forceRelay != m_etConfig.forceRelay) {
                    m_etConfig = parsed;
                    m_needRestartEasyTier = true;
                    configChanged = true;
                }
            }
        }

        const QJsonDocument doc = QJsonDocument::fromJson(peersJson.toUtf8());
        if (doc.isArray()) {
            const QJsonArray arr = doc.array();
            for (const QJsonValue &v : arr) {
                const QJsonObject o = v.toObject();
                const QString pId = o.value(QStringLiteral("peerId")).toString();
                if (pId.isEmpty() || pId == m_selfPeerId) continue;
                const QString pName = o.value(QStringLiteral("name")).toString(pId);
                const QString vIp = o.value(QStringLiteral("virtualIp")).toString();
                const bool isH = o.value(QStringLiteral("isHost")).toBool(pId == m_hostPeerId);
                onPeerJoined(pId, pName, isH);
                if (!vIp.isEmpty()) {
                    std::lock_guard<std::mutex> lock(m_netMutex);
                    if (m_peers.contains(pId)) m_peers[pId].virtualIp = vIp;
                }
            }
        }

        if (!newHostPeerId.isEmpty() && newHostPeerId != m_hostPeerId) {
            onHostChanged(newHostPeerId);
        } else if (configChanged) {
            wakeNetThread();
        }

        if (!m_isHost && !m_hostPeerId.isEmpty()) {
            bool needRetryHost = false;
            {
                std::lock_guard<std::mutex> lock(m_netMutex);
                auto it = m_peers.constFind(m_hostPeerId);
                if (it == m_peers.constEnd() || !it->ctrlOpen) {
                    needRetryHost = true;
                }
            }
            if (needRetryHost) {
                retryPeer(m_hostPeerId);
            }
        }
    }

    void retryPeer(const QString &peerId)
    {
        if (!m_active || peerId.isEmpty() || peerId == m_selfPeerId || m_removedPeers.contains(peerId)) return;
        resetPeerConnection(peerId, /*keepLinkMeta=*/true);
        if (!m_isHost && peerId == m_hostPeerId) {
            std::lock_guard<std::mutex> lock(m_netMutex);
            m_dialRetryCount = 0;
            m_nextDialMs = 0;
            m_uploadedBrushMd5s.clear();
        }
        wakeNetThread();
    }

    void resetPeerConnection(const QString &peerId, bool keepLinkMeta)
    {
        if (peerId == m_hostPeerId) m_incomingSnapshot = {};
        bool pushDisconnected = false;
        {
            std::lock_guard<std::mutex> lock(m_netMutex);
            auto cit = m_peerConns.find(peerId);
            if (cit != m_peerConns.end()) {
                if (cit->fd >= 0) close(cit->fd);
                m_peerConns.erase(cit);
            }
            auto it = m_peers.find(peerId);
            if (it != m_peers.end()) {
                pushDisconnected = it->ctrlOpen;
                it->ctrlOpen = false;
                it->liveOpen = false;
                it->snapshotSent = false;
                it->ctrlOpenedAtMs = 0;
                it->lastSnapshotReqAtMs = 0;
                if (!keepLinkMeta) {
                    m_peers.erase(it);
                }
            }
        }
        if (pushDisconnected) {
            pushUiEvent(QJsonObject{
                {QStringLiteral("type"), QStringLiteral("peer_p2p_state")},
                {QStringLiteral("peerId"), peerId},
                {QStringLiteral("connected"), false},
            });
        }
        purgeIncomingLargeForPeer(peerId);
        wakeNetThread();
    }

    QString netStatusJson()
    {
        std::lock_guard<std::mutex> lock(m_netStatusMutex);
        return m_cachedNetStatusJson;
    }

    bool drainInbound()
    {
        if (!m_active) return false;
        runP2pWatchdog();
        QVector<InboundPacket> batch;
        {
            std::lock_guard<std::mutex> lock(m_inMutex);
            batch.swap(m_inboundQueue);
            m_inboundBytes = 0;
        }

        if (!batch.isEmpty()) wakeNetThread();
        bool visualDirty = false;
        for (const InboundPacket &pkt : batch) {
            if (pkt.disconnected) {
                purgeIncomingLargeForPeer(pkt.fromPeerId);
                if (pkt.fromPeerId == m_hostPeerId && m_incomingSnapshot.sink) {
                    m_incomingSnapshot = {};
                    pushUiEvent(QJsonObject{{"type", QStringLiteral("snapshot_progress")}, {"received", 0}, {"total", 0}});
                }
                continue;
            }
            if (handleInboundPacket(pkt)) {
                visualDirty = true;
            }
        }
        if (m_isHost && m_encoding && m_encoding->done.load(std::memory_order_acquire)) {
            finishSnapshotEncoding();
        }
        if (m_isHost && m_snapshotRequested && !m_encoding) servePendingSnapshots();
        return visualDirty;
    }

    QString pollEventsJson()
    {
        QVector<QString> list;
        {
            std::lock_guard<std::mutex> lock(m_uiMutex);
            if (m_uiEvents.isEmpty()) return QStringLiteral("[]");
            list.swap(m_uiEvents);
        }
        QJsonArray arr;
        for (const QString &s : list) {
            const QJsonDocument d = QJsonDocument::fromJson(s.toUtf8());
            if (d.isObject()) arr.append(d.object());
        }
        return QString::fromUtf8(QJsonDocument(arr).toJson(QJsonDocument::Compact));
    }

    QString pollCursorsJson()
    {
        const qint64 nowMs = QDateTime::currentMSecsSinceEpoch();
        QJsonArray arr;
        std::lock_guard<std::mutex> lock(m_cursorMutex);
        for (auto it = m_cursors.begin(); it != m_cursors.end();) {
            if (nowMs - it->updatedAtMs > 12000) {
                it = m_cursors.erase(it);
                continue;
            }
            arr.append(QJsonObject{
                {"peerId", it->peerId},
                {"name", it->name},
                {"docX", double(it->docX)},
                {"docY", double(it->docY)},
                {"brushSize", double(it->brushSize)},
                {"colorArgb", qint64(it->colorArgb)},
                {"isDrawing", it->isDrawing},
                {"updatedAtMs", qint64(it->updatedAtMs)},
            });
            ++it;
        }
        return QString::fromUtf8(QJsonDocument(arr).toJson(QJsonDocument::Compact));
    }

    void collectRemotePreviewRegion(QRegion &region) const
    {
        for (auto *stroke : std::as_const(m_remoteStrokes)) {
            if (stroke && stroke->previewDev) region += stroke->previewDev->region().toQRegion();
        }
    }

    bool hasRemotePreviewForLayer(const QString &layerUuid) const
    {
        if (layerUuid.isEmpty() || m_remoteStrokes.isEmpty()) return false;
        for (auto it = m_remoteStrokes.cbegin(); it != m_remoteStrokes.cend(); ++it) {
            const RemoteStrokeSession *s = it.value();
            if (s && s->previewDev && s->layerUuid == layerUuid) {
                return true;
            }
        }
        return false;
    }

    bool hasActiveRemoteStrokeBelow(int stopIdx) const
    {
        if (m_remoteStrokes.isEmpty()) return false;
        for (auto it = m_remoteStrokes.cbegin(); it != m_remoteStrokes.cend(); ++it) {
            const RemoteStrokeSession *s = it.value();
            if (!s || !s->previewDev) continue;
            const int idx = m_core->layerIndexByUuid(s->layerUuid);
            if (idx >= 0 && idx < stopIdx) return true;
        }
        return false;
    }

    void compositeRemotePreviews(const QString &layerUuid, KisPaintDeviceSP scratch,
                                 const QRect &r, const QBitArray &alphaLockFlags)
    {
        if (!scratch || r.isEmpty()) return;
        for (auto it = m_remoteStrokes.cbegin(); it != m_remoteStrokes.cend(); ++it) {
            const RemoteStrokeSession *s = it.value();
            if (!s || !s->previewDev || s->layerUuid != layerUuid) continue;
            const QRect ext = s->previewDev->extent();
            if (ext.isEmpty() || !ext.intersects(r)) continue;

            KisPainter painter(scratch);
            painter.setCompositeOpId(s->isFullDeviceCopy ? QString(COMPOSITE_COPY) : s->previewCompositeOp);
            // paintOpOpacity 已在 preparePaintSession 中设置并作用于 previewDev，此处不再二次乘算透明度
            painter.setOpacityToUnit();
            if (!alphaLockFlags.isEmpty()) {
                painter.setChannelFlags(alphaLockFlags);
            }
            painter.bitBlt(r.topLeft(), s->previewDev, r);
            painter.end();
        }
    }

    bool simulateRemoteStroke(const QString &peerId, const QString &layerUuid,
                              quint32 colorArgb, qreal brushSize,
                              const QVector<QPointF> &points, bool commit)
    {
        if (!m_core->m_document || points.isEmpty()) return false;
        const quint32 sid = ++m_simStrokeSeq;
        QString presetMd5;
        QByteArray dummy;
        serializeCurrentPreset(presetMd5, dummy);

        const QPointF p0 = points.first();
        handleStrokeBegin(peerId, sid, layerUuid, presetMd5, 1337u, colorArgb,
                          float(brushSize), 1.0f, 0, float(p0.x()), float(p0.y()),
                          1.0f, 0.0f, 0.0f, 0.0f);

        QVector<CollabSample> batch;
        for (int i = 0; i < points.size(); ++i) {
            CollabSample cs;
            cs.x = float(points[i].x());
            cs.y = float(points[i].y());
            cs.pressure = 1.0f;
            cs.timeSec = float(i) * 0.008f;
            batch.append(cs);
        }
        handleStrokeSamples(peerId, sid, 0, batch);
        if (commit) {
            handleStrokeCommit(peerId, sid, batch);
        }
        return true;
    }

private:
    ReverieCore *m_core = nullptr;
    bool m_active = false;
    bool m_voting = false;
    QSet<QString> m_removedPeers;
    bool m_isHost = false;
    QString m_roomCode;
    QString m_selfPeerId;
    QString m_selfName;
    QString m_hostPeerId;
    QString m_transportConfigJson;
    EasyTierTransportConfig m_etConfig;
    QString m_cacheDir;
    QString m_brushCacheDir;
    QString m_snapshotTempPath;

    quint64 m_hostGlobalSeq = 0;
    std::atomic<quint64> m_lastAppliedSeq{0};
    quint32 m_localStrokeSeq = 0;
    quint32 m_simStrokeSeq = 0;

    struct TxFrame {
        uint8_t hdr[4]{};
        QByteArray payload;
        size_t offset = 0;
    };

    struct RxFrameState {
        uint8_t hdr[4]{};
        size_t hdrPos = 0;
        quint32 len = 0;
        QByteArray buf;
        size_t pos = 0;
    };

    struct SocketPeerConn {
        int fd = -1;
        bool connecting = false;
        bool handshakeDone = false;
        qint64 connectStartedMs = 0;
        qint64 handshakeDeadlineMs = 0;
        // Empty queue entry is a lazy snapshot barrier. All subsequent actions
        // (including large-packet fragments) follow the final chunk in order.
        std::deque<QByteArray> tx;
        qint64 queuedBytes = 0;
        bool waitingHello = false;
        bool incompatible = false;
        bool wantsSnapshot = false;
        bool encodingSnapshot = false;
        std::shared_ptr<const collab_snapshot::Source> source;
        quint32 nextChunk = 0;
        TxFrame curTx;
        bool hasCurTx = false;
        RxFrameState rx;
    };

    struct PendingAcceptConn {
        int fd = -1;
        qint64 acceptedAtMs = 0;
        RxFrameState rx;
    };

    std::mutex m_netMutex;
    QHash<QString, PeerLink> m_peers;
    QHash<QString, SocketPeerConn> m_peerConns;
    QString m_relayForwarderId;
    QSet<QString> m_relayChildren;

    std::thread m_netThread;
    std::atomic<bool> m_stopNetRequested{false};
    int m_wakeFd = -1;
    bool m_needRestartEasyTier = false;
    int m_localForwardPort = 0;
    int m_actualHostMeshPort = 0;
    int m_dialRetryCount = 0;
    int m_consecutiveDialFailures = 0;
    int m_selfNatDifficulty = 0;
    bool m_autoRelayEscalated = false;
    qint64 m_nextDialMs = 0;
    QStringList m_pendingRemoteEndpoints;
    QSet<QString> m_addedRemoteEndpoints;
    QStringList m_lastBroadcastEndpoints;
    QStringList m_lastResolvedRelayPeers;
    QHash<QString, QString> m_relayIpToHost;
    QSet<QString> m_configuredRelayHosts;

    std::mutex m_netStatusMutex;
    QString m_cachedNetStatusJson = QStringLiteral("{\"ready\":false,\"easytierRunning\":false}");

    std::mutex m_inMutex;
    QVector<InboundPacket> m_inboundQueue;
    qint64 m_inboundBytes = 0;

    std::mutex m_uiMutex;
    QVector<QString> m_uiEvents;

    std::mutex m_cursorMutex;
    QHash<QString, CursorEntry> m_cursors;

    QHash<QString, RemoteStrokeSession *> m_remoteStrokes;
    QHash<QString, KisPaintOpPresetSP> m_presetCache;
    QHash<QString, QByteArray> m_presetBytesCache;
    QSet<QString> m_uploadedBrushMd5s;
    QHash<QString, IncomingBrushAssembly> m_incomingBrushes;
    std::mutex m_largeMutex;
    QHash<QString, IncomingLargeAssembly> m_incomingLarge;
    std::atomic<quint32> m_nextChunkMsgId{0};
    IncomingSnapshotAssembly m_incomingSnapshot;

    qint64 m_lastWatchdogMs = 0;
    std::atomic<bool> m_hasLoadedSnapshot{false};
    struct SnapshotJob {
        std::shared_ptr<const collab_snapshot::Source> source;
        std::atomic<bool> done{false};
        bool reusable = true; // engine thread only
    };
    std::shared_ptr<SnapshotJob> m_encoding;
    bool m_snapshotRequested = false;
    std::weak_ptr<const collab_snapshot::Source> m_lastSnapshot;

    void wakeNetThread()
    {
        if (m_wakeFd >= 0) {
            const uint64_t val = 1;
            const ssize_t n = write(m_wakeFd, &val, sizeof(val));
            (void)n;
        }
    }

    QByteArray buildHelloPacket(bool forceSnapshotOnly) const
    {
        QByteArray hello = packMsgHeader(MsgHello);
        QDataStream ds(&hello, QIODevice::Append);
        ds.setByteOrder(QDataStream::LittleEndian);
        writeUtf8(ds, m_selfPeerId);
        if (forceSnapshotOnly) {
            writeUtf8(ds, QStringLiteral("__SEND_SNAPSHOT__"));
            ds << kCollabProtoVersion;
        } else {
            writeUtf8(ds, m_selfName);
            ds << kCollabProtoVersion << m_lastAppliedSeq.load() << quint8(m_hasLoadedSnapshot ? 0 : 1);
        }
        return hello;
    }

    static void enqueueFrameToConn(SocketPeerConn &conn, const QByteArray &bytes)
    {
        if (bytes.isEmpty() || bytes.size() > kMaxWireFrameBytes) return;
        if (conn.queuedBytes + bytes.size() > kQueuedEditLimit || conn.tx.size() >= 8192) {
            // Never silently skip an ordered edit. A stalled reader reconnects
            // using its last applied sequence and the normal replay path.
            shutdown(conn.fd, SHUT_RDWR);
            return;
        }
        conn.queuedBytes += bytes.size();
        conn.tx.push_back(bytes);
    }

    void runP2pWatchdog()
    {
        if (!m_active || m_isHost || m_hostPeerId.isEmpty()) return;
        const qint64 now = QDateTime::currentMSecsSinceEpoch();
        if (now - m_lastWatchdogMs < 1500) return;
        m_lastWatchdogMs = now;

        bool needSnapshotReq = false;
        {
            std::lock_guard<std::mutex> lock(m_netMutex);
            auto it = m_peers.find(m_hostPeerId);
            if (it == m_peers.end()) return;
            if (it->ctrlOpen) {
                if (!m_hasLoadedSnapshot && !m_incomingSnapshot.sink &&
                    it->ctrlOpenedAtMs > 0 && now - it->lastSnapshotReqAtMs >= 4000) {
                    it->lastSnapshotReqAtMs = now;
                    needSnapshotReq = true;
                }
            }
        }
        if (needSnapshotReq) {
            sendBytesToPeer(m_hostPeerId, buildHelloPacket(true), false);
        }
    }

    static QString buildEasyTierToml(const EasyTierTransportConfig &cfg,
                                     const QString &selfPeerId,
                                     bool isHost,
                                     int localForwardPort)
    {
        QString toml;
        toml += QStringLiteral("instance_name = \"%1\"\n").arg(QLatin1String(kEasyTierInstanceName));
        toml += QStringLiteral("hostname = \"%1\"\n").arg(tomlEscape(selfPeerId));
        if (!cfg.selfVirtualIp.isEmpty()) {
            toml += QStringLiteral("ipv4 = \"%1\"\n").arg(tomlEscape(cfg.selfVirtualIp));
        }
        toml += QStringLiteral("dhcp = false\n");
        toml += QStringLiteral("listeners = [\"udp://0.0.0.0:0\", \"tcp://0.0.0.0:0\", \"udp://[::]:0\"]\n");

        if (!cfg.stunServers.isEmpty()) {
            QStringList quoted;
            for (const QString &s : cfg.stunServers) {
                quoted.append(QStringLiteral("\"%1\"").arg(tomlEscape(s)));
            }
            toml += QStringLiteral("stun_servers = [%1]\n").arg(quoted.join(QStringLiteral(", ")));
        }
        if (!cfg.stunServersV6.isEmpty()) {
            QStringList quoted;
            for (const QString &s : cfg.stunServersV6) {
                quoted.append(QStringLiteral("\"%1\"").arg(tomlEscape(s)));
            }
            toml += QStringLiteral("stun_servers_v6 = [%1]\n").arg(quoted.join(QStringLiteral(", ")));
        }

        toml += QStringLiteral("\n[network_identity]\n");
        toml += QStringLiteral("network_name = \"%1\"\n").arg(tomlEscape(cfg.networkName));
        toml += QStringLiteral("network_secret = \"%1\"\n").arg(tomlEscape(cfg.networkSecret));

        for (const QString &relay : cfg.relayPeers) {
            if (relay.isEmpty()) continue;
            if (cfg.forceRelay && relay.startsWith(QLatin1String("udp://"), Qt::CaseInsensitive)) continue;
            toml += QStringLiteral("\n[[peer]]\nuri = \"%1\"\n").arg(tomlEscape(relay));
        }

        if (!isHost && localForwardPort > 0 && !cfg.hostVirtualIp.isEmpty() && cfg.hostMeshPort > 0) {
            toml += QStringLiteral("\n[[port_forward]]\n");
            toml += QStringLiteral("bind_addr = \"127.0.0.1:%1\"\n").arg(localForwardPort);
            toml += QStringLiteral("dst_addr = \"%1:%2\"\n").arg(tomlEscape(cfg.hostVirtualIp)).arg(cfg.hostMeshPort);
            toml += QStringLiteral("proto = \"tcp\"\n");
        }

        const bool effKcp = cfg.forceRelay ? false : cfg.enableKcpProxy;
        const bool effLatency = cfg.forceRelay ? false : cfg.latencyFirst;
        toml += QStringLiteral("\n[flags]\n");
        toml += QStringLiteral("no_tun = true\n");
        toml += QStringLiteral("bind_device = false\n");
        toml += QStringLiteral("use_smoltcp = true\n");
        toml += QStringLiteral("enable_kcp_proxy = %1\n").arg(effKcp ? QStringLiteral("true") : QStringLiteral("false"));
        toml += QStringLiteral("latency_first = %1\n").arg(effLatency ? QStringLiteral("true") : QStringLiteral("false"));
        toml += QStringLiteral("multi_thread = true\n");
        toml += QStringLiteral("multi_thread_count = 2\n");
        toml += QStringLiteral("enable_ipv6 = %1\n").arg(cfg.forceRelay ? QStringLiteral("false") : QStringLiteral("true"));
        toml += QStringLiteral("disable_p2p = %1\n").arg(cfg.forceRelay ? QStringLiteral("true") : QStringLiteral("false"));
        return toml;
    }

    static int drainSocketFrames(int fd, RxFrameState &rx, std::vector<QByteArray> &framesOut)
    {
        for (;;) {
            if (rx.hdrPos < 4) {
                const ssize_t n = recv(fd, rx.hdr + rx.hdrPos, 4 - rx.hdrPos, 0);
                if (n > 0) {
                    rx.hdrPos += size_t(n);
                    if (rx.hdrPos == 4) {
                        rx.len = (quint32(rx.hdr[0]) << 24) |
                                 (quint32(rx.hdr[1]) << 16) |
                                 (quint32(rx.hdr[2]) << 8) |
                                 quint32(rx.hdr[3]);
                        if (rx.len == 0 || rx.len > quint32(kMaxWireFrameBytes)) {
                            RPC_LOG("Collab invalid wire frame len=%u", unsigned(rx.len));
                            return -1;
                        }
                        rx.buf.resize(int(rx.len));
                        rx.pos = 0;
                    }
                    continue;
                }
                if (n == 0) return -1;
                if (errno == EAGAIN || errno == EWOULDBLOCK) return 0;
                if (errno == EINTR) continue;
                return -1;
            } else {
                const size_t rem = size_t(rx.len) - rx.pos;
                const ssize_t n = recv(fd, rx.buf.data() + rx.pos, rem, 0);
                if (n > 0) {
                    rx.pos += size_t(n);
                    if (rx.pos == size_t(rx.len)) {
                        framesOut.push_back(std::move(rx.buf));
                        rx.buf.clear();
                        rx.hdrPos = 0;
                        rx.len = 0;
                        rx.pos = 0;
                        if (framesOut.size() >= 32) return 0;
                    }
                    continue;
                }
                if (n == 0) return -1;
                if (errno == EAGAIN || errno == EWOULDBLOCK) return 0;
                if (errno == EINTR) continue;
                return -1;
            }
        }
    }

    static int flushSocketTx(SocketPeerConn &conn)
    {
        // Limit time holding m_netMutex so a fast join cannot monopolize the network loop.
        for (int sent = 0; sent < 32; ++sent) {
            if (!conn.hasCurTx) {
                if (conn.tx.empty()) return 0;
                if (conn.tx.front().isEmpty()) {
                    if (conn.encodingSnapshot) return 0;
                    if (!conn.source) return -1;
                    const auto chunk = conn.source->read(conn.nextChunk);
                    if (chunk.isEmpty()) return -1;
                    conn.curTx.payload = packMsgHeader(MsgSnapshotChunk);
                    QDataStream ds(&conn.curTx.payload, QIODevice::Append);
                    ds.setByteOrder(QDataStream::LittleEndian);
                    ds << conn.nextChunk << chunk;
                    if (++conn.nextChunk == collab_snapshot::chunkCount(conn.source->size)) {
                        conn.tx.pop_front();
                        conn.source.reset();
                    }
                } else {
                    conn.curTx.payload = std::move(conn.tx.front());
                    conn.tx.pop_front();
                    conn.queuedBytes -= conn.curTx.payload.size();
                }
                qToBigEndian<quint32>(quint32(conn.curTx.payload.size()), conn.curTx.hdr);
                conn.curTx.offset = 0;
                conn.hasCurTx = true;
            }
            const size_t total = 4 + size_t(conn.curTx.payload.size());
            while (conn.curTx.offset < total) {
                const char *ptr = nullptr;
                size_t chunk = 0;
                if (conn.curTx.offset < 4) {
                    ptr = reinterpret_cast<const char *>(conn.curTx.hdr + conn.curTx.offset);
                    chunk = 4 - conn.curTx.offset;
                } else {
                    const size_t pOff = conn.curTx.offset - 4;
                    ptr = conn.curTx.payload.constData() + pOff;
                    chunk = size_t(conn.curTx.payload.size()) - pOff;
                }
                const ssize_t n = send(conn.fd, ptr, chunk, MSG_NOSIGNAL);
                if (n > 0) {
                    conn.curTx.offset += size_t(n);
                    continue;
                }
                if (n < 0 && (errno == EAGAIN || errno == EWOULDBLOCK)) {
                    return 0;
                }
                if (n < 0 && errno == EINTR) continue;
                return -1;
            }
            conn.hasCurTx = false;
            conn.curTx.payload.clear();
        }
        return 0;
    }

    static int openHostLoopbackListener(int preferredPort, int *actualPortOut)
    {
        const int fd = socket(AF_INET, SOCK_STREAM | SOCK_CLOEXEC, 0);
        if (fd < 0) return -1;
        setSocketNonBlocking(fd);
        int one = 1;
        setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, &one, sizeof(one));

        sockaddr_in addr{};
        addr.sin_family = AF_INET;
        addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
        addr.sin_port = htons(uint16_t(preferredPort));
        if (bind(fd, reinterpret_cast<const sockaddr *>(&addr), sizeof(addr)) != 0) {
            addr.sin_port = 0;
            if (bind(fd, reinterpret_cast<const sockaddr *>(&addr), sizeof(addr)) != 0) {
                close(fd);
                return -1;
            }
        }
        if (listen(fd, 32) != 0) {
            close(fd);
            return -1;
        }
        sockaddr_in bound{};
        socklen_t len = sizeof(bound);
        if (getsockname(fd, reinterpret_cast<sockaddr *>(&bound), &len) == 0 && actualPortOut) {
            *actualPortOut = ntohs(bound.sin_port);
        }
        return fd;
    }

    static QString natTypeToString(int natInt)
    {
        switch (natInt) {
        case 1: return QStringLiteral("OpenInternet");
        case 2: return QStringLiteral("NoPAT");
        case 3: return QStringLiteral("FullCone");
        case 4: return QStringLiteral("Restricted");
        case 5: return QStringLiteral("PortRestricted");
        case 6: return QStringLiteral("Symmetric");
        case 7: return QStringLiteral("SymUdpFirewall");
        case 8: return QStringLiteral("SymmetricEasyInc");
        case 9: return QStringLiteral("SymmetricEasyDec");
        default: return QStringLiteral("Unknown");
        }
    }

    static int natValToInt(const QJsonValue &v)
    {
        if (v.isDouble()) return v.toInt(0);
        const QString s = v.toString();
        if (s == QLatin1String("OpenInternet")) return 1;
        if (s == QLatin1String("NoPAT")) return 2;
        if (s == QLatin1String("FullCone")) return 3;
        if (s == QLatin1String("Restricted")) return 4;
        if (s == QLatin1String("PortRestricted")) return 5;
        if (s == QLatin1String("Symmetric")) return 6;
        if (s == QLatin1String("SymUdpFirewall")) return 7;
        if (s == QLatin1String("SymmetricEasyInc")) return 8;
        if (s == QLatin1String("SymmetricEasyDec")) return 9;
        return 0;
    }

    static QString formatVirtualIpv4(const QJsonValue &v)
    {
        if (v.isString()) return v.toString();
        if (!v.isObject()) return QString();
        const QJsonObject o = v.toObject();
        const QJsonValue addrV = o.value(QStringLiteral("address"));
        quint32 raw = 0;
        if (addrV.isObject()) {
            raw = quint32(addrV.toObject().value(QStringLiteral("addr")).toDouble(0));
        } else if (addrV.isDouble()) {
            raw = quint32(addrV.toDouble(0));
        }
        if (raw == 0) return QString();
        return QStringLiteral("%1.%2.%3.%4")
            .arg((raw >> 24) & 0xFFu)
            .arg((raw >> 16) & 0xFFu)
            .arg((raw >> 8) & 0xFFu)
            .arg(raw & 0xFFu);
    }

    void pollEasyTierTelemetry(EasyTierApi &api, bool etStarted, const QString &lastErr)
    {
        if (!etStarted) {
            QJsonObject out;
            out.insert(QStringLiteral("ready"), false);
            out.insert(QStringLiteral("easytierRunning"), false);
            out.insert(QStringLiteral("error"), lastErr);
            const QString json = QString::fromUtf8(QJsonDocument(out).toJson(QJsonDocument::Compact));
            std::lock_guard<std::mutex> lock(m_netStatusMutex);
            m_cachedNetStatusJson = json;
            return;
        }

        EtKeyValuePair kv{nullptr, nullptr};
        const int n = api.collectNetworkInfos(&kv, 1);
        if (n < 0) {
            const QString err = api.lastErrorMessage();
            QJsonObject out;
            out.insert(QStringLiteral("ready"), false);
            out.insert(QStringLiteral("easytierRunning"), false);
            out.insert(QStringLiteral("error"), err);
            const QString json = QString::fromUtf8(QJsonDocument(out).toJson(QJsonDocument::Compact));
            std::lock_guard<std::mutex> lock(m_netStatusMutex);
            m_cachedNetStatusJson = json;
            return;
        }
        QString rawInfoJson;
        if (n >= 1) {
            if (kv.value) rawInfoJson = QString::fromUtf8(kv.value);
            if (kv.key) api.freeString(kv.key);
            if (kv.value) api.freeString(kv.value);
        }
        if (rawInfoJson.isEmpty()) return;

        const QJsonDocument doc = QJsonDocument::fromJson(rawInfoJson.toUtf8());
        if (!doc.isObject()) return;
        const QJsonObject root = doc.object();
        const bool running = root.value(QStringLiteral("running")).toBool(false);
        const QString errMsg = root.value(QStringLiteral("error_msg")).toString();
        const QJsonObject myInfo = root.value(QStringLiteral("my_node_info")).toObject();
        const QJsonObject myStun = myInfo.value(QStringLiteral("stun_info")).toObject();

        const int udpNatInt = natValToInt(myStun.value(QStringLiteral("udp_nat_type")));
        const QString udpNat = natTypeToString(udpNatInt);
        const QString tcpNat = natTypeToString(natValToInt(myStun.value(QStringLiteral("tcp_nat_type"))));
        const int natDifficulty = (udpNatInt >= 1 && udpNatInt <= 4) ? 1
            : ((udpNatInt == 5 || udpNatInt == 8 || udpNatInt == 9) ? 2
            : ((udpNatInt == 6 || udpNatInt == 7) ? 3 : 0));
        const QString myVip = formatVirtualIpv4(myInfo.value(QStringLiteral("virtual_ipv4")));

        QJsonArray publicIps;
        QStringList publicV6Addrs;
        const QJsonArray stunPub = myStun.value(QStringLiteral("public_ip")).toArray();
        for (const QJsonValue &pv : stunPub) {
            const QString s = pv.toString().trimmed();
            if (!s.isEmpty()) {
                publicIps.append(s);
                if (s.contains(QLatin1Char(':'))) publicV6Addrs.append(s);
            }
        }

        // 收集可达监听端口与局域网/公网 IPv6 候选 URI, 经信令同步实现无中继直连
        int udpPort = 0;
        int tcpPort = 0;
        const QJsonArray listenersArr = myInfo.value(QStringLiteral("listeners")).toArray();
        for (const QJsonValue &lv : listenersArr) {
            const QString uStr = lv.isObject()
                ? lv.toObject().value(QStringLiteral("url")).toString()
                : lv.toString();
            const int lastColon = uStr.lastIndexOf(QLatin1Char(':'));
            const int port = (lastColon > 0) ? uStr.mid(lastColon + 1).toInt() : 0;
            if (port <= 0) continue;
            if (uStr.startsWith(QLatin1String("udp://")) && udpPort == 0) udpPort = port;
            else if (uStr.startsWith(QLatin1String("tcp://")) && tcpPort == 0) tcpPort = port;
        }
        QStringList localEpUris;
        const QJsonObject ipsObj = myInfo.value(QStringLiteral("ips")).toObject();
        auto extractIps = [&](const QString &field, bool isV6) {
            const QJsonArray arr = ipsObj.value(field).toArray();
            for (const QJsonValue &iv : arr) {
                QString ipStr;
                if (iv.isString()) {
                    ipStr = iv.toString();
                } else if (iv.isObject()) {
                    const QJsonObject io = iv.toObject();
                    if (!isV6) {
                        const quint32 a = quint32(io.value(QStringLiteral("addr")).toDouble(0));
                        if (a != 0) {
                            ipStr = QStringLiteral("%1.%2.%3.%4")
                                .arg((a >> 24) & 0xFFu).arg((a >> 16) & 0xFFu)
                                .arg((a >> 8) & 0xFFu).arg(a & 0xFFu);
                        }
                    }
                }
                if (ipStr.isEmpty() || ipStr.startsWith(QLatin1String("127.")) ||
                    ipStr.startsWith(QLatin1String("10.144.")) || ipStr == QLatin1String("::1") ||
                    ipStr.startsWith(QLatin1String("fe80:"))) continue;
                if (isV6) {
                    if (udpPort > 0) localEpUris.append(QStringLiteral("udp://[%1]:%2").arg(ipStr).arg(udpPort));
                } else {
                    if (udpPort > 0) localEpUris.append(QStringLiteral("udp://%1:%2").arg(ipStr).arg(udpPort));
                    if (tcpPort > 0) localEpUris.append(QStringLiteral("tcp://%1:%2").arg(ipStr).arg(tcpPort));
                }
            }
        };
        extractIps(QStringLiteral("interface_ipv4s"), false);
        extractIps(QStringLiteral("interface_ipv6s"), true);
        for (const QString &v6 : publicV6Addrs) {
            if (udpPort > 0) {
                const QString uri = QStringLiteral("udp://[%1]:%2").arg(v6).arg(udpPort);
                if (!localEpUris.contains(uri)) localEpUris.append(uri);
            }
        }
        if (localEpUris != m_lastBroadcastEndpoints && !localEpUris.isEmpty()) {
            m_lastBroadcastEndpoints = localEpUris;
            QJsonArray epArr;
            for (const QString &u : localEpUris) epArr.append(u);
            pushUiEvent(QJsonObject{
                {QStringLiteral("type"), QStringLiteral("local_endpoints")},
                {QStringLiteral("uris"), epArr},
            });
        }

        EasyTierTransportConfig cfgCopy;
        bool autoEscalated = false;
        {
            std::lock_guard<std::mutex> lock(m_netMutex);
            m_selfNatDifficulty = natDifficulty;
            cfgCopy = m_etConfig;
            autoEscalated = m_autoRelayEscalated;
        }
        if (cfgCopy.relayPeers != m_lastResolvedRelayPeers) {
            m_lastResolvedRelayPeers = cfgCopy.relayPeers;
            resolveRelayIpMap(cfgCopy.relayPeers, m_relayIpToHost, m_configuredRelayHosts);
        }

        const QJsonArray pairs = root.value(QStringLiteral("peer_route_pairs")).toArray();
        QHash<quint64, QString> peerIdToRemoteHost;
        QString fallbackConnectedRelay;
        for (const QJsonValue &pv : pairs) {
            const QJsonObject pair = pv.toObject();
            const QJsonObject route = pair.value(QStringLiteral("route")).toObject();
            const QJsonObject peer = pair.value(QStringLiteral("peer")).toObject();
            quint64 peerIdNum = route.value(QStringLiteral("peer_id")).toVariant().toULongLong();
            if (peerIdNum == 0) {
                peerIdNum = peer.value(QStringLiteral("peer_id")).toVariant().toULongLong();
            }
            const QJsonArray conns = peer.value(QStringLiteral("conns")).toArray();
            if (!conns.isEmpty()) {
                const QJsonObject c0 = conns.first().toObject();
                const QJsonObject tunnel = c0.value(QStringLiteral("tunnel")).toObject();
                const QJsonValue remoteVal = tunnel.value(QStringLiteral("remote_addr"));
                const QString remoteStr = remoteVal.isObject()
                    ? remoteVal.toObject().value(QStringLiteral("url")).toString()
                    : remoteVal.toString();
                const QString rawHost = extractHostFromUri(remoteStr);
                if (!rawHost.isEmpty()) {
                    const QString mappedHost = m_relayIpToHost.value(rawHost, rawHost);
                    if (peerIdNum != 0) {
                        peerIdToRemoteHost.insert(peerIdNum, mappedHost);
                    }
                    if (fallbackConnectedRelay.isEmpty() && m_configuredRelayHosts.contains(mappedHost)) {
                        fallbackConnectedRelay = mappedHost;
                    }
                }
            }
        }

        QJsonArray peersOut;
        QString activeRelayHost;
        for (const QJsonValue &pv : pairs) {
            const QJsonObject pair = pv.toObject();
            const QJsonObject route = pair.value(QStringLiteral("route")).toObject();
            const QJsonObject peer = pair.value(QStringLiteral("peer")).toObject();
            const QString hostPeer = route.value(QStringLiteral("hostname")).toString();
            if (hostPeer.isEmpty()) continue;

            const int cost = route.value(QStringLiteral("cost")).toInt(0);
            const QString routeMode = (cost <= 1) ? QStringLiteral("p2p") : QStringLiteral("relay");
            const QJsonObject pStun = route.value(QStringLiteral("stun_info")).toObject();
            const QString pNat = natTypeToString(natValToInt(pStun.value(QStringLiteral("udp_nat_type"))));
            const QString pVip = formatVirtualIpv4(route.value(QStringLiteral("ipv4_addr")));

            QString relayHost;
            if (cost > 1) {
                const quint64 nextHopId = route.value(QStringLiteral("next_hop_peer_id")).toVariant().toULongLong();
                relayHost = peerIdToRemoteHost.value(nextHopId);
                if (relayHost.isEmpty()) {
                    relayHost = fallbackConnectedRelay;
                }
                if (activeRelayHost.isEmpty() && !relayHost.isEmpty()) {
                    activeRelayHost = relayHost;
                }
            }

            QString proto;
            int latMs = route.value(QStringLiteral("path_latency")).toInt(-1);
            double loss = 0.0;
            qint64 rxBytes = 0;
            qint64 txBytes = 0;
            const QJsonArray conns = peer.value(QStringLiteral("conns")).toArray();
            if (!conns.isEmpty()) {
                const QJsonObject c0 = conns.first().toObject();
                const QJsonObject tunnel = c0.value(QStringLiteral("tunnel")).toObject();
                proto = tunnel.value(QStringLiteral("tunnel_type")).toString();
                loss = c0.value(QStringLiteral("loss_rate")).toDouble(0.0);
                const QJsonObject stats = c0.value(QStringLiteral("stats")).toObject();
                const qint64 latUs = qint64(stats.value(QStringLiteral("latency_us")).toDouble(-1));
                if (latUs >= 0) latMs = int(latUs / 1000);
                rxBytes = qint64(stats.value(QStringLiteral("rx_bytes")).toDouble(0));
                txBytes = qint64(stats.value(QStringLiteral("tx_bytes")).toDouble(0));
            }
            peersOut.append(QJsonObject{
                {QStringLiteral("peerId"), hostPeer},
                {QStringLiteral("virtualIp"), pVip},
                {QStringLiteral("routeMode"), routeMode},
                {QStringLiteral("relayHost"), relayHost},
                {QStringLiteral("tunnelProto"), proto},
                {QStringLiteral("latencyMs"), latMs},
                {QStringLiteral("lossRate"), loss},
                {QStringLiteral("natType"), pNat},
                {QStringLiteral("rxBytes"), rxBytes},
                {QStringLiteral("txBytes"), txBytes},
            });
        }
        if (activeRelayHost.isEmpty()) {
            activeRelayHost = fallbackConnectedRelay;
        }

        QJsonObject statusObj;
        statusObj.insert(QStringLiteral("ready"), running);
        statusObj.insert(QStringLiteral("easytierRunning"), running);
        statusObj.insert(QStringLiteral("selfVirtualIp"), myVip.isEmpty() ? cfgCopy.selfVirtualIp : myVip);
        statusObj.insert(QStringLiteral("hostVirtualIp"), cfgCopy.hostVirtualIp);
        statusObj.insert(QStringLiteral("udpNatType"), udpNat);
        statusObj.insert(QStringLiteral("tcpNatType"), tcpNat);
        statusObj.insert(QStringLiteral("forceRelay"), cfgCopy.forceRelay);
        statusObj.insert(QStringLiteral("autoRelayEscalated"), autoEscalated);
        statusObj.insert(QStringLiteral("activeRelayHost"), activeRelayHost);
        statusObj.insert(QStringLiteral("publicIps"), publicIps);
        statusObj.insert(QStringLiteral("error"), errMsg);
        statusObj.insert(QStringLiteral("peers"), peersOut);

        const QString json = QString::fromUtf8(QJsonDocument(statusObj).toJson(QJsonDocument::Compact));
        std::lock_guard<std::mutex> lock(m_netStatusMutex);
        m_cachedNetStatusJson = json;
    }

    void dispatchIncomingFrame(const QString &fromPeerId, QByteArray &&raw)
    {
        if (raw.isEmpty()) return;
        if (quint8(raw.at(0)) == MsgCursor) {
            if (documentReady()) handleCursorFast(raw);
            return;
        }
        {
            std::lock_guard<std::mutex> lock(m_inMutex);
            m_inboundBytes += raw.size();
            m_inboundQueue.append(InboundPacket{fromPeerId, std::move(raw), false});
        }
        pushUiEvent(QJsonObject{{QStringLiteral("type"), QStringLiteral("inbound_ready")}});
    }

    // Close notifications must follow the last complete frames, even if the
    // engine is still processing the previous batch when the network drops.
    void queueDisconnect(const QString &peerId)
    {
        std::lock_guard<std::mutex> lock(m_inMutex);
        m_inboundQueue.append(InboundPacket{peerId, {}, false, true});
    }

    void runNetworkLoop()
    {
        EasyTierApi &api = EasyTierApi::instance();
        QString loadErr;
        const bool apiOk = api.ensureLoaded(&loadErr);
        if (!apiOk) {
            RPC_LOG("Collab EasyTier load failed: %s", loadErr.toUtf8().constData());
            pollEasyTierTelemetry(api, false, loadErr);
            pushUiEvent(QJsonObject{
                {QStringLiteral("type"), QStringLiteral("transport_error")},
                {QStringLiteral("error"), loadErr},
            });
            return;
        }

        bool etStarted = false;
        QString lastEtErr;
        int listenFd = -1;
        std::vector<PendingAcceptConn> pendingAccepts;
        qint64 lastInfoPollMs = 0;

        auto closeAllSockets = [&]() {
            if (listenFd >= 0) {
                close(listenFd);
                listenFd = -1;
            }
            for (auto &pa : pendingAccepts) {
                if (pa.fd >= 0) close(pa.fd);
            }
            pendingAccepts.clear();
            std::vector<QString> droppedPeers;
            {
                std::lock_guard<std::mutex> lock(m_netMutex);
                for (auto cit = m_peerConns.begin(); cit != m_peerConns.end(); ++cit) {
                    if (cit->fd >= 0) close(cit->fd);
                }
                m_peerConns.clear();
                for (auto pit = m_peers.begin(); pit != m_peers.end(); ++pit) {
                    if (pit->ctrlOpen) {
                        pit->ctrlOpen = false;
                        pit->liveOpen = false;
                        droppedPeers.push_back(pit.key());
                    }
                }
            }
            for (const QString &pid : droppedPeers) {
                queueDisconnect(pid);
                pushUiEvent(QJsonObject{
                    {QStringLiteral("type"), QStringLiteral("peer_p2p_state")},
                    {QStringLiteral("peerId"), pid},
                    {QStringLiteral("connected"), false},
                });
            }
        };

        while (!m_stopNetRequested) {
            bool doRestart = false;
            EasyTierTransportConfig cfgCopy;
            bool isHostCopy = false;
            QString hostPeerCopy;
            QString selfPeerCopy;
            QStringList endpointsToAdd;

            {
                std::lock_guard<std::mutex> lock(m_netMutex);
                if (m_needRestartEasyTier) {
                    m_needRestartEasyTier = false;
                    doRestart = true;
                }
                cfgCopy = m_etConfig;
                isHostCopy = m_isHost;
                hostPeerCopy = m_hostPeerId;
                selfPeerCopy = m_selfPeerId;
                if (!m_pendingRemoteEndpoints.isEmpty()) {
                    endpointsToAdd.swap(m_pendingRemoteEndpoints);
                }
            }

            if (doRestart) {
                closeAllSockets();
                api.retainNetworkInstance(nullptr, 0);
                etStarted = false;
                m_addedRemoteEndpoints.clear();
                m_dialRetryCount = 0;
                m_nextDialMs = 0;

                if (isHostCopy) {
                    listenFd = openHostLoopbackListener(cfgCopy.hostMeshPort, &m_actualHostMeshPort);
                    if (listenFd < 0) {
                        RPC_LOG("Collab Host listener bind failed port=%d errno=%d",
                                cfgCopy.hostMeshPort, errno);
                    } else if (m_actualHostMeshPort > 0 && m_actualHostMeshPort != cfgCopy.hostMeshPort) {
                        cfgCopy.hostMeshPort = m_actualHostMeshPort;
                        {
                            std::lock_guard<std::mutex> lock(m_netMutex);
                            m_etConfig.hostMeshPort = m_actualHostMeshPort;
                        }
                        pushUiEvent(QJsonObject{
                            {QStringLiteral("type"), QStringLiteral("host_mesh_port")},
                            {QStringLiteral("port"), m_actualHostMeshPort},
                        });
                    }
                    m_localForwardPort = 0;
                } else {
                    m_localForwardPort = allocateFreeLoopbackPort();
                }

                const QString toml = buildEasyTierToml(cfgCopy, selfPeerCopy, isHostCopy, m_localForwardPort);
                const QByteArray tomlUtf8 = toml.toUtf8();
                const int rc = api.runNetworkInstance(tomlUtf8.constData());
                if (rc == 0) {
                    etStarted = true;
                    lastEtErr.clear();
                    RPC_LOG("EasyTier started inst=%s vip=%s host=%d fwdPort=%d meshPort=%d forceRelay=%d",
                            kEasyTierInstanceName,
                            cfgCopy.selfVirtualIp.toUtf8().constData(),
                            isHostCopy ? 1 : 0,
                            m_localForwardPort,
                            cfgCopy.hostMeshPort,
                            cfgCopy.forceRelay ? 1 : 0);
                } else {
                    lastEtErr = api.lastErrorMessage();
                    RPC_LOG("EasyTier run_network_instance failed: %s", lastEtErr.toUtf8().constData());
                    pushUiEvent(QJsonObject{
                        {QStringLiteral("type"), QStringLiteral("transport_error")},
                        {QStringLiteral("error"), lastEtErr},
                    });
                }
                pollEasyTierTelemetry(api, etStarted, lastEtErr);
                lastInfoPollMs = QDateTime::currentMSecsSinceEpoch();
            }

            if (etStarted && !cfgCopy.forceRelay && !endpointsToAdd.isEmpty() && api.callJsonRpc) {
                QJsonArray connectors;
                for (const QString &u : endpointsToAdd) {
                    if (m_addedRemoteEndpoints.contains(u)) continue;
                    m_addedRemoteEndpoints.insert(u);
                    connectors.append(QJsonObject{
                        {QStringLiteral("action"), QStringLiteral("ADD")},
                        {QStringLiteral("url"), QJsonObject{{QStringLiteral("url"), u}}},
                    });
                }
                if (!connectors.isEmpty()) {
                    const QJsonObject rpcPayload{
                        {QStringLiteral("instance"), QJsonObject{
                            {QStringLiteral("instance_selector"), QJsonObject{
                                {QStringLiteral("name"), QLatin1String(kEasyTierInstanceName)}
                            }}
                        }},
                        {QStringLiteral("patch"), QJsonObject{
                            {QStringLiteral("connectors"), connectors}
                        }},
                    };
                    const QByteArray payloadBytes = QJsonDocument(rpcPayload).toJson(QJsonDocument::Compact);
                    const char *respPtr = nullptr;
                    const int rpcRc = api.callJsonRpc(
                        "api.config.ConfigRpc", "patch_config", nullptr,
                        payloadBytes.constData(), &respPtr);
                    if (respPtr) api.freeString(respPtr);
                    if (rpcRc < 0) {
                        RPC_LOG("EasyTier PatchConfig connectors warn: %s",
                                api.lastErrorMessage().toUtf8().constData());
                    }
                }
            }

            const qint64 now = QDateTime::currentMSecsSinceEpoch();

            auto maybeEscalateRelayLocked = [&](bool isHostSide) -> bool {
                m_consecutiveDialFailures++;
                const int escalateThreshold = (m_selfNatDifficulty >= 3) ? 1 : 2;
                if (isHostSide || m_etConfig.forceRelay || m_autoRelayEscalated ||
                    m_consecutiveDialFailures < escalateThreshold) {
                    return false;
                }
                m_autoRelayEscalated = true;
                m_etConfig.forceRelay = true;
                m_etConfig.enableKcpProxy = false;
                m_etConfig.latencyFirst = false;
                QStringList tcpRelays;
                for (const QString &r : m_etConfig.relayPeers) {
                    if (!r.startsWith(QLatin1String("udp://"), Qt::CaseInsensitive) &&
                        !tcpRelays.contains(r)) {
                        tcpRelays.append(r);
                    }
                }
                const QString backupRelay = QStringLiteral("tcp://public.easytier.top:11010");
                if (!tcpRelays.contains(backupRelay)) {
                    tcpRelays.append(backupRelay);
                }
                m_etConfig.relayPeers = tcpRelays;
                m_needRestartEasyTier = true;
                m_dialRetryCount = 0;
                m_nextDialMs = 0;
                m_consecutiveDialFailures = 0;
                RPC_LOG("Collab auto-escalated to forced TCP relay (natDiff=%d)", m_selfNatDifficulty);
                return true;
            };

            // Peer 主动向本地 port_forward 端口拨号连往 Host
            if (etStarted && !isHostCopy && m_localForwardPort > 0 && !hostPeerCopy.isEmpty()) {
                bool needDial = false;
                {
                    std::lock_guard<std::mutex> lock(m_netMutex);
                    auto cit = m_peerConns.constFind(hostPeerCopy);
                    if ((cit == m_peerConns.constEnd() || cit->fd < 0) && now >= m_nextDialMs) {
                        needDial = true;
                    }
                }
                if (needDial) {
                    const int sfd = socket(AF_INET, SOCK_STREAM | SOCK_NONBLOCK | SOCK_CLOEXEC, 0);
                    if (sfd >= 0) {
                        configureCollabTcpSocket(sfd);
                        sockaddr_in dst{};
                        dst.sin_family = AF_INET;
                        dst.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
                        dst.sin_port = htons(uint16_t(m_localForwardPort));
                        const int crc = connect(sfd, reinterpret_cast<const sockaddr *>(&dst), sizeof(dst));
                        if (crc == 0 || errno == EINPROGRESS) {
                            SocketPeerConn conn;
                            conn.fd = sfd;
                            conn.connecting = (crc != 0);
                            conn.handshakeDone = false;
                            conn.connectStartedMs = now;
                            conn.handshakeDeadlineMs = now + 7000;
                            if (!conn.connecting) {
                                enqueueFrameToConn(conn, buildHelloPacket(false));
                            }
                            std::lock_guard<std::mutex> lock(m_netMutex);
                            m_peerConns.insert(hostPeerCopy, std::move(conn));
                        } else {
                            close(sfd);
                            bool escalated = false;
                            {
                                std::lock_guard<std::mutex> lock(m_netMutex);
                                m_dialRetryCount++;
                                m_nextDialMs = now + qMin<qint64>(3000, 400LL * m_dialRetryCount);
                                escalated = maybeEscalateRelayLocked(isHostCopy);
                            }
                            if (escalated) {
                                pushUiEvent(QJsonObject{
                                    {QStringLiteral("type"), QStringLiteral("transport_fallback")},
                                    {QStringLiteral("mode"), QStringLiteral("relay")},
                                });
                            }
                        }
                    }
                }
            }

            // TCP backpressure when the engine thread is busy decoding.
            bool pauseRx;
            {
                std::lock_guard<std::mutex> lock(m_inMutex);
                pauseRx = m_inboundBytes >= kReceiveWindow || m_inboundQueue.size() >= 2048;
            }
            // 构建 pollfd 列表
            std::vector<pollfd> pfds;
            std::vector<QString> pfdPeerKeys;
            std::vector<int> pfdKind; // 0=wake, 1=listen, 2=pending, 3=peerConn

            if (m_wakeFd >= 0) {
                pfds.push_back(pollfd{m_wakeFd, POLLIN, 0});
                pfdPeerKeys.push_back(QString());
                pfdKind.push_back(0);
            }
            if (isHostCopy && listenFd >= 0) {
                pfds.push_back(pollfd{listenFd, POLLIN, 0});
                pfdPeerKeys.push_back(QString());
                pfdKind.push_back(1);
            }
            for (size_t i = 0; i < pendingAccepts.size(); ++i) {
                pfds.push_back(pollfd{pendingAccepts[i].fd, POLLIN, 0});
                pfdPeerKeys.push_back(QString::number(i));
                pfdKind.push_back(2);
            }
            {
                std::lock_guard<std::mutex> lock(m_netMutex);
                for (auto cit = m_peerConns.constBegin(); cit != m_peerConns.constEnd(); ++cit) {
                    if (cit->fd < 0) continue;
                    short ev = pauseRx ? 0 : POLLIN;
                    const bool blocked = cit->encodingSnapshot && !cit->tx.empty() && cit->tx.front().isEmpty();
                    if (cit->connecting || cit->hasCurTx || (!cit->tx.empty() && !blocked)) {
                        ev |= POLLOUT;
                    }
                    pfds.push_back(pollfd{cit->fd, ev, 0});
                    pfdPeerKeys.push_back(cit.key());
                    pfdKind.push_back(3);
                }
            }

            const int prc = poll(pfds.data(), nfds_t(pfds.size()), 50);
            const qint64 afterPollMs = QDateTime::currentMSecsSinceEpoch();

            if (prc > 0) {
                for (size_t i = 0; i < pfds.size(); ++i) {
                    const short rev = pfds[i].revents;
                    if (rev == 0) continue;
                    const int kind = pfdKind[i];

                    if (kind == 0) {
                        uint64_t dummy = 0;
                        while (read(m_wakeFd, &dummy, sizeof(dummy)) > 0) {}
                    } else if (kind == 1) {
                        for (;;) {
                            const int afd = accept4(listenFd, nullptr, nullptr, SOCK_NONBLOCK | SOCK_CLOEXEC);
                            if (afd < 0) break;
                            configureCollabTcpSocket(afd);
                            if (pendingAccepts.size() >= 64) {
                                close(afd);
                                continue;
                            }
                            PendingAcceptConn pa;
                            pa.fd = afd;
                            pa.acceptedAtMs = afterPollMs;
                            pendingAccepts.push_back(std::move(pa));
                        }
                    } else if (kind == 2) {
                        const int targetFd = pfds[i].fd;
                        auto it = std::find_if(pendingAccepts.begin(), pendingAccepts.end(),
                                               [targetFd](const PendingAcceptConn &p) { return p.fd == targetFd; });
                        if (it == pendingAccepts.end()) continue;
                        std::vector<QByteArray> frames;
                        const int rc = (rev & (POLLERR | POLLHUP))
                            ? -1
                            : drainSocketFrames(it->fd, it->rx, frames);
                        if (rc < 0) {
                            close(it->fd);
                            pendingAccepts.erase(it);
                            continue;
                        }
                        if (!frames.empty()) {
                            QString pid;
                            if (!extractHelloPeerId(frames[0], &pid) || pid == selfPeerCopy) {
                                close(it->fd);
                                pendingAccepts.erase(it);
                                continue;
                            }
                            SocketPeerConn newConn;
                            newConn.fd = it->fd;
                            newConn.handshakeDone = true;
                            newConn.waitingHello = true;
                            newConn.rx = std::move(it->rx);
                            pendingAccepts.erase(it);
                            enqueueFrameToConn(newConn, buildHelloPacket(false));
                            {
                                std::lock_guard<std::mutex> lock(m_netMutex);
                                if (m_removedPeers.contains(pid)) {
                                    close(newConn.fd);
                                    continue;
                                }
                                auto oldIt = m_peerConns.find(pid);
                                if (oldIt != m_peerConns.end()) {
                                    if (oldIt->fd >= 0) close(oldIt->fd);
                                    m_peerConns.erase(oldIt);
                                }
                                m_peerConns.insert(pid, std::move(newConn));
                                PeerLink &link = m_peers[pid];
                                if (link.peerId.isEmpty()) {
                                    link.peerId = pid;
                                    link.name = pid;
                                }
                                link.ctrlOpen = true;
                                link.liveOpen = true;
                                link.ctrlOpenedAtMs = afterPollMs;
                                link.lastSnapshotReqAtMs = afterPollMs;
                            }
                            pushUiEvent(QJsonObject{
                                {QStringLiteral("type"), QStringLiteral("peer_p2p_state")},
                                {QStringLiteral("peerId"), pid},
                                {QStringLiteral("connected"), true},
                            });
                            for (QByteArray &fr : frames) {
                                dispatchIncomingFrame(pid, std::move(fr));
                            }
                        }
                    } else if (kind == 3) {
                        const QString &pid = pfdPeerKeys[i];
                        bool dropConn = false;
                        bool emitConnected = false;
                        bool emitDisconnected = false;
                        bool escalated = false;
                        std::vector<QByteArray> frames;

                        {
                            std::lock_guard<std::mutex> lock(m_netMutex);
                            auto cit = m_peerConns.find(pid);
                            if (cit == m_peerConns.end() || cit->fd != pfds[i].fd) continue;

                            if (rev & POLLOUT) {
                                if (cit->connecting) {
                                    int soErr = 0;
                                    socklen_t slen = sizeof(soErr);
                                    if (getsockopt(cit->fd, SOL_SOCKET, SO_ERROR, &soErr, &slen) != 0 || soErr != 0) {
                                        dropConn = true;
                                    } else {
                                        cit->connecting = false;
                                        enqueueFrameToConn(*cit, buildHelloPacket(false));
                                    }
                                }
                                if (!dropConn && !cit->connecting) {
                                    if (flushSocketTx(*cit) < 0) {
                                        dropConn = true;
                                    }
                                }
                            }
                            if (!dropConn && (rev & POLLIN)) {
                                if (drainSocketFrames(cit->fd, cit->rx, frames) < 0) {
                                    dropConn = true;
                                } else if (!frames.empty() && !cit->handshakeDone) {
                                    cit->handshakeDone = true;
                                    PeerLink &link = m_peers[pid];
                                    if (link.peerId.isEmpty()) {
                                        link.peerId = pid;
                                        link.name = pid;
                                        link.isHostPeer = (pid == hostPeerCopy);
                                    }
                                    link.ctrlOpen = true;
                                    link.liveOpen = true;
                                    link.ctrlOpenedAtMs = afterPollMs;
                                    link.lastSnapshotReqAtMs = afterPollMs;
                                    m_dialRetryCount = 0;
                                    m_consecutiveDialFailures = 0;
                                    emitConnected = true;
                                }
                            }
                            if (!dropConn && (rev & (POLLERR | POLLHUP)) && frames.empty()) {
                                dropConn = true;
                            }
                            if (dropConn) {
                                const bool wasUnfinished = !cit->handshakeDone;
                                if (cit->fd >= 0) close(cit->fd);
                                m_peerConns.erase(cit);
                                auto lit = m_peers.find(pid);
                                if (lit != m_peers.end() && lit->ctrlOpen) {
                                    lit->ctrlOpen = false;
                                    lit->liveOpen = false;
                                    emitDisconnected = true;
                                }
                                if (!isHostCopy && pid == hostPeerCopy) {
                                    m_dialRetryCount++;
                                    m_nextDialMs = afterPollMs + qMin<qint64>(3000, 400LL * m_dialRetryCount);
                                    if (wasUnfinished) {
                                        escalated = maybeEscalateRelayLocked(isHostCopy);
                                    }
                                }
                            }
                        }

                        if (emitConnected) {
                            pushUiEvent(QJsonObject{
                                {QStringLiteral("type"), QStringLiteral("peer_p2p_state")},
                                {QStringLiteral("peerId"), pid},
                                {QStringLiteral("connected"), true},
                            });
                        }
                        for (QByteArray &fr : frames) {
                            dispatchIncomingFrame(pid, std::move(fr));
                        }
                        if (emitDisconnected) {
                            queueDisconnect(pid);
                            pushUiEvent(QJsonObject{
                                {QStringLiteral("type"), QStringLiteral("peer_p2p_state")},
                                {QStringLiteral("peerId"), pid},
                                {QStringLiteral("connected"), false},
                            });
                        }
                        if (escalated) {
                            pushUiEvent(QJsonObject{
                                {QStringLiteral("type"), QStringLiteral("transport_fallback")},
                                {QStringLiteral("mode"), QStringLiteral("relay")},
                            });
                        }
                    }
                }
            }

            // 清理超时的未认证 pending 连接以及 Peer 端等待 MsgHello 超时的连接
            for (auto it = pendingAccepts.begin(); it != pendingAccepts.end();) {
                if (afterPollMs - it->acceptedAtMs > 10000) {
                    close(it->fd);
                    it = pendingAccepts.erase(it);
                } else {
                    ++it;
                }
            }
            if (!isHostCopy && !hostPeerCopy.isEmpty()) {
                bool handshakeTimedOut = false;
                bool hadOpen = false;
                bool escalated = false;
                {
                    std::lock_guard<std::mutex> lock(m_netMutex);
                    auto cit = m_peerConns.find(hostPeerCopy);
                    if (cit != m_peerConns.end() && !cit->handshakeDone &&
                        cit->handshakeDeadlineMs > 0 && afterPollMs > cit->handshakeDeadlineMs) {
                        close(cit->fd);
                        m_peerConns.erase(cit);
                        auto lit = m_peers.find(hostPeerCopy);
                        if (lit != m_peers.end() && lit->ctrlOpen) {
                            lit->ctrlOpen = false;
                            lit->liveOpen = false;
                            hadOpen = true;
                        }
                        m_dialRetryCount++;
                        m_nextDialMs = afterPollMs + qMin<qint64>(3000, 500LL * m_dialRetryCount);
                        escalated = maybeEscalateRelayLocked(isHostCopy);
                        handshakeTimedOut = true;
                    }
                }
                if (escalated) {
                    pushUiEvent(QJsonObject{
                        {QStringLiteral("type"), QStringLiteral("transport_fallback")},
                        {QStringLiteral("mode"), QStringLiteral("relay")},
                    });
                }
                if (handshakeTimedOut && hadOpen) {
                    pushUiEvent(QJsonObject{
                        {QStringLiteral("type"), QStringLiteral("peer_p2p_state")},
                        {QStringLiteral("peerId"), hostPeerCopy},
                        {QStringLiteral("connected"), false},
                    });
                }
            }

            const qint64 telemetryIntervalMs = m_lastBroadcastEndpoints.isEmpty() ? 400 : 1500;
            if (afterPollMs - lastInfoPollMs >= telemetryIntervalMs) {
                lastInfoPollMs = afterPollMs;
                pollEasyTierTelemetry(api, etStarted, lastEtErr);
            }
        }

        closeAllSockets();
        if (etStarted) {
            api.retainNetworkInstance(nullptr, 0);
        }
    }

    // 房主短历史缓存, 用于大房间/新加入对齐增量
    QVector<QPair<quint64, QByteArray>> m_seqHistory;
    qint64 m_seqHistoryBytes = 0;

    // 本地当前绘制前像素快照 (COW) 与独立选择性撤销历史
    bool m_localStrokeActive = false;
    bool m_localStrokeLiveMuted = false;
    bool m_localStrokeUsePatch = false;
    QString m_localStrokeLayerUuid;
    int m_localSentSampleCount = 0;
    KisPaintDeviceSP m_localBeforeDev;
    QString m_localBeforeLayerUuid;
    CollabHistoryOp m_pendingLocalStrokeOp;

    QVector<CollabLocalStep> m_myUndoSteps;
    CollabLocalStep m_layerEdit;
    int m_layerEditDepth = 0;
    bool m_replayingLayers = false;
    int m_myUndoCursor = 0;
    quint32 m_nextLocalOpId = 0;

    QVector<CollabHistoryOp> m_historyOps;
    quint64 m_nextHistorySeq = 0;
    qint64 m_historyBytes = 0;
    QVector<PendingUndoReq> m_pendingUndoReqs;
    CollabUndoWatermarks m_optimisticUndoWatermarks;

    void pushUiEvent(const QJsonObject &obj)
    {
        const QString raw = QString::fromUtf8(QJsonDocument(obj).toJson(QJsonDocument::Compact));
        std::lock_guard<std::mutex> lock(m_uiMutex);
        m_uiEvents.append(raw);
    }

    void purgeIncomingLargeForPeer(const QString &peerId)
    {
        if (peerId.isEmpty()) return;
        const QString prefix = peerId + QLatin1Char(':');
        std::lock_guard<std::mutex> lock(m_largeMutex);
        for (auto it = m_incomingLarge.begin(); it != m_incomingLarge.end();) {
            if (it.key().startsWith(prefix)) {
                it = m_incomingLarge.erase(it);
            } else {
                ++it;
            }
        }
    }

    void queuePacketListLocked(SocketPeerConn &conn, const QVector<QByteArray> &packets)
    {
        for (const QByteArray &pkt : packets) enqueueFrameToConn(conn, pkt);
    }

    QVector<QByteArray> splitLargePackets(const QByteArray &bytes, bool isLive, quint32 sharedMsgId = 0)
    {
        QVector<QByteArray> out;
        if (bytes.isEmpty()) return out;
        if (isLive || bytes.size() <= kCtrlLargeChunkBytes) {
            out.append(bytes);
            return out;
        }
        const quint32 msgId = (sharedMsgId != 0) ? sharedMsgId : ++m_nextChunkMsgId;
        const quint32 totalChunks = quint32((bytes.size() + kCtrlLargeChunkBytes - 1) / kCtrlLargeChunkBytes);
        out.reserve(int(totalChunks));
        for (quint32 i = 0; i < totalChunks; ++i) {
            const int offset = int(i) * kCtrlLargeChunkBytes;
            const int len = qMin(kCtrlLargeChunkBytes, bytes.size() - offset);
            QByteArray cPkt = packMsgHeader(MsgLargeChunk);
            QDataStream cds(&cPkt, QIODevice::Append);
            cds.setByteOrder(QDataStream::LittleEndian);
            cds << msgId << totalChunks << i << QByteArray::fromRawData(bytes.constData() + offset, len);
            out.append(std::move(cPkt));
        }
        return out;
    }

    void sendBytesToPeer(const QString &peerId, const QByteArray &bytes, bool isLive)
    {
        if (bytes.isEmpty()) return;
        const QVector<QByteArray> pkts = splitLargePackets(bytes, isLive);
        {
            std::lock_guard<std::mutex> lock(m_netMutex);
            auto cit = m_peerConns.find(peerId);
            if (cit == m_peerConns.end() || cit->fd < 0) return;
            queuePacketListLocked(*cit, pkts);
        }
        wakeNetThread();
    }

    void broadcastBytes(const QByteArray &bytes, bool isLive, const QString &excludePeerId = QString())
    {
        if (bytes.isEmpty()) return;
        const quint32 sharedId = (!isLive && bytes.size() > kCtrlLargeChunkBytes) ? ++m_nextChunkMsgId : 0;
        const QVector<QByteArray> pkts = splitLargePackets(bytes, isLive, sharedId);
        bool queuedAny = false;
        {
            std::lock_guard<std::mutex> lock(m_netMutex);
            for (auto cit = m_peerConns.begin(); cit != m_peerConns.end(); ++cit) {
                if (!excludePeerId.isEmpty() && cit.key() == excludePeerId) continue;
                auto lit = m_peers.constFind(cit.key());
                if (m_isHost && lit != m_peers.constEnd() && lit->isRelayChild) continue;
                if (cit->fd < 0 || !cit->handshakeDone || cit->waitingHello || cit->wantsSnapshot) continue;
                // Transient cursor/preview data becomes stale before the file
                // finishes. Commit messages carry the full sample sequence.
                if ((cit->source || cit->encodingSnapshot) && isLive &&
                    (quint8(bytes.at(0)) == MsgCursor || quint8(bytes.at(0)) == MsgStrokeDelta)) continue;
                queuePacketListLocked(*cit, pkts);
                queuedAny = true;
            }
        }
        if (queuedAny) wakeNetThread();
    }

    void sendLivePacket(const QByteArray &bytes)
    {
        if (!documentReady()) return;
        if (m_isHost) {
            broadcastBytes(bytes, true);
        } else {
            sendBytesToPeer(m_hostPeerId, bytes, true);
        }
    }

    void emitCtrlAction(const QByteArray &innerPkt, bool orderedWithHostSeq)
    {
        if (!documentReady()) return;
        if (m_isHost) {
            if (orderedWithHostSeq) {
                const quint64 seq = ++m_hostGlobalSeq;
                m_lastAppliedSeq = seq;
                const QByteArray wrapped = wrapWithSeq(seq, innerPkt);
                rememberHostSeq(seq, wrapped);
                broadcastBytes(wrapped, false);
            } else {
                broadcastBytes(innerPkt, false);
            }
        } else {
            sendBytesToPeer(m_hostPeerId, innerPkt, false);
        }
    }

    void rememberHostSeq(quint64 seq, const QByteArray &wrapped)
    {
        m_seqHistory.append(qMakePair(seq, wrapped));
        m_seqHistoryBytes += wrapped.size();
        while (m_seqHistory.size() > kHostSeqHistoryLimit || m_seqHistoryBytes > kHostSeqHistoryBytes) {
            m_seqHistoryBytes -= m_seqHistory.first().second.size();
            m_seqHistory.removeFirst();
        }
    }

    void recomputeTopologyIfNeeded()
    {
        // 大房间 (>10 人) 自动将部分节点编入二跳转发队列 (原型先保持最多 10 人直连, >10 时通知节点)
        std::lock_guard<std::mutex> lock(m_netMutex);
        if (m_peers.size() <= kStarMaxPeers) {
            for (auto it = m_peers.begin(); it != m_peers.end(); ++it) {
                it->isRelayChild = false;
                it->relayViaPeerId.clear();
            }
        }
    }

    void handleCursorFast(const QByteArray &raw)
    {
        QDataStream ds(raw);
        ds.setByteOrder(QDataStream::LittleEndian);
        ds.setFloatingPointPrecision(QDataStream::SinglePrecision);
        quint8 type = 0;
        ds >> type;
        const QString peerId = readUtf8(ds);
        float x = 0, y = 0, sz = 20;
        quint32 col = 0;
        quint8 drawing = 0;
        ds >> x >> y >> sz >> col >> drawing;
        if (ds.status() != QDataStream::Ok || peerId.isEmpty() || peerId == m_selfPeerId) return;

        // 房主代为广播队友光标
        if (m_isHost) {
            broadcastBytes(raw, true, peerId);
        }

        QString peerName = peerId;
        {
            std::lock_guard<std::mutex> nlock(m_netMutex);
            auto it = m_peers.constFind(peerId);
            if (it != m_peers.constEnd() && !it->name.isEmpty()) peerName = it->name;
        }
        std::lock_guard<std::mutex> lock(m_cursorMutex);
        CursorEntry &c = m_cursors[peerId];
        c.peerId = peerId;
        c.name = peerName;
        c.docX = x;
        c.docY = y;
        c.brushSize = sz;
        c.colorArgb = col;
        c.isDrawing = (drawing != 0);
        c.updatedAtMs = QDateTime::currentMSecsSinceEpoch();
    }

    bool authorizeRemoteLayerOpAsHost(const QString &fromPeerId, const QByteArray &rawPkt) const
    {
        if (!m_core || !m_core->m_document || rawPkt.isEmpty()) return false;
        QDataStream ds(rawPkt);
        ds.setByteOrder(QDataStream::LittleEndian);
        ds.setFloatingPointPrecision(QDataStream::SinglePrecision);

        quint8 type = 0;
        ds >> type;
        const QString actorPeerId = readUtf8(ds);
        quint8 opKind = 0;
        ds >> opKind;
        const QString layerUuid = readUtf8(ds);
        const QString extraStr = readUtf8(ds);
        double extraVal = 0.0;
        qint32 extraInt = 0;
        ds >> extraVal >> extraInt;
        const QString ownerId = readUtf8(ds);
        quint8 perm = 0;
        ds >> perm;
        const QString aboveUuid = readUtf8(ds);
        if (ds.status() != QDataStream::Ok || type != MsgLayerOp ||
            actorPeerId.isEmpty() || actorPeerId != fromPeerId) {
            return false;
        }
        if (actorPeerId == m_hostPeerId) return true;

        auto canManage = [&](int idx) -> bool {
            if (idx <= 0 || idx >= m_core->m_layers.size()) return false;
            const auto &e = m_core->m_layers[idx];
            if (e.background) return false;
            return e.ownerPeerId.isEmpty() || e.ownerPeerId == actorPeerId;
        };
        auto canModifyProps = [&](int idx) -> bool {
            if (idx <= 0 || idx >= m_core->m_layers.size()) return false;
            const auto &e = m_core->m_layers[idx];
            if (e.background || e.locked || e.collabPermission == 2) return false;
            if (e.collabPermission == 1) return e.ownerPeerId.isEmpty() || e.ownerPeerId == actorPeerId;
            return true;
        };
        auto canDelete = [&](int idx) -> bool {
            if (idx <= 0 || idx >= m_core->m_layers.size()) return false;
            const auto &e = m_core->m_layers[idx];
            if (e.background || e.locked || e.collabPermission == 2) return false;
            return canManage(idx);
        };
        auto canInsertGroup = [&](int gIdx) -> bool {
            if (gIdx <= 0 || gIdx >= m_core->m_layers.size()) return false;
            return m_core->m_layers[gIdx].isGroup && canModifyProps(gIdx);
        };

        switch (opKind) {
        case ReverieCore::CollabLayerAddPaint:
        case ReverieCore::CollabLayerAddGroup:
        case ReverieCore::CollabLayerAddFill:
            return true;
        case ReverieCore::CollabLayerAddMask: {
            const int hostIdx = m_core->layerIndexByUuid(aboveUuid);
            return canModifyProps(hostIdx);
        }
        case ReverieCore::CollabLayerBgColor:
            return false;
        case ReverieCore::CollabLayerRemove: {
            const int idx = m_core->layerIndexByUuid(layerUuid);
            if (!canDelete(idx)) return false;
            if (m_core->m_layers[idx].isGroup) {
                const int rootDepth = m_core->m_layers[idx].depth;
                for (int k = idx + 1; k < m_core->m_layers.size() && m_core->m_layers[k].depth > rootDepth; ++k) {
                    if (!canDelete(k)) return false;
                }
            }
            return true;
        }
        case ReverieCore::CollabLayerLocked:
        case ReverieCore::CollabLayerOwnerPerm:
            return canManage(m_core->layerIndexByUuid(layerUuid));
        case ReverieCore::CollabLayerMoveRelative: {
            const int idx = m_core->layerIndexByUuid(layerUuid);
            if (!canModifyProps(idx)) return false;
            KisNode *root = m_core->m_document->rootLayer().data();
            KisNode *dstParent = root;
            if (!extraStr.isEmpty()) {
                const int pIdx = m_core->layerIndexByUuid(extraStr);
                if (pIdx >= 0) {
                    if (!canInsertGroup(pIdx)) return false;
                    dstParent = m_core->m_layers[pIdx].node;
                }
            }
            KisNode *curParent = m_core->m_layers[idx].node ? m_core->m_layers[idx].node->parent().data() : nullptr;
            if (curParent && curParent != root && curParent != dstParent) {
                const int cpIdx = m_core->indexOfNode(curParent);
                // 允许成员将自己新建的图层从受保护组移出到根层或本人组内
                const bool movingOwnOut = (m_core->m_layers[idx].ownerPeerId == actorPeerId);
                if (cpIdx >= 0 && !canInsertGroup(cpIdx) && !movingOwnOut) return false;
            }
            return true;
        }
        case ReverieCore::CollabLayerRename:
        case ReverieCore::CollabLayerVisible:
        case ReverieCore::CollabLayerAlphaLocked:
        case ReverieCore::CollabLayerOpacity:
        case ReverieCore::CollabLayerBlend:
        case ReverieCore::CollabLayerClear:
        case ReverieCore::CollabLayerClipped:
        case ReverieCore::CollabLayerAlphaInherited:
        case ReverieCore::CollabLayerColorLabel:
        case ReverieCore::CollabLayerGroupPassThrough:
        case ReverieCore::CollabLayerRemoveMask:
            return canModifyProps(m_core->layerIndexByUuid(layerUuid));
        default:
            return false;
        }
    }

    bool handleInboundPacket(const InboundPacket &pkt)
    {
        if (pkt.data.isEmpty() || m_removedPeers.contains(pkt.fromPeerId)) return false;
        // Do not accept even a delta-only HELLO on an uninitialized host.
        // Ignore in-flight packets from a prior host during a fresh join.
        if (!documentReady() && (m_isHost || pkt.fromPeerId != m_hostPeerId)) return false;
        QDataStream ds(pkt.data);
        ds.setByteOrder(QDataStream::LittleEndian);
        ds.setFloatingPointPrecision(QDataStream::SinglePrecision);
        quint8 type = 0;
        ds >> type;

        if (m_isHost && m_core->isInfiniteCanvas() && type != MsgHello) {
            std::lock_guard<std::mutex> lock(m_netMutex);
            auto peer = m_peerConns.constFind(pkt.fromPeerId);
            if (peer == m_peerConns.constEnd() || peer->incompatible || peer->waitingHello) return false;
        }

        if (!m_isHost && pkt.fromPeerId == m_hostPeerId && type != MsgHello &&
            type != MsgSnapshotBegin && type != MsgSnapshotChunk) {
            if (m_incomingSnapshot.sink) {
                auto &pending = m_incomingSnapshot;
                if (pending.deferredBytes + pkt.data.size() > kQueuedEditLimit || pending.deferred.size() >= 8192) {
                    return failSnapshot(QStringLiteral("backlog"));
                }
                pending.deferredBytes += pkt.data.size();
                pending.deferred.append(pkt);
                return false;
            }
            if (!m_hasLoadedSnapshot) return false;
        }

        if (type == MsgLargeChunk) {
            quint32 msgId = 0, totalChunks = 0, idx = 0;
            QByteArray chunk;
            ds >> msgId >> totalChunks >> idx >> chunk;
            if (ds.status() != QDataStream::Ok || totalChunks == 0 || totalChunks > 8192 || idx >= totalChunks) {
                return false;
            }
            QByteArray reassembled;
            {
                const QString key = pkt.fromPeerId + QLatin1Char(':') + QString::number(msgId);
                std::lock_guard<std::mutex> lock(m_largeMutex);
                IncomingLargeAssembly &al = m_incomingLarge[key];
                if (al.chunks.size() != int(totalChunks)) {
                    al.totalChunks = totalChunks;
                    al.chunks.resize(int(totalChunks));
                    al.receivedChunks = 0;
                }
                if (al.chunks[int(idx)].isEmpty()) {
                    al.chunks[int(idx)] = chunk;
                    al.receivedChunks++;
                }
                if (al.receivedChunks == al.totalChunks) {
                    int totalBytes = 0;
                    for (const QByteArray &part : al.chunks) totalBytes += part.size();
                    reassembled.reserve(totalBytes);
                    for (const QByteArray &part : al.chunks) reassembled.append(part);
                    m_incomingLarge.remove(key);
                }
            }
            if (reassembled.isEmpty()) return false;
            return handleInboundPacket(InboundPacket{pkt.fromPeerId, std::move(reassembled), pkt.isLiveChannel});
        }

        if (type == MsgHello) {
            const QString id = readUtf8(ds);
            const QString nameOrCmd = readUtf8(ds);
            quint32 protoVer = 0;
            quint64 peerLastSeq = 0;
            quint8 needFull = 1;
            ds >> protoVer;
            if (m_isHost && m_core->isInfiniteCanvas() && protoVer < 2) {
                // Legacy clients only understand fixed PNG layers. Never let them replay
                // a sparse room as an empty document, including on a forced snapshot.
                {
                    std::lock_guard<std::mutex> lock(m_netMutex);
                    auto peer = m_peerConns.find(pkt.fromPeerId);
                    if (peer == m_peerConns.end() || peer->incompatible) return false;
                    peer->incompatible = true;
                }
                pushUiEvent(QJsonObject{{"type", QStringLiteral("incompatible_canvas")},
                                        {"peerId", pkt.fromPeerId}});
                return false;
            }
            if (!ds.atEnd()) {
                ds >> peerLastSeq >> needFull;
            }
            if (!m_isHost && pkt.fromPeerId == m_hostPeerId) m_incomingSnapshot = {};
            if (nameOrCmd == QLatin1String("__SEND_SNAPSHOT__") && m_isHost) {
                sendDocumentSnapshotToPeer(pkt.fromPeerId);
            } else if (!id.isEmpty()) {
                {
                    std::lock_guard<std::mutex> lock(m_netMutex);
                    if (m_peers.contains(id) && !nameOrCmd.isEmpty()) {
                        m_peers[id].name = nameOrCmd;
                    }
                }
                if (m_isHost && pkt.fromPeerId != m_selfPeerId) {
                    const bool canDeltaReplay = (needFull == 0) && peerLastSeq <= m_hostGlobalSeq &&
                        (peerLastSeq == m_hostGlobalSeq ||
                         (!m_seqHistory.isEmpty() && peerLastSeq >= m_seqHistory.first().first - 1));
                    if (canDeltaReplay) {
                        {
                            std::lock_guard<std::mutex> lock(m_netMutex);
                            auto it = m_peerConns.find(pkt.fromPeerId);
                            if (it != m_peerConns.end()) it->waitingHello = false;
                        }
                        for (const auto &entry : m_seqHistory) {
                            if (entry.first > peerLastSeq) {
                                sendBytesToPeer(pkt.fromPeerId, entry.second, false);
                            }
                        }
                    } else {
                        sendDocumentSnapshotToPeer(pkt.fromPeerId);
                    }
                }
            }
            return false;
        }

        if (type == MsgSeqWrap) {
            quint64 seq = 0;
            QByteArray inner;
            ds >> seq >> inner;
            if (ds.status() != QDataStream::Ok || inner.isEmpty()) return false;
            if (seq <= m_lastAppliedSeq) return false; // 幂等防重
            m_lastAppliedSeq = seq;
            return dispatchInnerPacket(pkt.fromPeerId, inner, false);
        }

        if (type == MsgSnapshotBegin) {
            if (m_isHost || pkt.fromPeerId != m_hostPeerId) return false;
            quint32 totalBytes = 0, totalChunks = 0;
            QByteArray sha256;
            m_hasLoadedSnapshot = false;
            m_incomingSnapshot = {};
            ds >> m_incomingSnapshot.docSeq >> totalBytes >> totalChunks >> sha256;
            auto sink = std::make_unique<collab_snapshot::Sink>(m_cacheDir + QStringLiteral("/join-XXXXXX.revp"));
            if (ds.status() != QDataStream::Ok || !sink->start(totalBytes, totalChunks, sha256)) {
                return failSnapshot(QStringLiteral("snapshot_begin"));
            }
            m_incomingSnapshot.sink = std::move(sink);
            pushUiEvent(QJsonObject{
                {"type", QStringLiteral("snapshot_progress")}, {"received", 0}, {"total", int(totalChunks)},
            });
            return false;
        }

        if (type == MsgSnapshotChunk) {
            auto &sink = m_incomingSnapshot.sink;
            if (m_isHost || pkt.fromPeerId != m_hostPeerId || !sink) return false;
            quint32 idx = 0;
            QByteArray chunk;
            ds >> idx >> chunk;
            if (ds.status() != QDataStream::Ok || !sink->append(idx, chunk)) {
                return failSnapshot(QStringLiteral("snapshot_write"));
            }
            if (sink->received() == sink->total()) return finalizeIncomingSnapshot();
            if (sink->received() % 16 == 0) {
                pushUiEvent(QJsonObject{
                    {"type", QStringLiteral("snapshot_progress")},
                    {"received", int(sink->received())}, {"total", int(sink->total())},
                });
            }
            return false;
        }

        if (type == MsgBrushReq) {
            const QString reqPeer = readUtf8(ds);
            const QString md5 = readUtf8(ds);
            const QByteArray bytes = m_presetBytesCache.value(md5);
            if (!bytes.isEmpty() && !reqPeer.isEmpty()) {
                sendBrushChunks(reqPeer, md5, bytes);
            }
            return false;
        }

        if (type == MsgBrushChunk) {
            const QString md5 = readUtf8(ds);
            quint32 totalBytes = 0, totalChunks = 0, idx = 0;
            QByteArray chunk;
            ds >> totalBytes >> totalChunks >> idx >> chunk;
            if (md5.isEmpty() || totalChunks == 0 || idx >= totalChunks) return false;
            IncomingBrushAssembly &ab = m_incomingBrushes[md5];
            if (ab.chunks.size() != int(totalChunks)) {
                ab.presetMd5 = md5;
                ab.totalBytes = totalBytes;
                ab.totalChunks = totalChunks;
                ab.chunks.resize(int(totalChunks));
                ab.receivedChunks = 0;
            }
            if (ab.chunks[int(idx)].isEmpty()) {
                ab.chunks[int(idx)] = chunk;
                ab.receivedChunks++;
            }
            if (ab.receivedChunks == ab.totalChunks) {
                return finalizeIncomingBrush(md5);
            }
            return false;
        }

        if (m_isHost && type == MsgLayerOp && !authorizeRemoteLayerOpAsHost(pkt.fromPeerId, pkt.data)) {
            RPC_LOG("Collab host rejected unauthorized MsgLayerOp from=%s", pkt.fromPeerId.toUtf8().constData());
            return false;
        }

        // 若是房主收到普通成员发来的非包装包: 先定序广播再本地执行
        if (m_isHost && type != MsgStrokeDelta && type != MsgStrokeCancel && type != MsgUndoReq) {
            const quint64 seq = ++m_hostGlobalSeq;
            m_lastAppliedSeq = seq;
            const QByteArray wrapped = wrapWithSeq(seq, pkt.data);
            rememberHostSeq(seq, wrapped);
            broadcastBytes(wrapped, false, pkt.fromPeerId);
            // 也发回给发件人作为全局顺序确认
            sendBytesToPeer(pkt.fromPeerId, wrapped, false);
        } else if (m_isHost && (type == MsgStrokeDelta || type == MsgStrokeCancel)) {
            broadcastBytes(pkt.data, pkt.isLiveChannel, pkt.fromPeerId);
        }

        return dispatchInnerPacket(pkt.fromPeerId, pkt.data, pkt.isLiveChannel);
    }

    bool dispatchInnerPacket(const QString &fromPeerId, const QByteArray &raw, bool /*isLive*/)
    {
        if (raw.isEmpty()) return false;
        QDataStream ds(raw);
        ds.setByteOrder(QDataStream::LittleEndian);
        ds.setFloatingPointPrecision(QDataStream::SinglePrecision);
        quint8 type = 0;
        ds >> type;

        if (type == MsgStrokeBegin) {
            quint32 strokeId = 0, seed = 0, colorArgb = 0;
            float size = 20, opacity = 1, x = 0, y = 0, p = 1, tx = 0, ty = 0, rot = 0;
            quint8 toolMode = 0;
            const QString pId = readUtf8(ds);
            ds >> strokeId;
            const QString lUuid = readUtf8(ds);
            const QString pMd5 = readUtf8(ds);
            ds >> seed >> colorArgb >> size >> opacity >> toolMode >> x >> y >> p >> tx >> ty >> rot;
            if (ds.status() != QDataStream::Ok || pId == m_selfPeerId) return false;
            return handleStrokeBegin(pId, strokeId, lUuid, pMd5, seed, colorArgb, size, opacity, toolMode, x, y, p, tx, ty, rot);
        }

        if (type == MsgStrokeDelta) {
            const QString pId = readUtf8(ds);
            quint32 strokeId = 0, seqStart = 0;
            quint16 count = 0;
            ds >> strokeId >> seqStart >> count;
            if (ds.status() != QDataStream::Ok || pId == m_selfPeerId) return false;
            QVector<CollabSample> samples;
            samples.reserve(count);
            for (quint16 i = 0; i < count; ++i) {
                CollabSample s;
                ds >> s.x >> s.y >> s.pressure >> s.tiltX >> s.tiltY >> s.rotation >> s.timeSec;
                if (ds.status() != QDataStream::Ok) break;
                samples.append(s);
            }
            return handleStrokeSamples(pId, strokeId, seqStart, samples);
        }

        if (type == MsgStrokeCommit) {
            const QString pId = readUtf8(ds);
            quint32 strokeId = 0, total = 0;
            ds >> strokeId >> total;
            if (ds.status() != QDataStream::Ok || pId == m_selfPeerId) return false;
            QVector<CollabSample> samples;
            samples.reserve(int(qMin<quint32>(total, 32768u)));
            for (quint32 i = 0; i < total; ++i) {
                CollabSample s;
                ds >> s.x >> s.y >> s.pressure >> s.tiltX >> s.tiltY >> s.rotation >> s.timeSec;
                if (ds.status() != QDataStream::Ok) break;
                samples.append(s);
            }
            return handleStrokeCommit(pId, strokeId, samples);
        }

        if (type == MsgStrokeCancel) {
            const QString pId = readUtf8(ds);
            quint32 strokeId = 0;
            ds >> strokeId;
            if (pId == m_selfPeerId) return false;
            return cancelOneRemoteStroke(pId + QLatin1Char(':') + QString::number(strokeId));
        }

        if (type == MsgLayerOp) {
            const QString actorPeerId = readUtf8(ds);
            quint8 opKind = 0;
            ds >> opKind;
            const QString layerUuid = readUtf8(ds);
            const QString extraStr = readUtf8(ds);
            double extraVal = 0.0;
            qint32 extraInt = 0;
            ds >> extraVal >> extraInt;
            const QString ownerId = readUtf8(ds);
            quint8 perm = 0;
            ds >> perm;
            const QString aboveUuid = readUtf8(ds);
            if (ds.status() != QDataStream::Ok || actorPeerId == m_selfPeerId) return false;
            return applyRemoteLayerOp(opKind, layerUuid, extraStr, extraVal, extraInt, ownerId, perm, aboveUuid);
        }

        if (type == MsgTilePatch) {
            const QString actorPeerId = readUtf8(ds);
            const QString layerUuid = readUtf8(ds);
            qint32 x = 0, y = 0, w = 0, h = 0;
            quint8 codec = 0;
            QByteArray compressed;
            ds >> x >> y >> w >> h >> codec >> compressed;
            quint32 clientOpId = 0;
            quint8 isEraserLike = 0;
            if (!ds.atEnd()) ds >> clientOpId;
            if (!ds.atEnd()) ds >> isEraserLike;
            if (ds.status() != QDataStream::Ok || actorPeerId == m_selfPeerId) return false;
            return applyRemoteTilePatchAndRecord(
                actorPeerId, clientOpId, isEraserLike != 0, layerUuid, QRect(x, y, w, h), compressed);
        }

        if (type == MsgUndoReq) {
            const QString requesterPeerId = readUtf8(ds);
            quint32 clientOpId = 0;
            quint8 isRedo = 0;
            ds >> clientOpId >> isRedo;
            if (ds.status() != QDataStream::Ok || !m_isHost || requesterPeerId.isEmpty() || clientOpId == 0) {
                return false;
            }
            const QString key = requesterPeerId + QLatin1Char(':') + QString::number(clientOpId);
            if (m_remoteStrokes.contains(key)) {
                // 该笔画仍在等待 .kpp 或 commit 完成，入队后在 commitRemoteSession 结束时立刻补执行
                m_pendingUndoReqs.append(PendingUndoReq{requesterPeerId, clientOpId, isRedo != 0});
                return false;
            }
            return executeSelectiveUndoRedo(requesterPeerId, clientOpId, isRedo != 0, /*broadcastResult=*/true);
        }

        if (type == MsgUndoPatch) {
            const QString targetAuthor = readUtf8(ds);
            quint32 targetClientOpId = 0;
            quint8 isRedo = 0;
            ds >> targetClientOpId >> isRedo;
            const QString layerUuid = readUtf8(ds);
            qint32 x = 0, y = 0, w = 0, h = 0;
            quint8 codec = 0;
            QByteArray compressed;
            ds >> x >> y >> w >> h >> codec >> compressed;
            if (ds.status() != QDataStream::Ok) return false;

            const QRect patchRect(x, y, w, h);
            bool skipOverwrite = false;
            const auto watermark = targetAuthor == m_selfPeerId
                ? m_optimisticUndoWatermarks.consume(targetClientOpId, isRedo != 0) : std::nullopt;
            if (watermark) {
                // A wet brush can already have written pixels before pen-up adds
                // its history entry. Keep the locally applied undo under that stroke.
                if (m_localStrokeActive && m_localStrokeSeq > *watermark && m_localStrokeLayerUuid == layerUuid) {
                    const int margin = qMax(int(m_core->m_brushSize * 2.0), 32) + 16;
                    skipOverwrite = m_core->m_mirrorLiveStarted || m_core->m_accumulatedStrokeBounds
                        .toAlignedRect().adjusted(-margin, -margin, margin, margin).intersects(patchRect);
                }
                for (const CollabHistoryOp &op : m_historyOps) {
                    if (!op.undone && op.authorPeerId == m_selfPeerId &&
                        op.clientOpId > *watermark && op.layerUuid == layerUuid &&
                        op.rect.intersects(patchRect)) {
                        skipOverwrite = true;
                        break;
                    }
                }
            }
            const bool ok = skipOverwrite
                ? true
                : applyCompressedPatchToLayer(layerUuid, patchRect, compressed);
            syncPassiveOpUndoFlag(targetAuthor, targetClientOpId, isRedo != 0, layerUuid);
            if (ok) {
                if (targetAuthor != m_selfPeerId) protectRemoteEdit(layerUuid);
                pushUiEvent(QJsonObject{{"type", QStringLiteral("layers_changed")}});
            }
            return ok;
        }

        return false;
    }

    void sendDocumentSnapshotToPeer(const QString &peerId)
    {
        std::lock_guard<std::mutex> lock(m_netMutex);
        auto it = m_peerConns.find(peerId);
        if (it == m_peerConns.end() || it->source || it->encodingSnapshot) return;
        it->waitingHello = false;
        it->wantsSnapshot = true;
        m_snapshotRequested = true;
    }

    void servePendingSnapshots()
    {
        // These previews write temporary pixels into the document. A cancel
        // has no sequence number, so a peer could never roll them back.
        if (!m_isHost || !documentReady() || !m_core->m_document || m_snapshotTempPath.isEmpty() ||
            m_localStrokeActive || m_layerEditDepth || m_core->m_drawing || m_core->pluginStrokeIsOpen() ||
            m_core->m_fillPreview.active || m_core->filterPreviewActive() || m_core->m_liquifyTxnActive ||
            m_core->m_backgroundColorDragging || m_core->isTransformPreviewOpen()) return;
        // Remote previews are absent from the stored document. Recreate only
        // their opening packet; the commit already carries every sample.
        QVector<QByteArray> starts;
        for (const auto *s : std::as_const(m_remoteStrokes)) {
            if (s->allSamples.isEmpty()) continue;
            const auto &p = s->allSamples.first();
            QByteArray pkt = packMsgHeader(MsgStrokeBegin);
            QDataStream ds(&pkt, QIODevice::Append);
            ds.setByteOrder(QDataStream::LittleEndian);
            ds.setFloatingPointPrecision(QDataStream::SinglePrecision);
            writeUtf8(ds, s->peerId);
            ds << s->strokeId;
            writeUtf8(ds, s->layerUuid);
            writeUtf8(ds, s->presetMd5);
            ds << s->seed << quint32(s->color.rgba()) << float(s->brushSize) << float(s->opacity)
               << quint8(s->toolMode) << p.x << p.y << p.pressure << p.tiltX << p.tiltY << p.rotation;
            starts.append(std::move(pkt));
            if (s->committed) {
                // The host still awaits the brush. Its snapshot cannot contain this commit yet.
                QByteArray commit = packMsgHeader(MsgStrokeCommit);
                QDataStream end(&commit, QIODevice::Append);
                end.setByteOrder(QDataStream::LittleEndian);
                end.setFloatingPointPrecision(QDataStream::SinglePrecision);
                writeUtf8(end, s->peerId);
                end << s->strokeId << quint32(s->allSamples.size());
                for (const auto &sample : std::as_const(s->allSamples)) {
                    end << sample.x << sample.y << sample.pressure << sample.tiltX << sample.tiltY
                        << sample.rotation << sample.timeSec;
                }
                starts.append(splitLargePackets(commit, false));
            }
        }

        const auto sequence = m_hostGlobalSeq;
        auto job = std::make_shared<SnapshotJob>();
        if (auto cached = m_lastSnapshot.lock(); cached && cached->sequence == sequence) {
            job->source = std::move(cached);
            job->done.store(true);
        } else {
            // Capture COW layer devices here. The encoder and hash reader never access
            // the core or session, which may already be gone when the job finishes.
            const auto path = m_snapshotTempPath + QUuid::createUuid().toString(QUuid::Id128) + ".revp";
            if (!m_core->saveRevpAsyncImpl(path, {}, {}, [job, path, sequence](bool ok) {
                if (ok) job->source = collab_snapshot::Source::takeFile(path, sequence);
                if (!QFile::remove(path)) job->source.reset();
                job->done.store(true, std::memory_order_release);
            })) return; // keep the request pending while a local save is running
        }

        m_snapshotRequested = false;
        m_encoding = job;
        {
            std::lock_guard<std::mutex> lock(m_netMutex);
            for (auto &conn : m_peerConns) {
                if (!conn.wantsSnapshot) continue;
                conn.wantsSnapshot = false;
                conn.encodingSnapshot = true;
                conn.tx.emplace_back(); // reserve the snapshot position before subsequent edits
                queuePacketListLocked(conn, starts);
            }
        }
        if (job->done.load(std::memory_order_acquire)) finishSnapshotEncoding();
    }

    void finishSnapshotEncoding()
    {
        const auto job = std::move(m_encoding);
        const auto &source = job->source;
        QByteArray begin;
        if (source) {
            if (job->reusable) m_lastSnapshot = source;
            begin = packMsgHeader(MsgSnapshotBegin);
            QDataStream ds(&begin, QIODevice::Append);
            ds.setByteOrder(QDataStream::LittleEndian);
            ds << source->sequence << source->size << collab_snapshot::chunkCount(source->size) << source->digest;
        }
        {
            std::lock_guard<std::mutex> lock(m_netMutex);
            for (auto &conn : m_peerConns) {
                if (!conn.encodingSnapshot) continue;
                conn.encodingSnapshot = false;
                auto marker = std::find(conn.tx.begin(), conn.tx.end(), QByteArray());
                if (!source || marker == conn.tx.end()) {
                    // Do not deliver deltas without their base image.
                    shutdown(conn.fd, SHUT_RDWR);
                    continue;
                }
                conn.source = source;
                conn.nextChunk = 0;
                conn.queuedBytes += begin.size();
                conn.tx.insert(marker, begin);
            }
        }
        wakeNetThread();
    }

    bool failSnapshot(const QString &reason)
    {
        m_incomingSnapshot = {};
        m_hasLoadedSnapshot = false;
        pushUiEvent(QJsonObject{{"type", QStringLiteral("snapshot_progress")}, {"received", 0}, {"total", 0}});
        pushUiEvent(QJsonObject{{"type", QStringLiteral("snapshot_error")}, {"reason", reason}});
        return false;
    }

    bool finalizeIncomingSnapshot()
    {
        // Keep the file and buffered edits alive through the document switch.
        auto incoming = std::move(m_incomingSnapshot);
        m_incomingSnapshot = {};
        const QString path = incoming.sink->finish();
        if (path.isEmpty()) return failSnapshot(QStringLiteral("checksum"));
        // Release transactions while their original image is still alive.
        m_core->cancelFillPreview();
        m_core->cancelSelectionPreview();
        if (m_core->isTransformPreviewOpen()) m_core->cancelTransformPreview();
        if (m_core->m_liquifyTxnActive) m_core->liquifyCancel();
        if (m_core->pluginStrokeIsOpen()) m_core->pluginStrokeCancel();
        if (m_core->filterPreviewActive()) {
            QVector<int> indices;
            for (const auto &backup : std::as_const(m_core->m_filterBackups)) indices.append(backup.index);
            m_core->cancelFilterMulti(indices);
        }
        const bool prevUndo = m_core->m_undoCaptureEnabled;
        m_core->m_undoCaptureEnabled = false;
        const bool loaded = m_core->loadRevp(path);
        m_core->m_undoCaptureEnabled = prevUndo;
        if (!loaded) return failSnapshot(QStringLiteral("load_revp"));
        clearDocumentBoundState(/*preserveOperationIds=*/true);
        m_core->m_collabPendingSamples.clear();
        m_core->m_strokeParamsDragStarts.clear();
        m_core->m_backgroundColorDragging = false;
        purgeIncomingLargeForPeer(m_hostPeerId);
        m_core->trimMemory(false);

        m_lastAppliedSeq = incoming.docSeq;
        m_hasLoadedSnapshot = true;
        // A snapshot already in flight can predate the signaling result.
        shareRemovedLayers();
        m_core->m_isCollabProject = true;
        m_core->m_collabRoomCode = m_roomCode;
        m_core->m_undoCaptureEnabled = false;
        pushUiEvent(QJsonObject{
            {"type", QStringLiteral("doc_reloaded")},
            {"width", m_core->docWidth()},
            {"height", m_core->docHeight()},
            {"docSeq", qint64(incoming.docSeq)},
            {"infinite", m_core->isInfiniteCanvas()},
        });
        pushUiEvent(QJsonObject{{"type", QStringLiteral("layers_changed")}});
        for (const auto &pkt : incoming.deferred) handleInboundPacket(pkt);
        return true;
    }

    void serializeCurrentPreset(QString &outMd5, QByteArray &outBytes)
    {
        if (!m_core->m_brushPreset) return;
        QBuffer buf(&outBytes);
        if (buf.open(QIODevice::WriteOnly)) {
            m_core->m_brushPreset->saveToDevice(&buf);
            buf.close();
        }
        if (outBytes.isEmpty()) return;
        outMd5 = QString::fromLatin1(QCryptographicHash::hash(outBytes, QCryptographicHash::Md5).toHex());
        if (!m_presetBytesCache.contains(outMd5)) {
            m_presetBytesCache.insert(outMd5, outBytes);
        }
        // 写入本地 .kpp 缓存并保存独立克隆体，避免后续切换橡皮/改参数污染 m_presetCache
        const QString cachedPath = m_brushCacheDir + QLatin1Char('/') + outMd5 + QStringLiteral(".kpp");
        if (!QFile::exists(cachedPath)) {
            QFile f(cachedPath);
            if (f.open(QIODevice::WriteOnly | QIODevice::Truncate)) {
                f.write(outBytes);
                f.close();
            }
        }
        if (!m_presetCache.contains(outMd5)) {
            KisPaintOpPresetSP cloned = m_core->m_brushPreset->clone().dynamicCast<KisPaintOpPreset>();
            if (cloned) {
                if (cloned->settings()) {
                    cloned->settings()->setEraserMode(false);
                }
                m_presetCache.insert(outMd5, cloned);
            }
        }
    }

    void sendBrushChunks(const QString &targetPeerId, const QString &md5, const QByteArray &bytes)
    {
        const quint32 totalBytes = quint32(bytes.size());
        const quint32 totalChunks = quint32((bytes.size() + kBrushChunkBytes - 1) / kBrushChunkBytes);
        for (quint32 i = 0; i < totalChunks; ++i) {
            const int offset = int(i) * kBrushChunkBytes;
            const int len = qMin(kBrushChunkBytes, bytes.size() - offset);
            QByteArray pkt = packMsgHeader(MsgBrushChunk);
            QDataStream ds(&pkt, QIODevice::Append);
            ds.setByteOrder(QDataStream::LittleEndian);
            writeUtf8(ds, md5);
            ds << totalBytes << totalChunks << i << bytes.mid(offset, len);
            sendBytesToPeer(targetPeerId, pkt, false);
        }
    }

    bool finalizeIncomingBrush(const QString &md5)
    {
        IncomingBrushAssembly ab = m_incomingBrushes.take(md5);
        QByteArray full;
        full.reserve(int(ab.totalBytes));
        for (const QByteArray &c : ab.chunks) full.append(c);
        if (full.isEmpty()) return false;

        const QString path = m_brushCacheDir + QLatin1Char('/') + md5 + QStringLiteral(".kpp");
        QFile f(path);
        if (f.open(QIODevice::WriteOnly | QIODevice::Truncate)) {
            f.write(full);
            f.close();
        }
        KisPaintOpPresetSP preset = m_core->loadPresetObjectFromPath(path, md5);
        if (!preset) return false;

        m_presetCache.insert(md5, preset);
        m_presetBytesCache.insert(md5, full);

        bool dirty = false;
        QVector<QString> readyToCommit;
        for (auto it = m_remoteStrokes.begin(); it != m_remoteStrokes.end(); ++it) {
            RemoteStrokeSession *s = it.value();
            if (!s || s->presetMd5 != md5 || s->preset) continue;
            if (initRemoteStrokePainter(s, preset)) {
                QVector<CollabSample> pending = s->pendingSamples;
                s->pendingSamples.clear();
                if (!pending.isEmpty()) {
                    paintRemoteSessionSamples(s, pending);
                    dirty = true;
                }
                if (s->committed) {
                    readyToCommit.append(it.key());
                }
            }
        }
        for (const QString &k : readyToCommit) {
            if (commitRemoteSession(k)) dirty = true;
        }
        return dirty;
    }

    bool handleStrokeBegin(const QString &peerId, quint32 strokeId, const QString &layerUuid,
                           const QString &presetMd5, quint32 seed, quint32 colorArgb,
                           float brushSize, float opacity, int toolMode,
                           float x, float y, float p, float tx, float ty, float rot)
    {
        const QString key = peerId + QLatin1Char(':') + QString::number(strokeId);
        if (m_remoteStrokes.contains(key)) {
            delete m_remoteStrokes.take(key);
        }
        auto *s = new RemoteStrokeSession();
        s->key = key;
        s->peerId = peerId;
        s->strokeId = strokeId;
        s->layerUuid = layerUuid;
        s->presetMd5 = presetMd5;
        s->seed = seed;
        s->color = QColor::fromRgba(colorArgb);
        s->brushSize = qBound<qreal>(0.5, qreal(brushSize),
            m_core->isInfiniteCanvas() ? ReverieCore::infiniteBrushLimit : 1500.0);
        s->opacity = qBound<qreal>(0.0, qreal(opacity), 1.0);
        s->toolMode = toolMode;
        s->lastPos = QPointF(x, y);
        s->lastTimeSec = 0.0;
        s->lastPressure = p;
        s->lastTiltX = tx;
        s->lastTiltY = ty;
        s->lastRotation = rot;

        CollabSample s0{x, y, p, tx, ty, rot, 0.0f};
        s->allSamples.append(s0);

        m_remoteStrokes.insert(key, s);

        KisPaintOpPresetSP preset = m_presetCache.value(presetMd5);
        if (!preset && !presetMd5.isEmpty()) {
            const QString cachedPath = m_brushCacheDir + QLatin1Char('/') + presetMd5 + QStringLiteral(".kpp");
            if (QFile::exists(cachedPath)) {
                preset = m_core->loadPresetObjectFromPath(cachedPath, presetMd5);
                if (preset) m_presetCache.insert(presetMd5, preset);
            }
        }
        if (!preset) {
            if (!presetMd5.isEmpty()) {
                QByteArray req = packMsgHeader(MsgBrushReq);
                QDataStream rds(&req, QIODevice::Append);
                rds.setByteOrder(QDataStream::LittleEndian);
                writeUtf8(rds, m_selfPeerId);
                writeUtf8(rds, presetMd5);
                sendBytesToPeer(m_isHost ? peerId : m_hostPeerId, req, false);
                s->pendingSamples.append(s0);
                return false;
            }
            preset = m_core->m_brushPreset;
        }
        if (preset && initRemoteStrokePainter(s, preset)) {
            return paintRemoteSessionSamples(s, {s0});
        }
        return false;
    }

    bool preparePaintSession(RemoteStrokeSession *s,
                             const KisPaintOpPresetSP &srcPreset,
                             const KisPaintDeviceSP &baseLayerDev,
                             KisNodeSP layerNode)
    {
        if (!s || !srcPreset || !baseLayerDev || !layerNode || !m_core->m_document) return false;

        // 克隆一份独立 preset 防止远端/重放改写 size/opacity/eraserMode 污染本地或其它并发笔画
        KisPaintOpPresetSP cloned = srcPreset->clone().dynamicCast<KisPaintOpPreset>();
        s->preset = cloned ? cloned : srcPreset;

        // 严禁被复用预设上残留的 eraserMode() 劫持为橡皮擦，擦除与否完全以笔画记录的 toolMode 为准
        const bool isEraser = (s->toolMode == ReverieCore::ToolEraser);
        const QString pid = s->preset->paintOp().id();
        const bool isSmudge = (s->toolMode == ReverieCore::ToolSmudge) || (pid == QLatin1String("colorsmudge"));
        const bool readsCanvas = isSmudge || pid == QLatin1String("deformbrush") ||
                                 pid == QLatin1String("filter") || pid == QLatin1String("duplicate");

        if (s->preset->settings()) {
            s->preset->settings()->setPaintOpSize(s->brushSize);
            s->preset->settings()->setPaintOpOpacity(s->opacity);
            s->preset->settings()->setEraserMode(isEraser);
        }

        s->isFullDeviceCopy = readsCanvas;
        if (readsCanvas) {
            // COW 浅拷贝基底层像素供涂抹/液化笔刷采样
            s->previewDev = new KisPaintDevice(*baseLayerDev);
        } else {
            s->previewDev = baseLayerDev->createCompositionSourceDevice();
        }
        // 混合模式随预设一起序列化并随笔画传输, 合成 scratch 时必须沿用它:
        // 否则茶绘里任何非 normal 的笔刷混合模式在撤销/重做/历史重放后都会退化成 normal
        // (个人绘画走 Krita memento 历史, 因此不受影响) — issue #261
        QString brushCompositeOp;
        if (!isEraser && s->preset->settings()) {
            brushCompositeOp = s->preset->settings()->effectivePaintOpCompositeOp();
        }
        // 画笔层不可用的 Porter-Duff 模式 (issue #260): 协议版本号目前只发不校验, 旧版本对手端仍可能
        // 把 copy / destination-in / destination-atop 随预设送进来, 这里做与 Kotlin
        // BrushCompositeIds.forStroke 一致的等价降级, 避免重放把"方块清空"重新复现出来
        static const QHash<QString, QString> kStrokeUnsafeOps = {
            {QStringLiteral("copy"), QStringLiteral("normal")},
            {QStringLiteral("destination-atop"), QStringLiteral("behind")},
            {QStringLiteral("destination-in"), QStringLiteral("normal")},
        };
        brushCompositeOp = kStrokeUnsafeOps.value(brushCompositeOp, brushCompositeOp);
        s->previewCompositeOp = isEraser
            ? QStringLiteral("erase")
            : (brushCompositeOp.isEmpty() || brushCompositeOp == QLatin1String("erase")
                   ? QStringLiteral("normal")
                   : brushCompositeOp);

        const KoColorSpace *cs = m_core->m_document->colorSpace();
        s->painter = new KisPainter(s->previewDev);
        s->painter->setFillStyle(KisPainter::FillStyleForegroundColor);
        s->painter->setStrokeStyle(KisPainter::StrokeStyleBrush);
        s->painter->setCompositeOpId(readsCanvas && isEraser ? QStringLiteral("erase") : QStringLiteral("alphadarken"));
        s->painter->setOpacityToUnit();
        s->painter->setPaintColor(KoColor(s->color, cs));
        s->painter->setBackgroundColor(KoColor(Qt::white, cs));
        s->painter->setRunnableStrokeJobsInterface(&m_core->m_fakeExecutor);

        s->randomSource = new KisRandomSource(int(s->seed));
        s->perStrokeRandom = new KisPerStrokeRandomSource();
        s->op = KisPaintOpRegistry::instance()->paintOp(s->preset, s->painter, layerNode, m_core->m_document);
        if (!s->op) {
            s->op = new KisBrushOp(s->preset->settings(), s->painter, layerNode, m_core->m_document);
        }
        s->distance = new KisDistanceInformation(s->lastPos, 0.0);
        return s->op != nullptr;
    }

    bool initRemoteStrokePainter(RemoteStrokeSession *s, const KisPaintOpPresetSP &srcPreset)
    {
        if (!s || !srcPreset || !m_core->m_document) return false;
        const int layerIdx = m_core->layerIndexByUuid(s->layerUuid);
        if (layerIdx < 0 || layerIdx >= m_core->m_layers.size()) return false;
        KisPaintLayer *pl = dynamic_cast<KisPaintLayer *>(m_core->m_layers[layerIdx].node);
        if (!pl || !pl->paintDevice()) return false;
        return preparePaintSession(s, srcPreset, pl->paintDevice(), KisNodeSP(pl));
    }

    bool handleStrokeSamples(const QString &peerId, quint32 strokeId, quint32 seqStart, const QVector<CollabSample> &samples)
    {
        const QString key = peerId + QLatin1Char(':') + QString::number(strokeId);
        RemoteStrokeSession *s = m_remoteStrokes.value(key, nullptr);
        if (!s || samples.isEmpty()) return false;

        // A new peer may have only the start of a stroke spanning its snapshot.
        // Leave gaps for MsgStrokeCommit's complete sample list to fill in order.
        if (seqStart > quint32(s->allSamples.size())) return false;
        // 按 seqStart 追加新样本 (忽略与已收样本重叠部分)
        QVector<CollabSample> fresh;
        for (int i = 0; i < samples.size(); ++i) {
            const quint32 sampleIdx = seqStart + quint32(i);
            if (int(sampleIdx) < s->allSamples.size()) continue;
            s->allSamples.append(samples[i]);
            fresh.append(samples[i]);
        }
        if (fresh.isEmpty()) return false;

        if (!s->op) {
            s->pendingSamples.append(fresh);
            return false;
        }
        return paintRemoteSessionSamples(s, fresh, true);
    }

    bool paintRemoteSessionSamples(RemoteStrokeSession *s,
                                   const QVector<CollabSample> &samples,
                                   bool markCanvasDirty = true)
    {
        if (!s || !s->op || !s->distance || samples.isEmpty() || !m_core->m_document) return false;
        QRect segBounds;
        for (const CollabSample &cs : samples) {
            const QPointF cur(cs.x, cs.y);
            const StrokePaintSample curSample{cur, cs.pressure, cs.tiltX, cs.tiltY, cs.rotation, cs.timeSec};
            if (!s->hasStartedPaint) {
                const KisPaintInformation info = makePaintInfo(curSample, 0.0, s->randomSource, s->perStrokeRandom);
                s->op->paintAt(info, s->distance);
                s->hasStartedPaint = true;
                s->lastPos = cur;
                s->lastTimeSec = cs.timeSec;
                s->lastPressure = cs.pressure;
                s->lastTiltX = cs.tiltX;
                s->lastTiltY = cs.tiltY;
                s->lastRotation = cs.rotation;
                segBounds = QRect(int(cur.x()), int(cur.y()), 1, 1);
            } else {
                const qreal dist = std::hypot(cur.x() - s->lastPos.x(), cur.y() - s->lastPos.y());
                if (dist < 1e-3) continue;
                const StrokePaintSample prevSample{
                    s->lastPos, s->lastPressure, s->lastTiltX, s->lastTiltY, s->lastRotation, s->lastTimeSec};
                const qreal spd = reverie::speedBetween(prevSample, curSample);
                const KisPaintInformation a = makePaintInfo(prevSample, spd, s->randomSource, s->perStrokeRandom);
                const KisPaintInformation b = makePaintInfo(curSample, spd, s->randomSource, s->perStrokeRandom);
                s->op->paintLine(a, b, s->distance);
                s->lastPos = cur;
                s->lastTimeSec = cs.timeSec;
                s->lastPressure = cs.pressure;
                s->lastTiltX = cs.tiltX;
                s->lastTiltY = cs.tiltY;
                s->lastRotation = cs.rotation;
                const QRect ptR = QRect(a.pos().toPoint(), b.pos().toPoint()).normalized();
                segBounds = segBounds.isNull() ? ptR : segBounds.united(ptR);
            }
            m_core->m_fakeExecutor.flushPendingJobs(s->brushSize);
            while (true) {
                QVector<KisRunnableStrokeJobData *> jobs;
                auto res = s->op->doAsynchronousUpdate(jobs);
                reverieRunStrokeJobsBatch(jobs, s->brushSize);
                if (jobs.isEmpty() || !res.second) break;
            }
        }

        if (segBounds.isNull()) return false;
        const int margin = qMax(int(s->brushSize * 1.5), 24) + 16;
        const QRect docRect = m_core->paintingBounds();
        const QRect dirty = segBounds.adjusted(-margin, -margin, margin, margin).intersected(docRect);
        if (dirty.isEmpty()) return false;
        s->dirtyBounds = s->dirtyBounds.isNull() ? dirty : s->dirtyBounds.united(dirty);
        if (markCanvasDirty) {
            m_core->invalidateStaticUnderlayRect(dirty);
            m_core->markStrokeDirty(dirty);
        }
        return true;
    }

    bool handleStrokeCommit(const QString &peerId, quint32 strokeId, const QVector<CollabSample> &allSamples)
    {
        const QString key = peerId + QLatin1Char(':') + QString::number(strokeId);
        RemoteStrokeSession *s = m_remoteStrokes.value(key, nullptr);
        if (!s) return false;

        // 若不可靠流有丢包, 从 commit 带的完整样本补画缺失尾段
        if (allSamples.size() > s->allSamples.size()) {
            const QVector<CollabSample> missing = allSamples.mid(s->allSamples.size());
            s->allSamples = allSamples;
            if (!s->op) {
                s->pendingSamples.append(missing);
            } else {
                paintRemoteSessionSamples(s, missing, true);
            }
        }
        s->committed = true;
        if (!s->op) {
            // 仍在等 .kpp, finalizeIncomingBrush 到来后会立刻补画并提交
            return false;
        }
        return commitRemoteSession(key);
    }

    bool commitRemoteSession(const QString &key)
    {
        RemoteStrokeSession *s = m_remoteStrokes.take(key);
        if (!s) return false;
        if (m_encoding) m_encoding->reusable = false;
        m_lastSnapshot.reset(); // a missing brush can finish an earlier sequence
        bool updated = false;
        const int layerIdx = m_core->layerIndexByUuid(s->layerUuid);
        if (s->previewDev && layerIdx >= 0 && layerIdx < m_core->m_layers.size() && m_core->m_document) {
            if (KisPaintLayer *pl = dynamic_cast<KisPaintLayer *>(m_core->m_layers[layerIdx].node)) {
                if (KisPaintDeviceSP dev = pl->paintDevice()) {
                    const QRect docRect = m_core->paintingBounds();
                    QRect searchRect = s->isFullDeviceCopy && !s->dirtyBounds.isEmpty()
                        ? s->dirtyBounds.intersected(docRect)
                        : s->previewDev->exactBounds().intersected(docRect);
                    if (searchRect.isEmpty() && !s->dirtyBounds.isEmpty()) {
                        searchRect = s->dirtyBounds.intersected(docRect);
                    }
                    if (!searchRect.isEmpty()) {
                        KisPaintDeviceSP beforeClone(new KisPaintDevice(*dev));
                        const bool alphaLocked = pl->alphaLocked();
                        KisPainter gc(dev);
                        gc.setCompositeOpId(s->isFullDeviceCopy ? QString(COMPOSITE_COPY) : s->previewCompositeOp);
                        // paintOpOpacity 已作用于 previewDev，合成时保持 1.0 避免透明度平方衰减及橡皮擦不净
                        gc.setOpacityToUnit();
                        if (alphaLocked) {
                            gc.setChannelFlags(pl->channelLockFlags());
                        }
                        gc.bitBlt(searchRect.topLeft(), s->previewDev, searchRect);
                        gc.end();

                        const QRect diffRect = computeDeviceDiffRect(beforeClone, dev, searchRect);
                        if (!diffRect.isEmpty()) {
                            protectRemoteEdit(s->layerUuid);
                            const int pxSize = int(dev->pixelSize());
                            const qint64 byteCount = qint64(diffRect.width()) * diffRect.height() * pxSize;
                            if (byteCount > 0 && byteCount <= 64LL * 1024 * 1024) {
                                QByteArray rawBefore(int(byteCount), 0);
                                QByteArray rawAfter(int(byteCount), 0);
                                beforeClone->readBytes(reinterpret_cast<quint8 *>(rawBefore.data()),
                                                       diffRect.x(), diffRect.y(), diffRect.width(), diffRect.height());
                                dev->readBytes(reinterpret_cast<quint8 *>(rawAfter.data()),
                                               diffRect.x(), diffRect.y(), diffRect.width(), diffRect.height());
                                CollabHistoryOp op;
                                op.authorPeerId = s->peerId;
                                op.clientOpId = s->strokeId;
                                op.layerUuid = s->layerUuid;
                                op.rect = diffRect;
                                op.hasStrokeReplay = true;
                                op.nonStrokeEraserLike = (s->toolMode == ReverieCore::ToolEraser);
                                op.strokeAlphaLocked = alphaLocked;
                                op.presetMd5 = s->presetMd5;
                                op.seed = s->seed;
                                op.color = s->color.rgba();
                                op.brushSize = float(s->brushSize);
                                op.opacity = float(s->opacity);
                                op.toolMode = s->toolMode;
                                op.samples = s->allSamples;
                                op.beforeCompressed = qCompress(rawBefore, 4);
                                op.afterCompressed = qCompress(rawAfter, 4);
                                appendHistoryOp(op);
                            }
                        }

                        m_core->invalidateStaticUnderlayRect(searchRect);
                        m_core->markStrokeDirty(searchRect);
                        m_core->bumpLayerThumbGen(pl);
                        pushUiEvent(QJsonObject{
                            {"type", QStringLiteral("thumb_dirty")},
                            {"layerId", static_cast<qint64>(reinterpret_cast<quintptr>(pl))},
                        });
                        updated = true;
                    }
                }
            }
        }
        const QString committedPeerId = s->peerId;
        const quint32 committedStrokeId = s->strokeId;
        delete s;
        if (m_isHost && !m_pendingUndoReqs.isEmpty()) {
            for (int i = 0; i < m_pendingUndoReqs.size();) {
                const PendingUndoReq req = m_pendingUndoReqs.at(i);
                if (req.requesterPeerId == committedPeerId && req.clientOpId == committedStrokeId) {
                    m_pendingUndoReqs.removeAt(i);
                    executeSelectiveUndoRedo(req.requesterPeerId, req.clientOpId, req.isRedo, /*broadcastResult=*/true);
                } else {
                    ++i;
                }
            }
        }
        return updated;
    }

    bool cancelOneRemoteStroke(const QString &key)
    {
        RemoteStrokeSession *s = m_remoteStrokes.take(key);
        if (!s) return false;
        const QRect dirty = s->dirtyBounds;
        delete s;
        if (!dirty.isEmpty()) {
            m_core->invalidateStaticUnderlayRect(dirty);
            m_core->markStrokeDirty(dirty);
            return true;
        }
        return false;
    }

    void cancelRemoteStrokesForPeer(const QString &peerId)
    {
        QVector<QString> keys;
        for (auto it = m_remoteStrokes.cbegin(); it != m_remoteStrokes.cend(); ++it) {
            if (it.value() && it.value()->peerId == peerId) {
                keys.append(it.key());
            }
        }
        for (const QString &k : keys) {
            cancelOneRemoteStroke(k);
        }
    }

    bool applyRemoteLayerOp(quint8 opKind, const QString &layerUuid, const QString &extraStr,
                            double extraVal, int extraInt, const QString &ownerId,
                            quint8 perm, const QString &aboveUuid)
    {
        if (!m_core->m_document) return false;
        SuppressEmitGuard guard(m_core->m_collabSuppressEmit);
        const bool prevUndo = m_core->m_undoCaptureEnabled;
        m_core->m_undoCaptureEnabled = false;

        bool changed = false;
        const int savedCurrent = m_core->m_currentLayer;
        const QString savedCurrentUuid =
            (savedCurrent >= 0 && savedCurrent < m_core->m_layers.size())
                ? m_core->m_layers[savedCurrent].uuid
                : QString();

        auto bindRemoteCreatedNode = [&](int createdIdx) {
            if (createdIdx < 0 || createdIdx >= m_core->m_layers.size() || !m_core->m_layers[createdIdx].node) {
                return;
            }
            // A replacement arrives before its namesake is removed (flatten/undo).
            // Use the sender's name, including for renamed masks.
            if (!extraStr.isEmpty() && m_core->m_layers[createdIdx].name != extraStr) {
                m_core->setLayerName(createdIdx, extraStr);
            }
            std::lock_guard<std::mutex> mirrorLock(m_core->m_layerMirrorMutex);
            KisNode *n = m_core->m_layers[createdIdx].node;
            const QString oldUuid = m_core->m_layers[createdIdx].uuid;
            m_core->m_uuidToLayerIndex.remove(oldUuid);
            m_core->m_layers[createdIdx].uuid = layerUuid;
            m_core->m_layers[createdIdx].ownerPeerId = ownerId;
            m_core->m_layers[createdIdx].collabPermission = perm;
            m_core->m_uuidToLayerIndex.insert(layerUuid, createdIdx);
            reverie::setLayerProperty(n, "reverie_uuid", layerUuid);
            reverie::setLayerProperty(n, "reverie_owner", ownerId);
            reverie::setLayerProperty(n, "reverie_collab_perm", int(perm));
            changed = true;
        };

        if (opKind == ReverieCore::CollabLayerAddPaint || opKind == ReverieCore::CollabLayerAddGroup) {
            if (m_core->layerIndexByUuid(layerUuid) < 0) {
                const int aboveIdx = m_core->layerIndexByUuid(aboveUuid);
                if (aboveIdx >= 0) {
                    m_core->m_currentLayer = aboveIdx;
                } else if (!m_core->m_layers.isEmpty()) {
                    m_core->m_currentLayer = 0;
                }
                const int createdIdx = (opKind == ReverieCore::CollabLayerAddGroup)
                    ? m_core->addGroupLayer(extraStr)
                    : m_core->addLayer(extraStr);
                bindRemoteCreatedNode(createdIdx);
            }
        } else if (opKind == ReverieCore::CollabLayerAddFill) {
            if (m_core->layerIndexByUuid(layerUuid) < 0) {
                const int aboveIdx = m_core->layerIndexByUuid(aboveUuid);
                if (aboveIdx >= 0) {
                    m_core->m_currentLayer = aboveIdx;
                } else if (!m_core->m_layers.isEmpty()) {
                    m_core->m_currentLayer = 0;
                }
                if (m_core->addLayerWithType(extraStr, ReverieCore::LayerTypeFill, static_cast<quint32>(extraInt))) {
                    bindRemoteCreatedNode(m_core->m_currentLayer);
                }
            }
        } else if (opKind == ReverieCore::CollabLayerAddMask) {
            if (m_core->layerIndexByUuid(layerUuid) < 0) {
                const int hostIdx = m_core->layerIndexByUuid(aboveUuid);
                if (hostIdx > 0 && m_core->addMaskToLayer(hostIdx, ReverieCore::MaskTypeTransparency)) {
                    bindRemoteCreatedNode(m_core->m_currentLayer);
                }
            }
        } else {
            const int idx = m_core->layerIndexByUuid(layerUuid);
            if (idx >= 0 && idx < m_core->m_layers.size()) {
                switch (opKind) {
                case ReverieCore::CollabLayerRemove:
                case ReverieCore::CollabLayerRemoveMask: {
                    QStringList subtree{layerUuid};
                    const int depth = m_core->m_layers[idx].depth;
                    for (int k = idx + 1; k < m_core->m_layers.size() && m_core->m_layers[k].depth > depth; ++k) {
                        subtree.append(m_core->m_layers[k].uuid);
                    }
                    if (opKind == ReverieCore::CollabLayerRemoveMask) m_core->removeMask(idx);
                    else m_core->removeLayer(idx);
                    for (const auto &uuid : subtree) {
                        if (m_core->layerIndexByUuid(uuid) >= 0) continue;
                        protectRemoteEdit(uuid, opKind);
                        changed = true;
                    }
                    break;
                }
                case ReverieCore::CollabLayerRename:
                    m_core->setLayerName(idx, extraStr);
                    changed = true;
                    break;
                case ReverieCore::CollabLayerVisible:
                    m_core->setLayerVisible(idx, extraInt != 0);
                    changed = true;
                    break;
                case ReverieCore::CollabLayerLocked:
                    m_core->setLayerLocked(idx, extraInt != 0);
                    changed = true;
                    break;
                case ReverieCore::CollabLayerAlphaLocked:
                    m_core->setLayerAlphaLocked(idx, extraInt != 0);
                    changed = true;
                    break;
                case ReverieCore::CollabLayerOpacity:
                    m_core->setLayerOpacity(idx, extraVal);
                    changed = true;
                    break;
                case ReverieCore::CollabLayerBlend:
                    m_core->setLayerBlendMode(idx, extraStr);
                    changed = true;
                    break;
                case ReverieCore::CollabLayerOwnerPerm:
                    m_core->setLayerOwnerPeerId(idx, extraStr);
                    m_core->setLayerCollabPermission(idx, extraInt);
                    changed = true;
                    break;
                case ReverieCore::CollabLayerClear:
                    m_core->clearLayer(idx);
                    changed = true;
                    break;
                case ReverieCore::CollabLayerClipped:
                    m_core->setLayerClipped(idx, extraInt != 0);
                    changed = true;
                    break;
                case ReverieCore::CollabLayerAlphaInherited:
                    m_core->setLayerAlphaInherited(idx, extraInt != 0);
                    changed = true;
                    break;
                case ReverieCore::CollabLayerColorLabel:
                    m_core->setLayerColorLabel(idx, extraInt);
                    changed = true;
                    break;
                case ReverieCore::CollabLayerGroupPassThrough:
                    m_core->setGroupPassThrough(idx, extraInt != 0);
                    changed = true;
                    break;
                case ReverieCore::CollabLayerBgColor:
                    m_core->setBackgroundColor(static_cast<quint32>(extraInt), true);
                    changed = true;
                    break;
                case ReverieCore::CollabLayerMoveRelative: {
                    KisNodeSP node(m_core->m_layers[idx].node);
                    if (!node || m_core->m_layers[idx].background) break;
                    KisNodeSP root(m_core->m_document->rootLayer());
                    if (!root) break;
                    KisNodeSP parentNode = root;
                    if (!extraStr.isEmpty()) {
                        const int pIdx = m_core->layerIndexByUuid(extraStr);
                        if (pIdx > 0 && pIdx < m_core->m_layers.size() &&
                            m_core->m_layers[pIdx].isGroup && m_core->m_layers[pIdx].node) {
                            parentNode = m_core->m_layers[pIdx].node;
                        }
                    }
                    bool cycle = false;
                    for (KisNodeSP p = parentNode; p; p = p->parent()) {
                        if (p == node) {
                            cycle = true;
                            break;
                        }
                    }
                    if (cycle) break;

                    KisNodeSP prevSib;
                    if (!aboveUuid.isEmpty()) {
                        const int aIdx = m_core->layerIndexByUuid(aboveUuid);
                        if (aIdx >= 0 && aIdx < m_core->m_layers.size() &&
                            m_core->m_layers[aIdx].node &&
                            m_core->m_layers[aIdx].node->parent() == parentNode.data() &&
                            m_core->m_layers[aIdx].node != node.data()) {
                            prevSib = m_core->m_layers[aIdx].node;
                        }
                    }
                    if (!prevSib && !aboveUuid.isEmpty()) {
                        prevSib = parentNode->lastChild();
                        if (prevSib == node) {
                            prevSib = prevSib ? prevSib->prevSibling() : KisNodeSP();
                        }
                    }
                    if (parentNode == root && !prevSib && !m_core->m_layers.isEmpty() &&
                        m_core->m_layers[0].background && m_core->m_layers[0].node) {
                        prevSib = m_core->m_layers[0].node;
                    }
                    if (node->parent() != parentNode.data() || node->prevSibling() != prevSib.data()) {
                        ScopedImageBarrierLock barrier(m_core->m_document);
                        KisImageLayerMoveCommand moveCmd(m_core->m_document, node, parentNode, prevSib);
                        moveCmd.redo();
                        m_core->syncLayersFromImage();
                        barrier.release();
                        m_core->recompositeProjection();
                        m_core->markDirty();
                        changed = true;
                    }
                    break;
                }
                default:
                    break;
                }
            }
        }

        if (!savedCurrentUuid.isEmpty()) {
            const int restoredIdx = m_core->layerIndexByUuid(savedCurrentUuid);
            if (restoredIdx >= 0 && restoredIdx < m_core->m_layers.size()) {
                m_core->m_currentLayer = restoredIdx;
            }
        }
        if (m_core->m_currentLayer >= m_core->m_layers.size()) {
            m_core->m_currentLayer = qMax(0, m_core->m_layers.size() - 1);
        }
        m_core->m_undoCaptureEnabled = prevUndo;
        if (changed) {
            if (m_removedPeers.contains(ownerId) || m_removedPeers.contains(extraStr)) shareRemovedLayers();
            if (opKind != ReverieCore::CollabLayerRemove && opKind != ReverieCore::CollabLayerRemoveMask) {
                protectRemoteEdit(layerUuid, opKind);
                const int idx = m_core->layerIndexByUuid(layerUuid);
                if (idx > 0 && m_core->m_layers[idx].depth > 0) {
                    const int p = m_core->indexOfNode(m_core->m_layers[idx].node->parent().data());
                    if (p > 0) protectRemoteEdit(m_core->m_layers[p].uuid);
                }
            }
            pushUiEvent(QJsonObject{{"type", QStringLiteral("layers_changed")}});
        }
        return changed;
    }

    bool hasOpenHostCtrl()
    {
        if (m_isHost || m_hostPeerId.isEmpty()) return false;
        std::lock_guard<std::mutex> lock(m_netMutex);
        auto it = m_peers.constFind(m_hostPeerId);
        auto cit = m_peerConns.constFind(m_hostPeerId);
        return it != m_peers.constEnd() && it->ctrlOpen &&
               cit != m_peerConns.constEnd() && cit->fd >= 0 && cit->handshakeDone;
    }

    void emitUndoReq(quint32 clientOpId, bool isRedo)
    {
        QByteArray pkt = packMsgHeader(MsgUndoReq);
        QDataStream ds(&pkt, QIODevice::Append);
        ds.setByteOrder(QDataStream::LittleEndian);
        writeUtf8(ds, m_selfPeerId);
        ds << quint32(clientOpId) << quint8(isRedo ? 1 : 0);
        emitCtrlAction(pkt, /*orderedWithHostSeq=*/true);
    }

    void emitTilePatchPacket(const QString &layerUuid,
                             const QRect &rect,
                             const QByteArray &compressed,
                             quint32 clientOpId,
                             bool isEraserLike)
    {
        QByteArray pkt = packMsgHeader(MsgTilePatch);
        QDataStream ds(&pkt, QIODevice::Append);
        ds.setByteOrder(QDataStream::LittleEndian);
        writeUtf8(ds, m_selfPeerId);
        writeUtf8(ds, layerUuid);
        ds << qint32(rect.x()) << qint32(rect.y()) << qint32(rect.width()) << qint32(rect.height())
           << quint8(1) << compressed << quint32(clientOpId) << quint8(isEraserLike ? 1 : 0);
        emitCtrlAction(pkt, /*orderedWithHostSeq=*/true);
    }

    void emitUndoPatchPacket(const QString &targetAuthor,
                             quint32 targetClientOpId,
                             bool isRedo,
                             const QString &layerUuid,
                             const QRect &rect,
                             const QByteArray &compressed)
    {
        QByteArray pkt = packMsgHeader(MsgUndoPatch);
        QDataStream ds(&pkt, QIODevice::Append);
        ds.setByteOrder(QDataStream::LittleEndian);
        writeUtf8(ds, targetAuthor);
        ds << quint32(targetClientOpId) << quint8(isRedo ? 1 : 0);
        writeUtf8(ds, layerUuid);
        ds << qint32(rect.x()) << qint32(rect.y()) << qint32(rect.width()) << qint32(rect.height())
           << quint8(1) << compressed;
        emitCtrlAction(pkt, /*orderedWithHostSeq=*/true);
    }

    static qint64 localStepApproxBytes(const CollabLocalStep &step)
    {
        qint64 bytes = 64;
        if (step.layers) bytes += step.layers->retainedBytes;
        for (const auto &sub : step.ops) bytes += sub.bytes;
        return bytes;
    }

    void pushMyUndoStep(quint32 clientOpId, const QVector<CollabLocalSubOp> &ops,
                        std::shared_ptr<CollabLayerHistory> layers = {})
    {
        if (ops.isEmpty() && !layers) return;
        if (m_myUndoCursor < m_myUndoSteps.size()) {
            m_myUndoSteps.resize(m_myUndoCursor);
            purgeAuthorRedoOps(m_selfPeerId);
        }
        CollabLocalStep step;
        step.clientOpId = clientOpId;
        step.ops = ops;
        step.layers = std::move(layers);
        m_myUndoSteps.append(std::move(step));
        while (m_myUndoSteps.size() > kUndoCap) {
            m_myUndoSteps.removeFirst();
        }
        qint64 totalBytes = 0;
        for (const CollabLocalStep &s : m_myUndoSteps) {
            totalBytes += localStepApproxBytes(s);
        }
        while (totalBytes > kLocalUndoMaxBytes && m_myUndoSteps.size() > 8) {
            totalBytes -= localStepApproxBytes(m_myUndoSteps.first());
            m_myUndoSteps.removeFirst();
        }
        m_myUndoCursor = m_myUndoSteps.size();
    }

    // Keep unrelated personal history. Undoing an add (or redoing a delete)
    // must never take another participant's subsequent work with it.
    void protectRemoteEdit(const QString &uuid, int kind = -1)
    {
        const bool removed = kind == ReverieCore::CollabLayerRemove || kind == ReverieCore::CollabLayerRemoveMask;
        const int count = m_myUndoSteps.size();
        for (int i = m_myUndoSteps.size() - 1; i >= 0; --i) {
            const auto &step = m_myUndoSteps.at(i);
            const bool redo = i >= m_myUndoCursor;
            bool conflict = step.layers && step.layers->wouldRemove(uuid, redo);
            if (step.layers && kind >= 0 && !conflict) {
                const auto &dest = redo ? step.layers->after : step.layers->before;
                for (const auto &item : dest.items) {
                    if ((removed && (item.uuid == uuid || item.parent == uuid)) ||
                        (item.uuid == uuid && ((item.move && kind == ReverieCore::CollabLayerMoveRelative) ||
                         (item.restoreOpacity && kind == ReverieCore::CollabLayerOpacity) ||
                         (item.restoreClip && kind == ReverieCore::CollabLayerClipped)))) {
                        conflict = true;
                        break;
                    }
                }
            }
            if (removed && !conflict) {
                for (const auto &op : step.ops) {
                    if (op.layerUuid == uuid) { conflict = true; break; }
                }
            }
            if (!conflict) continue;
            m_myUndoSteps.removeAt(i);
            if (!redo) --m_myUndoCursor;
        }
        // Remote strokes normally only invalidate thumbnails. Refresh the two
        // history counters as well if the next undo or redo has changed.
        if (kind < 0 && m_myUndoSteps.size() != count) {
            pushUiEvent(QJsonObject{{"type", QStringLiteral("layers_changed")}});
        }
    }

    void purgeAuthorRedoOps(const QString &authorPeerId)
    {
        for (int i = m_historyOps.size() - 1; i >= 0; --i) {
            if (m_historyOps.at(i).undone && m_historyOps.at(i).authorPeerId == authorPeerId) {
                m_historyBytes -= m_historyOps.at(i).approxBytes();
                m_historyOps.removeAt(i);
            }
        }
        if (m_historyBytes < 0) m_historyBytes = 0;
    }

    void pruneHistoryIfNeeded()
    {
        while (m_historyOps.size() > kHistoryCap || (m_historyBytes > kHistoryMaxBytes && m_historyOps.size() > 8)) {
            const QString firstAuthor = m_historyOps.first().authorPeerId;
            const quint32 firstOpId = m_historyOps.first().clientOpId;
            // Never evict the first tiles of a single operation still being appended.
            if (firstAuthor == m_historyOps.last().authorPeerId && firstOpId == m_historyOps.last().clientOpId) break;
            while (!m_historyOps.isEmpty() &&
                   m_historyOps.first().authorPeerId == firstAuthor &&
                   m_historyOps.first().clientOpId == firstOpId) {
                m_historyBytes -= m_historyOps.first().approxBytes();
                m_historyOps.removeFirst();
            }
            if (firstAuthor == m_selfPeerId) {
                for (int i = m_myUndoSteps.size() - 1; i >= 0; --i) {
                    if (m_myUndoSteps.at(i).clientOpId == firstOpId) {
                        m_myUndoSteps.removeAt(i);
                        if (i < m_myUndoCursor && m_myUndoCursor > 0) {
                            --m_myUndoCursor;
                        }
                    }
                }
                if (m_myUndoCursor > m_myUndoSteps.size()) {
                    m_myUndoCursor = m_myUndoSteps.size();
                }
            }
        }
        if (m_historyBytes < 0) m_historyBytes = 0;
    }

    void appendHistoryOp(CollabHistoryOp &op)
    {
        purgeAuthorRedoOps(op.authorPeerId);
        op.seq = ++m_nextHistorySeq;
        op.undone = false;
        m_historyBytes += op.approxBytes();
        m_historyOps.append(op);
        pruneHistoryIfNeeded();
    }

    void syncPassiveOpUndoFlag(const QString &authorPeerId, quint32 clientOpId, bool isRedo, const QString &layerUuid)
    {
        for (CollabHistoryOp &op : m_historyOps) {
            if (op.authorPeerId == authorPeerId && op.clientOpId == clientOpId && op.layerUuid == layerUuid) {
                op.undone = !isRedo;
            }
        }
    }

    KisPaintOpPresetSP resolvePresetForReplay(const QString &md5)
    {
        KisPaintOpPresetSP preset = m_presetCache.value(md5);
        if (!preset && !md5.isEmpty()) {
            const QString cachedPath = m_brushCacheDir + QLatin1Char('/') + md5 + QStringLiteral(".kpp");
            if (QFile::exists(cachedPath)) {
                preset = m_core->loadPresetObjectFromPath(cachedPath, md5);
                if (preset) {
                    if (preset->settings()) preset->settings()->setEraserMode(false);
                    m_presetCache.insert(md5, preset);
                }
            }
        }
        if (!preset && m_core->m_brushPreset) {
            KisPaintOpPresetSP fallback = m_core->m_brushPreset->clone().dynamicCast<KisPaintOpPreset>();
            if (fallback && fallback->settings()) {
                fallback->settings()->setEraserMode(false);
            }
            preset = fallback ? fallback : m_core->m_brushPreset;
        }
        return preset;
    }

    bool replayCollabStrokeIntoDevice(KisPaintDeviceSP workingDev,
                                      KisNodeSP layerNode,
                                      const CollabHistoryOp &op,
                                      const QRect &clipRect)
    {
        if (!workingDev || !layerNode || !m_core->m_document || op.samples.isEmpty() || clipRect.isEmpty()) {
            return false;
        }
        KisPaintOpPresetSP preset = resolvePresetForReplay(op.presetMd5);
        if (!preset) return false;

        RemoteStrokeSession tmp;
        tmp.layerUuid = op.layerUuid;
        tmp.presetMd5 = op.presetMd5;
        tmp.seed = op.seed;
        tmp.color = QColor::fromRgba(op.color);
        tmp.brushSize = qBound<qreal>(0.5, qreal(op.brushSize),
            m_core->isInfiniteCanvas() ? ReverieCore::infiniteBrushLimit : 1500.0);
        tmp.opacity = qBound<qreal>(0.0, qreal(op.opacity), 1.0);
        tmp.toolMode = op.toolMode;
        const CollabSample &firstSample = op.samples.first();
        tmp.lastPos = QPointF(firstSample.x, firstSample.y);
        tmp.lastTimeSec = double(firstSample.timeSec);
        tmp.lastPressure = firstSample.pressure;
        tmp.lastTiltX = firstSample.tiltX;
        tmp.lastTiltY = firstSample.tiltY;
        tmp.lastRotation = firstSample.rotation;

        if (!preparePaintSession(&tmp, preset, workingDev, layerNode)) {
            return false;
        }
        RPC_LOG("RPC collabReplay opId=%u preset=%s composite=%s samples=%d",
                op.clientOpId,
                op.presetMd5.toUtf8().constData(),
                tmp.previewCompositeOp.toUtf8().constData(),
                int(op.samples.size()));
        paintRemoteSessionSamples(&tmp, op.samples, false);

        const QRect ext = tmp.isFullDeviceCopy
            ? clipRect
            : tmp.previewDev->exactBounds().intersected(clipRect);
        if (ext.isEmpty()) {
            return false;
        }
        KisPaintLayer *pl = dynamic_cast<KisPaintLayer *>(layerNode.data());
        KisPainter gc(workingDev);
        gc.setCompositeOpId(tmp.isFullDeviceCopy ? QString(COMPOSITE_COPY) : tmp.previewCompositeOp);
        // paintOpOpacity 已在 preparePaintSession 作用于 previewDev，合成回 workingDev 时用 1.0
        gc.setOpacityToUnit();
        if (op.strokeAlphaLocked && pl) {
            gc.setChannelFlags(pl->channelLockFlags());
        }
        gc.bitBlt(ext.topLeft(), tmp.previewDev, ext);
        gc.end();
        return true;
    }

    bool replayNonStrokeOpIntoDevice(KisPaintDeviceSP workingDev,
                                      CollabHistoryOp &op,
                                      const QByteArray &oldBeforeRaw,
                                      const QByteArray &oldAfterRaw)
    {
        if (!workingDev || op.rect.isEmpty()) return false;
        const int pxSize = int(workingDev->pixelSize());
        const int pxCount = op.rect.width() * op.rect.height();
        const int expected = pxCount * pxSize;
        if (expected <= 0 || oldBeforeRaw.size() != expected || oldAfterRaw.size() != expected) {
            return false;
        }

        QByteArray newBeforeRaw(expected, 0);
        workingDev->readBytes(reinterpret_cast<quint8 *>(newBeforeRaw.data()),
                              op.rect.x(), op.rect.y(), op.rect.width(), op.rect.height());

        QByteArray mask;
        if (!op.nonStrokeMaskCompressed.isEmpty()) {
            mask = qUncompress(op.nonStrokeMaskCompressed);
        }
        const bool hasMask = (mask.size() == pxCount);
        const quint8 *m = hasMask ? reinterpret_cast<const quint8 *>(mask.constData()) : nullptr;
        const quint8 *ob = reinterpret_cast<const quint8 *>(oldBeforeRaw.constData());
        const quint8 *oa = reinterpret_cast<const quint8 *>(oldAfterRaw.constData());

        QByteArray newAfterRaw = newBeforeRaw;
        quint8 *na = reinterpret_cast<quint8 *>(newAfterRaw.data());
        for (int i = 0; i < pxCount; ++i) {
            const bool touched = hasMask ? (m[i] != 0) : (std::memcmp(ob + qint64(i) * pxSize, oa + qint64(i) * pxSize, size_t(pxSize)) != 0);
            if (touched) {
                std::memcpy(na + qint64(i) * pxSize, oa + qint64(i) * pxSize, size_t(pxSize));
            }
        }

        workingDev->writeBytes(reinterpret_cast<const quint8 *>(newAfterRaw.constData()),
                               op.rect.x(), op.rect.y(), op.rect.width(), op.rect.height());

        const qint64 oldMem = op.approxBytes();
        op.beforeCompressed = qCompress(newBeforeRaw, 4);
        op.afterCompressed = qCompress(newAfterRaw, 4);
        m_historyBytes += (op.approxBytes() - oldMem);
        return true;
    }

    static bool writeCompressedRawToDevice(KisPaintDeviceSP dev, const QRect &rect, const QByteArray &compressed)
    {
        if (!dev || rect.isEmpty() || compressed.isEmpty()) return false;
        const QByteArray raw = qUncompress(compressed);
        const int expected = rect.width() * rect.height() * int(dev->pixelSize());
        if (raw.size() != expected) return false;
        dev->writeBytes(reinterpret_cast<const quint8 *>(raw.constData()),
                        rect.x(), rect.y(), rect.width(), rect.height());
        return true;
    }

    bool executeSelectiveUndoRedo(const QString &authorPeerId, quint32 clientOpId, bool isRedo, bool broadcastResult)
    {
        if (!m_core->m_document || authorPeerId.isEmpty() || clientOpId == 0) return false;
        const QRect docRect = m_core->paintingBounds();
        if (docRect.isEmpty()) return false;

        QVector<int> targetIndices;
        for (int i = 0; i < m_historyOps.size(); ++i) {
            const CollabHistoryOp &op = m_historyOps.at(i);
            if (op.authorPeerId == authorPeerId && op.clientOpId == clientOpId && op.undone == isRedo) {
                targetIndices.append(i);
            }
        }
        if (targetIndices.isEmpty()) return false;

        // Preflight every tile before writing the first one. A missing layer or
        // an oversized overlap must not leave a half-reverted merge.
        struct ReplayRegion {
            int target;
            int layer;
            QRect rect;
            QVector<int> later;
        };
        QVector<ReplayRegion> regions;
        if (!isRedo) std::reverse(targetIndices.begin(), targetIndices.end());
        for (int targetIdx : std::as_const(targetIndices)) {
            const auto &target = m_historyOps.at(targetIdx);
            const QString layerUuid = target.layerUuid;
            const int layerIdx = m_core->layerIndexByUuid(layerUuid);
            if (layerIdx < 0 || layerIdx >= m_core->m_layers.size()) return false;
            KisPaintDeviceSP layerDev = m_core->layerPaintDeviceFor(m_core->m_layers[layerIdx]);
            if (!m_core->m_layers[layerIdx].node || !layerDev) return false;

            // 传播闭包计算同一图层上在此操作之后、空间范围相交的所有有效操作 (保留他人重叠笔迹)
            QRect affectedRect = target.rect.intersected(docRect);
            if (affectedRect.isEmpty()) return false;
            QVector<int> laterIndices;
            QVector<bool> included(m_historyOps.size(), false);
            bool expanded = true;
            while (expanded) {
                expanded = false;
                for (int i = targetIdx + 1; i < m_historyOps.size(); ++i) {
                    if (included[i]) continue;
                    const CollabHistoryOp &later = m_historyOps.at(i);
                    if (later.undone || later.layerUuid != layerUuid) continue;
                    if (later.authorPeerId == authorPeerId && later.clientOpId == clientOpId) continue;
                    const QRect lr = later.rect.intersected(docRect);
                    if (!lr.isEmpty() && lr.intersects(affectedRect)) {
                        included[i] = true;
                        laterIndices.append(i);
                        affectedRect = affectedRect.united(lr);
                        expanded = true;
                    }
                }
            }
            std::sort(laterIndices.begin(), laterIndices.end());
            const qint64 size = qint64(affectedRect.width()) * affectedRect.height() * layerDev->pixelSize();
            if (size <= 0 || size > 64LL * 1024 * 1024) return false;
            regions.append(ReplayRegion{targetIdx, layerIdx, affectedRect, std::move(laterIndices)});
        }

        bool anyApplied = false;
        for (const auto &region : std::as_const(regions)) {
            CollabHistoryOp &target = m_historyOps[region.target];
            const QString layerUuid = target.layerUuid;
            const auto &entry = m_core->m_layers[region.layer];
            KisNode *layerNode = entry.node;
            KisPaintDeviceSP layerDev = m_core->layerPaintDeviceFor(entry);
            const auto &laterIndices = region.later;
            const QRect affectedRect = region.rect;
            // 极速路径: 后续无重叠操作, 直接应用单步局部块
            if (laterIndices.isEmpty()) {
                const int pxSize = int(layerDev->pixelSize());
                if (!isRedo) {
                    if (writeCompressedRawToDevice(layerDev, target.rect, target.beforeCompressed)) {
                        target.undone = true;
                        m_core->invalidateStaticUnderlayRect(target.rect);
                        m_core->recompositeProjection();
                        m_core->markDirty(target.rect);
                        m_core->bumpLayerThumbGen(layerNode);
                        if (broadcastResult) {
                            emitUndoPatchPacket(authorPeerId, clientOpId, false, layerUuid, target.rect, target.beforeCompressed);
                        }
                        anyApplied = true;
                    }
                } else {
                    if (target.hasStrokeReplay) {
                        const qint64 bc = qint64(target.rect.width()) * target.rect.height() * pxSize;
                        QByteArray curBefore(int(bc), 0);
                        layerDev->readBytes(reinterpret_cast<quint8 *>(curBefore.data()),
                                            target.rect.x(), target.rect.y(), target.rect.width(), target.rect.height());
                        if (!replayCollabStrokeIntoDevice(layerDev, KisNodeSP(layerNode), target, target.rect)) {
                            const QByteArray oldB = qUncompress(target.beforeCompressed);
                            const QByteArray oldA = qUncompress(target.afterCompressed);
                            replayNonStrokeOpIntoDevice(layerDev, target, oldB, oldA);
                        } else {
                            QByteArray curAfter(int(bc), 0);
                            layerDev->readBytes(reinterpret_cast<quint8 *>(curAfter.data()),
                                                target.rect.x(), target.rect.y(), target.rect.width(), target.rect.height());
                            const qint64 oldMem = target.approxBytes();
                            target.beforeCompressed = qCompress(curBefore, 4);
                            target.afterCompressed = qCompress(curAfter, 4);
                            m_historyBytes += (target.approxBytes() - oldMem);
                        }
                    } else {
                        const QByteArray oldB = qUncompress(target.beforeCompressed);
                        const QByteArray oldA = qUncompress(target.afterCompressed);
                        replayNonStrokeOpIntoDevice(layerDev, target, oldB, oldA);
                    }
                    target.undone = false;
                    m_core->invalidateStaticUnderlayRect(target.rect);
                    m_core->recompositeProjection();
                    m_core->markDirty(target.rect);
                    m_core->bumpLayerThumbGen(layerNode);
                    if (broadcastResult) {
                        emitUndoPatchPacket(authorPeerId, clientOpId, true, layerUuid, target.rect, target.afterCompressed);
                    }
                    anyApplied = true;
                }
                continue;
            }

            // 重叠路径: 在隔离画布块上按时序回滚 -> 切换目标状态 -> 无损重放其余所有人后续笔迹/工具
            const int pxSize = int(layerDev->pixelSize());
            const qint64 byteCount = qint64(affectedRect.width()) * affectedRect.height() * pxSize;

            KisPaintDeviceSP workingDev(new KisPaintDevice(layerDev->colorSpace()));
            QByteArray initialRaw(int(byteCount), 0);
            layerDev->readBytes(reinterpret_cast<quint8 *>(initialRaw.data()),
                                affectedRect.x(), affectedRect.y(), affectedRect.width(), affectedRect.height());
            workingDev->writeBytes(reinterpret_cast<const quint8 *>(initialRaw.constData()),
                                   affectedRect.x(), affectedRect.y(), affectedRect.width(), affectedRect.height());

            QByteArray targetOldB;
            QByteArray targetOldA;
            if (isRedo) {
                targetOldB = qUncompress(target.beforeCompressed);
                targetOldA = qUncompress(target.afterCompressed);
            }
            QVector<QByteArray> laterOldB(laterIndices.size());
            QVector<QByteArray> laterOldA(laterIndices.size());
            for (int k = 0; k < laterIndices.size(); ++k) {
                const CollabHistoryOp &lop = m_historyOps.at(laterIndices.at(k));
                laterOldB[k] = qUncompress(lop.beforeCompressed);
                laterOldA[k] = qUncompress(lop.afterCompressed);
            }

            for (int k = laterIndices.size() - 1; k >= 0; --k) {
                const CollabHistoryOp &lop = m_historyOps.at(laterIndices.at(k));
                writeCompressedRawToDevice(workingDev, lop.rect, lop.beforeCompressed);
            }

            if (!isRedo) {
                // Undo: 必须回滚 target 本身到 target 执行前像素状态
                writeCompressedRawToDevice(workingDev, target.rect, target.beforeCompressed);
                target.undone = true;
            } else {
                // Redo: target 原本不在画面上, workingDev 已是当前真实状态, 重新执行 target
                const qint64 tByteCount = qint64(target.rect.width()) * target.rect.height() * pxSize;
                if (target.hasStrokeReplay && tByteCount > 0) {
                    QByteArray newTB(int(tByteCount), 0);
                    workingDev->readBytes(reinterpret_cast<quint8 *>(newTB.data()),
                                          target.rect.x(), target.rect.y(), target.rect.width(), target.rect.height());
                    if (!replayCollabStrokeIntoDevice(workingDev, KisNodeSP(layerNode), target, target.rect)) {
                        replayNonStrokeOpIntoDevice(workingDev, target, targetOldB, targetOldA);
                    } else {
                        QByteArray newTA(int(tByteCount), 0);
                        workingDev->readBytes(reinterpret_cast<quint8 *>(newTA.data()),
                                              target.rect.x(), target.rect.y(), target.rect.width(), target.rect.height());
                        const qint64 oldMem = target.approxBytes();
                        target.beforeCompressed = qCompress(newTB, 4);
                        target.afterCompressed = qCompress(newTA, 4);
                        m_historyBytes += (target.approxBytes() - oldMem);
                    }
                } else {
                    replayNonStrokeOpIntoDevice(workingDev, target, targetOldB, targetOldA);
                }
                target.undone = false;
            }

            // 顺次重放后续所有依然活跃的操作并刷新它们的 before/after 缓存
            for (int k = 0; k < laterIndices.size(); ++k) {
                CollabHistoryOp &lop = m_historyOps[laterIndices.at(k)];
                if (lop.hasStrokeReplay) {
                    const qint64 lByteCount = qint64(lop.rect.width()) * lop.rect.height() * pxSize;
                    if (lByteCount > 0) {
                        QByteArray newB(int(lByteCount), 0);
                        workingDev->readBytes(reinterpret_cast<quint8 *>(newB.data()),
                                              lop.rect.x(), lop.rect.y(), lop.rect.width(), lop.rect.height());
                        if (!replayCollabStrokeIntoDevice(workingDev, KisNodeSP(layerNode), lop, lop.rect)) {
                            replayNonStrokeOpIntoDevice(workingDev, lop, laterOldB[k], laterOldA[k]);
                        } else {
                            QByteArray newA(int(lByteCount), 0);
                            workingDev->readBytes(reinterpret_cast<quint8 *>(newA.data()),
                                                  lop.rect.x(), lop.rect.y(), lop.rect.width(), lop.rect.height());
                            const qint64 oldMem = lop.approxBytes();
                            lop.beforeCompressed = qCompress(newB, 4);
                            lop.afterCompressed = qCompress(newA, 4);
                            m_historyBytes += (lop.approxBytes() - oldMem);
                        }
                    }
                } else {
                    replayNonStrokeOpIntoDevice(workingDev, lop, laterOldB[k], laterOldA[k]);
                }
            }

            QByteArray finalRaw(int(byteCount), 0);
            workingDev->readBytes(reinterpret_cast<quint8 *>(finalRaw.data()),
                                  affectedRect.x(), affectedRect.y(), affectedRect.width(), affectedRect.height());
            layerDev->writeBytes(reinterpret_cast<const quint8 *>(finalRaw.constData()),
                                 affectedRect.x(), affectedRect.y(), affectedRect.width(), affectedRect.height());

            m_core->invalidateStaticUnderlayRect(affectedRect);
            m_core->recompositeProjection();
            m_core->markDirty(affectedRect);
            m_core->bumpLayerThumbGen(layerNode);

            if (broadcastResult) {
                const QByteArray compressedFinal = qCompress(finalRaw, 4);
                emitUndoPatchPacket(authorPeerId, clientOpId, isRedo, layerUuid, affectedRect, compressedFinal);
            }
            anyApplied = true;
        }
        return anyApplied;
    }

    bool applyRemoteTilePatchAndRecord(const QString &actorPeerId,
                                       quint32 clientOpId,
                                       bool isEraserLike,
                                       const QString &layerUuid,
                                       const QRect &rect,
                                       const QByteArray &compressed)
    {
        if (!m_core->m_document || rect.isEmpty() || compressed.isEmpty()) return false;
        const int idx = m_core->layerIndexByUuid(layerUuid);
        if (idx < 0 || idx >= m_core->m_layers.size()) return false;
        KisNode *node = m_core->m_layers[idx].node;
        KisPaintDeviceSP dev = m_core->layerPaintDeviceFor(m_core->m_layers[idx]);
        if (!node || !dev) return false;

        const QByteArray rawAfter = qUncompress(compressed);
        const int pxSize = int(dev->pixelSize());
        const int pxCount = rect.width() * rect.height();
        const int expected = pxCount * pxSize;
        if (expected <= 0 || rawAfter.size() != expected) return false;

        QByteArray rawBefore(expected, 0);
        dev->readBytes(reinterpret_cast<quint8 *>(rawBefore.data()),
                       rect.x(), rect.y(), rect.width(), rect.height());

        dev->writeBytes(reinterpret_cast<const quint8 *>(rawAfter.constData()),
                        rect.x(), rect.y(), rect.width(), rect.height());
        m_core->invalidateStaticUnderlayRect(rect);
        m_core->recompositeProjection();
        m_core->markDirty(rect);
        m_core->bumpLayerThumbGen(node);

        protectRemoteEdit(layerUuid);
        if (clientOpId > 0) {
            CollabHistoryOp op;
            op.authorPeerId = actorPeerId;
            op.clientOpId = clientOpId;
            op.layerUuid = layerUuid;
            op.rect = rect;
            op.hasStrokeReplay = false;
            op.nonStrokeEraserLike = isEraserLike;
            op.beforeCompressed = qCompress(rawBefore, 4);
            op.afterCompressed = compressed;
            op.nonStrokeMaskCompressed = buildChangedMaskCompressed(rawBefore, rawAfter, pxCount, pxSize);
            appendHistoryOp(op);
        }
        return true;
    }

    bool applyCompressedPatchToLayer(const QString &layerUuid, const QRect &rect, const QByteArray &compressed)
    {
        if (!m_core->m_document || rect.isEmpty() || compressed.isEmpty()) return false;
        const int idx = m_core->layerIndexByUuid(layerUuid);
        if (idx < 0 || idx >= m_core->m_layers.size()) return false;
        KisNode *node = m_core->m_layers[idx].node;
        KisPaintDeviceSP dev = m_core->layerPaintDeviceFor(m_core->m_layers[idx]);
        if (!node || !dev) return false;

        const QByteArray raw = qUncompress(compressed);
        const int expected = rect.width() * rect.height() * int(dev->pixelSize());
        if (raw.size() != expected) return false;

        dev->writeBytes(reinterpret_cast<const quint8 *>(raw.constData()),
                        rect.x(), rect.y(), rect.width(), rect.height());
        m_core->invalidateStaticUnderlayRect(rect);
        m_core->recompositeProjection();
        m_core->markDirty(rect);
        m_core->bumpLayerThumbGen(node);

        return true;
    }
};

} // namespace reverie

// ==================== ReverieCore 公开协同接口转发 ====================

bool ReverieCore::collabStartSession(const QString &roomCode,
                                     const QString &selfPeerId,
                                     const QString &selfName,
                                     const QString &hostPeerId,
                                     const QString &iceServersJson,
                                     const QString &cacheDir)
{
    if (!m_collab) {
        m_collab = new reverie::CollabRuntime(this);
    }
    if (!m_collab->start(roomCode, selfPeerId, selfName, hostPeerId, iceServersJson, cacheDir)) {
        return false;
    }
    m_collabActive = true;
    clearUndoHistory();
    m_undoCaptureEnabled = false;
    // 房主建房时, 为所有已有非背景图层补齐房主专属所有权 (若原为空)
    if (selfPeerId == hostPeerId) {
        std::lock_guard<std::mutex> mirrorLock(m_layerMirrorMutex);
        for (int i = 0; i < m_layers.size(); ++i) {
            if (m_layers[i].node && !m_layers[i].background && m_layers[i].ownerPeerId.isEmpty()) {
                m_layers[i].ownerPeerId = selfPeerId;
                m_layers[i].collabPermission = 1;
                reverie::setLayerProperty(m_layers[i].node, "reverie_owner", selfPeerId);
                reverie::setLayerProperty(m_layers[i].node, "reverie_collab_perm", 1);
            }
        }
    }
    return true;
}

void ReverieCore::collabStopSession()
{
    m_collabActive = false;
    m_undoCaptureEnabled = true;
    m_collabPendingSamples.clear();
    if (m_collab) {
        // Remote stroke and layer history references belong to this image.
        if (m_document && reverie::mayWaitForImage(m_document->locked())) {
            m_document->waitForDone();
        }
        delete m_collab;
        m_collab = nullptr;
    }
}

void ReverieCore::collabResetDocumentState()
{
    m_collabPendingSamples.clear();
    if (m_collab) {
        m_collab->clearDocumentBoundState();
    }
}

bool ReverieCore::collabCanEditCurrentLayer() const
{
    return collabCanEditLayer(m_currentLayer);
}

bool ReverieCore::collabCanEditLayer(int index) const
{
    if (index < 0 || index >= m_layers.size()) return false;
    const LayerEntry &e = m_layers[index];
    if (e.background || e.isGroup || e.locked) return false;
    if (!m_collabActive || !m_collab) return true;
    if (!m_collab->documentReady()) return false;
    // permission: 0=Shared, 1=OwnerOnly, 2=Locked
    if (e.collabPermission == 2) return false;
    if (e.collabPermission == 1) {
        return e.ownerPeerId.isEmpty() || e.ownerPeerId == m_collab->selfPeerId();
    }
    return true;
}

bool ReverieCore::collabIsHost() const
{
    return !m_collabActive || !m_collab || m_collab->isHost();
}

bool ReverieCore::collabCanEditBackground() const
{
    return !m_collabActive || !m_collab || (m_collab->documentReady() && m_collab->canManageRoom());
}

bool ReverieCore::collabCanManageLayerOwnership(int index) const
{
    if (index < 0 || index >= m_layers.size()) return false;
    if (!m_collabActive || !m_collab) return true;
    if (!m_collab->documentReady()) return false;
    if (m_collab->canManageRoom()) return true;
    const QString &owner = m_layers[index].ownerPeerId;
    return owner.isEmpty() || owner == m_collab->selfPeerId();
}

bool ReverieCore::collabCanModifyLayerProps(int index) const
{
    if (index < 0 || index >= m_layers.size()) return false;
    if (!m_collabActive || !m_collab) return true;
    if (!m_collab->documentReady()) return false;
    const LayerEntry &e = m_layers[index];
    if (e.background) return collabCanEditBackground();
    if (e.locked) return false;
    if (e.collabPermission == 2) return false;
    if (e.collabPermission == 1) {
        return collabCanManageLayerOwnership(index);
    }
    return true;
}

bool ReverieCore::collabCanDeleteLayer(int index) const
{
    if (index <= 0 || index >= m_layers.size()) return false;
    const LayerEntry &e = m_layers[index];
    if (e.background || e.locked) return false;
    if (!m_collabActive || !m_collab) return true;
    if (e.collabPermission == 2) return false;
    return collabCanManageLayerOwnership(index);
}

bool ReverieCore::collabCanInsertIntoGroup(int groupIndex) const
{
    if (groupIndex <= 0 || groupIndex >= m_layers.size()) return false;
    const LayerEntry &g = m_layers[groupIndex];
    if (!g.isGroup || g.locked) return false;
    if (!m_collabActive || !m_collab) return true;
    if (!m_collab->documentReady()) return false;
    if (g.collabPermission == 2) return false;
    if (g.collabPermission == 1) {
        return collabCanManageLayerOwnership(groupIndex);
    }
    return true;
}

bool ReverieCore::collabIsNodeTypeSupported(int nodeType) const
{
    return nodeType == NodeTypePaint ||
           nodeType == NodeTypeGroup ||
           nodeType == NodeTypeFill ||
           nodeType == NodeTypeTransparencyMask;
}

bool ReverieCore::collabCanCopySubtree(int index) const
{
    if (index <= 0 || index >= m_layers.size()) return false;
    if (!m_collabActive || !m_collab) return true;
    if (!m_collab->documentReady()) return false;
    if (!collabIsNodeTypeSupported(m_layers[index].nodeType) || m_layers[index].isStrokeLayer) {
        return false;
    }
    if (m_layers[index].isGroup) {
        const int rootDepth = m_layers[index].depth;
        for (int i = index + 1; i < m_layers.size() && m_layers[i].depth > rootDepth; ++i) {
            if (!collabIsNodeTypeSupported(m_layers[i].nodeType) || m_layers[i].isStrokeLayer) {
                return false;
            }
        }
    }
    return true;
}

void ReverieCore::collabOnPeerJoined(const QString &peerId, const QString &name, bool isHostPeer)
{
    if (m_collab) m_collab->onPeerJoined(peerId, name, isHostPeer);
}

void ReverieCore::collabOnPeerLeft(const QString &peerId)
{
    if (m_collab) m_collab->onPeerLeft(peerId);
}

void ReverieCore::collabOnHostChanged(const QString &newHostPeerId)
{
    if (m_collab) m_collab->onHostChanged(newHostPeerId);
}

void ReverieCore::collabOnRemoteSignal(const QString &fromPeerId, const QString &payloadJson)
{
    if (m_collab) m_collab->onRemoteSignal(fromPeerId, payloadJson);
}

void ReverieCore::collabSyncOnReconnect(const QString &hostPeerId, const QString &iceServersJson, const QString &peersJson)
{
    if (m_collab) m_collab->syncOnReconnect(hostPeerId, iceServersJson, peersJson);
}

void ReverieCore::collabRetryPeer(const QString &peerId)
{
    if (m_collab) m_collab->retryPeer(peerId);
}

bool ReverieCore::collabApplyModeration(bool voting, const QString &removedPeerIds)
{
    if (!m_collab || !m_collabActive) return false;
    m_collab->applyModeration(voting, removedPeerIds);
    return true;
}

bool ReverieCore::collabPruneNonOwnLayersForExit(const QString &selfPeerId, bool strict)
{
    if (!m_document || !m_document->rootLayer() || selfPeerId.trimmed().isEmpty()) return false;
    if (isTransformPreviewOpen()) cancelTransformPreview();
    prepareHistoryReplay();

    // Hold every original node until the final projection has drained. Each
    // mirror rebuild drops its previous references, including detached groups.
    const auto exitNodes = m_layerMirrorRefs;
    ScopedImageBarrierLock barrier(m_document);
    ScopedDirtyRequestsBlock dirtyBlock(m_document);

    const bool prevSuppress = m_collabSuppressEmit;
    const bool prevUndo = m_undoCaptureEnabled;
    m_collabSuppressEmit = true;
    m_undoCaptureEnabled = false;

    const QString cleanSelf = selfPeerId.trimmed();
    auto shouldKeep = [&cleanSelf, strict](const LayerEntry &e) -> bool {
        if (e.background) return true; // mandatory structural layer, cleared below on removal
        if (strict) return e.collabPermission != 0 && e.ownerPeerId == cleanSelf;
        if (e.collabPermission == 0) return true; // SHARED 公共层
        if (e.ownerPeerId.isEmpty()) return true;
        return !cleanSelf.isEmpty() && e.ownerPeerId == cleanSelf;
    };

    KisNodeSP root(m_document->rootLayer());
    bool anyChanged = false;

    if (root) {
        // Each pass must move or remove a node. Fixed limits could leak layers in large rooms.
        syncLayersFromImage();
        const int limit = m_layers.size();
        for (int pass = 0; pass < limit; ++pass) {
            bool movedAny = false;
            syncLayersFromImage();
            KisNodeSP afterBg = (!m_layers.isEmpty() && m_layers[0].background && m_layers[0].node)
                ? KisNodeSP(m_layers[0].node)
                : KisNodeSP();
            for (int i = 1; i < m_layers.size(); ++i) {
                const LayerEntry &e = m_layers[i];
                if (!e.node || e.nodeType == NodeTypeTransparencyMask) continue;
                if (!shouldKeep(e)) continue;
                bool insideDeletedGroup = false;
                for (KisNode *p = e.node->parent().data(); p && p != root.data(); p = p->parent().data()) {
                    const int pIdx = indexOfNode(p);
                    if (pIdx > 0 && pIdx < m_layers.size() && !shouldKeep(m_layers[pIdx])) {
                        insideDeletedGroup = true;
                        break;
                    }
                }
                if (insideDeletedGroup) {
                    KisImageLayerMoveCommand moveCmd(m_document, KisNodeSP(e.node), root, afterBg);
                    moveCmd.redo();
                    movedAny = true;
                    anyChanged = true;
                    break;
                }
            }
            if (!movedAny) break;
        }

        // 2) 从下往上剔除全部他人专属/锁定的层、蒙版与空组
        for (int pass = 0; pass < limit; ++pass) {
            bool removedAny = false;
            syncLayersFromImage();
            for (int i = m_layers.size() - 1; i >= 1; --i) {
                const LayerEntry &e = m_layers[i];
                if (!e.node || !e.node->parent()) continue;
                if (shouldKeep(e)) continue;
                KisImageLayerRemoveCommand rmCmd(m_document, KisNodeSP(e.node), false);
                rmCmd.redo();
                removedAny = true;
                anyChanged = true;
                break;
            }
            if (!removedAny) break;
        }
    }

    syncLayersFromImage();
    bool safe = !m_layers.isEmpty() && m_layers.front().background;
    for (const auto &layer : std::as_const(m_layers)) {
        if (!shouldKeep(layer)) safe = false;
    }
    if (strict && safe) {
        auto bg = layerPaintDeviceFor(m_layers.front());
        if (bg) {
            bg->clear();
            applyBackgroundColorInternal(Qt::transparent);
            bg->setDirty();
            anyChanged = true;
        } else {
            safe = false;
        }
    }
    int bestFocus = 0;
    for (int i = m_layers.size() - 1; i >= 1; --i) {
        const LayerEntry &e = m_layers[i];
        if (!e.isGroup && e.nodeType != NodeTypeTransparencyMask) {
            bestFocus = i;
            break;
        }
    }
    if (bestFocus == 0 && m_layers.size() > 1) {
        bestFocus = m_layers.size() - 1;
    }
    m_currentLayer = qBound(0, bestFocus, qMax(0, m_layers.size() - 1));

    clearUndoHistory();
    dirtyBlock.release();
    barrier.release();
    recompositeProjection();
    markDirty();
    if (anyChanged) {
        trimMemory(true);
    }

    m_collabSuppressEmit = prevSuppress;
    m_undoCaptureEnabled = prevUndo;
    return safe;
}

void ReverieCore::setProjectCollabMeta(bool isCollab, const QString &roomCode)
{
    m_isCollabProject = isCollab;
    m_collabRoomCode = roomCode;
}

bool ReverieCore::collabDrainInbound()
{
    return m_collab ? m_collab->drainInbound() : false;
}

QString ReverieCore::collabPollEventsJson()
{
    return m_collab ? m_collab->pollEventsJson() : QStringLiteral("[]");
}

QString ReverieCore::collabPollCursorsJson()
{
    return m_collab ? m_collab->pollCursorsJson() : QStringLiteral("[]");
}

QString ReverieCore::collabNetStatusJson()
{
    return m_collab ? m_collab->netStatusJson() : QStringLiteral("{\"ready\":false,\"easytierRunning\":false}");
}

QString ReverieCore::collabLayersMetaJson() const
{
    std::lock_guard<std::mutex> mirrorLock(m_layerMirrorMutex);
    QJsonArray arr;
    for (int i = 0; i < m_layers.size(); ++i) {
        const LayerEntry &e = m_layers[i];
        arr.append(QJsonObject{
            {"index", i},
            {"uuid", e.uuid},
            {"ownerPeerId", e.ownerPeerId},
            {"collabPermission", e.collabPermission},
        });
    }
    return QString::fromUtf8(QJsonDocument(arr).toJson(QJsonDocument::Compact));
}

void ReverieCore::collabSendLocalCursor(float docX, float docY, bool isDrawing)
{
    if (m_collab) m_collab->sendLocalCursor(docX, docY, isDrawing);
}

bool ReverieCore::collabUndo()
{
    return m_collab ? m_collab->undo() : false;
}

bool ReverieCore::collabRedo()
{
    return m_collab ? m_collab->redo() : false;
}

bool ReverieCore::collabCanUndo() const
{
    return m_collab ? m_collab->canUndo() : false;
}

bool ReverieCore::collabCanRedo() const
{
    return m_collab ? m_collab->canRedo() : false;
}

int ReverieCore::collabUndoCount() const
{
    return m_collab ? m_collab->undoCount() : 0;
}

int ReverieCore::collabRedoCount() const
{
    return m_collab ? m_collab->redoCount() : 0;
}

void ReverieCore::collectRemotePreviewRegion(QRegion &occupied) const
{
    if (m_collab) m_collab->collectRemotePreviewRegion(occupied);
}

bool ReverieCore::hasRemotePreviewForLayer(const QString &layerUuid) const
{
    return m_collab ? m_collab->hasRemotePreviewForLayer(layerUuid) : false;
}

void ReverieCore::compositeRemotePreviewsForLayer(const QString &layerUuid, KisPaintDeviceSP scratch,
                                                  const QRect &r, const QBitArray &alphaLockFlags)
{
    if (m_collab) {
        m_collab->compositeRemotePreviews(layerUuid, scratch, r, alphaLockFlags);
    }
}

bool ReverieCore::hasActiveRemoteStrokeBelow(int stopIdx) const
{
    return m_collab ? m_collab->hasActiveRemoteStrokeBelow(stopIdx) : false;
}

bool ReverieCore::collabTestSimulateRemoteStroke(const QString &peerId, const QString &layerUuid,
                                                quint32 colorArgb, qreal brushSize,
                                                const QVector<QPointF> &points, bool commit)
{
    return m_collab ? m_collab->simulateRemoteStroke(peerId, layerUuid, colorArgb, brushSize, points, commit) : false;
}

void ReverieCore::collabBeginLayerEdit(bool macroOnly)
{
    if (m_collab && m_document && !m_collabSuppressEmit) m_collab->beginLayerEdit(macroOnly);
}

void ReverieCore::collabEndLayerEdit()
{
    if (m_collab && !m_collabSuppressEmit) m_collab->endLayerEdit();
}

void ReverieCore::collabEmitLayerOp(int opKind, int index, const QString &extraStr,
                                    double extraVal, int extraInt)
{
    if (m_collab) m_collab->emitLayerOp(opKind, index, extraStr, extraVal, extraInt);
}

void ReverieCore::collabEmitLayerPixelsInitial(int index)
{
    if (m_collab) m_collab->emitLayerPixelsInitial(index);
}

void ReverieCore::collabEmitLayerMoved(const QVector<KisNode *> &movedNodes)
{
    if (!m_collabActive || m_collabSuppressEmit || !m_collab || !m_document) return;
    QVector<QPair<int, KisNode *>> ordered;
    ordered.reserve(movedNodes.size());
    for (KisNode *n : movedNodes) {
        if (!n) continue;
        const int idx = indexOfNode(n);
        if (idx > 0 && idx < m_layers.size()) {
            ordered.append(qMakePair(idx, n));
        }
    }
    std::sort(ordered.begin(), ordered.end(),
              [](const QPair<int, KisNode *> &a, const QPair<int, KisNode *> &b) {
                  return a.first < b.first;
              });
    KisNode *root = m_document->rootLayer().data();
    for (const auto &item : ordered) {
        const int idx = indexOfNode(item.second);
        if (idx <= 0 || idx >= m_layers.size() || !m_layers[idx].node) continue;
        KisNode *parentNode = m_layers[idx].node->parent().data();
        QString parentUuid;
        if (parentNode && parentNode != root) {
            const int pIdx = indexOfNode(parentNode);
            if (pIdx > 0 && pIdx < m_layers.size()) {
                parentUuid = m_layers[pIdx].uuid;
            }
        }
        m_collab->emitLayerOp(CollabLayerMoveRelative, idx, parentUuid, 0.0, 0);
    }
}

void ReverieCore::collabEmitLayerTreeAdded(int rootIndex)
{
    if (!m_collabActive || m_collabSuppressEmit || !m_collab || !m_document) return;
    if (rootIndex <= 0 || rootIndex >= m_layers.size() || !m_layers[rootIndex].node) return;
    const int baseDepth = m_layers[rootIndex].depth;
    int spanEnd = rootIndex + 1;
    if (m_layers[rootIndex].isGroup) {
        while (spanEnd < m_layers.size() && m_layers[spanEnd].depth > baseDepth) {
            ++spanEnd;
        }
    }
    // 包含宿主的附属透明度蒙版: 原生蒙版是紧随宿主的 depth+1 子节点,
    // 旧式 Layer-as-Mask 是同深度 (baseDepth) 的标记兄弟层
    while (spanEnd < m_layers.size() &&
           m_layers[spanEnd].nodeType == NodeTypeTransparencyMask &&
           (m_layers[spanEnd].depth == baseDepth + 1 || m_layers[spanEnd].depth == baseDepth)) {
        ++spanEnd;
    }

    for (int i = rootIndex; i < spanEnd; ++i) collabEmitNodeAdded(i);
}

void ReverieCore::collabEmitNodeAdded(int idx)
{
    if (idx <= 0 || idx >= m_layers.size() || !m_layers[idx].node) return;
    const LayerEntry &e = m_layers[idx];
    if (e.isGroup) {
        collabEmitLayerOp(CollabLayerAddGroup, idx, e.name);
    } else if (e.nodeType == NodeTypeFill) {
        collabEmitLayerOp(CollabLayerAddFill, idx, e.name, 0.0, static_cast<int>(getFillLayerColor(idx)));
    } else if (e.nodeType == NodeTypeTransparencyMask) {
        collabEmitLayerOp(CollabLayerAddMask, idx, e.name);
    } else {
        collabEmitLayerOp(CollabLayerAddPaint, idx, e.name);
    }
    // 非 mask 节点按真实树位置补齐一次 MoveRelative, 确保跨组复制/嵌套严格对齐
    if (e.nodeType != NodeTypeTransparencyMask) {
        collabEmitLayerMoved({e.node});
    }
    if (!e.visible) collabEmitLayerOp(CollabLayerVisible, idx, QString(), 0.0, 0);
    const qreal op = layerOpacity(idx);
    if (op < 0.998) collabEmitLayerOp(CollabLayerOpacity, idx, QString(), op, 0);
    const QString blend = layerBlendMode(idx);
    if (!blend.isEmpty() && blend != QStringLiteral("normal")) {
        collabEmitLayerOp(CollabLayerBlend, idx, blend);
    }
    if (e.alphaLocked) collabEmitLayerOp(CollabLayerAlphaLocked, idx, QString(), 0.0, 1);
    if (layerClipped(idx)) collabEmitLayerOp(CollabLayerClipped, idx, QString(), 0.0, 1);
    if (layerAlphaInherited(idx)) collabEmitLayerOp(CollabLayerAlphaInherited, idx, QString(), 0.0, 1);
    if (e.colorLabel != 0) collabEmitLayerOp(CollabLayerColorLabel, idx, QString(), 0.0, e.colorLabel);
    if (e.isGroup && groupPassThrough(idx)) {
        collabEmitLayerOp(CollabLayerGroupPassThrough, idx, QString(), 0.0, 1);
    }
    if (!e.isGroup && e.nodeType != NodeTypeFill) {
        collabEmitLayerPixelsInitial(idx);
    }
    if (e.locked) collabEmitLayerOp(CollabLayerLocked, idx, {}, 0.0, 1);
}

void ReverieCore::collabOnLocalStrokeBegin(int seed)
{
    if (m_collab) m_collab->onLocalStrokeBegin(seed);
}

void ReverieCore::collabOnLocalStrokeFlushed()
{
    if (m_collab) m_collab->onLocalStrokeFlushed();
}

void ReverieCore::collabOnLocalStrokeEnd(const QRect &dirtyRect)
{
    if (m_collab) m_collab->onLocalStrokeEnd(dirtyRect);
}

void ReverieCore::collabOnLocalStrokeCancel()
{
    if (m_collab) m_collab->onLocalStrokeCancel();
}

bool ReverieCore::collabCanEditLayerIndex(int index) const
{
    if (!m_collabActive) return true;
    return collabCanEditLayer(index);
}

KisPaintDeviceSP ReverieCore::collabSnapshotLayerBefore(int layerIndex) const
{
    if (!m_collabActive || m_collabSuppressEmit || !m_document) return KisPaintDeviceSP();
    if (layerIndex < 0 || layerIndex >= m_layers.size()) return KisPaintDeviceSP();
    KisPaintDeviceSP dev = layerPaintDeviceFor(m_layers[layerIndex]);
    if (!dev) return KisPaintDeviceSP();
    return KisPaintDeviceSP(new KisPaintDevice(*dev));
}

void ReverieCore::collabRecordLayerPixelEdit(int layerIndex,
                                             const KisPaintDeviceSP &beforeDev,
                                             const QRect &hintRect,
                                             bool isEraserLike)
{
    if (!m_collabActive || m_collabSuppressEmit || !m_collab || !beforeDev) return;
    m_collab->recordLocalToolBatch({qMakePair(layerIndex, beforeDev)}, {hintRect}, isEraserLike);
}

void ReverieCore::collabRecordLayerPixelBatch(const QVector<QPair<int, KisPaintDeviceSP>> &beforeList,
                                              const QVector<QRect> &hintRects,
                                              bool isEraserLike)
{
    if (!m_collabActive || m_collabSuppressEmit || !m_collab || beforeList.isEmpty()) return;
    m_collab->recordLocalToolBatch(beforeList, hintRects, isEraserLike);
}

void ReverieCore::finishPixelTransaction(KisTransaction &txn)
{
    if (m_document && m_undoCaptureEnabled) {
        txn.commit(m_document->undoAdapter());
        m_redoCount = 0;
    } else {
        KUndo2Command *cmd = txn.endAndTake();
        delete cmd;
    }
    // 粘贴、贴图、填充等直接提交像素, 不经过笔画收尾。
    invalidateCurrentFrameThumbs();
}

void ReverieCore::finishPixelTransactionPtr(KisTransaction *txn)
{
    if (!txn) return;
    if (m_document && m_undoCaptureEnabled) {
        txn->commit(m_document->undoAdapter());
        m_redoCount = 0;
    } else {
        KUndo2Command *cmd = txn->endAndTake();
        delete cmd;
    }
    delete txn;
}
