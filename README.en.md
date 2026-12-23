# DirectRouter

**Language / Idioma:** [Español](README.md) | English

[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Open Source](https://img.shields.io/badge/Open%20Source-Public%20Repo-10B981.svg)](https://github.com/soyaelithia-ui/DirectRouter)
[![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-3DDC84.svg)](#requirements)
[![No Root](https://img.shields.io/badge/Root-No%20Root%20Required-38BDF8.svg)](#key-features)

**DirectRouter** is an **open-source, no-root Android application** that turns your phone into a **Wi-Fi Direct Router** or a **Native Tethering proxy server** with a **secure single-port multi-protocol local proxy** (`8080` by default), and includes a built-in **VPN Client mode** powered by `hev-socks5-tunnel` to tunnel all device traffic (TCP, UDP, DNS, and IPv6) from a second Android device.

---

## Download & Installation

Download the ready-to-install APK from the latest GitHub Release:

👉 **[Download Latest Release (APK) — GitHub Releases](https://github.com/soyaelithia-ui/DirectRouter/releases/latest)**

### Install Steps on Android
1. Open the link above on your Android phone and download `DirectRouter-v1.3.1-debug.apk` from **Assets**.
2. Tap the downloaded APK from notifications or your file manager (**Downloads**).
3. If prompted, allow **Install unknown apps** (*Settings → Security / Apps → Install unknown apps* for your browser or file manager).
4. Tap **Install** and open **DirectRouter**.

---

## What's New in v1.3.1

- **F-Droid / IzzyOnDroid compatibility & optional release signing:** disabled the `dependenciesInfo` metadata block in APK/AAB builds and added optional release signing (`keystore.properties.example` or environment variables), along with `en-US` and `es-ES` Fastlane metadata.
- **Hardening & resource cleanup:** removed the static default Wi-Fi Direct passphrase from `RouterSettings` in favor of guaranteed random generation, unified VPN Client probe error localization, and removed unused string resources.
- **CI & documentation:** added `lintDebug` and `assembleRelease` to GitHub Actions, added this English README (`README.en.md`), `CODE_OF_CONDUCT.md`, and documented all 10 stripped client identity HTTP headers.

## What's New in v1.3.0

- **Host auto-discovery in Native Tethering:** Android rotates hotspot subnets across sessions (`192.168.4x.1`, `10.x.x.1`…). The VPN Client resolves the connected network gateway (or derives `.1` from its own IP and prefix) and probes candidates over TCP before saving, removing manual IP updates.
- **Automatic proxy rebinding:** if Android changes the hotspot subnet while tethering is running, the proxy binds a new listener on the same port before closing the previous one, keeping service and traffic counters intact.
- **Improved TCP throughput:** **256 KB** socket buffers configured before `connect()`, plus `TCP_NODELAY` and keep-alive on both ends.
- **HTTP header privacy:** strips client identity headers when forwarding plain HTTP requests (`X-Forwarded-For`, `X-Forwarded-Host`, `X-Forwarded-Proto`, `X-Real-IP`, `Forwarded`, `Via`, `Client-IP`, `X-Client-IP`, `True-Client-IP`, `CF-Connecting-IP`). Outbound proxy and VPN Client sockets originate from the phone's own process, preserving the device TTL.
- **Stability & compatibility:** fixed a race condition when tearing down active sockets during stop or hot rebind, updated `targetSdk` to **36 (Android 16)**, and upgraded **`hev-socks5-tunnel` (`1.14.8`)**.

---

## Usage Guides

### A) Native Tethering Mode (Hotspot / USB / LAN, no Wi-Fi Direct and no client VPN app)

Ideal when you want to share internet through your phone's **Portable Hotspot**, **USB tethering**, or **LAN** without touching Wi-Fi Direct or installing apps on client devices.

1. On the phone with internet access, enable your **Portable Hotspot**, **USB tethering**, or shared **LAN**.
2. Open **DirectRouter** on the **Router** tab, select **Native Tethering**, and tap **Turn On**.
3. DirectRouter binds safely to your active local interface (or a specific IP in Settings) and displays the proxy address (`http://<ip>:<port>`) and **Auto-Proxy PAC** URL (`http://<ip>:<port>/proxy.pac`).
4. On the client device (Android, iOS, Windows, macOS, Linux, or console), join that network and set:
   - **Auto-Proxy (PAC):** `http://<ip>:<port>/proxy.pac` (recommended), or
   - **Manual Proxy:** enter the displayed IP and port (`8080` by default).

### B) Wi-Fi Direct Router Mode (Single phone + app-free clients)

1. On the internet-connected phone, open **DirectRouter** on the **Router** tab in **Wi-Fi Direct** mode.
2. Tap **Turn On** and grant nearby Wi-Fi / location and notification permissions if prompted.
3. Scan the **Wi-Fi QR code** or connect manually with the displayed **SSID** and **Passphrase**.
4. Configure **Auto-Proxy (PAC)** (`http://192.168.49.1:8080/proxy.pac`) or **Manual Proxy** (`192.168.49.1:8080`) on the client's Wi-Fi settings.

### C) Second Android Phone: Full VPN Tunnel (TCP + UDP + DNS + IPv6)

1. Install **DirectRouter** on the second Android phone as well.
2. Connect it to the Host's **Wi-Fi Direct** or **Native Tethering** network **without** setting a manual Wi-Fi proxy.
3. Open the **VPN Client** tab. You can leave **Host IP** as-is: DirectRouter auto-discovers the active gateway when the hotspot subnet changes. Review the port and enter **Proxy Authentication** credentials if enabled on the Host.
4. Tap **Test Connection**, then tap **Connect VPN** and accept Android's VPN permission prompt.

---

## Key Features

- **No root required:** built strictly on official Android APIs (`WifiP2pManager`, `VpnService`, and standard local sockets).
- **Two sharing modes:** **Wi-Fi Direct** and **Native Tethering** (Portable Hotspot, USB, or LAN).
- **Single-port multi-protocol proxy (`8080` default, `1024–65535`):** automatically detects **HTTP / HTTPS (`CONNECT`)**, **WebSocket (`ws://` / `wss://`)**, **Auto-Proxy PAC (`/proxy.pac`)**, **SOCKS4 / 4a**, and **SOCKS5 (TCP + UDP Associate)**.
- **Security hardening:** safe local-interface binding by default, TCP/UDP Anti-SSRF protection, configurable concurrent connection limit, optional HTTP Basic / SOCKS5 RFC 1929 authentication, and strict `/proxy.pac` Host sanitization.
- **High concurrency & dual-stack:** non-blocking connection pool, multi-candidate IPv4/IPv6 outbound dialing, and host auto-discovery (technical analysis in [`docs/tethering-fixed-ip.md`](docs/tethering-fixed-ip.md), Spanish).
- **Integrated VPN Client:** powered by `hev-socks5-tunnel` with `mapdns`, `requestNetwork`, IPv6 support, optional credentials, and MTU 1500.
- **Themes, notifications & OEM diagnostics:** Light / Dark / AMOLED Black / Material You themes, privacy-mode notifications with live speed, and device-specific background-restriction guidance.

---

## Requirements

- **Android 8.0+ (API 26+)** for all core features.
- **Android 10+ (API 29+)** for custom SSID, fixed passphrase, and 2.4 / 5 GHz band selection in Wi-Fi Direct mode.
- **Android 12+ (API 31+)** for Material You dynamic colors, and **Android 13+ (API 33+)** for themed monochrome icons.

---

## Local Build

- **JDK 17** or **JDK 21**
- **Android SDK** with `platforms;android-37.2` and `build-tools;37.0.0` (`compileSdk 37.2`, `targetSdk 36`, `minSdk 26`)
- **Gradle 9.9.4** (via `./gradlew`)

```bash
git clone https://github.com/soyaelithia-ui/DirectRouter.git
cd DirectRouter

# Run unit tests, Android lint, and build the debug APK
./gradlew testDebugUnitTest lintDebug assembleDebug
```

The debug APK will be generated at `app/build/outputs/apk/debug/app-debug.apk`.
For optional signed release builds, copy `keystore.properties.example` to `keystore.properties` (ignored by git) or supply `DIRECTROUTER_KEYSTORE_*` environment variables, then run `./gradlew assembleRelease`.

---

## License & Open Source

**DirectRouter** is free and open-source software licensed under the **[MIT License](LICENSE)**.

- 📄 **License:** [LICENSE](LICENSE) (MIT License)
- 🤝 **Contributing:** [CONTRIBUTING.md](CONTRIBUTING.md)
- 📜 **Code of Conduct:** [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md)
- 🔐 **Security Policy:** [SECURITY.md](SECURITY.md)
- 🐛 **Issues & Feature Requests:** [GitHub Issues](https://github.com/soyaelithia-ui/DirectRouter/issues)

### Third-Party Attributions
- **[hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel)** and **[wgtunnel/core (`com.wgtunnel:hevtunnel`)](https://github.com/wgtunnel/core)** — MIT License
- **[ZXing (`com.google.zxing:core`)](https://github.com/zxing/zxing)** — Apache 2.0 License
- **[AndroidX / Jetpack Compose](https://developer.android.com/jetpack/compose)** and **[Kotlin / Coroutines](https://kotlinlang.org/)** — Apache 2.0 License

## Technical documentation

- [Documentation index (Spanish)](docs/README.md)
