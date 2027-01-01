# Troubleshooting & Device Setup Guide

Quick fixes for the most common OTG & Wireless Debugging issues — plus how to report a bug cleanly.

## 1. Compatibility & Tested Devices
- **Minimum Android version:** Android 8.0 (`minSdk 26`, `targetSdk 34`).
- **Wireless Debugging (no PC / no Shizuku):** **Android 11+ only** (Google introduced this toggle in Android 11).
- **Android 8–10 phones (`SDK 26–29`):** No single-phone toggle exists, so use one of these once per reboot:
  1. **Software Update (best):** Check *Settings → Software Update* — updating to **Android 11+** unlocks built-in no-PC Wireless Debugging.
  2. **No PC (2nd Android phone):** Connect to a friend's/family member's Android phone via USB/OTG cable, open **Bugjaeger Mobile ADB** (Play Store) or Chrome → `webadb.com`, and run `adb tcpip 5555` (or start Shizuku). Unplug and tap **Connect (Port 5555)** in-app.
  3. **With a PC:** Turn ON **USB Debugging** (+ *Disable Permission Monitoring* on ColorOS/OPPO), plug in once per reboot, run `adb tcpip 5555`, unplug, and tap **Connect (Port 5555)** / **Start** (or use the **Shizuku** tab).
- **CPU architectures:** `arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86` (all included in `universal-signed.apk`).
- **Verified directly by creator:** Android 15 (Realme / ColorOS). *If you test another phone/ROM and everything works, open a GitHub Issue with your phone model & Android version so we can add it to the community list!*

---

## 2. OEM-Specific Settings (Most Common Fix!)
Open **Settings → Fix My Phone (Auto-Setup Wizard)** inside the app to jump directly to these toggles:

### ColorOS / Realme / Oppo / OnePlus
- **Developer Options →** turn ON **Disable Permission Monitoring** *(essential for touch injection)*.
- **Battery →** set Sabiq A1 Keymapper to **Allow background activity / Don't optimize**.
- Lock the app in **Recents** (`⋮ → Lock`) so RAM cleanup doesn't close it in-game.

### HyperOS / MIUI (Xiaomi / Redmi / Poco)
- **Developer Options →** turn ON **USB Debugging (Security Settings)** *(requires Wi-Fi + Mi account on some models)*.
- **App Info → Battery Saver →** **No restrictions** and enable **Autostart**.
- **Other permissions →** allow **Display pop-up windows while running in background**.

### OriginOS / FuntouchOS (Vivo / iQOO)
- **Battery → High background power consumption →** enable Sabiq A1 Keymapper.
- Keep Wireless Debugging ON and lock the app in Recents.

### Samsung One UI & Google Pixel / Stock Android
- **Samsung:** add Sabiq A1 Keymapper to **Never sleeping apps**.
- **Pixel / Stock:** set Battery to **Unrestricted** and pair via Wireless Debugging.

---

## 3. Common Issues & Fixes

### "Wireless Debugging" isn't showing in Developer Options (Android 8–10)
Google only added **Wireless Debugging** starting in **Android 11 (SDK 30)**. On Android 8–10 (for example older OPPO/ColorOS, Realme, Xiaomi, and Vivo devices), the toggle does not exist — it is an OS limitation, not a bug in your phone or the app.
- First check **Settings → Software Update** to see if an Android 11+ update is available.
- Otherwise, turn ON **USB Debugging** (plus **Disable Permission Monitoring** on OPPO/Realme/OnePlus) and run `adb tcpip 5555` **once after each reboot** using either:
  - **No PC:** a 2nd Android phone + USB/OTG cable with **Bugjaeger Mobile ADB** or Chrome → `webadb.com`, OR
  - **PC:** ADB on Windows/macOS/Linux.
- Then unplug and tap **Start** (or **Connect (Port 5555)** in `v4.3.1+`), or switch to the optional **Shizuku** tab.

### Service won't start / "Wireless Debugging didn't respond"
1. Turn **Wireless Debugging** **OFF**, wait 3 seconds, then turn it **ON**.
2. Remove old paired entries in **Wireless Debugging → Paired devices**, tap **Pair device with pairing code**, and type the 6-digit code in the notification.
3. Make sure your phone is connected to **Wi-Fi** (Android disables Wireless Debugging without Wi-Fi).
4. Return to Sabiq A1 Keymapper and tap **Start / Activate** again (or use the **Shizuku** tab as an alternative).

### Can't grant "Display over other apps" (my game isn't listed)
Turn ON **Display over other apps** for **`Sabiq A1 Keymapper`** — **not** for your game (e.g., Blockman GO). The overlay permission lets the keymapper draw buttons over any game.

### Overlay glow bar is hidden / can't open the menu
- Press **`F11`** in-game (or whatever key you set in **Settings → App Shortcuts → Open Overlay Menu**).
- Or pull down the notification shade and tap **Menu** on the silent *Sabiq A1 Keymapper* notification.
- Or switch to the app and tap **Show** on the gold **Overlay Glow Bar is Hidden** banner (or re-enable it under **Settings → Cursor Style & Streamer Key HUD**).

### App won't install over an older version ("App not installed as package conflicts")
Older test/debug builds (`v1.0.0`–`v4.3.0` debug) used Android's debug key, while official releases use the **`CN=Sabiq A1 Gaming`** release key.
1. Export any custom keymap inside the app (`.sabiqcfg`) if you want to keep it.
2. **Uninstall** the old debug APK.
3. Install the official signed release APK. *(Future signed updates install straight over `v4.3.0`.)*

### Keyboard stops working when moving the mouse / `S` key delay / Double cursor
- Always launch your game by tapping **Play** inside **Sabiq A1 Keymapper** so focus & capture grab immediately.
- Use **Ctrl** (default) to toggle Look Mode cleanly, and avoid leaving another floating overlay app on top of the game.
- If a game textbox/chat opens, controls pause automatically so typing + `Enter` works; press `F10` anytime to manually toggle Chat Mode.

### Macros tap slightly off on my phone
The default preset is calibrated for `2400×1080` and scales automatically, but notch/aspect differences can shift shop pins slightly. Swipe up the glow bar (or press `F11`) → **Edit HUD** → tap the macro → move numbered pins over the exact shop buttons → tap **Test** (auto-saves before testing!).

---

## 4. How to Report a Bug
1. Open **Sabiq A1 Keymapper → Settings → Fix My Phone**.
2. Tap **Copy Debug Info (For Help / Comments)**.
3. Open a [GitHub Issue](https://github.com/Sabiq-A1-Gaming/SabiqA1Keymapper/issues) *(or comment on `@SabiqA1Gaming`'s video)* with:
   - Your pasted debug info
   - What happened vs. what you expected
   - Exact steps to reproduce (+ screenshot or short screen recording if helpful)
   - *Please do not post pairing codes or personal info.*
