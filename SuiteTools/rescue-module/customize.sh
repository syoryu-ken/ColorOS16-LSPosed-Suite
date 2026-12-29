# ColorOSNova & QuickFlow Rescue Helper - Module Installer (customize.sh)
# Sourced by Magisk, KernelSU / KernelSU Next, and APatch during installation.
# NOTE: Never call `exit 0` in customize.sh (only `abort` on fatal error).

# This module performs no systemless overlay/magic-mount modifications.
SKIPMOUNT=true

ui_print "================================================"
ui_print "  ColorOSNova & QuickFlow Rescue Helper v1.0.0  "
ui_print "  Companion Safety & Diagnostics for ColorOS 16 "
ui_print "================================================"

# Verify supported root manager environment
ROOT_ENV=""
ACTION_SUPPORTED=0

if [ "$KSU" = "true" ]; then
  if [ "$KSU_NEXT" = "true" ]; then
    ROOT_ENV="KernelSU Next (${KSU_VER:-unknown}, code=${KSU_VER_CODE:-0})"
  else
    ROOT_ENV="KernelSU (${KSU_VER:-unknown}, code=${KSU_VER_CODE:-0})"
  fi
  ACTION_SUPPORTED=1
elif [ "$APATCH" = "true" ]; then
  ROOT_ENV="APatch (${APATCH_VER:-unknown}, code=${APATCH_VER_CODE:-0})"
  ACTION_SUPPORTED=1
elif [ -n "$MAGISK_VER_CODE" ] || [ -n "$MAGISK_VER" ]; then
  ROOT_ENV="Magisk (${MAGISK_VER:-unknown}, code=${MAGISK_VER_CODE:-0})"
  case "$MAGISK_VER_CODE" in
    ''|*[!0-9]*) ACTION_SUPPORTED=0 ;;
    *)
      if [ "$MAGISK_VER_CODE" -ge 28000 ]; then
        ACTION_SUPPORTED=1
      fi
      ;;
  esac
else
  abort "! Unsupported environment: requires Magisk, KernelSU, or APatch."
fi

if [ -z "$MODPATH" ] || [ ! -d "$MODPATH" ]; then
  abort "! Invalid MODPATH: installation directory not found."
fi

MODEL="$(getprop ro.product.model 2>/dev/null)"
ANDROID_REL="$(getprop ro.build.version.release 2>/dev/null)"
COLOROS_VER="$(getprop ro.build.version.oplusrom 2>/dev/null)"

ui_print "- Root manager : $ROOT_ENV"
ui_print "- Device       : ${MODEL:-unknown} (Android ${ANDROID_REL:-?}, API ${API:-?})"
if [ -n "$COLOROS_VER" ]; then
  ui_print "- ColorOS ROM  : $COLOROS_VER"
fi

# Verify core module files extracted cleanly
for req_file in module.prop service.sh action.sh; do
  if [ ! -f "$MODPATH/$req_file" ]; then
    abort "! Missing required module file: $req_file"
  fi
done

# Initialize/reset boot-loop guard counter cleanly on install/update
BOOT_COUNT_FILE="/data/adb/colorosnova_boot_count"
if [ -d /data/adb ]; then
  if printf '0\n' > "$BOOT_COUNT_FILE" 2>/dev/null; then
    chmod 0644 "$BOOT_COUNT_FILE" 2>/dev/null || true
    ui_print "- Boot counter : initialized ($BOOT_COUNT_FILE = 0)"
  else
    ui_print "! Warning: could not initialize $BOOT_COUNT_FILE now (will initialize at boot)"
  fi
fi

# Set clean, minimal permissions
ui_print "- Setting executable permissions..."
set_perm_recursive "$MODPATH" 0 0 0755 0644
set_perm "$MODPATH/service.sh" 0 0 0755
set_perm "$MODPATH/action.sh" 0 0 0755

ui_print "------------------------------------------------"
ui_print "- Boot-loop guard : ACTIVE (3 strikes / 150s timeout)"
if [ "$ACTION_SUPPORTED" -eq 1 ]; then
  ui_print "- Action button   : SUPPORTED (tap Action in Manager)"
else
  ui_print "- Action button   : Requires Magisk 28+ / KernelSU / APatch"
  ui_print "  (Manual run: su -c sh /data/adb/modules/colorosnova_rescue/action.sh)"
fi
ui_print "- System partition: UNTOUCHED (100% non-invasive)"
ui_print "------------------------------------------------"
ui_print "- Installation complete. Reboot to activate guard."
