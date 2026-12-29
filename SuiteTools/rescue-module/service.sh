#!/system/bin/sh
# ColorOSNova & QuickFlow Rescue Helper - Boot-Loop Guard (service.sh)
# Runs asynchronously in late_start service mode (Magisk / KernelSU / APatch).
# 100% non-invasive: never mounts or modifies system partitions.

PATH="/system/bin:/system/xbin:/vendor/bin:/data/adb/magisk:/data/adb/ksu/bin:/data/adb/ap/bin:$PATH"
export PATH

MODDIR="${0%/*}"
STATE_DIR="/data/adb"
BOOT_COUNT_FILE="$STATE_DIR/colorosnova_boot_count"
RESCUE_FLAG_FILE="$STATE_DIR/colorosnova_rescue_triggered"
LOG_ONLY_FLAG="$STATE_DIR/colorosnova_rescue_log_only"
RESCUE_LOG_ADB="$STATE_DIR/colorosnova_rescue_bootloop.log"
RESCUE_LOG_SDCARD="/sdcard/Download/colorosnova_rescue_bootloop.log"
RESCUE_MIRROR_MARKER="$STATE_DIR/.colorosnova_rescue_log_mirrored"
SERVICE_LOG="$STATE_DIR/colorosnova_rescue_service.log"

MAX_FAILED_BOOTS=3
BOOT_TIMEOUT_SEC=150
GRACE_WAIT_SEC=150
POLL_INTERVAL_SEC=2
LOG_TAG="ColorOSNovaRescue"
SUITE_LOG_REGEX="ColorOSNova|QuickFlow|DualWall|PulseBar|EdgeAura|GlassDock|LiquidNav|LockZen|ColorOSNovaRescue|LSPosed|Xposed|AndroidRuntime|FATAL|SystemUI"

now_ts() {
  date '+%Y-%m-%d %H:%M:%S %Z' 2>/dev/null || echo "unknown-time"
}

trim_service_log() {
  if [ -f "$SERVICE_LOG" ]; then
    size="$(wc -c < "$SERVICE_LOG" 2>/dev/null | tr -dc '0-9')"
    case "$size" in
      ''|*[!0-9]*) size=0 ;;
    esac
    if [ "$size" -gt 65536 ]; then
      tail -n 100 "$SERVICE_LOG" > "${SERVICE_LOG}.tmp" 2>/dev/null && \
        mv -f "${SERVICE_LOG}.tmp" "$SERVICE_LOG" 2>/dev/null
    fi
  fi
}

log_msg() {
  msg="$1"
  printf '[%s] [INFO] %s\n' "$(now_ts)" "$msg" >> "$SERVICE_LOG" 2>/dev/null
  log -p i -t "$LOG_TAG" "$msg" >/dev/null 2>&1 || true
}

log_warn() {
  msg="$1"
  printf '[%s] [WARN] %s\n' "$(now_ts)" "$msg" >> "$SERVICE_LOG" 2>/dev/null
  log -p w -t "$LOG_TAG" "$msg" >/dev/null 2>&1 || true
}

read_boot_count() {
  if [ ! -f "$BOOT_COUNT_FILE" ]; then
    echo "0"
    return
  fi
  raw="$(tr -dc '0-9' < "$BOOT_COUNT_FILE" 2>/dev/null)"
  case "$raw" in
    ''|*[!0-9]*) echo "0" ;;
    *) echo "$raw" ;;
  esac
}

write_boot_count() {
  val="$1"
  tmp="${BOOT_COUNT_FILE}.tmp.$$"
  if printf '%s\n' "$val" > "$tmp" 2>/dev/null; then
    chmod 0644 "$tmp" 2>/dev/null || true
    mv -f "$tmp" "$BOOT_COUNT_FILE" 2>/dev/null || printf '%s\n' "$val" > "$BOOT_COUNT_FILE" 2>/dev/null
  else
    printf '%s\n' "$val" > "$BOOT_COUNT_FILE" 2>/dev/null || true
  fi
  sync 2>/dev/null || true
}

detect_root_manager() {
  if [ -d /data/adb/ksu ] || command -v ksud >/dev/null 2>&1; then
    ksu_ver="$(ksud -V 2>/dev/null | head -n 1)"
    echo "KernelSU (${ksu_ver:-installed})"
  elif [ -d /data/adb/ap ] || command -v apd >/dev/null 2>&1; then
    ap_ver="$(apd -V 2>/dev/null | head -n 1)"
    echo "APatch (${ap_ver:-installed})"
  elif command -v magisk >/dev/null 2>&1; then
    m_ver="$(magisk -v 2>/dev/null | head -n 1)"
    echo "Magisk (${m_ver:-installed})"
  else
    echo "Unknown"
  fi
}

dump_bootloop_diagnostics() {
  reason="$1"
  tmp_log="${RESCUE_LOG_ADB}.tmp.$$"

  {
    echo "================================================================"
    echo " ColorOSNova & QuickFlow Rescue Helper - Boot-Loop Diagnostics"
    echo "================================================================"
    echo "Timestamp        : $(now_ts)"
    echo "Trigger Reason   : $reason"
    echo "Boot Counter File: $BOOT_COUNT_FILE (threshold=$MAX_FAILED_BOOTS)"
    echo "Timeout Setting  : ${BOOT_TIMEOUT_SEC}s"
    echo "Log-Only Mode    : $([ -f "$LOG_ONLY_FLAG" ] && echo "ENABLED ($LOG_ONLY_FLAG)" || echo "DISABLED (auto-flag LSPosed)")"
    echo ""
    echo "--- Device & System Properties ---"
    echo "Model            : $(getprop ro.product.model 2>/dev/null)"
    echo "Device           : $(getprop ro.product.device 2>/dev/null)"
    echo "Android Release  : $(getprop ro.build.version.release 2>/dev/null) (SDK $(getprop ro.build.version.sdk 2>/dev/null))"
    echo "Build Display    : $(getprop ro.build.display.id 2>/dev/null)"
    echo "ColorOS ROM      : $(getprop ro.build.version.oplusrom 2>/dev/null)"
    echo "Kernel           : $(uname -a 2>/dev/null)"
    echo "Root Manager     : $(detect_root_manager)"
    echo "sys.boot_completed: $(getprop sys.boot_completed 2>/dev/null)"
    echo "init.svc.zygote  : $(getprop init.svc.zygote 2>/dev/null)"
    echo ""
    echo "--- Installed Root Modules (/data/adb/modules) ---"
    if [ -d /data/adb/modules ]; then
      for mod in /data/adb/modules/*; do
        [ -d "$mod" ] || continue
        mid="${mod##*/}"
        mver=""
        mname=""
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
      echo "  (none found)"
    fi
    echo ""
    echo "--- Relevant Running Processes ---"
    ps -A 2>/dev/null | grep -iE 'systemui|launcher|lspd|zygote|system_server' | head -n 40 || true
    echo ""
    echo "--- Recent LSPosed Logs (/data/adb/lspd/log) ---"
    if [ -d /data/adb/lspd/log ]; then
      latest_lspd="$(ls -1t /data/adb/lspd/log/modules_*.log /data/adb/lspd/log/all_*.log /data/adb/lspd/log/*.log 2>/dev/null | head -n 1)"
      if [ -n "$latest_lspd" ] && [ -r "$latest_lspd" ]; then
        echo "File: $latest_lspd (tail 120 lines)"
        tail -n 120 "$latest_lspd" 2>/dev/null || true
      else
        echo "  (no readable LSPosed log files)"
      fi
    else
      echo "  (/data/adb/lspd/log not present)"
    fi
    echo ""
    echo "--- Filtered Logcat (Suite / LSPosed / SystemUI / Fatal, last 400 lines) ---"
    logcat -d -v threadtime 2>/dev/null | grep -iE "$SUITE_LOG_REGEX" | tail -n 400 || true
    echo ""
    echo "--- Crash Buffer (logcat -b crash, last 120 lines) ---"
    logcat -d -b crash -v threadtime 2>/dev/null | tail -n 120 || true
  } > "$tmp_log" 2>&1

  chmod 0644 "$tmp_log" 2>/dev/null || true
  mv -f "$tmp_log" "$RESCUE_LOG_ADB" 2>/dev/null || true
  rm -f "$RESCUE_MIRROR_MARKER" 2>/dev/null || true
  sync 2>/dev/null || true
}

disable_lsposed_modules_safely() {
  disabled_list=""
  if [ -f "$LOG_ONLY_FLAG" ]; then
    log_warn "Log-only mode active ($LOG_ONLY_FLAG); skipping LSPosed disable flag."
    printf '\n--- Rescue Action ---\nMode: LOG-ONLY (no module flags modified)\n' >> "$RESCUE_LOG_ADB" 2>/dev/null
    echo ""
    return
  fi

  if [ -d /data/adb/modules ]; then
    for mod_dir in /data/adb/modules/*; do
      [ -d "$mod_dir" ] || continue
      mod_base="${mod_dir##*/}"
      # Never disable this rescue helper itself
      [ "$mod_base" = "colorosnova_rescue" ] && continue
      [ -f "$mod_dir/remove" ] && continue

      is_lsposed=0
      lower_base="$(printf '%s' "$mod_base" | tr 'A-Z' 'a-z')"
      case "$lower_base" in
        *lsposed*) is_lsposed=1 ;;
      esac
      if [ "$is_lsposed" -eq 0 ] && [ -f "$mod_dir/module.prop" ]; then
        if grep -iE '^(id|name)=.*lsposed' "$mod_dir/module.prop" >/dev/null 2>&1; then
          is_lsposed=1
        fi
      fi

      if [ "$is_lsposed" -eq 1 ]; then
        if [ ! -f "$mod_dir/disable" ]; then
          if touch "$mod_dir/disable" 2>/dev/null; then
            log_warn "Safely placed non-invasive disable flag: $mod_dir/disable"
            if [ -z "$disabled_list" ]; then
              disabled_list="$mod_base"
            else
              disabled_list="$disabled_list, $mod_base"
            fi
          fi
        else
          log_msg "LSPosed module already disabled: $mod_base"
        fi
      fi
    done
  fi

  {
    echo ""
    echo "--- Rescue Action ---"
    if [ -n "$disabled_list" ]; then
      echo "Disabled LSPosed root module(s) via standard disable flag: $disabled_list"
      echo "Recovery: Re-enable in Magisk/KernelSU/APatch Manager after disabling the offending LSPosed APK module."
    else
      echo "No enabled LSPosed root module matched in /data/adb/modules/* (diagnostic warning logged only)."
    fi
    echo "System partitions touched: NONE"
  } >> "$RESCUE_LOG_ADB" 2>/dev/null

  echo "$disabled_list"
}

trigger_rescue() {
  reason="$1"
  log_warn "BOOT-LOOP RESCUE TRIGGERED: $reason"

  dump_bootloop_diagnostics "$reason"
  disabled_mods="$(disable_lsposed_modules_safely)"

  {
    echo "timestamp=$(now_ts)"
    echo "reason=$reason"
    echo "disabled_modules=${disabled_mods:-none}"
    echo "log_file=$RESCUE_LOG_ADB"
    echo "sdcard_mirror=$RESCUE_LOG_SDCARD"
  } > "$RESCUE_FLAG_FILE" 2>/dev/null
  chmod 0644 "$RESCUE_FLAG_FILE" 2>/dev/null || true

  # Reset counter to 0 so the clean recovery boot starts fresh
  write_boot_count 0
  log_warn "Rescue complete (disabled=${disabled_mods:-none}); boot counter reset to 0."
}

mirror_rescue_log_to_sdcard() {
  [ -f "$RESCUE_LOG_ADB" ] || return
  [ -f "$RESCUE_MIRROR_MARKER" ] && return

  # Wait up to 30s for FBE user storage (/sdcard/Download) to become writable
  wait_s=0
  while [ "$wait_s" -lt 30 ]; do
    if [ -d /sdcard/Download ] || mkdir -p /sdcard/Download 2>/dev/null; then
      if cp -f "$RESCUE_LOG_ADB" "$RESCUE_LOG_SDCARD" 2>/dev/null; then
        touch "$RESCUE_MIRROR_MARKER" 2>/dev/null || true
        log_msg "Mirrored boot-loop rescue log to $RESCUE_LOG_SDCARD"
        return
      fi
    fi
    sleep 3
    wait_s=$((wait_s + 3))
  done
}

# ---------------------------------------------------------------------------
# Main Boot-Loop Guard Execution
# ---------------------------------------------------------------------------
trim_service_log

PREV_COUNT="$(read_boot_count)"
RESCUE_FIRED=0

if [ "$PREV_COUNT" -ge "$MAX_FAILED_BOOTS" ]; then
  # 3 consecutive incomplete boots already occurred prior to this startup.
  trigger_rescue "Detected $PREV_COUNT consecutive incomplete boots at service startup"
  RESCUE_FIRED=1
else
  CURR_COUNT=$((PREV_COUNT + 1))
  write_boot_count "$CURR_COUNT"
  log_msg "Boot guard armed (attempt $CURR_COUNT/$MAX_FAILED_BOOTS, timeout=${BOOT_TIMEOUT_SEC}s)"
fi

# Poll for sys.boot_completed == 1 (up to 150s)
ELAPSED=0
BOOT_DONE=0
while [ "$ELAPSED" -lt "$BOOT_TIMEOUT_SEC" ]; do
  if [ "$(getprop sys.boot_completed 2>/dev/null)" = "1" ]; then
    BOOT_DONE=1
    break
  fi
  sleep "$POLL_INTERVAL_SEC"
  ELAPSED=$((ELAPSED + POLL_INTERVAL_SEC))
done

if [ "$BOOT_DONE" -eq 1 ]; then
  write_boot_count 0
  log_msg "Boot completed in ${ELAPSED}s (sys.boot_completed=1); reset $BOOT_COUNT_FILE to 0"
  if [ -f "$RESCUE_FLAG_FILE" ]; then
    log_warn "Notice: Previous rescue event recorded in $RESCUE_FLAG_FILE"
  fi
  mirror_rescue_log_to_sdcard
  exit 0
fi

# Timed out after 150s without sys.boot_completed == 1
CURR_NOW="$(read_boot_count)"
log_warn "sys.boot_completed still not 1 after ${BOOT_TIMEOUT_SEC}s (incomplete count=$CURR_NOW/$MAX_FAILED_BOOTS)"

if [ "$RESCUE_FIRED" -eq 0 ] && [ "$CURR_NOW" -ge "$MAX_FAILED_BOOTS" ]; then
  trigger_rescue "Boot did not complete within ${BOOT_TIMEOUT_SEC}s on consecutive attempt $CURR_NOW/$MAX_FAILED_BOOTS"
  exit 0
fi

# Graceful extended watch for slow first-boot/OTA on attempts 1 or 2:
# If the device finishes booting later, still reset boot counter cleanly to 0.
if [ "$RESCUE_FIRED" -eq 0 ]; then
  EXTRA=0
  while [ "$EXTRA" -lt "$GRACE_WAIT_SEC" ]; do
    if [ "$(getprop sys.boot_completed 2>/dev/null)" = "1" ]; then
      write_boot_count 0
      log_msg "Slow boot completed after $((BOOT_TIMEOUT_SEC + EXTRA))s; reset $BOOT_COUNT_FILE to 0"
      mirror_rescue_log_to_sdcard
      exit 0
    fi
    sleep 5
    EXTRA=$((EXTRA + 5))
  done
  log_warn "Boot remained incomplete after $((BOOT_TIMEOUT_SEC + GRACE_WAIT_SEC))s; counter stays at $CURR_NOW"
fi

exit 0
