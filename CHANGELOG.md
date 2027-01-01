# Changelog

All notable releases of **Sabiq A1 Keymapper** are documented here.

## `v4.3.1` (`versionCode = 56`) — 2027-01-01
### Fixed & Improved
- **Android 8–10 (`SDK 26–29`) setup flow:** Phones without Android 11's built-in Wireless Debugging menu (e.g., OPPO ColorOS Android 10) now see a dedicated **Android 8–10 Setup Card** instead of the confusing `"Keep Wireless Debugging ON and tap Pair again."` error.
- Explains all 3 paths right inside the app: **Software Update (Android 11+)**, **No-PC 2nd Android phone (`Bugjaeger Mobile ADB` / `webadb.com`)**, and **PC (`adb tcpip 5555`)** — plus a 1-tap **`Connect (Port 5555)`** button and updated **Shizuku** (`Android 8–16`) & **Fix My Phone** guidance.

### Security
- Signed with the same official release certificate (`CN=Sabiq A1 Gaming, O=Sabiq A1 Gaming, C=IN`) — updates cleanly over `v4.3.0`.
- Signed universal APK (`94CD08E9B76F44580473A3C731343B5F3D46C7231056C6A5C1DE840A7E2DF574`) scanned **`0 / 66` clean** on VirusTotal.

## `v4.3.0` (`versionCode = 55`) — 2026-12-30 *(First Official Release-Signed Build)*
> **Upgrade Note:** Previously installed debug/test builds (`v1.0.0`–`v4.3.0` debug) use a different signature. Export any custom layout first, uninstall the old test build, then install the official signed release APK. Future signed updates will install directly over `v4.3.0`.

### Added
- **Official release signing** (`RSA 4096-bit`, `CN=Sabiq A1 Gaming, C=IN`) with reproducible ABI splits (`universal`, `arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`) and `SHA256SUMS.txt`.
- **Baked-in Sabiq A1 BedWars default preset** — 39 exact controls and 11 BG-Safe single-shot macros (`2400×1080` reference, auto-scaled to any screen resolution & DPI). Detects both `com.sandboxol.indiegame` and `com.sandboxol.blockymods`.
- **Default `F11` overlay menu shortcut** (`menuKey_v2`) — opens/closes the in-game overlay menu even when the glow bar is hidden or controls are paused (`F10`).
- **Live settings sync (`ACTION_RELOAD_SETTINGS`)** — toggling the overlay bar, edge, cursor, streamer HUD, or shortcuts inside the app updates the running overlay immediately without restarting.
- **1-tap Home recovery banner** when the glow bar is hidden (with dynamic `Hotkeys.menuKey` label).
- **1-tap `+ Load Fresh Default BedWars Preset`** inside each game's Configs modal (never overwrites custom profiles).
- **Direct `@SabiqA1Gaming` YouTube links** in Home & Settings About cards + dynamic `BuildConfig.VERSION_NAME`.
- **Copy Debug Info** button in **Settings → Fix My Phone** for fast, clean bug reports.
- Documentation added: `PRIVACY.md`, `TROUBLESHOOTING.md`, `CHANGELOG.md`, and `THIRD_PARTY_NOTICES.md`.

### Changed
- **Removed `Bar: ON / OFF` toggle from the in-game overlay menu** — bar visibility is now controlled solely inside the app to prevent accidental lockouts.
- **Keybinds dialog** on Home now displays **App Shortcuts only** (live values from `Hotkeys`).
- Rebuilt **Animated Bottom Glow Bar** directly on Compose `Canvas` without offscreen `graphicsLayer`, fixing visibility on ColorOS/Android 15 overlays with a smooth breathing & shimmering golden glow.
- Bumped `bottomBarEnabled_v5` (`true`) and `handleEdge_v3` (`0`, Bottom) so installs stuck hidden restore cleanly.
- Cleaned up stale floating-badge and `v1.0.0` strings across the app.

### Fixed (Rebuilt `v4.3.0` pre-public release)
- **Hotbar number keys (`3`–`8`) & inventory scroll skips:** Shrunk the bottom swipe host (`bubble`) from `180×28 dp` down to a razor-thin `116×10 dp` edge strip strictly below all hotbar slots so injected taps are never swallowed.
- **Scroll-wheel accuracy:** Added fractional `vScroll` accumulation (`0.85f` threshold), fixed first-notch `evdev` + Android `ACTION_SCROLL` double-firing, and tuned queued tap timing to `38 ms` hold + `22 ms` gap.
- **Glow bar click pass-through:** Plain mouse clicks and finger taps on the glow bar now pass straight through to the game buttons underneath; only a `14 dp` swipe toward center opens the overlay menu.

### Security & BG-Safety
- Macros remain strictly **single-shot** with an enforced **`25 ms`** minimum step delay (no autoclicker, no infinite loops).
- Updated signed universal APK (`46AFDB9A1DEE687C73C9F2C7F7031FA8F5E8FC2608CE03EA6869058DAB6D5379`) scanned **`0 / 68` clean** on VirusTotal.
