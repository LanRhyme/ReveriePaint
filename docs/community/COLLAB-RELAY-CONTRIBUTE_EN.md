[简体中文](COLLAB-RELAY-CONTRIBUTE.md) | [English](COLLAB-RELAY-CONTRIBUTE_EN.md)

# ReveriePaint Collab Relay Node Contribution Guide

This guide is for community developers and sponsors who want to host or donate a lightweight EasyTier relay node for ReveriePaint P2P collaborative painting, covering architecture isolation, secure deployment, self-testing, and submission

---

## How It Works & Isolation

ReveriePaint collaborative painting uses EasyTier (`v2.7.1`) to build an end-to-end encrypted virtual mesh for strokes and layer data:

- **P2P First**: When both peers can traverse NAT, traffic flows directly peer-to-peer without touching any relay server
- **Fallback for Restricted Networks**: Encrypted packets are relayed only when both peers are behind Symmetric NAT or cross-carrier UDP is blocked
- **Lightweight Traffic**: Real-time sync mainly transmits stroke sample deltas (`MsgStrokeDelta`) and initial `.kpp` brush presets, using far less bandwidth than remote desktop or video streams
- **Room-Level Whitelist Isolation**: Collab room virtual network names are fixed to `rvp-<6-char-room-code>`, and `--relay-network-whitelist "rvp-*"` ensures the relay only forwards ReveriePaint collab traffic so unrelated external networks cannot abuse your bandwidth
- **Zero-Intrusion Runtime**: Running with `--no-tun` creates no host TUN/TAP interface and makes no changes to system routing tables, leaving existing websites or services on the same host untouched

---

## Server Requirements

| Item | Minimum Recommended | Notes |
|---|---|---|
| CPU / RAM | 1 vCPU / 512 MB+ | `easytier-core` uses only ~10+ MB RAM at idle |
| Bandwidth | 3 Mbps ~ 10 Mbps+ | Peak usage depends on concurrent relayed rooms and large image imports |
| OS | Linux (`x86_64` / `arm64`) | Ubuntu / Debian / CentOS / AlmaLinux / Alpine, etc. |
| Ports | TCP `11010` + UDP `11010` | Must be allowed inbound in both cloud security groups and OS firewall |

---

## Deployment Steps

These steps use EasyTier **`v2.7.1`**, matching the `libeasytier_ffi.so` bundled in the client

### 1 Allow Inbound Ports in Security Group & Firewall

In your cloud provider console (Alibaba Cloud / Tencent Cloud / AWS / Cloudflare, etc.), allow inbound traffic on:

- `TCP` port `11010` (source `0.0.0.0/0`)
- `UDP` port `11010` (source `0.0.0.0/0`)

If `ufw` or `firewalld` is enabled on the host, open the ports there as well:

```bash
# Ubuntu / Debian (ufw)
ufw allow 11010/tcp && ufw allow 11010/udp

# CentOS / RHEL / AlmaLinux (firewalld)
firewall-cmd --permanent --add-port=11010/tcp --add-port=11010/udp && firewall-cmd --reload
```

### 2 Download & Install `easytier-core`

```bash
mkdir -p /opt/easytier && cd /opt/easytier

# For x86_64 servers
curl -L -o easytier.zip "https://github.com/EasyTier/EasyTier/releases/download/v2.7.1/easytier-linux-x86_64-v2.7.1.zip"

# For arm64 servers, use this line instead:
# curl -L -o easytier.zip "https://github.com/EasyTier/EasyTier/releases/download/v2.7.1/easytier-linux-aarch64-v2.7.1.zip"

unzip -o easytier.zip
install -m 755 easytier-linux-*/easytier-core /usr/local/bin/easytier-core
rm -f easytier.zip
/usr/local/bin/easytier-core --version
```

### 3 Configure systemd Service

Write `/etc/systemd/system/easytier-relay.service`:

```ini
[Unit]
Description=EasyTier Relay for ReveriePaint Collab
After=network-online.target
Wants=network-online.target

[Service]
Type=simple
DynamicUser=yes
MemoryMax=256M
ExecStart=/usr/local/bin/easytier-core \
  --no-tun \
  --listeners tcp://0.0.0.0:11010 udp://0.0.0.0:11010 \
  --relay-network-whitelist "rvp-*" \
  --enable-relay-foreign-network-kcp true \
  --console-log-level warn
Restart=always
RestartSec=3
LimitNOFILE=65535

[Install]
WantedBy=multi-user.target
```

> Note: `--enable-relay-foreign-network-kcp true` allows forwarding KCP proxy streams enabled by default on clients; `DynamicUser=yes` and `MemoryMax=256M` isolate the daemon under an unprivileged user with a memory cap; to cap peak relay bandwidth, append `--foreign-relay-bps-limit <bytes_per_sec>`

Optionally enable BBR and increase socket buffers to reduce jitter during high-concurrency canvas/brush transfers:

```bash
cat >/etc/sysctl.d/99-easytier-relay.conf <<'EOF'
net.core.default_qdisc = fq
net.ipv4.tcp_congestion_control = bbr
net.core.rmem_max = 4194304
net.core.wmem_max = 4194304
EOF
sysctl -p /etc/sysctl.d/99-easytier-relay.conf
```

Enable and verify the service:

```bash
systemctl daemon-reload
systemctl enable --now easytier-relay
systemctl status easytier-relay --no-pager
ss -tulnp | grep 11010
```

Confirm that `easytier-core` is listening on both TCP and UDP port `11010`

---

## Connectivity Self-Test (No Rebuild Needed)

You can verify your node directly in an installed ReveriePaint app without rebuilding the APK:

1. Open the app -> tap "Collab Painting" at the top right of the home screen -> expand "Network & Custom EasyTier Relay" at the bottom
2. Enter your URIs in the "EasyTier Node URI" field:
   ```
   tcp://<your-server-ip-or-domain>:11010,udp://<your-server-ip-or-domain>:11010
   ```
3. Have two peers on different networks (e.g., Wi-Fi and mobile data) create/join a room and check the route mode and latency in the room member panel (`RELAYED` or `P2P_DIRECT`)

---

## Contributing Your Node

Once tested and ready for long-term or scheduled community use, submit your node via either method:

- **Option 1 (Recommended): Submit a GitHub Issue**
  - Open an issue on [GitHub Issues](https://github.com/LanRhyme/ReveriePaint/issues/new?template=relay_node_en.yml) with title `[Relay Node] <Region / Route>`
  - Include:
    - Node URIs (e.g. `tcp://example.com:11010,udp://example.com:11010`)
    - Region and bandwidth/traffic cap (e.g. `Hong Kong / 10Mbps / 1TB monthly`)
    - Expected availability period and maintainer contact
- **Option 2: Submit a Pull Request**
  - After maintainers evaluate stability and regional coverage, the node is hot-injected into the signaling Worker's `RELAY_PEERS` env var (`collab/worker/wrangler.toml`), taking effect immediately for all existing and new clients without an app release

### Node Takedown & Maintenance

If your server expires, hits its traffic quota, or needs maintenance downtime, please leave a comment on the corresponding Issue or notify the maintainers in advance so the node can be removed from `RELAY_PEERS` immediately via Cloudflare Worker hot deployment

---

## Security & Privacy

- Each collab room receives a random `network_secret` issued by the signaling server to encrypt and isolate room traffic, so relay nodes only forward ciphertext packets and **cannot read artwork, layers, or user passwords**
- When submitting an Issue or PR, **NEVER include any server SSH credentials, passwords, private keys, or admin panel URLs**—only provide the public relay URIs (`tcp://host:11010` / `udp://host:11010`)
