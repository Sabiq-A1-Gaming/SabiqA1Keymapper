# Sabiq A1 Keymapper

**Made By Sabiq A1 Gaming** ([YouTube · @SabiqA1Gaming](https://www.youtube.com/@SabiqA1Gaming)) — Free, open-source, **BG-Safe (no autoclicker)** keyboard & mouse OTG keymapper for Android games, pre-loaded with Sabiq A1 Gaming's **Blockman GO BedWars setup**!

> **Official Download Warning:** Only download **Sabiq A1 Keymapper** from the official GitHub Releases page linked on **@SabiqA1Gaming**'s YouTube channel. Ignore re-uploads or modded APKs.

## Highlights (`v4.3.0`)
- **No Shizuku or PC required** — Built-in Wireless Debugging activation is default (Shizuku is still supported as an optional tab)
- **Sabiq A1 BedWars Default Preset built-in** — 39 controls & 11 BG-safe single-shot macros (`2400×1080` reference, auto-scales to any screen size/DPI; detects both `com.sandboxol.indiegame` and `com.sandboxol.blockymods`)
- **Zero key drops with simultaneous K+M** — Smooth captured cursor with 4 selectable styles (`Android Black`, `Windows`, `Cross`, `Gold`), custom size, and color picker
- **Animated Bottom Glow Swipe Bar** — Swipe up/down smoothly, tap outside to dismiss, or toggle it off inside the app (while hidden, **`F11`**, the notification **Menu** action, and the Home recovery banner still open the menu instantly)
- **BG-Safe Single-Shot Macros** — Visual step editor with numbered pins, live auto-saved **Test**, enforced **25 ms minimum step delay**, and **no infinite loops / no autoclicker**
- **Order-independent combo bindings** — `Alt+R` ↔ `R+Alt`, `F9+E` ↔ `E+F9`, and full mouse side-button (`M4`/`M5`) support
- **Live K+M Streamer Visualizer** — Optional movable on-screen key/mouse overlay (off by default)
- **Fix My Phone Wizard + Copy Debug Info** — Brand-aware tips for ColorOS/Realme/Oppo, HyperOS/MIUI, OriginOS, One UI, and Pixel
- **Undo / Redo + Keymapping Logs** — Persistent edit history with 1-tap restore
- **Easy Profile Sharing** — Export/import `.sabiqcfg`, legacy `.krylogg`, and **BlueStacks `.cfg`** files
- **Silent notifications & Stop All & Quit** — Clean shutdown with zero ghost notification sounds
- **Universal APK** — Android 8.0+ (`minSdk 26`, `targetSdk 34`), covering `arm64-v8a`, `armeabi-v7a`, `x86`, and `x86_64`

## Default App Shortcuts (Editable in Settings → App Shortcuts)
| Shortcut | Action |
| :--- | :--- |
| `Ctrl` | Toggle Mouse Lock / Look Mode |
| `F8` | Reset Hotbar Scroll Tracker to Slot 1 |
| `F10` | Toggle Controls ON / OFF (Chat Mode) |
| `F11` | Open / Close In-Game Overlay Menu |
| `Shift + Esc + K` | Emergency Stop (Release All Touches) |

*(Open **Keybinds** on the Home screen anytime to see your currently bound app shortcuts.)*

## Viewer Setup (No Root, No PC)
1. Install **`SabiqA1Keymapper-universal.apk`** and allow **Display over other apps** for *Sabiq A1 Keymapper*.
2. Open **Settings** inside the app and activate using **Sabiq A1 (Built-in Wireless Debugging)** — or switch to the **Shizuku** tab if you already use Shizuku.
3. Plug in **Keyboard + Mouse → USB Hub → OTG Adapter → Phone**.
4. Add **Blockman GO** (1-tap Quick Add banner) and tap **Play**!
5. Swipe up from the golden **bottom glow bar** (or press **`F11`**) to open the menu and tap **Edit HUD** to adjust any button or macro live over the game.

## Build from Source
Requires Android SDK Platform 36, NDK `27.1.12297006`, CMake `3.22.1`, and JDK 17+.

```powershell
# Debug build
./gradlew assembleDebug --no-daemon

# Signed release build (requires $HOME/.klyro/signing.properties outside git)
./gradlew assembleRelease --no-daemon
```

## License & Open-Source Credits
Customized and maintained by **Sabiq A1 Gaming** — [youtube.com/@SabiqA1Gaming](https://www.youtube.com/@SabiqA1Gaming).
Built on top of open-source **Klyro** (GPL-3.0, © Hitorirt), **XtMapper** (GPL-3.0), **keysync** (Apache-2.0), **libadb-android**, and **Shizuku API**. Distributed under **GPL-3.0** — see [LICENSE](LICENSE).
