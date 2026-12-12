# OP15/16 Hz Unlock (`OP16HzUnlock`) — Universal 144 / 165 / 185 / 195 / 200 Hz Unlock for OnePlus 15 & 16 (ColorOS 16 / 17)

**English** | [Русский](README.ru.md)

Lightweight, open-source, fully systemless **LSPosed / Vector** module (~48 KB) that unlocks high refresh rates globally across **OnePlus 15** and **OnePlus 16** running **ColorOS 16 / 17**, integrates all detected modes directly into stock ColorOS Display Settings, fixes OLED brightness flicker on transitions, raises the thermal refresh-rate threshold, adds a **systemless 200 Hz (199.7 Hz) DDIC overclock** for OnePlus 16 (`AA688` panel) without unlocking the bootloader or patching `dtbo`, and includes a **built-in GitHub auto-updater & panel diagnostics UI** accessible right from LSPosed / Vector Manager.

---

## Features

- **Built-in GitHub auto-updater & Settings UI (v2.1)** — open directly via the settings button in **LSPosed / Vector Manager** (no launcher icon clutter, zero network code in `system_server`):
  - Daily & post-boot update checks directly against this repository's [`updates.json`](updates.json) & GitHub Releases API, with Android notifications + changelog.
  - One-tap download & install via `su` (or standard Android `PackageInstaller` without granting Root to the module) + safe **`ksud soft-reboot`** button.
  - Live display diagnostics + **"Copy panel dump (OP15/OP16)"** button for easy troubleshooting and DT timing collection.
- **Universal OnePlus 15 & OnePlus 16 support (v2.0–v2.12)** — dynamically reads all hardware/DRM modes from `Display.getSupportedModes()` and resolves `rateId ↔ Hz` via `OplusRefreshRateUtils` (no hardcoded IDs or fake modes):
  - **Stock OnePlus 15 (`CPH2747` / `PLK110`, panel `AA601`, `panel_id = 98 04 01`):** unlocks **120 / 144 / 165 Hz**, systemless **LTPO 165 → 1 Hz** (ADFR XML) + **systemless 185 Hz DDIC overclock** (`P22 0xD9 = 00 e1 11 10 30 18 18` → **185.5 Hz / 5.39 ms**, `ERR=0`, smooth 2-step `0xEE → 0xE1` ramp, wake/AOD restore, and runtime `VSyncPredictor` RAM fix) without flashing `dtbo`.
  - **Overclocked OnePlus 15 (DTBO `185 Hz` / `195 Hz` / any custom `>165 Hz`):** automatically detects custom DTBO modes from `Display.getSupportedModes()`, registers them inside `OplusRefreshRateUtils` (`185 → id 8`, custom rates like `195 Hz → id 9+`, safe `getSettingModeIndex → 4`), exposes them directly in ColorOS Settings, and unlocks them system-wide (automatically bypassing DDIC OC when native ≥185 Hz DRM is present).
  - **OnePlus 16 (`PYB110`, panel `AA688`, `panel_id = 5c 04 00`):** unlocks **120 / 144 / 165 / 185 Hz** + **systemless 200 Hz DDIC overclock** (`P22 0xD8 = 00 dd 00 10 24 1a 15` → **199.7 Hz / 5.008 ms**, **0 dropped frames** in native UFO test, wake/AOD restore, `TouchIdle` pause, and runtime `VSyncPredictor` RAM fix). On unknown panels, `write_panel_reg` is never touched.
- **Anti-flicker & zero swipe-up drops (v1.3–v1.5)** — hooks `OplusRefreshRatePolicyImpl.getLauncherRateId(int)` and `OplusRefreshRateCore.updateVoteLocked` for `PRIORITY_START_ANIMATION_BOOST (90)`, `PRIORITY_LAUNCHER_REQUEST (85)`, and `PRIORITY_ANIMATION_BOOST (40)` so swiping up, returning to Launcher, or opening Google Search no longer drops `185/200 → 165 → 185/200 Hz` (or `165 → 120 → 165 Hz`) causing OLED brightness jumps.
- **Raised thermal threshold & 120 Hz minimum floor (v1.7)** — replaces ColorOS's aggressive `39–43 °C → 120 / 90 Hz` drops with:
  - **`< 45.0 °C`** (release `< 43.5 °C`, `1.5 °C` hysteresis): holds full selected refresh rate (`144 / 165 / 185 / 195 / 199.7 Hz`);
  - **`45.0 – 49.9 °C`**: allows thermal throttling with a strict **`120 Hz` minimum floor** (never drops to 90/60 Hz, and keeps boost votes aligned to 120 Hz with zero flicker);
  - **`≥ 50.0 °C`**: hardware safety valve — passes stock ColorOS thermal protection untouched.
- **Fixes 60 Hz fallback bug (v1.1)** — hooks `SettingsObserver.updatePeakRefreshRate()` and `resetMinRefreshRate()` so `DisplayModeDirector` never clamps rendering back to 60 Hz.
- **Global enforcement** — no need to manually toggle apps in *"Supported apps"*; all apps receive the selected high rate while preserving Camera limits, AOD 30 Hz, Standard 60 Hz, and adaptive LTPO in Auto mode.

> **Want systemless DDIC overclocking on OnePlus 15 without flashing DTBO (like on OnePlus 16)?**
> Open an Issue with your OnePlus 15's output of `cat /sys/kernel/oplus_display/panel_id` and a dump of `/proc/device-tree/soc/qcom,mdss_mdp@0/*panel*` (or `dtbo.img`), and we can safely add panel-gated DDIC overclocking by `panel_id`.

---

## Screenshots

| 200 Hz in Settings (OnePlus 16) | Dropdown 120–185/200 Hz | Native UFO Hz Test (199.8 Hz, 0 drops) |
| :---: | :---: | :---: |
| ![Settings 200Hz](screenshots/03_settings_200hz.png) | ![Dropdown](screenshots/02_dropdown_120_144_165_185.png) | ![UFO Hz Test 199.8Hz](screenshots/04_ufo_test_1997hz.png) |

---

## Requirements & Device Compatibility

- **Framework:** LSPosed / Vector / JingMatrix LSPosed (Zygisk; works with temporary LKM root on a locked bootloader too) on **ColorOS 15–17 / OxygenOS 15–17**.

| Status | Device(s) | Native DRM | Supported Features |
| :--- | :--- | :---: | :--- |
| **Verified (tested live)** | **OnePlus 16** (`PYB110`, panel `AA688`, `5c 04 00`) | `120 / 144 / 165 / 185 Hz` | Global unlock + **200 Hz (199.7 Hz) DDIC OC** + RAM `VSyncPredictor` fix + LTPO 1 Hz on all modes + Smart YouTube |
| **Verified (tested live)** | **OnePlus 15** (`CPH2747` / `PLK110` `AA601` `98 04 01`, & `CPH2745` `AD296` BOE `67 04 00`) | `120 / 144 / 165 Hz` | Global unlock + **185 Hz (185.5 Hz) DDIC OC** + RAM `VSyncPredictor` fix + LTPO 165→1 Hz & 144→1 Hz + Smart YouTube |
| **Experimental (untested)** | **OnePlus 15R / Ace 6T**, **OnePlus Ace 6**, **OnePlus 15T**, **OnePlus Turbo 6** (BOE X3 / 165 Hz) | `120 / 144 / 165 Hz` | Global 144/165 Hz unlock + OTI guard + LTPO 144/165→1 Hz + Smart YouTube + QS Tile; **185 Hz DDIC OC** auto-offered ONLY via Experimental toggle if DT `ff 5a a5` & `P22 0xD9` match |
| **Experimental (untested)** | **OnePlus Turbo 7 / 7 Pro**, **OnePlus Ace 6 Pro** *(if equipped with 185 Hz BOE X4 panel)* | `120 / 144 / 165 / 185 Hz` | Global 144–185 Hz unlock + LTPO 1 Hz + Smart YouTube; **200 Hz DDIC OC** auto-offered ONLY via Experimental toggle if DT `ff 5a a5` & `P22 0xD8` match |
| **Experimental (untested, no DDIC OC)** | **OnePlus Ace 5 Ultra**, **OnePlus Nord 5**, **OnePlus Turbo 6V**, **OnePlus Pad 2 Pro / Pad 3** | `120 / 144 Hz` | Global 144 Hz unlock + Smart `144 → 1 Hz` Idle LTPO + Smart YouTube + QS Tile + Thermal/Battery/PowerSave control (no DDIC OC) |
| **Basic / Untested (120 Hz)** | **OnePlus 13 / 13T / 13R**, **OnePlus 16T**, **OnePlus Ace 5 / Ace 5 Pro**, **OnePlus 12 / 12R** | `120 Hz` | QS Tile + manual Auto-mode + Thermal/Battery/PowerSave control + Smart YouTube + Conflict detector (no DDIC OC) |

---

## Installation

1. Download and install **`OP16HzUnlock-2.23.apk`** from [Releases](../../releases).
2. Open **LSPosed / Vector Manager → Modules → OP15/16 Hz Unlock** and enable the module.
3. Enable the recommended targets in Scope:
   - **System Framework** (`system_server` on Vector v2.2+ / LSPosed v2.2.2+, and/or **System Framework / Android System** `system`)
   - **Settings** (`com.android.settings`)
4. Reboot your device (or use **Soft Reboot** `su -c "/data/adb/ksud soft-reboot"` to preserve temporary LKM root).
5. Go to **Settings → Display & brightness → Screen refresh rate → High → Refresh rate** and pick your desired refresh rate.

---

## Verification (Native UFO Hz Test & ADB)

Because the built-in Developer Options refresh-rate overlay only prints the nominal DRM mode (`185`) and mobile browsers throttle web TestUFO, [Releases](../../releases) also includes **`UfoHzTest-1.2.apk`** (works **without root**):
- Measures true hardware VSYNC/TE frequency (`199.7 Hz`, `5.01 ms`, `OC` / thermal badge, jitter, dropped frames, 180-frame oscilloscope graph).
- Includes classic **UFO Test** (1 / 3 / 4 synced lanes + pursuit sync track), **40-cell Frame Skipping grid** (for camera shutter verification at 1/10–1/15 s), and **Motion Clarity** mode.

Or check via ADB:

```bash
adb shell "su -c 'dumpsys SurfaceFlinger | grep -E \"activeMode=|renderRate=|period =\" | head -n 6'"
```

---

## How It Works

All hooks live in a single unobfuscated Java file: [`src/com/op16/hzunlock/RefreshRateUnlockHook.java`](src/com/op16/hzunlock/RefreshRateUnlockHook.java).

- **`system` (`oplus-services.jar`)**:
  - `OplusRefreshRateUtils` (`getRefreshRateById`, `getRefreshRateIdByRate`, `getDefaultRefreshRateId`, `getSettingModeIndex`) & `OplusRefreshRatePolicyImpl.isExtremeSettingMode` — dynamically register `185 Hz` (`id=8`) and any custom DTBO OC rates (`195+ Hz` → `id=9+`).
  - `OplusRefreshRateConfigs.getDefaultRateId`, `PickRefreshRateData.getPickPreferredId`, `getWindowPreferredModeId`, `forceMaxRefreshRateSettings`, `adjustRefreshForDefaultMax`, `getMaxRateIdInLimit144` — unlock all high rates globally while keeping AOD 30 Hz and Camera untouched.
  - `SettingsObserver.updatePeakRefreshRate` & `resetMinRefreshRate` — keep `peak_refresh_rate` / `min_refresh_rate` synced with the active mode.
  - `OplusRefreshRatePolicyImpl.getLauncherRateId`, `setHighTemperatureStatus` & `OplusRefreshRateCore.updateVoteLocked` — prevent swipe-up/launcher/search downgrades (`40/85/90`), enforce the raised `45.0 °C` thermal threshold with `120 Hz` minimum floor (emergency stock valve `≥ 50.0 °C`), and eliminate brightness ping-pong.
  - `DdicOverclockController` & `OPlusExternalRefreshRateManager` (strictly gated on OnePlus 16 `panel_id == 5c 04 00`) — applies `P22 0xD8 = 00 dd 00 10 24 1a 15` (`199.7 Hz / 5.008 ms`), restores after wake (`350 / 750 / 1400 ms`), and pauses `TouchIdle` while 200 Hz OC is active.
- **`com.android.settings` (`Settings.apk`)**:
  - Dynamically populates the ColorOS Settings dropdown from `Display.getSupportedModes()` (plus `200 Hz` on OP16 `AA688`), updates `getExtremeRefreshLevelRate()` to `maxDrmHz`, and supports ColorOS 16 builds without a sub-dropdown.

---

## Building from Source

Requires **JDK 11+** and **Android SDK** (`aapt2`, `d8`, `zipalign`, `apksigner`, `android.jar`). Adjust paths in `build.sh` and run:

```bash
./build.sh
```

---

## Changelog

- **v2.24** — Out-of-the-box `165 → 120 → 1 Hz` Smart Idle LTPO on stock OnePlus 15 (even without root ADFR XML patch) via DisplayContent `PointerEventListener` + RAM-only `defaultPickPreferredId` (<1 ms touch wake, zero Settings DB writes; automatically defers to direct `165 → 1 Hz` when ADFR XML is mounted or on OnePlus 16); smooth `144/165/185 Hz` on lock screen (keyguard) + native `PreferredRefreshRateData` & `getDefaultMaxRate` hooks; OEM safety guards protecting DC Dimming, PWM eye-care, stylus, AOD & fingerprint illumination (`121/130/140/150`) + non-mutating `OPlusSurfaceFlingerController.setTouchIdleConfig` clone guard; fixed Modern Xposed API (`META-INF/xposed/module.prop`) detection in Conflict Detector with live `ONextBox` (`com.mi.onextbox`) refresh-rate flag inspection and 1-tap refresh-only disable.
- **v2.23** — Major battery, thermal & frame-stability update: Eco Render mode ON by default (keeps stock ColorOS OTI + adaptive `min_refresh_rate=0` in everyday apps while auto-locking in games, `UfoHzTest`, and active 185/200 DDIC OC); strictly on-demand `SurfaceFlinger` `VSyncPredictor` RAM patch (auto-reverts to 100% stock SF on `Auto/60–165 Hz`, eliminating `< 60 Hz` micro-stutter at `~35 °C`); Thermal Control defaults to stock ColorOS cooling (custom `42–49 °C` optional) + clean DDIC OC revert on stock thermal throttle; added `ONextBox` to Conflict Detector and live `system_server` hook heartbeat.
- **v2.22** — Promoted **OnePlus 15 `CPH2745` (`AD296_P_3_A0020` BOE, `panel_id = 67 04 00`)** to official out-of-the-box **185 Hz (185.5 Hz) DDIC OC** after live verification (`185.4 Hz / 5.39 ms / ±0.05 ms`); added automatic post-boot `SurfaceFlinger` VSync flush in `BootUpdateReceiver` when booting directly into 185/200 Hz; fixed `com.android.settings` SELinux fallback for experimental panels and improved BOE/Tianma vendor label detection.
- **v2.21** — Universal OnePlus compatibility across sibling BOE X3/X4/Tianma models (15R, 15T, Ace 6/6T/6 Pro, Turbo 6/6V/7, Ace 5 Ultra, Nord 5, Pad 2 Pro/3, and 120 Hz models): mathematical DT `ff 5a a5` DDIC protocol verification from `qcom,mdss-dsi-timing-switch-command`, universal resolution-group-aware `SurfaceFlinger` VSync flush (no hardcoded mode IDs), and generalized `TouchIdle/OTI` guard for all 144/165 Hz ColorOS/OxygenOS panels.
- **v2.20** — Conflict detector with 1-tap disable for competing Xposed / KernelSU / Magisk refresh-rate modules; support for OnePlus 15 `CPH2745` (`panel_id = 67 04 00` / `AD296_P_3_A0020`) + `mode=8` clamp fix; detailed panel hardware diagnostics (DT name, vendor, DDIC IC, revision, PCB, SN, touch controller, DSI clock, read-only Page 0x22 registers); safe OFF-by-default experimental DDIC OC toggle for non-whitelisted panel revisions.
- **v2.19** — Smart Video Idle LTPO (`60 Hz` lock on 60 fps video with full `120/144/165/185/200 Hz` scroll in YouTube and video apps) + `144 → 1 Hz` Smart Idle LTPO (v2.18).
- **v2.0** — Universal **OnePlus 15 & OnePlus 16** support: dynamic hardware/DTBO rate detection (`120/144/165` on stock OP15, `185/195+ Hz` on OC DTBO OP15 via `OplusRefreshRateUtils` hooks, `120/144/165/185/200 Hz` on OP16 `AA688`), ColorOS 16 no-dropdown fallback, locale-aware `Hz`/`Гц` labels.
- **v1.7** — Raised thermal refresh-rate threshold to `45.0 °C` (`43.5 °C` release hysteresis) with strict `120 Hz` minimum floor and `≥ 50.0 °C` stock safety valve.
- **v1.6** — Refined OP16 DDIC OC timing from `0xDC` (`4.986 ms`) to `0xDD` (`5.008 ms` / `199.7 Hz`, safely above DT `transfer-time-us=5000 µs`), achieving **0 dropped frames** over 4500+ consecutive frames in native UFO test.
- **v1.5** — Thermal-aware boost clamping in `updateVoteLocked` to prevent `120 ↔ 200 Hz` flicker while thermally throttled.
- **v1.4** — Hooked `getLauncherRateId` and `OplusRefreshRateCore.updateVoteLocked` (`40/85/90`) to eliminate `185 → 165 → 185 Hz` brightness jumps on swipe-up and Google Search.
- **v1.3** — Added `OPlusExternalRefreshRateManager` (`TouchIdle`) pause during 200 Hz OC and preserved stock `b5/b6` emission bytes (`1a 15`) to eliminate scroll/idle brightness jumps.
- **v1.2** — Added systemless `200 Hz` DDIC overclock (`DdicOverclockController` + safe wake restoration `350/750/1400 ms`) gated strictly to OnePlus 16 `AA688` (`panel_id = 5c 04 00`).
- **v1.1** — Fixed 120/144/165 Hz falling back to 60 Hz via `SettingsObserver` hooks.
- **v1.0** — Initial release.

---

## License

MIT
