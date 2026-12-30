# Privacy Policy — Sabiq A1 Keymapper

**Effective date:** December 30, 2026 · **Developer:** Sabiq A1 Gaming · **Package:** `com.sabiqa1.keymapper`

Sabiq A1 Keymapper is designed to work **100% locally on your device**. It has **no accounts, no analytics, no ads, no crash-reporting SDKs, and no external backend servers**.

## 1. Data Collection
- **We do NOT collect, store on any server, sell, or share any personal data.**
- Your keymaps, macro steps, cursor preferences, edit history logs, and custom shortcuts stay strictly inside your phone's private app storage (`SharedPreferences`).
- Exporting a `.sabiqcfg` file or tapping **Copy Debug Info** only creates text/files when **you explicitly tap the button**, and shares them only through the Android app you choose.

## 2. Permissions Explained
Every permission in `AndroidManifest.xml` exists strictly to run local keyboard/mouse mapping:

| Permission | Why It Is Needed |
| :--- | :--- |
| `SYSTEM_ALERT_WINDOW` | Draws your keymap circles, bottom glow bar, in-game menu, optional Live K+M HUD, and virtual cursor over your game. |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_SPECIAL_USE` | Keeps the overlay mapping service active while you play (with a silent ongoing notification containing **Menu** and **Stop** actions). |
| `POST_NOTIFICATIONS` | Displays the Wireless Debugging pairing code reply notification during setup and the silent overlay status notification. |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Optional — stops Android / OEM battery savers from killing your overlay mid-match. |
| `INTERNET` / `ACCESS_WIFI_STATE` / `ACCESS_NETWORK_STATE` / `CHANGE_WIFI_MULTICAST_STATE` | Used strictly for **local on-device** Wireless Debugging mDNS discovery & loopback ADB connection (`127.0.0.1`). No data leaves your phone to our servers. *(Also reads local Wi-Fi signal strength bars when Status HUD is enabled.)* |
| Scoped `<queries>` (launcher apps + Shizuku) | Lists launchable games to add to your Home screen and checks whether optional Shizuku is installed — **does not** request `QUERY_ALL_PACKAGES`. |

## 3. Local Security Boundaries
- The local shell injector server binds TCP strictly to **`127.0.0.1`** (never `0.0.0.0`) and authenticates connections with a fresh per-launch random token.
- The UNIX socket verifies `peerCredentials.uid` so other apps on the phone cannot inject touches into the server.

## 4. Open-Source Transparency
Sabiq A1 Keymapper is licensed under **GPL-3.0**. You can audit the full source code anytime at [github.com/Sabiq-A1-Gaming/SabiqA1Keymapper](https://github.com/Sabiq-A1-Gaming/SabiqA1Keymapper).

## 5. Contact
For privacy or security questions, open an issue on [GitHub Issues](https://github.com/Sabiq-A1-Gaming/SabiqA1Keymapper/issues) or reach out via [@SabiqA1Gaming on YouTube](https://www.youtube.com/@SabiqA1Gaming).
