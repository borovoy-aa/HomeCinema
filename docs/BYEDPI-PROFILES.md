# Native ByeDPI profiles (alpha.11 candidate)

The existing MIT engine pin and source archive hash remain unchanged. The [pinned README](https://github.com/hufrea/byedpi/blob/97bdf6b4735ae0d004bed76aee4af0372cd55ab7/README.md) documents TCP split positions and TLS-record re-framing. The [pinned parser](https://github.com/hufrea/byedpi/blob/97bdf6b4735ae0d004bed76aee4af0372cd55ab7/main.c) and [desync implementation](https://github.com/hufrea/byedpi/blob/97bdf6b4735ae0d004bed76aee4af0372cd55ab7/desync.c) implement these options. Android's upstream wrapper [ByeDPIAndroid](https://github.com/dovecoteescapee/ByeDPIAndroid) documents rootless and local proxy modes. NODE01 independently maintains a limited authenticated proxy; no Android-wide VPN or arbitrary options.

| Stable ID | Strategy | Scope |
|---|---|---|
| 0 | Control, unmodified | Same allowed destinations |
| 1 | Initial TCP split | Existing first-byte behavior; TLS only |
| 2 | TCP split at SNI midpoint | TLS only |
| 3 | TLS-record boundary inside SNI | TLS only; no handshake content mutation |
| 4 | TLS-record boundary plus initial TCP split | TLS only |

All five use exactly the same localhost bind, authenticated per-session lease, 8-connection cap, no IPv6/UDP, approved single hostname plus neutral validation host where permitted, 600s lifetime and parent-death cleanup. The native executable maps only one-character IDs 0–4 to immutable argument arrays. No user flags, host injection, fake packets, TTL/OOB/disorder, static credentials, or public proxy. No new journal version needed; existing v2 stores a bounded integer profile and remains compatible with 0/1. The user chooses and confirms the profile manually before applying to one existing authorized source. A different engine profile requires explicit stop/rollback, never automatic switching.

Neutral comparison uses direct IPv4 DNS/TCP/TLS/HTTP and the scoped SOCKS5 session with the same official Alpine HTTPS HEAD, including normal certificate and hostname validation. SOCKS host failure can reflect DNS, denied address or connection; do not attribute it automatically. UI retains up to five last manual comparison results for the latest observed network epoch while this screen is open; these are historical, not a live source availability guarantee. No tests auto-run. A changed network/session invalidates results; new neutral results cannot prove P2P, selected Prowlarr source availability, or any provider's actual policy.

Host-only CI exercises the compiled pinned engine for all five profiles through real authenticated local TLS connections; rejects illegitimate destinations, UDP, missing/wrong authentication and untrusted TLS. A synthetic ClientHello capture additionally verifies exact handshake bytes and actual TLS record counts (one for 0–2, two split inside SNI for 3–4). A TCP stream capture alone does not prove physical packet boundaries; physical ISP and device behavior remains unverified. No external media or network during fixture.

## Scope of cumulative alpha.11 / code18

One unmodified control (ID 0), four explicit rootless TLS strategies (IDs 1–4) are the native engine options. Existing external trusted SOCKS5 remains a separate explicitly authorized route; the neutral DNS-over-HTTPS comparison is diagnostic only, not a traffic-routing mode. Root Zapret2 is read-only capability/preflight in the phone APK; no live root firewall setup and no Zapret2 binary packaged. The pinned source proof and model remain isolated pending physical ownership/lifecycle/rollback validation, including the queue reuse hazard. No automatic profile selection, no guarantee of provider compatibility, source search or peer availability. Test real authorized sources and compare neutral TLS and provider network on the device before relying on a mode.
