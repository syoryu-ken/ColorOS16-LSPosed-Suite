#!/system/bin/sh
# ==============================================================================
# ColorOS 16 LSPosed Suite — One-Shot Root Diagnostic Bundler
# ==============================================================================
# Collects device/ROM props, Root & LSPosed daemon/module logs, suite APK
# inventory, ColorOS 16 settings & wallpaper state (metadata only, no private
# wallpaper images), process/window/display snapshots, filtered suite logcat,
# crash buffer, and rescue-module logs into:
#
#   /sdcard/coloros_suite_diag.zip   (default)
#
# Usage:
#   su -c sh collect_coloros16_logs.sh
#   sh collect_coloros16_logs.sh [-o /sdcard/custom.zip] [--tail-lines 3000]
# ==============================================================================

set -u

PATH="/system/bin:/system/xbin:/vendor/bin:/data/data/com.termux/files/usr/bin:/data/adb/magisk:/data/adb/ksu/bin:/data/adb/ap/bin:${PATH:-}"
export PATH

SCRIPT_PATH="$0"

DEFAULT_OUT="/sdcard/coloros_suite_diag.zip"
if [ ! -d /sdcard ] && [ -d /storage/emulated/0 ]; then
  DEFAULT_OUT="/storage/emulated/0/coloros_suite_diag.zip"
fi

OUT_FILE="$DEFAULT_OUT"
TAIL_LINES=3000
SUITE_LOG_LINES=4000
LSPD_LOG_LINES=2000
DRY_RUN=0

# All 18 known ColorOS 16 Suite packages
SUITE_PACKAGES="io.github.colorosnova io.github.quickflow io.github.dualwall io.github.edgeaura io.github.glassdock io.github.liquidnav io.github.lockzen io.github.pulsebar io.github.appvault io.github.autoclean io.github.floatdock io.github.hapticcraft io.github.screentone io.github.volumepro io.github.aodcraft io.github.keyforge io.github.netpulse io.github.snapboost"
STANDALONE_PACKAGES="io.github.dualwall io.github.edgeaura io.github.glassdock io.github.liquidnav io.github.lockzen io.github.pulsebar"
SUITE_LOG_REGEX="ColorOSNova|QuickFlow|DualWall|PulseBar|EdgeAura|GlassDock|LiquidNav|LockZen|VolumePro|AppVault|HapticCraft|AutoClean|FloatDock|ScreenTone|AodCraft|KeyForge|NetPulse|SnapBoost|ColorOSNovaRescue|LSPosed-Bridge|LSPosed|Xposed|WallpaperManager|UiModeManager|ScrimController|OplusScrim|NotificationShade|Keyguard"

usage() {
  cat <<EOF
Usage: $(basename "$0") [options]

One-shot Root diagnostic collector for ColorOS 16 / OnePlus Ace 5 Pro LSPosed Suite.
Creates a clean archive at /sdcard/coloros_suite_diag.zip (by default).

Options:
  -o, --output <path>     Output archive path (default: ${DEFAULT_OUT})
  --tail-lines <N>        Raw logcat tail line count (default: ${TAIL_LINES})
  --dry-run               Print collection plan without requiring root or writing files
  -h, --help              Show this help message

Examples:
  su -c sh $(basename "$0")
  sh $(basename "$0") -o /sdcard/Download/coloros_suite_diag.zip
EOF
}

shell_quote() {
  printf "'"
  printf '%s' "$1" | sed "s/'/'\\\\''/g"
  printf "'"
}

now_ts() {
  date '+%Y-%m-%d %H:%M:%S %Z' 2>/dev/null || echo "unknown-time"
}

get_pkg_pids() {
  pkg="$1"
  pids=""
  if [ -x /system/bin/pidof ]; then
    pids="$(/system/bin/pidof "$pkg" 2>/dev/null || true)"
  elif command -v pidof >/dev/null 2>&1; then
    pids="$(pidof "$pkg" 2>/dev/null || true)"
  fi
  if [ -z "$pids" ]; then
    for p in /proc/[0-9]*; do
      [ -r "$p/cmdline" ] || continue
      cmd="$(tr '\0' ' ' < "$p/cmdline" 2>/dev/null | cut -d' ' -f1)"
      if [ "$cmd" = "$pkg" ]; then
        pids="$pids ${p#/proc/}"
      fi
    done
  fi
  printf '%s' "$pids" | sed 's/^ *//; s/ *$//'
}

detect_root_manager() {
  if [ "${KSU:-}" = "true" ] || [ -d /data/adb/ksu ] || command -v ksud >/dev/null 2>&1; then
    if [ "${KSU_NEXT:-}" = "true" ]; then
      echo "KernelSU Next (${KSU_VER:-installed})"
    else
      v="$(ksud -V 2>/dev/null | head -n 1 || true)"
      echo "KernelSU (${KSU_VER:-${v:-installed}})"
    fi
  elif [ "${APATCH:-}" = "true" ] || [ -d /data/adb/ap ] || command -v apd >/dev/null 2>&1; then
    v="$(apd -V 2>/dev/null | head -n 1 || true)"
    echo "APatch (${APATCH_VER:-${v:-installed}})"
  elif [ -n "${MAGISK_VER:-}" ] || command -v magisk >/dev/null 2>&1; then
    v="$(magisk -v 2>/dev/null | head -n 1 || true)"
    echo "Magisk (${MAGISK_VER:-${v:-installed}})"
  else
    echo "Unknown"
  fi
}

# Parse args
while [ "$#" -gt 0 ]; do
  case "$1" in
    -o|--output)
      if [ "$#" -lt 2 ]; then
        echo "[ERROR] Option '$1' requires a path argument." >&2
        exit 1
      fi
      OUT_FILE="$2"
      shift 2
      ;;
    --tail-lines)
      if [ "$#" -lt 2 ]; then
        echo "[ERROR] Option '--tail-lines' requires a numeric argument." >&2
        exit 1
      fi
      case "$2" in
        ''|*[!0-9]*)
          echo "[ERROR] --tail-lines must be a positive integer." >&2
          exit 1
          ;;
      esac
      TAIL_LINES="$2"
      shift 2
      ;;
    --dry-run)
      DRY_RUN=1
      shift
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "[ERROR] Unknown option: $1" >&2
      usage >&2
      exit 1
      ;;
  esac
done

if [ "$DRY_RUN" -eq 1 ]; then
  echo "[DRY-RUN] ColorOS 16 Suite Diagnostic Collector"
  echo "  Output target   : $OUT_FILE"
  echo "  Raw logcat tail : $TAIL_LINES lines"
  echo "  Sections        : 00_summary, 01_device_rom_display, 02_root_and_lsposed,"
  echo "                    03_suite_packages, 04_coloros16_settings_wallpaper,"
  echo "                    05_processes_windows_display, 06_logcat_suite_filtered,"
  echo "                    07_logcat_crash_fatal, 08_logcat_tail, 09_rescue_logs/"
  exit 0
fi

# Auto-elevate via su if running unprivileged (e.g. Termux)
if [ "$(id -u 2>/dev/null || echo 1000)" -ne 0 ]; then
  if command -v su >/dev/null 2>&1; then
    echo "[INFO] Elevating via su..."
    cmd="sh $(shell_quote "$SCRIPT_PATH") -o $(shell_quote "$OUT_FILE") --tail-lines $(shell_quote "$TAIL_LINES")"
    exec su -c "$cmd"
  else
    echo "[ERROR] Root access required (uid != 0) and 'su' not found." >&2
    exit 1
  fi
fi

STAGE_BASE="/data/local/tmp"
[ -d "$STAGE_BASE" ] || STAGE_BASE="/tmp"
WORK_DIR="${STAGE_BASE}/coloros_suite_diag_$$"
TMP_ARCHIVE="${STAGE_BASE}/coloros_suite_diag_$$.zip"

cleanup() {
  rm -rf "$WORK_DIR" "$TMP_ARCHIVE" "${TMP_ARCHIVE%.zip}.tar.gz" 2>/dev/null || true
}
trap cleanup EXIT INT TERM

mkdir -p "$WORK_DIR/lspd_logs" "$WORK_DIR/rescue_logs" || {
  echo "[ERROR] Failed to create staging directory: $WORK_DIR" >&2
  exit 1
}

echo "================================================================"
echo " ColorOS 16 LSPosed Suite — One-Shot Root Diagnostic Bundler"
echo "================================================================"
echo "[1/9] Collecting device, ROM & display properties..."
{
  echo "=== Device & ROM Snapshot ==="
  echo "Collected At      : $(now_ts)"
  echo "Manufacturer      : $(getprop ro.product.manufacturer 2>/dev/null)"
  echo "Model             : $(getprop ro.product.model 2>/dev/null)"
  echo "Device            : $(getprop ro.product.device 2>/dev/null)"
  echo "Android Release   : $(getprop ro.build.version.release 2>/dev/null) (SDK $(getprop ro.build.version.sdk 2>/dev/null))"
  echo "Build Display ID  : $(getprop ro.build.display.id 2>/dev/null)"
  echo "ColorOS Version   : $(getprop ro.build.version.oplusrom 2>/dev/null)"
  echo "Fingerprint       : $(getprop ro.build.fingerprint 2>/dev/null)"
  echo "ABI List          : $(getprop ro.product.cpu.abilist 2>/dev/null)"
  echo "Boot Completed    : $(getprop sys.boot_completed 2>/dev/null)"
  echo "SELinux Mode      : $(getenforce 2>/dev/null || echo 'unknown')"
  echo "Kernel            : $(uname -a 2>/dev/null)"
  echo "Uptime            : $(uptime 2>/dev/null)"
  echo ""
  echo "=== Screen Geometry ==="
  wm size 2>/dev/null || true
  wm density 2>/dev/null || true
  echo ""
  echo "=== Memory & Storage ==="
  free -m 2>/dev/null || head -n 10 /proc/meminfo 2>/dev/null || true
  echo ""
  df -h /data /sdcard 2>/dev/null || df /data 2>/dev/null || true
} > "$WORK_DIR/01_device_rom_display.txt" 2>&1

echo "[2/9] Collecting Root manager, modules & LSPosed daemon/logs..."
{
  echo "=== Root & LSPosed Environment ==="
  echo "Root Manager      : $(detect_root_manager)"
  echo "lspd PID(s)       : $(get_pkg_pids lspd || echo 'not detected')"
  echo "Zygisk/LSPosed    :"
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
      state="enabled"
      [ -f "$mod/disable" ] && state="disabled"
      [ -f "$mod/remove" ] && state="${state}+remove"
      echo "  - $mid | ${mname:-?} | ${mver:-?} | [$state]"
    done
  else
    echo "  (/data/adb/modules not found)"
  fi
  echo ""
  echo "=== Rescue Helper State (/data/adb/colorosnova_*) ==="
  echo "Boot counter      : $(cat /data/adb/colorosnova_boot_count 2>/dev/null || echo 'not present')"
  echo "Log-only flag     : $([ -f /data/adb/colorosnova_rescue_log_only ] && echo 'PRESENT' || echo 'none')"
  echo "Rescue triggered  : $([ -f /data/adb/colorosnova_rescue_triggered ] && echo 'YES' || echo 'no')"
  if [ -f /data/adb/colorosnova_rescue_triggered ]; then
    sed 's/^/  /' /data/adb/colorosnova_rescue_triggered 2>/dev/null || true
  fi
  echo ""
  echo "=== /data/adb/lspd/log Directory Listing ==="
  ls -la /data/adb/lspd/log 2>/dev/null || echo "  (/data/adb/lspd/log not present)"
} > "$WORK_DIR/02_root_and_lsposed.txt" 2>&1

if [ -d /data/adb/lspd/log ]; then
  for pattern in "modules_*.log" "all_*.log" "daemon*.log"; do
    # shellcheck disable=SC2086
    latest="$(ls -1t /data/adb/lspd/log/$pattern 2>/dev/null | head -n 1 || true)"
    if [ -n "$latest" ] && [ -r "$latest" ]; then
      base_name="$(basename "$latest")"
      tail -n "$LSPD_LOG_LINES" "$latest" > "$WORK_DIR/lspd_logs/$base_name" 2>/dev/null || true
    fi
  done
fi

echo "[3/9] Auditing installed ColorOS 16 Suite APKs & coexistence conflicts..."
HAS_NOVA=0
HAS_QUICKFLOW=0
HAS_AUTOCLEAN=0
INSTALLED_STANDALONE=""
INSTALLED_TOTAL=0

{
  echo "=== Installed ColorOS 16 Suite Packages ==="
  for pkg in $SUITE_PACKAGES; do
    if pm path "$pkg" >/dev/null 2>&1; then
      INSTALLED_TOTAL=$((INSTALLED_TOTAL + 1))
      [ "$pkg" = "io.github.colorosnova" ] && HAS_NOVA=1
      [ "$pkg" = "io.github.quickflow" ] && HAS_QUICKFLOW=1
      [ "$pkg" = "io.github.autoclean" ] && HAS_AUTOCLEAN=1
      for sp in $STANDALONE_PACKAGES; do
        [ "$pkg" = "$sp" ] && INSTALLED_STANDALONE="$INSTALLED_STANDALONE $pkg"
      done

      pkg_path="$(pm path "$pkg" 2>/dev/null | head -n 1 | tr -d '\r')"
      dump="$(dumpsys package "$pkg" 2>/dev/null || true)"
      ver_name="$(printf '%s\n' "$dump" | grep 'versionName=' | head -n 1 | sed 's/.*versionName=//' | tr -d '\r' | sed 's/ *$//')"
      ver_code="$(printf '%s\n' "$dump" | grep 'versionCode=' | head -n 1 | sed 's/.*versionCode=\([0-9]*\).*/\1/' | tr -d '\r')"
      upd_time="$(printf '%s\n' "$dump" | grep 'lastUpdateTime=' | head -n 1 | sed 's/.*lastUpdateTime=//' | tr -d '\r' | sed 's/ *$//')"
      echo "  [INSTALLED] $pkg | v${ver_name:-?} (code=${ver_code:-?}) | updated=${upd_time:-?} | ${pkg_path}"
    else
      echo "  [absent]    $pkg"
    fi
  done

  echo ""
  echo "=== Other io.github.* Packages ==="
  pm list packages io.github. 2>/dev/null | tr -d '\r' || true

  echo ""
  echo "=== Coexistence Sanity Checks ==="
  if [ "$HAS_NOVA" -eq 1 ] && [ -n "$INSTALLED_STANDALONE" ]; then
    echo "  [CONFLICT!] ColorOSNova (io.github.colorosnova) is installed alongside standalone beautification APK(s):$INSTALLED_STANDALONE"
    echo "              Disable or uninstall standalone beautification APKs to avoid duplicate hooks!"
  else
    echo "  [OK] No ColorOSNova vs standalone beautification conflict detected."
  fi
  if [ "$HAS_QUICKFLOW" -eq 1 ] && [ "$HAS_AUTOCLEAN" -eq 1 ]; then
    echo "  [NOTE] Both QuickFlow and AutoClean are installed. Enable notification filtering in only one of them."
  fi
} > "$WORK_DIR/03_suite_packages.txt" 2>&1

echo "[4/9] Collecting ColorOS 16 Settings, UiMode & Wallpaper diagnostics..."
{
  echo "=== Critical ColorOS 16 Settings (Read-Only) ==="
  for k in ui_night_mode oplus_customize_settings_dark_wallpaper Setting_Inspiration_Theme_Type oplus_sysui_qs_tiles no_frozen enabled_accessibility_services; do
    echo "  secure/$k = $(settings get secure "$k" 2>/dev/null || echo '<err>')"
  done
  for k in systemui_lockWallpaper screen_brightness screen_brightness_mode peak_refresh_rate min_refresh_rate accelerometer_rotation user_rotation; do
    echo "  system/$k = $(settings get system "$k" 2>/dev/null || echo '<err>')"
  done
  for k in animator_duration_scale transition_animation_scale window_animation_scale; do
    echo "  global/$k = $(settings get global "$k" 2>/dev/null || echo '<err>')"
  done

  echo ""
  echo "=== Wallpaper Storage Metadata (/data/system/users/0/wallpaper*) ==="
  ls -la /data/system/users/0/wallpaper* 2>/dev/null || echo "  (unreadable or absent)"

  echo ""
  echo "=== dumpsys uimode ==="
  dumpsys uimode 2>/dev/null || true

  echo ""
  echo "=== dumpsys wallpaper ==="
  dumpsys wallpaper 2>/dev/null | head -n 300 || true
} > "$WORK_DIR/04_coloros16_settings_wallpaper.txt" 2>&1

echo "[5/9] Collecting process, window overlay & display refresh-rate state..."
{
  echo "=== Key Running Processes ==="
  ps -A 2>/dev/null | grep -iE 'PID|system_server|systemui|launcher|lspd|zygote|wallpaper|keyguard|oplus\.theme|pictorial' | head -n 100 || true

  echo ""
  echo "=== Display Modes & Refresh Rate (dumpsys display summary) ==="
  dumpsys display 2>/dev/null | grep -iE 'mActiveMode|DisplayModeRecord|refreshRate|mState=|DisplayCutout|mDisplayInfo|Brightness' | head -n 120 || true

  echo ""
  echo "=== Window Overlay Stack (dumpsys window windows headers/types/flags) ==="
  dumpsys window windows 2>/dev/null | grep -E 'Window #[0-9]+|ty=|fl=|pfl=|mViewVisibility|mHasSurface|mFrame=|package=' | head -n 350 || true
} > "$WORK_DIR/05_processes_windows_display.txt" 2>&1

echo "[6/9] Exporting filtered Suite & LSPosed logcat (up to ${SUITE_LOG_LINES} lines)..."
{
  echo "=== Filtered Suite Logcat (max ${SUITE_LOG_LINES} lines) ==="
  logcat -d -v threadtime 2>/dev/null | grep -iE "$SUITE_LOG_REGEX" | tail -n "$SUITE_LOG_LINES" || true
} > "$WORK_DIR/06_logcat_suite_filtered.txt" 2>&1

echo "[7/9] Exporting crash buffer, fatal exceptions & ANR index..."
{
  echo "=== Crash Buffer (logcat -b crash, last 500 lines) ==="
  logcat -d -b crash -v threadtime 2>/dev/null | tail -n 500 || true

  echo ""
  echo "=== Fatal / ANR / Binder Error Traces ==="
  logcat -d -v threadtime 2>/dev/null | grep -iE 'AndroidRuntime|FATAL EXCEPTION|ANR in|DeadObjectException|TransactionTooLargeException|Watchdog' | tail -n 300 || true

  echo ""
  echo "=== Recent /data/anr Listing ==="
  ls -lt /data/anr 2>/dev/null | head -n 20 || echo "  (/data/anr empty or unreadable)"
} > "$WORK_DIR/07_logcat_crash_fatal.txt" 2>&1

echo "[8/9] Exporting raw logcat tail (last ${TAIL_LINES} lines)..."
logcat -d -v threadtime 2>/dev/null | tail -n "$TAIL_LINES" > "$WORK_DIR/08_logcat_tail.txt" 2>&1 || true

# Copy rescue helper & action logs if present
for rlog in \
  /data/adb/colorosnova_rescue_bootloop.log \
  /data/adb/colorosnova_rescue_service.log \
  /data/adb/colorosnova_rescue_triggered \
  /sdcard/Download/coloros_modules_action.log \
  /storage/emulated/0/Download/coloros_modules_action.log; do
  if [ -f "$rlog" ] && [ -r "$rlog" ]; then
    cp -f "$rlog" "$WORK_DIR/rescue_logs/$(basename "$rlog")" 2>/dev/null || true
  fi
done

# Write top-level manifest / summary
{
  echo "ColorOS 16 LSPosed Suite — Diagnostic Bundle Manifest"
  echo "====================================================="
  echo "Generated At : $(now_ts)"
  echo "Device       : $(getprop ro.product.model 2>/dev/null) ($(getprop ro.build.display.id 2>/dev/null))"
  echo "ColorOS ROM  : $(getprop ro.build.version.oplusrom 2>/dev/null)"
  echo "Root Manager : $(detect_root_manager)"
  echo "lspd PID(s)  : $(get_pkg_pids lspd || echo 'not detected')"
  echo ""
  echo "Bundled Files:"
  (CDPATH= cd -- "$WORK_DIR" && find . -type f | sort | while IFS= read -r f; do
    sz="$(wc -c < "$f" 2>/dev/null | tr -dc '0-9')"
    printf '  %-42s %10s bytes\n' "$f" "${sz:-0}"
  done)
} > "$WORK_DIR/00_summary.txt" 2>&1

echo "[9/9] Packaging diagnostic archive..."
OUT_DIR="$(dirname "$OUT_FILE")"
mkdir -p "$OUT_DIR" 2>/dev/null || true

PACKAGED_PATH=""
PACKAGER_USED=""

if command -v zip >/dev/null 2>&1; then
  if (CDPATH= cd -- "$WORK_DIR" && zip -rq "$TMP_ARCHIVE" .); then
    PACKAGER_USED="zip"
  fi
fi

if [ -z "$PACKAGER_USED" ] && command -v python3 >/dev/null 2>&1; then
  if python3 - "$WORK_DIR" "$TMP_ARCHIVE" <<'PYEOF'
import os, sys, zipfile
src, dst = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(dst, "w", compression=zipfile.ZIP_DEFLATED) as zf:
    for root, _, files in os.walk(src):
        for fn in sorted(files):
            full = os.path.join(root, fn)
            rel = os.path.relpath(full, src)
            zf.write(full, rel)
PYEOF
  then
    PACKAGER_USED="python3-zipfile"
  fi
fi

if [ -n "$PACKAGER_USED" ] && [ -f "$TMP_ARCHIVE" ]; then
  if mv -f "$TMP_ARCHIVE" "$OUT_FILE" 2>/dev/null || cp -f "$TMP_ARCHIVE" "$OUT_FILE" 2>/dev/null; then
    chmod 0644 "$OUT_FILE" 2>/dev/null || true
    PACKAGED_PATH="$OUT_FILE"
  else
    FALLBACK="/data/adb/coloros_suite_diag.zip"
    cp -f "$TMP_ARCHIVE" "$FALLBACK" 2>/dev/null || true
    chmod 0644 "$FALLBACK" 2>/dev/null || true
    PACKAGED_PATH="$FALLBACK"
    echo "[WARN] Could not write to $OUT_FILE (FBE/storage unavailable); saved to $FALLBACK" >&2
  fi
else
  # Guaranteed fallback on stock Android (toybox tar + gzip) when zip/python3 unavailable
  TAR_TMP="${TMP_ARCHIVE%.zip}.tar.gz"
  TAR_OUT="${OUT_FILE%.zip}.tar.gz"
  if (CDPATH= cd -- "$WORK_DIR" && tar -czf "$TAR_TMP" . 2>/dev/null); then
    PACKAGER_USED="tar+gzip (zip/python3 not installed on device)"
    if mv -f "$TAR_TMP" "$TAR_OUT" 2>/dev/null || cp -f "$TAR_TMP" "$TAR_OUT" 2>/dev/null; then
      chmod 0644 "$TAR_OUT" 2>/dev/null || true
      PACKAGED_PATH="$TAR_OUT"
    else
      FALLBACK="/data/adb/coloros_suite_diag.tar.gz"
      cp -f "$TAR_TMP" "$FALLBACK" 2>/dev/null || true
      PACKAGED_PATH="$FALLBACK"
    fi
  else
    echo "[ERROR] Neither zip, python3, nor tar succeeded in creating archive." >&2
    exit 1
  fi
fi

BYTES="$(wc -c < "$PACKAGED_PATH" 2>/dev/null | tr -dc '0-9')"
KIB="$(awk -v b="${BYTES:-0}" 'BEGIN { printf "%.1f", b / 1024 }' 2>/dev/null || echo '?')"
SHA=""
if command -v sha256sum >/dev/null 2>&1; then
  SHA="$(sha256sum "$PACKAGED_PATH" 2>/dev/null | awk '{print $1}')"
fi

echo ""
echo "================================================================"
echo " Diagnostic bundle ready!"
echo "   File     : $PACKAGED_PATH"
echo "   Packager : $PACKAGER_USED"
echo "   Size     : ${KIB} KiB (${BYTES:-0} bytes)"
[ -n "$SHA" ] && echo "   SHA-256  : $SHA"
echo "================================================================"
exit 0
