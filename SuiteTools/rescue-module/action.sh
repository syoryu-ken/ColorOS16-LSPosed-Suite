#!/system/bin/sh
# ColorOSNova & QuickFlow Rescue Helper - Action Button (action.sh)
# Compatible with KernelSU / KernelSU Next, APatch, and Magisk 28+ Action button.
# Can also be run manually: su -c sh /data/adb/modules/colorosnova_rescue/action.sh

PATH="/system/bin:/system/xbin:/vendor/bin:/data/adb/magisk:/data/adb/ksu/bin:/data/adb/ap/bin:$PATH"
export PATH

MODDIR="${0%/*}"
STATE_DIR="/data/adb"
BOOT_COUNT_FILE="$STATE_DIR/colorosnova_boot_count"
RESCUE_FLAG_FILE="$STATE_DIR/colorosnova_rescue_triggered"
LOG_ONLY_FLAG="$STATE_DIR/colorosnova_rescue_log_only"

LOG_DIR="/sdcard/Download"
if [ ! -d /sdcard ] && [ -d /storage/emulated/0 ]; then
  LOG_DIR="/storage/emulated/0/Download"
fi
ACTION_LOG="$LOG_DIR/coloros_modules_action.log"

SUITE_PACKAGES="io.github.colorosnova io.github.quickflow io.github.dualwall io.github.pulsebar io.github.edgeaura io.github.glassdock io.github.liquidnav io.github.lockzen"
SUITE_LOG_REGEX="ColorOSNova|QuickFlow|DualWall|PulseBar|EdgeAura|GlassDock|LiquidNav|LockZen|ColorOSNovaRescue|LSPosed-Bridge|LSPosed|Xposed"

now_ts() {
  date '+%Y-%m-%d %H:%M:%S %Z' 2>/dev/null || echo "unknown-time"
}

get_pkg_pids() {
  pkg="$1"
  pids=""
  if [ -x /system/bin/pidof ]; then
    pids="$(/system/bin/pidof "$pkg" 2>/dev/null)"
  elif command -v pidof >/dev/null 2>&1; then
    pids="$(pidof "$pkg" 2>/dev/null)"
  fi
  if [ -z "$pids" ]; then
    # Fallback via /proc/*/cmdline (safe for >15-char Android package names)
    for p in /proc/[0-9]*; do
      [ -r "$p/cmdline" ] || continue
      cmd="$(tr '\0' ' ' < "$p/cmdline" 2>/dev/null | cut -d' ' -f1)"
      if [ "$cmd" = "$pkg" ]; then
        pid="${p#/proc/}"
        pids="$pids $pid"
      fi
    done
  fi
  printf '%s' "$pids" | sed 's/^ *//; s/ *$//'
}

detect_root_manager() {
  if [ "$KSU" = "true" ] || [ -d /data/adb/ksu ]; then
    if [ "$KSU_NEXT" = "true" ]; then
      echo "KernelSU Next (${KSU_VER:-installed})"
    else
      ksu_v="$(ksud -V 2>/dev/null | head -n 1)"
      echo "KernelSU (${KSU_VER:-${ksu_v:-installed}})"
    fi
  elif [ "$APATCH" = "true" ] || [ -d /data/adb/ap ]; then
    ap_v="$(apd -V 2>/dev/null | head -n 1)"
    echo "APatch (${APATCH_VER:-${ap_v:-installed}})"
  elif [ -n "$MAGISK_VER" ] || command -v magisk >/dev/null 2>&1; then
    m_v="$(magisk -v 2>/dev/null | head -n 1)"
    echo "Magisk (${MAGISK_VER:-${m_v:-installed}})"
  else
    echo "Unknown"
  fi
}

restart_systemui() {
  pkg="com.android.systemui"
  before_pids="$(get_pkg_pids "$pkg")"
  if [ -x /system/bin/killall ]; then
    /system/bin/killall "$pkg" 2>/dev/null || true
  fi
  # Ensure termination even if BusyBox killall was invoked or process ignored comm match
  still_pids="$(get_pkg_pids "$pkg")"
  if [ -n "$still_pids" ] && [ "$still_pids" = "$before_pids" ]; then
    for pid in $still_pids; do
      kill "$pid" 2>/dev/null || true
    done
  fi
  printf '%s' "${before_pids:-none}"
}

restart_launcher() {
  pkg="$1"
  before_pids="$(get_pkg_pids "$pkg")"
  am force-stop "$pkg" 2>/dev/null || true
  still_pids="$(get_pkg_pids "$pkg")"
  if [ -n "$still_pids" ]; then
    if [ -x /system/bin/killall ]; then
      /system/bin/killall "$pkg" 2>/dev/null || true
    fi
    for pid in $still_pids; do
      kill "$pid" 2>/dev/null || true
    done
  fi
  printf '%s' "${before_pids:-none}"
}

echo "================================================"
echo " ColorOSNova & QuickFlow Rescue Helper - Action "
echo "================================================"
echo "Time          : $(now_ts)"
echo "Device        : $(getprop ro.product.model 2>/dev/null) (Android $(getprop ro.build.version.release 2>/dev/null))"
COLOROS_ROM="$(getprop ro.build.version.oplusrom 2>/dev/null)"
[ -n "$COLOROS_ROM" ] && echo "ColorOS ROM   : $COLOROS_ROM"
echo "Root Manager  : $(detect_root_manager)"
echo ""

# Ensure boot counter is 0 whenever device is running normally
if [ "$(getprop sys.boot_completed 2>/dev/null)" = "1" ] && [ -d "$STATE_DIR" ]; then
  printf '0\n' > "$BOOT_COUNT_FILE" 2>/dev/null || true
  chmod 0644 "$BOOT_COUNT_FILE" 2>/dev/null || true
fi

if [ -f "$RESCUE_FLAG_FILE" ]; then
  echo "[!] Notice: Previous boot-loop rescue record exists:"
  echo "    $RESCUE_FLAG_FILE"
  echo ""
fi

# Step 1: Cleanly restart SystemUI & Launcher
echo "[1/3] Restarting com.android.systemui..."
SYSUI_BEFORE="$(restart_systemui)"
echo "      Previous PID(s): $SYSUI_BEFORE"

echo "[2/3] Restarting com.android.launcher..."
LAUNCHER_BEFORE="$(restart_launcher com.android.launcher)"
echo "      Previous PID(s): $LAUNCHER_BEFORE"

OPPO_LAUNCHER_BEFORE="$(get_pkg_pids com.oppo.launcher)"
if [ -n "$OPPO_LAUNCHER_BEFORE" ]; then
  echo "      Also stopping com.oppo.launcher (PID: $OPPO_LAUNCHER_BEFORE)..."
  restart_launcher com.oppo.launcher >/dev/null
fi

echo "      Waiting 3s for SystemUI & LSPosed hooks to re-initialize..."
sleep 3

SYSUI_AFTER="$(get_pkg_pids com.android.systemui)"
LAUNCHER_AFTER="$(get_pkg_pids com.android.launcher)"
echo "      SystemUI PID(s) : ${SYSUI_BEFORE} -> ${SYSUI_AFTER:-starting...}"
echo "      Launcher PID(s) : ${LAUNCHER_BEFORE} -> ${LAUNCHER_AFTER:-will respawn on Home}"
echo ""

# Step 2: Capture fresh diagnostic snapshot
echo "[3/3] Dumping fresh diagnostic snapshot..."
mkdir -p "$LOG_DIR" 2>/dev/null || true

TMP_OUT="${ACTION_LOG}.tmp.$$"
{
  echo "========================================================================"
  echo " ColorOSNova & QuickFlow Suite - Action Diagnostic Snapshot"
  echo "========================================================================"
  echo "Generated At      : $(now_ts)"
  echo "Manufacturer      : $(getprop ro.product.manufacturer 2>/dev/null)"
  echo "Model             : $(getprop ro.product.model 2>/dev/null)"
  echo "Device            : $(getprop ro.product.device 2>/dev/null)"
  echo "Android Version   : $(getprop ro.build.version.release 2>/dev/null) (SDK $(getprop ro.build.version.sdk 2>/dev/null))"
  echo "Build Display     : $(getprop ro.build.display.id 2>/dev/null)"
  echo "ColorOS Version   : $(getprop ro.build.version.oplusrom 2>/dev/null)"
  echo "Kernel            : $(uname -a 2>/dev/null)"
  echo "Uptime            : $(uptime 2>/dev/null)"
  echo "Root Manager      : $(detect_root_manager)"
  echo "Boot Counter      : $(cat "$BOOT_COUNT_FILE" 2>/dev/null || echo 'missing')"
  echo "Log-Only Mode     : $([ -f "$LOG_ONLY_FLAG" ] && echo 'ENABLED' || echo 'DISABLED')"
  echo "Rescue Flag File  : $([ -f "$RESCUE_FLAG_FILE" ] && echo 'PRESENT' || echo 'none')"
  if [ -f "$RESCUE_FLAG_FILE" ]; then
    sed 's/^/  /' "$RESCUE_FLAG_FILE" 2>/dev/null || true
  fi
  echo ""
  echo "--- Process Restart Summary ---"
  echo "com.android.systemui : ${SYSUI_BEFORE} -> ${SYSUI_AFTER:-starting}"
  echo "com.android.launcher : ${LAUNCHER_BEFORE} -> ${LAUNCHER_AFTER:-respawns on Home}"
  if [ -n "$OPPO_LAUNCHER_BEFORE" ]; then
    echo "com.oppo.launcher    : ${OPPO_LAUNCHER_BEFORE} -> $(get_pkg_pids com.oppo.launcher || echo 'stopped')"
  fi
  echo ""
  echo "--- Installed Suite Modules (APKs) ---"
  for pkg in $SUITE_PACKAGES; do
    if pm path "$pkg" >/dev/null 2>&1; then
      pkg_dump="$(dumpsys package "$pkg" 2>/dev/null)"
      ver_name="$(printf '%s\n' "$pkg_dump" | grep 'versionName=' | head -n 1 | sed 's/.*versionName=//' | tr -d '\r' | sed 's/ *$//')"
      ver_code="$(printf '%s\n' "$pkg_dump" | grep 'versionCode=' | head -n 1 | sed 's/.*versionCode=\([0-9]*\).*/\1/' | tr -d '\r')"
      echo "  [INSTALLED] $pkg (v${ver_name:-?}, code=${ver_code:-?})"
    else
      echo "  [not found] $pkg"
    fi
  done
  echo ""
  echo "--- Root Modules (/data/adb/modules) ---"
  if [ -d /data/adb/modules ]; then
    for mod in /data/adb/modules/*; do
      [ -d "$mod" ] || continue
      mid="${mod##*/}"
      mname=""
      mver=""
      if [ -f "$mod/module.prop" ]; then
        mname="$(grep '^name=' "$mod/module.prop" 2>/dev/null | head -n 1 | cut -d= -f2-)"
        mver="$(grep '^version=' "$mod/module.prop" 2>/dev/null | head -n 1 | cut -d= -f2-)"
      fi
      mstate="enabled"
      [ -f "$mod/disable" ] && mstate="disabled"
      [ -f "$mod/remove" ] && mstate="${mstate}+remove"
      echo "  - $mid | ${mname:-?} | ${mver:-?} | [$mstate]"
    done
  else
    echo "  (none)"
  fi
  echo ""
  echo "--- LSPosed Daemon & Recent Module Log ---"
  lspd_pids="$(get_pkg_pids lspd)"
  echo "lspd PID(s): ${lspd_pids:-not detected}"
  if [ -d /data/adb/lspd/log ]; then
    latest_lspd="$(ls -1t /data/adb/lspd/log/modules_*.log /data/adb/lspd/log/all_*.log /data/adb/lspd/log/*.log 2>/dev/null | head -n 1)"
    if [ -n "$latest_lspd" ] && [ -r "$latest_lspd" ]; then
      echo "Latest LSPosed log: $latest_lspd (tail 150 lines)"
      tail -n 150 "$latest_lspd" 2>/dev/null || true
    else
      echo "  (no readable LSPosed log files)"
    fi
  else
    echo "  (/data/adb/lspd/log not present)"
  fi
  echo ""
  echo "--- Suite Logcat Snapshot (DualWall/ColorOSNova/QuickFlow/PulseBar/EdgeAura/GlassDock/LiquidNav/LockZen/LSPosed) ---"
  echo "(Last 1500 matching lines)"
  logcat -d -v threadtime 2>/dev/null | grep -iE "$SUITE_LOG_REGEX" | tail -n 1500 || true
  echo ""
  echo "--- Crash Buffer (logcat -b crash, last 200 lines) ---"
  logcat -d -b crash -v threadtime 2>/dev/null | tail -n 200 || true
  echo ""
  echo "--- SystemUI / Launcher Fatal Traces (last 100 lines) ---"
  logcat -d -v threadtime 2>/dev/null | grep -iE 'AndroidRuntime|FATAL EXCEPTION' | grep -iE 'systemui|launcher|colorosnova|quickflow|dualwall|pulsebar|edgeaura|glassdock|liquidnav|lockzen|xposed|lsposed' | tail -n 100 || true
} > "$TMP_OUT" 2>&1

if mv -f "$TMP_OUT" "$ACTION_LOG" 2>/dev/null; then
  chmod 0644 "$ACTION_LOG" 2>/dev/null || true
  line_cnt="$(wc -l < "$ACTION_LOG" 2>/dev/null | tr -dc '0-9')"
  byte_cnt="$(wc -c < "$ACTION_LOG" 2>/dev/null | tr -dc '0-9')"
  echo "      Saved snapshot : $ACTION_LOG"
  echo "      Size           : ${line_cnt:-0} lines (${byte_cnt:-0} bytes)"
  echo ""
  echo "Done! SystemUI & Launcher restarted and logs exported."
else
  # Fallback to /data/adb if /sdcard/Download is locked/unavailable
  FALLBACK_LOG="$STATE_DIR/coloros_modules_action.log"
  mv -f "$TMP_OUT" "$FALLBACK_LOG" 2>/dev/null || true
  chmod 0644 "$FALLBACK_LOG" 2>/dev/null || true
  echo "! Could not write to $ACTION_LOG (storage locked?)."
  echo "  Saved fallback snapshot to: $FALLBACK_LOG"
fi

exit 0
