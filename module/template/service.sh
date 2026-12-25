#!/system/bin/sh
# Runs after boot services start: appends a timestamped, filtered mount snapshot.

MODDIR=${0%/*}
export HYPERFONTS_STATE_DIR="${HYPERFONTS_STATE_DIR:-/data/adb/hyperfonts}"
MOUNTS_FILE="${HYPERFONTS_MOUNTS_FILE:-/proc/mounts}"

TRACE_DIR="$HYPERFONTS_STATE_DIR/runtime"
mkdir -p "$TRACE_DIR" 2>/dev/null
TRACE="$TRACE_DIR/boot_trace.log"

printf '%s stage=service\n' "$(date -u +%Y%m%dT%H%M%SZ)" >> "$TRACE" 2>/dev/null
printf '%s mounts=\n' "$(date -u +%Y%m%dT%H%M%SZ)" >> "$TRACE" 2>/dev/null
grep -E 'KSU|hybrid|overlay|hyperfonts|fonts' "$MOUNTS_FILE" 2>/dev/null | head -n 80 >> "$TRACE" 2>/dev/null

exit 0
