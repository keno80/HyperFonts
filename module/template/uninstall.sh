#!/system/bin/sh
# Removes HyperFonts local state on module uninstall.

STATE_DIR=${HYPERFONTS_STATE_DIR:-/data/adb/hyperfonts}

case "$STATE_DIR" in
    ""|/|/data|/data/adb|/data/adb/modules)
        exit 0
        ;;
esac

if [ -d "$STATE_DIR" ]; then
    rm -rf "$STATE_DIR" 2>/dev/null
fi

exit 0
