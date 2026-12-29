# ColorOSNova & QuickFlow Rescue Helper (`v1.0.0`)

A lightweight, **100% non-invasive** Magisk / KernelSU / KernelSU Next / APatch companion module designed to make testing LSPosed modules on **OnePlus Ace 5 Pro (ColorOS 16)** worry-free.

It touches **zero system partitions** (`SKIPMOUNT=true`, no `system/` overlay files) and adds two safety & productivity helpers:

1. **Automatic 3-Strike Boot-Loop Guard (`service.sh`)**
2. **One-Tap Action Button (`action.sh`)** — restarts `com.android.systemui` & `com.android.launcher` and dumps a complete diagnostic log snapshot for the entire module suite.

---

## Supported Module Suite

Automatically detects and collects diagnostics for all suite modules:
- **ColorOSNova** (`io.github.colorosnova`)
- **QuickFlow** (`io.github.quickflow`)
- **DualWall** (`io.github.dualwall`)
- **PulseBar** (`io.github.pulsebar`)
- **EdgeAura** (`io.github.edgeaura`)
- **GlassDock** (`io.github.glassdock`)
- **LiquidNav** (`io.github.liquidnav`)
- **LockZen** (`io.github.lockzen`)

---

## How It Works

### 1. Non-Invasive Boot-Loop Guard (`service.sh`)
- On every boot, `service.sh` increments a small counter stored at `/data/adb/colorosnova_boot_count` and waits up to **150 seconds** for `sys.boot_completed == 1`.
- **Normal boot:** As soon as `sys.boot_completed` reaches `1`, `/data/adb/colorosnova_boot_count` is immediately reset to `0`. (On attempts 1–2, an extra 150s grace watch also prevents false positives during slow ColorOS OTA optimizations.)
- **3 consecutive incomplete boots** (either 3 crash-reboots before `sys.boot_completed=1`, or timing out at 150s on the 3rd consecutive attempt):
  1. Dumps a full boot-loop diagnostic snapshot to `/data/adb/colorosnova_rescue_bootloop.log` (and mirrors it to `/sdcard/Download/colorosnova_rescue_bootloop.log` automatically after the next unlocked boot).
  2. Safely places the standard Magisk/KernelSU/APatch `disable` flag (`/data/adb/modules/<lsposed_id>/disable`) on any enabled LSPosed root module (`zygisk_lsposed`, `lsposed`, `riru_lsposed`, etc.) — **without modifying any system partition, uninstalling any APK, or touching LSPosed's SQLite database**.
  3. Writes a summary marker at `/data/adb/colorosnova_rescue_triggered` and resets `/data/adb/colorosnova_boot_count` to `0` so the recovery boot starts cleanly.

> **Optional Log-Only Mode:** If you prefer the guard to *only* capture diagnostics and log warnings without setting the LSPosed `disable` flag, create an empty file:
> ```sh
> su -c touch /data/adb/colorosnova_rescue_log_only
> ```
> Remove it anytime with `su -c rm -f /data/adb/colorosnova_rescue_log_only`.

### 2. One-Tap Action Button (`action.sh`)
Supported natively in **KernelSU / KernelSU Next**, **APatch**, and **Magisk 28+**:
- Open your root manager → **Modules** → tap the **Action** (▶) button on **ColorOSNova & QuickFlow Rescue Helper**.
- The script will:
  1. Cleanly restart `com.android.systemui` and `com.android.launcher` (plus `com.oppo.launcher` if active).
  2. Wait 3 seconds for SystemUI and LSPosed hooks to re-attach.
  3. Dump a fresh diagnostic snapshot (device/ColorOS props, PID before/after, installed suite APK versions, root modules, LSPosed daemon & recent `modules_*.log`, filtered suite `logcat`, and crash buffer) to:
     `/sdcard/Download/coloros_modules_action.log`

> **Older Magisk (< 28.0):** You can still run the exact same action manually from Termux or ADB:
> ```sh
> su -c sh /data/adb/modules/colorosnova_rescue/action.sh
> ```

---

## Installation (Flash)

1. Copy `ColorOSNova-Rescue-Helper-v1.0.0.zip` to your device (e.g. `/sdcard/Download/`).
2. Open **KernelSU / KernelSU Next**, **APatch**, or **Magisk Manager** → **Modules** → **Install from storage**.
3. Select `ColorOSNova-Rescue-Helper-v1.0.0.zip` and reboot once to activate the boot-loop guard.

---

## Recovering After a Rescue Trigger

If the 3-strike guard ever activates:
1. Your phone will boot cleanly with LSPosed temporarily disabled (none of your LSPosed scopes or module settings are lost).
2. Inspect `/sdcard/Download/colorosnova_rescue_bootloop.log` (or `/data/adb/colorosnova_rescue_bootloop.log`) to see which module threw the fatal exception.
3. Uninstall or disable the offending APK, then re-enable LSPosed in your root manager (or delete `/data/adb/modules/<lsposed_id>/disable`) and reboot.
4. Optionally clear the rescue notice file:
   ```sh
   su -c rm -f /data/adb/colorosnova_rescue_triggered
   ```

---

## Uninstallation (Remove)

1. In **KernelSU / KernelSU Next**, **APatch**, or **Magisk Manager** → **Modules** → tap **Remove** on **ColorOSNova & QuickFlow Rescue Helper** and reboot.
2. *(Optional)* Remove leftover state/log files in `/data/adb`:
   ```sh
   su -c rm -f /data/adb/colorosnova_boot_count \
               /data/adb/colorosnova_rescue_triggered \
               /data/adb/colorosnova_rescue_log_only \
               /data/adb/colorosnova_rescue_bootloop.log \
               /data/adb/colorosnova_rescue_service.log \
               /data/adb/.colorosnova_rescue_log_mirrored
   ```

---

## Module Layout

```text
ColorOSNova-Rescue-Helper-v1.0.0.zip
├── META-INF/com/google/android/
│   ├── update-binary        # Standard Magisk installer bootstrap
│   └── updater-script       # #MAGISK marker
├── module.prop              # Module metadata (id=colorosnova_rescue, v1.0.0)
├── customize.sh             # Installer checks & permission setup
├── service.sh               # Non-invasive 3-strike / 150s boot-loop guard
├── action.sh                # One-tap SystemUI/Launcher restart + log snapshot
└── README.md                # Documentation
```
