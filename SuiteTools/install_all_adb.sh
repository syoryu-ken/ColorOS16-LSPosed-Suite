#!/usr/bin/env bash
# ==============================================================================
# ColorOS 16 LSPosed Suite — Computer-Side ADB Batch Installer
# ==============================================================================
# Installs signed release APKs onto a connected OnePlus / ColorOS 16 device via
# `adb install -r` (preserving existing LSPosed module scope & preferences).
#
# Modes:
#   --recommended     Install ColorOSNova (all-in-one beautification) + QuickFlow
#   --extras          Install all extra convenience modules (AppVault, AutoClean,
#                     FloatDock, HapticCraft, ScreenTone, VolumePro, etc.)
#   --all-standalone  Install individual standalone beautification APKs
#                     (DualWall, EdgeAura, GlassDock, LiquidNav, LockZen, PulseBar)
#                     WARNING: Do NOT install together with ColorOSNova!
#
# Optional:
#   --restart-ui      After install, restart SystemUI & Launcher via Root:
#                     adb shell su -c "killall com.android.systemui com.android.launcher"
# ==============================================================================

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DEFAULT_SUITE_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
if [[ ! -d "${DEFAULT_SUITE_ROOT}/DualWall" && -d "/home/antigravity" ]]; then
  DEFAULT_SUITE_ROOT="/home/antigravity"
fi

SUITE_ROOT="${DEFAULT_SUITE_ROOT}"
ADB_SERIAL=""
MODE_RECOMMENDED=0
MODE_EXTRAS=0
MODE_STANDALONE=0
RESTART_UI=0
DRY_RUN=0
ASSUME_YES=0
USE_COLOR=1

if [[ -n "${NO_COLOR:-}" || ! -t 1 ]]; then
  USE_COLOR=0
fi

# Canonical module groups
RECOMMENDED_MODULES=(
  "ColorOSNova"
  "QuickFlow"
)

STANDALONE_MODULES=(
  "DualWall"
  "EdgeAura"
  "GlassDock"
  "LiquidNav"
  "LockZen"
  "PulseBar"
)

STANDALONE_PACKAGES=(
  "io.github.dualwall"
  "io.github.edgeaura"
  "io.github.glassdock"
  "io.github.liquidnav"
  "io.github.lockzen"
  "io.github.pulsebar"
)

KNOWN_EXTRA_MODULES=(
  "AppVault"
  "AutoClean"
  "FloatDock"
  "HapticCraft"
  "ScreenTone"
  "VolumePro"
)

# Color helpers
init_colors() {
  if [[ "${USE_COLOR}" -eq 1 ]]; then
    C_RESET=$'\033[0m'
    C_BOLD=$'\033[1m'
    C_DIM=$'\033[2m'
    C_RED=$'\033[31m'
    C_BRED=$'\033[1;31m'
    C_GREEN=$'\033[32m'
    C_BGREEN=$'\033[1;32m'
    C_YELLOW=$'\033[33m'
    C_BYELLOW=$'\033[1;33m'
    C_CYAN=$'\033[36m'
    C_BCYAN=$'\033[1;36m'
  else
    C_RESET="" C_BOLD="" C_DIM="" C_RED="" C_BRED=""
    C_GREEN="" C_BGREEN="" C_YELLOW="" C_BYELLOW="" C_CYAN="" C_BCYAN=""
  fi
}

log_info()  { printf '%s[INFO]%s  %s\n' "${C_CYAN}" "${C_RESET}" "$*"; }
log_ok()    { printf '%s[OK]%s    %s\n' "${C_BGREEN}" "${C_RESET}" "$*"; }
log_warn()  { printf '%s[WARN]%s  %s\n' "${C_BYELLOW}" "${C_RESET}" "$*" >&2; }
log_err()   { printf '%s[ERROR]%s %s\n' "${C_BRED}" "${C_RESET}" "$*" >&2; }

usage() {
  cat <<EOF
Usage: $(basename "$0") <mode> [options]

Modes (pick one, optionally combined with --extras):
  --recommended         Install ColorOSNova + QuickFlow (recommended combo)
  --extras              Install all extra convenience modules (AppVault, AutoClean,
                        FloatDock, HapticCraft, ScreenTone, VolumePro, + any new extras)
  --all-standalone      Install the 6 standalone beautification APKs:
                        (DualWall, EdgeAura, GlassDock, LiquidNav, LockZen, PulseBar)
                        WARNING: Mutually exclusive with ColorOSNova!

Options:
  --restart-ui          Run root UI restart after install:
                        adb shell su -c "killall com.android.systemui com.android.launcher"
  -s, --serial <id>     Target specific ADB device serial
  --suite-root <dir>    Directory containing module project folders
                        (default: ${DEFAULT_SUITE_ROOT})
  --dry-run             Preview selected APKs and ADB commands without installing
  -y, --yes             Skip interactive conflict confirmations
  --no-color            Disable colored output
  -h, --help            Show this help message

Examples:
  $(basename "$0") --recommended --restart-ui
  $(basename "$0") --recommended --extras --restart-ui
  $(basename "$0") --all-standalone --dry-run
EOF
}

is_in_array() {
  local needle="$1"
  shift
  local item
  for item in "$@"; do
    if [[ "${item}" == "${needle}" ]]; then
      return 0
    fi
  done
  return 1
}

adb_cmd() {
  if [[ -n "${ADB_SERIAL}" ]]; then
    adb -s "${ADB_SERIAL}" "$@"
  else
    adb "$@"
  fi
}

find_latest_signed_apk() {
  local module_name="$1"
  local rel_dir="${SUITE_ROOT}/${module_name}/releases"
  if [[ ! -d "${rel_dir}" ]]; then
    return 1
  fi

  local latest=""
  local latest_mtime=0
  local apk mtime
  shopt -s nullglob
  for apk in "${rel_dir}"/*-signed.apk; do
    mtime="$(stat -c '%Y' "${apk}" 2>/dev/null || stat -f '%m' "${apk}" 2>/dev/null || echo 0)"
    if [[ -z "${latest}" || "${mtime}" -ge "${latest_mtime}" ]]; then
      latest="${apk}"
      latest_mtime="${mtime}"
    fi
  done
  shopt -u nullglob

  if [[ -n "${latest}" ]]; then
    printf '%s\n' "${latest}"
    return 0
  fi
  return 1
}

discover_extra_modules() {
  local extras=()
  local m dir base

  for m in "${KNOWN_EXTRA_MODULES[@]}"; do
    extras+=("${m}")
  done

  # Dynamically include any additional project directories with releases/
  shopt -s nullglob
  for dir in "${SUITE_ROOT}"/*/; do
    base="$(basename "${dir}")"
    case "${base}" in
      SuiteTools|scratch|upload|.*) continue ;;
    esac
    if is_in_array "${base}" "${RECOMMENDED_MODULES[@]}"; then continue; fi
    if is_in_array "${base}" "${STANDALONE_MODULES[@]}"; then continue; fi
    if is_in_array "${base}" "${extras[@]}"; then continue; fi
    if [[ -d "${dir}/releases" ]]; then
      extras+=("${base}")
    fi
  done
  shopt -u nullglob

  printf '%s\n' "${extras[@]}"
}

print_standalone_conflict_warning() {
  printf '\n%s================================================================================%s\n' "${C_BYELLOW}" "${C_RESET}" >&2
  printf '%s  WARNING: DO NOT INSTALL ColorOSNova AND STANDALONE BEAUTIFICATION APKs TOGETHER!%s\n' "${C_BRED}" "${C_RESET}" >&2
  printf '%s================================================================================%s\n' "${C_BYELLOW}" "${C_RESET}" >&2
  printf '  ColorOSNova already integrates ALL 6 beautification engines:\n' >&2
  printf '    DualWall, EdgeAura, GlassDock, LiquidNav, LockZen, PulseBar\n\n' >&2
  printf '  Installing BOTH ColorOSNova and any standalone beautification APK on the same\n' >&2
  printf '  phone will cause duplicate Xposed hooks, double overlays, and wallpaper races!\n' >&2
  printf '  Choose EITHER:\n' >&2
  printf '    • Recommended:  --recommended  (ColorOSNova + QuickFlow)\n' >&2
  printf '    • Standalone:   --all-standalone (individual APKs, without ColorOSNova)\n' >&2
  printf '%s================================================================================%s\n\n' "${C_BYELLOW}" "${C_RESET}" >&2
}

confirm_proceed() {
  local prompt_msg="$1"
  if [[ "${ASSUME_YES}" -eq 1 ]]; then
    log_warn "Proceeding non-interactively (--yes specified)."
    return 0
  fi
  if [[ ! -t 0 ]]; then
    log_err "Refusing to proceed on conflict in non-interactive mode. Re-run with --yes to override."
    return 1
  fi
  local reply=""
  printf '%s%s [y/N]: %s' "${C_BYELLOW}" "${prompt_msg}" "${C_RESET}" >&2
  read -r reply
  case "${reply}" in
    y|Y|yes|YES) return 0 ;;
    *) return 1 ;;
  esac
}

check_adb_device() {
  if ! command -v adb >/dev/null 2>&1; then
    log_err "'adb' not found in PATH. Install Android Platform-Tools first."
    exit 1
  fi

  local state=""
  if ! state="$(adb_cmd get-state 2>/dev/null)"; then
    log_err "No ADB device detected (or multiple devices connected — use -s <serial>)."
    adb devices -l >&2 || true
    exit 1
  fi

  if [[ "${state}" != "device" ]]; then
    log_err "ADB device state is '${state}', expected 'device' (check USB debugging authorization)."
    exit 1
  fi

  local model build_id
  model="$(adb_cmd shell getprop ro.product.model 2>/dev/null | tr -d '\r' || echo "Unknown")"
  build_id="$(adb_cmd shell getprop ro.build.display.id 2>/dev/null | tr -d '\r' || echo "Unknown")"
  log_ok "Connected device: ${C_BOLD}${model}${C_RESET} (${build_id})"
}

check_device_package_conflicts() {
  local installed_pkgs
  installed_pkgs="$(adb_cmd shell pm list packages io.github. 2>/dev/null | tr -d '\r' || true)"

  if [[ "${MODE_RECOMMENDED}" -eq 1 ]]; then
    local found_conflicts=()
    local pkg
    for pkg in "${STANDALONE_PACKAGES[@]}"; do
      if grep -qx "package:${pkg}" <<< "${installed_pkgs}"; then
        found_conflicts+=("${pkg}")
      fi
    done
    if [[ "${#found_conflicts[@]}" -gt 0 ]]; then
      log_warn "Detected standalone beautification module(s) already installed on device:"
      for pkg in "${found_conflicts[@]}"; do
        printf '         - %s\n' "${pkg}" >&2
      done
      log_warn "ColorOSNova replaces these 6 standalone modules! Disable or uninstall them"
      log_warn "in LSPosed Manager (e.g. 'adb uninstall <pkg>') to prevent duplicate hooks."
    fi
  fi

  if [[ "${MODE_STANDALONE}" -eq 1 ]]; then
    if grep -qx "package:io.github.colorosnova" <<< "${installed_pkgs}"; then
      log_warn "Detected 'io.github.colorosnova' (ColorOSNova) ALREADY installed on this device!"
      log_warn "Running standalone beautification APKs alongside ColorOSNova WILL cause conflicts."
      if ! confirm_proceed "Continue installing standalone APKs while ColorOSNova is present?"; then
        log_err "Aborted by user to avoid ColorOSNova + standalone beautification conflict."
        exit 2
      fi
    fi
  fi
}

parse_args() {
  if [[ "$#" -eq 0 ]]; then
    usage
    exit 1
  fi

  while [[ "$#" -gt 0 ]]; do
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
      --restart-ui)
        RESTART_UI=1
        shift
        ;;
      -s|--serial)
        if [[ "$#" -lt 2 ]]; then
          log_err "Option '$1' requires a device serial argument."
          exit 1
        fi
        ADB_SERIAL="$2"
        shift 2
        ;;
      --suite-root)
        if [[ "$#" -lt 2 ]]; then
          log_err "Option '$1' requires a directory argument."
          exit 1
        fi
        SUITE_ROOT="$2"
        shift 2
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
  done
}

main() {
  parse_args "$@"
  init_colors

  if [[ "${MODE_RECOMMENDED}" -eq 0 && "${MODE_EXTRAS}" -eq 0 && "${MODE_STANDALONE}" -eq 0 ]]; then
    log_err "You must specify at least one mode: --recommended, --extras, or --all-standalone."
    usage >&2
    exit 1
  fi

  # Hard guard against installing ColorOSNova and standalone beautification modules together
  if [[ "${MODE_RECOMMENDED}" -eq 1 && "${MODE_STANDALONE}" -eq 1 ]]; then
    print_standalone_conflict_warning
    log_err "Cannot combine --recommended (ColorOSNova) and --all-standalone in the same install!"
    exit 2
  fi

  if [[ "${MODE_STANDALONE}" -eq 1 ]]; then
    print_standalone_conflict_warning
  fi

  # Build ordered target module list
  local target_modules=()
  local m
  if [[ "${MODE_RECOMMENDED}" -eq 1 ]]; then
    for m in "${RECOMMENDED_MODULES[@]}"; do
      target_modules+=("${m}")
    done
  fi
  if [[ "${MODE_STANDALONE}" -eq 1 ]]; then
    for m in "${STANDALONE_MODULES[@]}"; do
      target_modules+=("${m}")
    done
  fi
  if [[ "${MODE_EXTRAS}" -eq 1 ]]; then
    while IFS= read -r m; do
      [[ -n "${m}" ]] && target_modules+=("${m}")
    done < <(discover_extra_modules)
  fi

  printf '%s==============================================================================%s\n' "${C_BCYAN}" "${C_RESET}"
  printf '%s  ColorOS 16 Suite — ADB Batch Installer (`adb install -r`)%s\n' "${C_BCYAN}" "${C_RESET}"
  printf '%s  Suite Root: %s%s\n' "${C_DIM}" "${SUITE_ROOT}" "${C_RESET}"
  printf '%s==============================================================================%s\n' "${C_BCYAN}" "${C_RESET}"

  if [[ "${DRY_RUN}" -eq 1 ]]; then
    log_info "Dry-run mode enabled: skipping ADB device checks and installation."
  else
    check_adb_device
    check_device_package_conflicts
  fi

  local installed_count=0
  local missing_count=0
  local failed_count=0
  local apk_path size_bytes size_mib

  for m in "${target_modules[@]}"; do
    if ! apk_path="$(find_latest_signed_apk "${m}")"; then
      log_warn "[MISSING] ${m}: no *-signed.apk found in ${SUITE_ROOT}/${m}/releases/"
      missing_count=$((missing_count + 1))
      continue
    fi

    size_bytes="$(stat -c '%s' "${apk_path}" 2>/dev/null || stat -f '%z' "${apk_path}" 2>/dev/null || echo 0)"
    size_mib="$(awk -v b="${size_bytes}" 'BEGIN { printf "%.2f", b / 1048576 }')"

    if [[ "${DRY_RUN}" -eq 1 ]]; then
      if [[ -n "${ADB_SERIAL}" ]]; then
        log_info "[DRY-RUN] adb -s ${ADB_SERIAL} install -r \"${apk_path}\" (${size_mib} MiB)"
      else
        log_info "[DRY-RUN] adb install -r \"${apk_path}\" (${size_mib} MiB)"
      fi
      installed_count=$((installed_count + 1))
      continue
    fi

    log_info "Installing ${C_BOLD}${m}${C_RESET} ($(basename "${apk_path}"), ${size_mib} MiB) with -r (preserve LSPosed scope)..."
    if adb_cmd install -r "${apk_path}"; then
      log_ok "Installed ${m}"
      installed_count=$((installed_count + 1))
    else
      log_err "Failed to install ${m} (${apk_path})"
      failed_count=$((failed_count + 1))
    fi
  done

  if [[ "${RESTART_UI}" -eq 1 ]]; then
    printf '\n'
    if [[ "${DRY_RUN}" -eq 1 ]]; then
      if [[ -n "${ADB_SERIAL}" ]]; then
        log_info "[DRY-RUN] adb -s ${ADB_SERIAL} shell su -c \"killall com.android.systemui com.android.launcher\""
      else
        log_info "[DRY-RUN] adb shell su -c \"killall com.android.systemui com.android.launcher\""
      fi
    else
      log_info "Restarting SystemUI & ColorOS Launcher via Root..."
      if adb_cmd shell su -c "killall com.android.systemui com.android.launcher"; then
        log_ok "UI restart command executed cleanly."
      else
        log_warn "UI restart returned non-zero (one of the processes may not have been running, or root prompt was denied)."
      fi
    fi
  fi

  printf '\n%s------------------------------------------------------------------------------%s\n' "${C_DIM}" "${C_RESET}"
  printf '  Summary: %s%d installed%s | %s%d missing%s | %s%d failed%s\n' \
    "${C_BGREEN}" "${installed_count}" "${C_RESET}" \
    "${C_YELLOW}" "${missing_count}" "${C_RESET}" \
    "${C_BRED}" "${failed_count}" "${C_RESET}"
  printf '  Tip: Modules scoped to %ssystem%s (system_server) require a reboot after\n' "${C_BOLD}" "${C_RESET}"
  printf '       first-time activation in LSPosed Manager.\n'
  printf '%s------------------------------------------------------------------------------%s\n' "${C_DIM}" "${C_RESET}"

  if [[ "${failed_count}" -gt 0 ]]; then
    exit 1
  fi
  if [[ "${installed_count}" -eq 0 ]]; then
    log_warn "No APKs were available to install for the selected mode."
    exit 1
  fi
}

main "$@"
