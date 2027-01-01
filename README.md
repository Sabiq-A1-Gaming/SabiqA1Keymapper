<div align="center">
  <img src="docs/logo.png" alt="Sabiq A1 Gaming Logo" width="112" />
  <h1>Sabiq A1 Keymapper</h1>
  <p><strong>Made By <a href="https://www.youtube.com/@SabiqA1Gaming">Sabiq A1 Gaming</a></strong> — Free, open-source Android OTG keyboard &amp; mouse keymapper for <strong>any mobile game</strong> (no autoclicker / BG-Safe, no root, no PC).</p>

  <p>
    <a href="https://github.com/Sabiq-A1-Gaming/SabiqA1Keymapper/releases/latest"><img alt="Release" src="https://img.shields.io/badge/release-v4.3.1-FFD60A?style=for-the-badge&labelColor=10131C" /></a>
    <a href="https://www.virustotal.com/gui/file/94cd08e9b76f44580473a3c731343b5f3d46c7231056c6a5c1de840a7e2df574/detection"><img alt="VirusTotal" src="https://img.shields.io/badge/VirusTotal-0%2F66_Clean-34D399?style=for-the-badge&labelColor=10131C" /></a>
    <a href="LICENSE"><img alt="License" src="https://img.shields.io/badge/License-GPL--3.0-4C7CFF?style=for-the-badge&labelColor=10131C" /></a>
    <a href="https://www.youtube.com/@SabiqA1Gaming"><img alt="YouTube" src="https://img.shields.io/badge/YouTube-@SabiqA1Gaming-FF0033?style=for-the-badge&labelColor=10131C" /></a>
  </p>

  <p>
    <a href="https://sabiq-a1-keymapper.netlify.app"><strong>🌐 Official Download Page</strong></a> ·
    <a href="https://sabiq-a1-keymapper.netlify.app/download"><strong>⬇ Direct Universal APK (16.6 MB)</strong></a> ·
    <a href="https://github.com/Sabiq-A1-Gaming/SabiqA1Keymapper/releases/latest"><strong>📦 GitHub Releases</strong></a>
  </p>
</div>

> **Official Download Only:** Download **Sabiq A1 Keymapper** exclusively from this repository's [Releases](https://github.com/Sabiq-A1-Gaming/SabiqA1Keymapper/releases/latest) page or [sabiq-a1-keymapper.netlify.app](https://sabiq-a1-keymapper.netlify.app). Verify file integrity using `SHA256SUMS.txt` before installing.

---

## Highlights (`v4.3.1`)
- **Works with any Android game** — Add any game from your phone and map buttons, joysticks, look mode, scroll cycling, and single-shot macros live over the game screen.
- **No Shizuku or PC required** — Built-in Wireless Debugging activation is default (Android 11+); optional Shizuku tab is still supported.
- **Optional Sabiq A1 BedWars Preset built-in** — Ready-to-use Blockman GO BedWars starter layout (39 controls & 11 BG-Safe single-shot macros, `2400×1080` reference auto-scaled to any screen size/DPI; detects both `com.sandboxol.indiegame` and `com.sandboxol.blockymods`).
- **Zero key drops with simultaneous K+M** — Smooth captured cursor with 4 styles (`Android Black`, `Windows`, `Cross`, `Gold`), size slider & color picker.
- **Animated Bottom Glow Swipe Bar** — Borderless Canvas breathing golden glow; toggleable only inside the app (**Settings → Cursor Style & Streamer Key HUD**). When hidden, **`F11`**, the silent notification **Menu** action, and the Home **Show** banner still open the menu.
- **BG-Safe Single-Shot Macros** — Visual pin editor with auto-saved **Test**, enforced **`25 ms`** minimum step delay, **no autoclicker / no infinite loops**.
- **Order-independent combo bindings** — `Alt+R` ↔ `R+Alt`, `F9+E` ↔ `E+F9`, plus mouse side buttons (`M4`/`M5`) and queued hotbar scrolling (`WheelCycle`).
- **Fix My Phone Wizard + Copy Debug Info** — Brand-aware setup tips (`ColorOS`, `HyperOS`, `OriginOS`, `One UI`, `Pixel`) & 1-tap bug report diagnostics.
- **Undo/Redo + Keymapping Logs** · **Optional Live K+M Visualizer** (off by default) · **`.sabiqcfg` / `.krylogg` / BlueStacks `.cfg` import**.
- **Universal Compatibility** — Android 8.0+ (`minSdk 26`, `targetSdk 34`) covering `arm64-v8a`, `armeabi-v7a`, `x86`, and `x86_64`.

---

## Screenshots & Demo
*Fresh `v4.3.1` app UI screenshots and a short BedWars demo GIF will be added under `docs/screenshots/` after final recording.*

### Signed Release Verification (`0 / 66` Clean on VirusTotal)
<p align="center">
  <a href="https://www.virustotal.com/gui/file/94cd08e9b76f44580473a3c731343b5f3d46c7231056c6a5c1de840a7e2df574/detection">
    <img src="docs/virustotal-v4.3.1-signed.png" alt="VirusTotal 0/66 Clean Scan for SabiqA1Keymapper-v4.3.1-universal-signed.apk" width="760" />
  </a>
</p>

| Release Asset | Size (GitHub / Binary) | SHA-256 |
| :--- | :--- | :--- |
| `SabiqA1Keymapper-v4.3.1-universal-signed.apk` | `16.6 MB` (`15.85 MiB`) | `94CD08E9B76F44580473A3C731343B5F3D46C7231056C6A5C1DE840A7E2DF574` |
| `SabiqA1Keymapper-v4.3.1-arm64-v8a-signed.apk` | `14.0 MB` (`13.37 MiB`) | `B9ABEC0D70192D4C315BD2EC8C92609615549B4F66313F461A973276B318F81C` |

- **Signer Certificate DN:** `CN=Sabiq A1 Gaming, O=Sabiq A1 Gaming, C=IN`
- **Signer Certificate SHA-256:** `00c6d3fad3eb99730c132df48f2cb6eda3eb202afe5cc48b0588eba75ecc551f`
- Full checksum list for all ABI splits is attached to each release as `SHA256SUMS.txt`.

---

## Complete App Shortcut Reference *(Editable in Settings → App Shortcuts)*
| Default Shortcut | Action | Notes |
| :--- | :--- | :--- |
| `Ctrl` | Toggle Mouse Lock / Look Mode | Locks cursor for 360° camera look; `E` / `F9` / `Esc` auto-pause Look Mode |
| `F8` | Reset Hotbar Scroll Tracker | Resets `WheelCycle` tracker back to Slot 1 |
| `F10` | Toggle Controls ON / OFF | Manual Chat Mode toggle (works even while paused) |
| `F11` | Open / Close Overlay Menu | Works even if the bottom glow bar is hidden or controls are paused |
| `Shift + Esc + K` | Emergency Stop | Immediately releases all active touches and pauses controls |

*(Open **Keybinds** on the Home screen anytime to view your active shortcut bindings.)*

---

## Quick Setup (No Root, No PC)
1. **Verify & Install:** Download `SabiqA1Keymapper-v4.3.1-universal-signed.apk` from [Releases](https://github.com/Sabiq-A1-Gaming/SabiqA1Keymapper/releases/latest) or [sabiq-a1-keymapper.netlify.app](https://sabiq-a1-keymapper.netlify.app). Optionally verify the SHA-256 hash against `SHA256SUMS.txt` (`Get-FileHash <file> -Algorithm SHA256` on Windows or `sha256sum <file>` on Linux/macOS) before installing.
2. **Allow Overlay:** Grant **Display over other apps** to *Sabiq A1 Keymapper* (not your game).
3. **Activate:** Open **Settings** and follow **Built-in Wireless Debugging** (Android 11+, no PC/Shizuku needed). *On **Android 8–10**, check for an Android 11+ Software Update, or run `adb tcpip 5555` once per reboot via a PC or a 2nd Android phone (`Bugjaeger` / `webadb.com`) — see [Troubleshooting](TROUBLESHOOTING.md).* Check **Fix My Phone** for brand-specific toggles.
4. **Connect & Play:** Plug **Keyboard + Mouse → USB Hub → OTG Adapter → Phone**, add **any game** (e.g., Blockman GO, Minecraft, Roblox, etc.), tap **Play**, and swipe the golden glow bar (or press **`F11`**) to customize.

> **Upgrading from an older debug/test build?** Export your custom layout first, uninstall the old debug APK, then install the signed release build (`CN=Sabiq A1 Gaming`). All future signed releases update cleanly on top.

---

## Documentation
- [**Troubleshooting & Tested Devices**](TROUBLESHOOTING.md) — OEM checklists (`ColorOS`, `HyperOS`, `OriginOS`, `One UI`, `Pixel`), common fixes & bug reporting.
- [**Privacy Policy**](PRIVACY.md) — 100% local, zero analytics/ads, and full explanation of every Android permission.
- [**Changelog**](CHANGELOG.md) — Release history & upgrade notes.
- [**Third-Party Notices**](THIRD_PARTY_NOTICES.md) — Open-source attributions & trademarks.

---

## Build from Source
Requires Android SDK Platform 36, NDK `27.1.12297006`, CMake `3.22.1`, and JDK 17+.

```powershell
# Debug build
./gradlew assembleDebug --no-daemon

# Signed release build (requires $HOME/.klyro/signing.properties outside git)
./gradlew assembleRelease --no-daemon
```

## License
Distributed under **GPL-3.0** — see [LICENSE](LICENSE) and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
Built on **Klyro** (GPL-3.0, © Hitorirt), **XtMapper** (GPL-3.0), **keysync** (Apache-2.0), **libadb-android**, and **Shizuku API**.
