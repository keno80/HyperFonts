#!/system/bin/sh
# Runs in post-fs-data: promotes a pending release into the module override tree,
# then records a filtered mount snapshot. Never blocks boot.

MODDIR=${0%/*}
export HYPERFONTS_MOD_DIR="${HYPERFONTS_MOD_DIR:-$MODDIR}"
export HYPERFONTS_STATE_DIR="${HYPERFONTS_STATE_DIR:-/data/adb/hyperfonts}"
MOUNTS_FILE="${HYPERFONTS_MOUNTS_FILE:-/proc/mounts}"
export HYPERFONTS_MOUNTS_FILE="$MOUNTS_FILE"

TRACE_DIR="$HYPERFONTS_STATE_DIR/runtime"
mkdir -p "$TRACE_DIR" 2>/dev/null
TRACE="$TRACE_DIR/boot_trace.log"

log_line() {
    printf '%s %s\n' "$(date -u +%Y%m%dT%H%M%SZ)" "$1" >> "$TRACE" 2>/dev/null
}

log_snapshot() {
    grep -E 'KSU|hybrid|overlay|hyperfonts|fonts' "$MOUNTS_FILE" 2>/dev/null | head -n 80 >> "$TRACE" 2>/dev/null
}

log_line "stage=post-fs-data start"
log_line "mounts_before="
log_snapshot

CTL="$MODDIR/bin/hyperfonts-ctl"
if [ -f "$CTL" ]; then
    if [ -f /system/bin/sh ]; then
        result=$("$CTL" promote-pending 2>&1)
        rc=$?
    else
        # Offline POSIX sh environment (no Android /system/bin/sh shebang target).
        result=$(sh "$CTL" promote-pending 2>&1)
        rc=$?
    fi
    log_line "promote-pending rc=$rc output=$(printf '%s' "$result" | tr '\n' ' ')"
else
    log_line "promote-pending rc=127 output=ctl_missing"
fi

log_line "mounts_after="
log_snapshot
log_line "stage=post-fs-data end"

exit 0
