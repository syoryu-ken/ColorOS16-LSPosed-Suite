#!/system/bin/sh
# ==============================================================================
# ColorOS 16 LSPosed Suite — On-Device Root Batch Installer (Termux / MT / su)
# ==============================================================================
# Installs signed release APKs directly on a rooted OnePlus / ColorOS 16 device
# using `pm install -r` (preserving existing LSPosed module scopes & settings).
#
# Uses stdin streaming (`pm install -r -S <bytes> < apk`) to avoid Android 14-16
# SELinux / FUSE restrictions when APKs live under /sdcard/Download/, with
# automatic /data/local/tmp staging fallback if needed.
#
# Modes:
#   --recommended     Install ColorOSNova (all-in-one beautification) + QuickFlow
#   --extras          Install all extra convenience modules (AppVault, AutoClean,
#                     FloatDock, HapticCraft, ScreenTone, VolumePro, AodCraft,
#                     KeyForge, NetPulse, SnapBoost, + any extra *-signed.apk)
#   --all-standalone  Install the 6 standalone beautification APKs:
#                     (DualWall, EdgeAura, GlassDock, LiquidNav, LockZen, PulseBar)
#                     WARNING: Mutually exclusive with ColorOSNova!
#
# Optional:
#   --apk-dir <dir>   Directory holding *-signed.apk (flat folder OR suite root
#                     with <Module>/releases/*-signed.apk)
#   --restart-ui      Restart SystemUI & ColorOS Launcher after install
#   --dry-run         Preview resolved APKs & commands without root or install
#   -y, --yes         Skip interactive conflict confirmation prompts
#   --no-color        Disable ANSI color output
#   -h, --help        Show usage help
# ==============================================================================

set -u

PATH="/system/bin:/system/xbin:/vendor/bin:/data/data/com.termux/files/usr/bin:/data/adb/magisk:/data/adb/ksu/bin:/data/adb/ap/bin:${PATH:-}"
export PATH

SCRIPT_PATH="$0"
SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "$0")" 2>/dev/null && pwd || pwd)"

# Canonical module groups (POSIX space-separated lists)
RECOMMENDED_MODULES="ColorOSNova QuickFlow"
STANDALONE_MODULES="DualWall EdgeAura GlassDock LiquidNav LockZen PulseBar"
STANDALONE_PACKAGES="io.github.dualwall io.github.edgeaura io.github.glassdock io.github.liquidnav io.github.lockzen io.github.pulsebar"
KNOWN_EXTRA_MODULES="AppVault AutoClean FloatDock HapticCraft ScreenTone VolumePro AodCraft KeyForge NetPulse SnapBoost"

APK_DIR=""
MODE_RECOMMENDED=0
MODE_EXTRAS=0
MODE_STANDALONE=0
RESTART_UI=0
DRY_RUN=0
ASSUME_YES=0
USE_COLOR=1

if [ -n "${NO_COLOR:-}" ] || [ ! -t 1 ]; then
  USE_COLOR=0
fi

init_colors() {
  if [ "$USE_COLOR" -eq 1 ]; then
    ESC="$(printf '\033')"
    C_RESET="${ESC}[0m"
    C_BOLD="${ESC}[1m"
    C_DIM="${ESC}[2m"
    C_BRED="${ESC}[1;31m"
    C_BGREEN="${ESC}[1;32m"
    C_YELLOW="${ESC}[33m"
    C_BYELLOW="${ESC}[1;33m"
    C_CYAN="${ESC}[36m"
    C_BCYAN="${ESC}[1;36m"
  else
    C_RESET="" C_BOLD="" C_DIM="" C_BRED="" C_BGREEN=""
    C_YELLOW="" C_BYELLOW="" C_CYAN="" C_BCYAN=""
  fi
}

log_info() { printf '%s[INFO]%s  %s\n' "$C_CYAN" "$C_RESET" "$*"; }
log_ok()   { printf '%s[OK]%s    %s\n' "$C_BGREEN" "$C_RESET" "$*"; }
log_warn() { printf '%s[WARN]%s  %s\n' "$C_BYELLOW" "$C_RESET" "$*" >&2; }
log_err()  { printf '%s[ERROR]%s %s\n' "$C_BRED" "$C_RESET" "$*" >&2; }

usage() {
  cat <<EOF
Usage: $(basename "$0") <mode> [options]

Modes (pick one, optionally combined with --extras):
  --recommended         Install ColorOSNova + QuickFlow (recommended 2-APK combo)
  --extras              Install extra convenience modules (AppVault, AutoClean,
                        FloatDock, HapticCraft, ScreenTone, VolumePro, AodCraft,
                        KeyForge, NetPulse, SnapBoost + any extra *-signed.apk)
  --all-standalone      Install the 6 standalone beautification APKs:
                        (DualWall, EdgeAura, GlassDock, LiquidNav, LockZen, PulseBar)
                        WARNING: Mutually exclusive with ColorOSNova!

Options:
  --apk-dir <dir>       Folder containing *-signed.apk files (flat directory) OR
                        suite workspace root containing <Module>/releases/*.apk.
                        Auto-detects script dir, /sdcard/Download/ColorOS16Suite,
                        /sdcard/Download, or parent suite workspace if omitted.
  --restart-ui          Restart com.android.systemui & com.android.launcher after install
  --dry-run             Preview resolved APKs & pm install commands without installing
  -y, --yes             Skip interactive conflict confirmations
  --no-color            Disable colored output
  -h, --help            Show this help message

Examples (Termux / MT Manager / ADB su):
  sh $(basename "$0") --recommended --apk-dir /sdcard/Download/ColorOS16Suite --restart-ui
  sh $(basename "$0") --recommended --extras --restart-ui
  sh $(basename "$0") --all-standalone --dry-run
EOF
}

list_contains() {
  needle="$1"
  haystack="$2"
  for item in $haystack; do
    if [ "$item" = "$needle" ]; then
      return 0
    fi
  done
  return 1
}

shell_quote() {
  printf "'"
  printf '%s' "$1" | sed "s/'/'\\\\''/g"
  printf "'"
}

auto_elevate_if_needed() {
  if [ "$DRY_RUN" -eq 1 ]; then
    return 0
  fi
  uid="$(id -u 2>/dev/null || echo 1000)"
  if [ "$uid" -eq 0 ]; then
    return 0
  fi
  if ! command -v su >/dev/null 2>&1; then
    log_err "Root privileges required (current uid=$uid) and 'su' not found in PATH."
    log_err "Run inside MT Manager Root shell, Termux with Magisk/KSU/APatch, or 'adb shell su -c ...'."
    exit 1
  fi
  log_info "Current uid=$uid (non-root); re-executing with 'su'..."
  cmd="sh $(shell_quote "$SCRIPT_PATH")"
  for arg in "$@"; do
    cmd="$cmd $(shell_quote "$arg")"
  done
  exec su -c "$cmd"
}

detect_default_apk_dir() {
  # 1. Flat APKs in current directory or script directory
  for candidate in "$PWD" "$SCRIPT_DIR" "/sdcard/Download/ColorOS16Suite" "/storage/emulated/0/Download/ColorOS16Suite" "/sdcard/Download" "/storage/emulated/0/Download"; do
    if [ -d "$candidate" ]; then
      for f in "$candidate"/*-signed.apk "$candidate"/*.apk; do
        if [ -f "$f" ]; then
          printf '%s\n' "$candidate"
          return 0
        fi
      done
    fi
  done
  # 2. Suite workspace root layout (<root>/<Module>/releases/*-signed.apk)
  parent_dir="$(CDPATH= cd -- "$SCRIPT_DIR/.." 2>/dev/null && pwd || echo "")"
  for candidate in "$parent_dir" "/home/antigravity"; do
    if [ -n "$candidate" ] && [ -d "$candidate/DualWall/releases" ]; then
      printf '%s\n' "$candidate"
      return 0
    fi
  done
  printf '%s\n' "/sdcard/Download/ColorOS16Suite"
}

get_file_size() {
  f="$1"
  sz="$(wc -c < "$f" 2>/dev/null | tr -dc '0-9')"
  case "$sz" in
    ''|*[!0-9]*) echo "0" ;;
    *) echo "$sz" ;;
  esac
}

format_mib() {
  bytes="$1"
  awk -v b="$bytes" 'BEGIN { printf "%.2f", b / 1048576 }' 2>/dev/null || echo "?"
}

find_module_apk() {
  mod="$1"
  best=""

  # Strategy A: Flat directory (<APK_DIR>/<Module>-*-signed.apk or <Module>*.apk)
  for pat in "$APK_DIR/${mod}-"*-signed.apk "$APK_DIR/${mod}"*-signed.apk "$APK_DIR/${mod}-"*.apk; do
    if [ -f "$pat" ]; then
      if [ -z "$best" ] || [ "$pat" -nt "$best" ]; then
        best="$pat"
      fi
    fi
  done
  if [ -n "$best" ]; then
    printf '%s\n' "$best"
    return 0
  fi

  # Strategy B: Suite workspace tree (<APK_DIR>/<Module>/releases/*-signed.apk)
  if [ -d "$APK_DIR/$mod/releases" ]; then
    for pat in "$APK_DIR/$mod/releases/"*-signed.apk; do
      if [ -f "$pat" ]; then
        if [ -z "$best" ] || [ "$pat" -nt "$best" ]; then
          best="$pat"
        fi
      fi
    done
  fi
  if [ -n "$best" ]; then
    printf '%s\n' "$best"
    return 0
  fi

  return 1
}

discover_extra_modules() {
  extras="$KNOWN_EXTRA_MODULES"

  # Discover additional flat *-signed.apk files in APK_DIR
  if [ -d "$APK_DIR" ]; then
    for f in "$APK_DIR"/*-signed.apk; do
      [ -f "$f" ] || continue
      base="$(basename "$f")"
      mod_guess="${base%%-*}"
      [ -n "$mod_guess" ] || continue
      if list_contains "$mod_guess" "$RECOMMENDED_MODULES"; then continue; fi
      if list_contains "$mod_guess" "$STANDALONE_MODULES"; then continue; fi
      if list_contains "$mod_guess" "$extras"; then continue; fi
      extras="$extras $mod_guess"
    done

    # Discover additional workspace dirs (<APK_DIR>/<Mod>/releases)
    for d in "$APK_DIR"/*/; do
      [ -d "$d" ] || continue
      base="$(basename "$d")"
      case "$base" in
        SuiteTools|SuiteDocs|scratch|upload|.*) continue ;;
      esac
      if list_contains "$base" "$RECOMMENDED_MODULES"; then continue; fi
      if list_contains "$base" "$STANDALONE_MODULES"; then continue; fi
      if list_contains "$base" "$extras"; then continue; fi
      if [ -d "$d/releases" ]; then
        extras="$extras $base"
      fi
    done
  fi

  printf '%s\n' "$extras"
}

print_standalone_conflict_warning() {
  printf '\n%s================================================================================%s\n' "$C_BYELLOW" "$C_RESET" >&2
  printf '%s  WARNING: DO NOT INSTALL ColorOSNova AND STANDALONE BEAUTIFICATION APKs TOGETHER!%s\n' "$C_BRED" "$C_RESET" >&2
  printf '%s================================================================================%s\n' "$C_BYELLOW" "$C_RESET" >&2
  printf '  ColorOSNova already integrates ALL 6 beautification engines:\n' >&2
  printf '    DualWall, EdgeAura, GlassDock, LiquidNav, LockZen, PulseBar\n\n' >&2
  printf '  Running BOTH ColorOSNova and standalone beautification APKs together causes\n' >&2
  printf '  duplicate Xposed hooks, double overlays, and wallpaper write races!\n' >&2
  printf '  Choose EITHER:\n' >&2
  printf '    - Recommended:  --recommended  (ColorOSNova + QuickFlow)\n' >&2
  printf '    - Standalone:   --all-standalone (individual APKs, without ColorOSNova)\n' >&2
  printf '%s================================================================================%s\n\n' "$C_BYELLOW" "$C_RESET" >&2
}

confirm_proceed() {
  prompt_msg="$1"
  if [ "$ASSUME_YES" -eq 1 ]; then
    log_warn "Proceeding non-interactively (--yes specified)."
    return 0
  fi
  if [ ! -t 0 ]; then
    log_err "Refusing to proceed on conflict in non-interactive mode. Re-run with --yes to override."
    return 1
  fi
  printf '%s%s [y/N]: %s' "$C_BYELLOW" "$prompt_msg" "$C_RESET" >&2
  read -r reply || reply=""
  case "$reply" in
    y|Y|yes|YES) return 0 ;;
    *) return 1 ;;
  esac
}

check_device_package_conflicts() {
  if ! command -v pm >/dev/null 2>&1; then
    return 0
  fi
  installed_pkgs="$(pm list packages io.github. 2>/dev/null | tr -d '\r' || true)"

  if [ "$MODE_RECOMMENDED" -eq 1 ]; then
    found=""
    for pkg in $STANDALONE_PACKAGES; do
      if printf '%s\n' "$installed_pkgs" | grep -qx "package:${pkg}"; then
        found="$found $pkg"
      fi
    done
    if [ -n "$found" ]; then
      log_warn "Detected standalone beautification module(s) already installed:"
      for pkg in $found; do
        printf '         - %s\n' "$pkg" >&2
      done
      log_warn "ColorOSNova replaces these 6 standalone modules! Disable or uninstall them"
      log_warn "in LSPosed Manager (e.g. 'pm uninstall <pkg>') to prevent duplicate hooks."
    fi
  fi

  if [ "$MODE_STANDALONE" -eq 1 ]; then
    if printf '%s\n' "$installed_pkgs" | grep -qx "package:io.github.colorosnova"; then
      log_warn "Detected 'io.github.colorosnova' (ColorOSNova) ALREADY installed on this device!"
      log_warn "Running standalone beautification APKs alongside ColorOSNova WILL cause conflicts."
      if ! confirm_proceed "Continue installing standalone APKs while ColorOSNova is present?"; then
        log_err "Aborted by user to avoid ColorOSNova + standalone beautification conflict."
        exit 2
      fi
    fi
  fi
}

pm_install_apk() {
  apk_path="$1"
  size_bytes="$2"

  # Primary method: stdin streaming bypasses Android 14-16 /sdcard FUSE/SELinux denial
  if [ "$size_bytes" -gt 0 ]; then
    if out="$(pm install -r -S "$size_bytes" < "$apk_path" 2>&1)"; then
      case "$out" in
        *Success*) return 0 ;;
      esac
    fi
  fi

  # Fallback method: stage to /data/local/tmp with world-readable 0644
  tmp_apk="/data/local/tmp/.suite_install_$$.apk"
  rm -f "$tmp_apk" 2>/dev/null || true
  if cp -f "$apk_path" "$tmp_apk" 2>/dev/null; then
    chmod 0644 "$tmp_apk" 2>/dev/null || true
    out="$(pm install -r "$tmp_apk" 2>&1)"
    rc=$?
    rm -f "$tmp_apk" 2>/dev/null || true
    if [ "$rc" -eq 0 ]; then
      case "$out" in
        *Success*) return 0 ;;
      esac
    fi
    printf '%s\n' "$out" >&2
    return 1
  fi

  # Last resort: direct pm install -r
  pm install -r "$apk_path"
}

get_pkg_pids() {
  pkg="$1"
  pids=""
  if [ -x /system/bin/pidof ]; then
    pids="$(/system/bin/pidof "$pkg" 2>/dev/null || true)"
  elif command -v pidof >/dev/null 2>&1; then
    pids="$(pidof "$pkg" 2>/dev/null || true)"
  fi
  printf '%s' "$pids"
}

restart_ui_processes() {
  log_info "Restarting com.android.systemui & com.android.launcher..."
  sysui_before="$(get_pkg_pids com.android.systemui)"
  if [ -x /system/bin/killall ]; then
    /system/bin/killall com.android.systemui 2>/dev/null || true
  fi
  sysui_still="$(get_pkg_pids com.android.systemui)"
  if [ -n "$sysui_still" ] && [ "$sysui_still" = "$sysui_before" ]; then
    for p in $sysui_still; do
      kill "$p" 2>/dev/null || true
    done
  fi

  am force-stop com.android.launcher 2>/dev/null || true
  if [ -x /system/bin/killall ]; then
    /system/bin/killall com.android.launcher 2>/dev/null || true
  fi
  if [ -n "$(get_pkg_pids com.oppo.launcher)" ]; then
    am force-stop com.oppo.launcher 2>/dev/null || true
  fi
  log_ok "UI restart signals dispatched."
}

# Save original arguments for potential su re-exec
ORIG_COUNT=$#
if [ "$ORIG_COUNT" -eq 0 ]; then
  init_colors
  usage
  exit 1
fi

# Parse CLI flags
i=1
while [ "$#" -gt 0 ]; do
  case "$1" in
    --recommended)
      MODE_RECOMMENDED=1
      shift
      ;;
    --extras)
      MODE_EXTRAS=1
      shift
      ;;
    --all-standalone)
      MODE_STANDALONE=1
      shift
      ;;
    --apk-dir)
      if [ "$#" -lt 2 ]; then
        init_colors
        log_err "Option '--apk-dir' requires a directory argument."
        exit 1
      fi
      APK_DIR="$2"
      shift 2
      ;;
    --restart-ui)
      RESTART_UI=1
      shift
      ;;
    --dry-run)
      DRY_RUN=1
      shift
      ;;
    -y|--yes)
      ASSUME_YES=1
      shift
      ;;
    --no-color)
      USE_COLOR=0
      shift
      ;;
    -h|--help)
      init_colors
      usage
      exit 0
      ;;
    *)
      init_colors
      log_err "Unknown option: $1"
      usage >&2
      exit 1
      ;;
  esac
  i=$((i + 1))
done

init_colors

if [ "$MODE_RECOMMENDED" -eq 0 ] && [ "$MODE_EXTRAS" -eq 0 ] && [ "$MODE_STANDALONE" -eq 0 ]; then
  log_err "You must specify at least one mode: --recommended, --extras, or --all-standalone."
  usage >&2
  exit 1
fi

if [ "$MODE_RECOMMENDED" -eq 1 ] && [ "$MODE_STANDALONE" -eq 1 ]; then
  print_standalone_conflict_warning
  log_err "Cannot combine --recommended (ColorOSNova) and --all-standalone in the same install!"
  exit 2
fi

if [ -z "$APK_DIR" ]; then
  APK_DIR="$(detect_default_apk_dir)"
fi

# Re-construct normalized args for su auto-elevation when needed
if [ "$DRY_RUN" -eq 0 ] && [ "$(id -u 2>/dev/null || echo 1000)" -ne 0 ]; then
  set --
  [ "$MODE_RECOMMENDED" -eq 1 ] && set -- "$@" --recommended
  [ "$MODE_EXTRAS" -eq 1 ] && set -- "$@" --extras
  [ "$MODE_STANDALONE" -eq 1 ] && set -- "$@" --all-standalone
  set -- "$@" --apk-dir "$APK_DIR"
  [ "$RESTART_UI" -eq 1 ] && set -- "$@" --restart-ui
  [ "$ASSUME_YES" -eq 1 ] && set -- "$@" --yes
  [ "$USE_COLOR" -eq 0 ] && set -- "$@" --no-color
  auto_elevate_if_needed "$@"
fi

if [ "$MODE_STANDALONE" -eq 1 ]; then
  print_standalone_conflict_warning
fi

if [ ! -d "$APK_DIR" ]; then
  log_err "APK directory does not exist: $APK_DIR"
  log_err "Pass --apk-dir <folder> pointing to your *-signed.apk files."
  exit 1
fi

# Build ordered target module list
TARGET_MODULES=""
if [ "$MODE_RECOMMENDED" -eq 1 ]; then
  TARGET_MODULES="$TARGET_MODULES $RECOMMENDED_MODULES"
fi
if [ "$MODE_STANDALONE" -eq 1 ]; then
  TARGET_MODULES="$TARGET_MODULES $STANDALONE_MODULES"
fi
if [ "$MODE_EXTRAS" -eq 1 ]; then
  EXTRA_LIST="$(discover_extra_modules)"
  TARGET_MODULES="$TARGET_MODULES $EXTRA_LIST"
fi

printf '%s==============================================================================%s\n' "$C_BCYAN" "$C_RESET"
printf '%s  ColorOS 16 Suite — On-Device Root Installer (pm install -r)%s\n' "$C_BCYAN" "$C_RESET"
printf '%s  APK Source : %s%s\n' "$C_DIM" "$APK_DIR" "$C_RESET"
if command -v getprop >/dev/null 2>&1; then
  MODEL="$(getprop ro.product.model 2>/dev/null || echo 'Unknown')"
  BUILD_ID="$(getprop ro.build.display.id 2>/dev/null || echo 'Unknown')"
  printf '%s  Device     : %s (%s)%s\n' "$C_DIM" "$MODEL" "$BUILD_ID" "$C_RESET"
fi
printf '%s==============================================================================%s\n' "$C_BCYAN" "$C_RESET"

if [ "$DRY_RUN" -eq 1 ]; then
  log_info "Dry-run mode enabled: skipping root checks and pm install."
else
  if ! command -v pm >/dev/null 2>&1; then
    log_err "'pm' command not found. This script is meant to run directly on Android."
    exit 1
  fi
  check_device_package_conflicts
fi

INSTALLED_COUNT=0
MISSING_COUNT=0
FAILED_COUNT=0

for m in $TARGET_MODULES; do
  if ! apk_path="$(find_module_apk "$m")"; then
    log_warn "[MISSING] ${m}: no matching APK found in ${APK_DIR}"
    MISSING_COUNT=$((MISSING_COUNT + 1))
    continue
  fi

  size_bytes="$(get_file_size "$apk_path")"
  size_mib="$(format_mib "$size_bytes")"

  if [ "$DRY_RUN" -eq 1 ]; then
    log_info "[DRY-RUN] pm install -r -S ${size_bytes} < \"${apk_path}\" (${size_mib} MiB)"
    INSTALLED_COUNT=$((INSTALLED_COUNT + 1))
    continue
  fi

  log_info "Installing ${C_BOLD}${m}${C_RESET} ($(basename "$apk_path"), ${size_mib} MiB) with -r..."
  if pm_install_apk "$apk_path" "$size_bytes"; then
    log_ok "Installed ${m}"
    INSTALLED_COUNT=$((INSTALLED_COUNT + 1))
  else
    log_err "Failed to install ${m} (${apk_path})"
    FAILED_COUNT=$((FAILED_COUNT + 1))
  fi
done

if [ "$RESTART_UI" -eq 1 ]; then
  printf '\n'
  if [ "$DRY_RUN" -eq 1 ]; then
    log_info "[DRY-RUN] killall com.android.systemui && am force-stop com.android.launcher"
  else
    restart_ui_processes
  fi
fi

printf '\n%s------------------------------------------------------------------------------%s\n' "$C_DIM" "$C_RESET"
printf '  Summary: %s%d installed%s | %s%d missing%s | %s%d failed%s\n' \
  "$C_BGREEN" "$INSTALLED_COUNT" "$C_RESET" \
  "$C_YELLOW" "$MISSING_COUNT" "$C_RESET" \
  "$C_BRED" "$FAILED_COUNT" "$C_RESET"
printf '  Tip: Modules scoped to %ssystem%s (system_server) require a reboot after\n' "$C_BOLD" "$C_RESET"
printf '       first-time activation in LSPosed Manager.\n'
printf '%s------------------------------------------------------------------------------%s\n' "$C_DIM" "$C_RESET"

if [ "$FAILED_COUNT" -gt 0 ]; then
  exit 1
fi
if [ "$INSTALLED_COUNT" -eq 0 ]; then
  log_warn "No APKs were available to install for the selected mode."
  exit 1
fi
exit 0
