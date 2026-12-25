#!/system/bin/sh
# HyperFonts module installation script.
# Only sets executable bits inside $MODPATH and initializes $HYPERFONTS_STATE_DIR.
# Never touches /system, /product, /system_ext, /vendor, /data/system/theme or /data/fonts.

MODPATH=${MODPATH:-${0%/*}}
STATE_DIR=${HYPERFONTS_STATE_DIR:-/data/adb/hyperfonts}

# KernelSU sources customize.sh from metainstall.sh: never call exit here,
# otherwise installation aborts before finish_install().
hf_fail() {
    if command -v abort >/dev/null 2>&1; then
        abort "$1"
    fi
    printf 'ERROR: %s\n' "$1" >&2
    return 1 2>/dev/null || exit 1
}

for f in customize.sh post-fs-data.sh service.sh uninstall.sh bin/hyperfonts-ctl; do
    if [ -f "$MODPATH/$f" ]; then
        chmod 0755 "$MODPATH/$f" || hf_fail "failed to chmod $f"
    fi
done

mkdir -p "$STATE_DIR/staging" "$STATE_DIR/releases" "$STATE_DIR/state" "$STATE_DIR/runtime" \
    || hf_fail "failed to create state dirs"

if [ -f "$MODPATH/bin/hyperfonts-ctl" ]; then
    if [ -f /system/bin/sh ]; then
        HYPERFONTS_MOD_DIR="$MODPATH" HYPERFONTS_STATE_DIR="$STATE_DIR" \
            "$MODPATH/bin/hyperfonts-ctl" init || hf_fail "failed to initialize state"
    else
        HYPERFONTS_MOD_DIR="$MODPATH" HYPERFONTS_STATE_DIR="$STATE_DIR" \
            sh "$MODPATH/bin/hyperfonts-ctl" init || hf_fail "failed to initialize state"
    fi
fi
