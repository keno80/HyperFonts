#!/system/bin/sh
# HyperFonts M0 read-only device probe.
# POSIX sh / Android toybox + mksh/ash compatible.
# STRICTLY READ-ONLY: no writes, no mounts, no permission changes,
# no settings changes, no theme switching, no reboot.
# Executed via: adb shell "su -c sh" < probe/device_probe.sh
# (or non-root: adb shell sh < probe/device_probe.sh)

section_start() {
    printf '===HYPERFONTS_SECTION_START:%s===\n' "$1"
}

section_end() {
    printf '===HYPERFONTS_SECTION_END:%s===\n' "$1"
}

file_size() {
    wc -c < "$1" 2>/dev/null | tr -d ' \t\r\n'
}

sha256_of() {
    sha256sum "$1" 2>/dev/null | awk '{print $1}'
}

safe_readlink() {
    readlink -f "$1" 2>/dev/null
}

safe_readlink_target() {
    readlink "$1" 2>/dev/null
}

emit_xml() {
    _p="$1"
    _link="$(safe_readlink_target "$_p")"
    _real="$(safe_readlink "$_p")"
    [ -n "$_real" ] || _real="$_p"
    printf 'XML_FILE=%s\n' "$_p"
    printf 'XML_LINK=%s\n' "$_link"
    printf 'XML_REALPATH=%s\n' "$_real"
    if [ -r "$_real" ] && cat "$_real" >/dev/null 2>&1; then
        printf 'XML_ACCESS=readable\n'
        printf 'XML_SIZE=%s\n' "$(file_size "$_real")"
        printf 'XML_SHA256=%s\n' "$(sha256_of "$_real")"
        printf 'XML_CONTENT_BEGIN\n'
        cat "$_real" 2>/dev/null
        printf '\nXML_CONTENT_END\n'
    else
        printf 'XML_ACCESS=<unreadable>\n'
        printf 'XML_SIZE=\n'
        printf 'XML_SHA256=\n'
    fi
}

# ---------------------------------------------------------------------------
# 1. device_meta
# ---------------------------------------------------------------------------
section_start device_meta
for _key in \
    ro.build.display.id \
    ro.build.fingerprint \
    ro.build.version.release \
    ro.build.version.sdk \
    ro.mi.os.version.name \
    ro.mi.os.version.incremental \
    ro.product.model \
    ro.product.device \
    ro.serialno
do
    printf '%s=%s\n' "$_key" "$(getprop "$_key" 2>/dev/null)"
done
printf 'uname=%s\n' "$(uname -a 2>/dev/null)"
printf 'id=%s\n' "$(id 2>/dev/null)"
section_end device_meta

# ---------------------------------------------------------------------------
# 2. root_and_metamodule
# ---------------------------------------------------------------------------
section_start root_and_metamodule
printf 'CURRENT_ID=%s\n' "$(id 2>/dev/null)"
if command -v su >/dev/null 2>&1; then
    printf 'SU_V=%s\n' "$(su -v 2>/dev/null)"
    printf 'SU_V_UPPER=%s\n' "$(su -V 2>/dev/null)"
else
    printf 'SU_V=<missing>\n'
    printf 'SU_V_UPPER=<missing>\n'
fi
_KSUD_BIN=
for _candidate in \
    /data/adb/ksud \
    /data/adb/ksu/bin/ksud \
    /data/adb/modules/ksu_module_sukisu/ksud \
    /system/bin/ksud \
    /vendor/bin/ksud
do
    if [ -x "$_candidate" ]; then
        _KSUD_BIN="$_candidate"
        break
    fi
done
if [ -z "$_KSUD_BIN" ] && command -v ksud >/dev/null 2>&1; then
    _KSUD_BIN="$(command -v ksud)"
fi
if [ -n "$_KSUD_BIN" ]; then
    printf 'KSUD_PATH=%s\n' "$_KSUD_BIN"
    printf 'KSUD_VERSION=%s\n' "$("$_KSUD_BIN" --version 2>/dev/null)"
else
    printf 'KSUD_PATH=<missing>\n'
    printf 'KSUD_VERSION=<missing>\n'
fi
printf 'METAMODULE_SYMLINK=%s\n' "$(safe_readlink /data/adb/metamodule)"

_FONT_PATH_PATTERN='(system|product|system_ext|vendor|mi_ext|data)/(fonts|etc/fonts[A-Za-z0-9._/-]*)'
for _base in /data/adb/modules /data/adb/modules_update; do
    printf 'MODULE_BASE=%s\n' "$_base"
    if [ -d "$_base" ]; then
        for _mod in "$_base"/*; do
            [ -d "$_mod" ] || continue
            printf 'MODULE_DIR=%s\n' "$_mod"
            if [ -f "$_mod/module.prop" ]; then
                printf 'MODULE_PROP_BEGIN\n'
                cat "$_mod/module.prop" 2>/dev/null
                printf '\nMODULE_PROP_END\n'
            else
                printf 'MODULE_PROP=<missing>\n'
            fi
            for _flag in disable remove skip_mount update; do
                if [ -e "$_mod/$_flag" ]; then
                    printf 'MODULE_FLAG=%s\n' "$_flag"
                fi
            done
            for _script in metainstall.sh metamount.sh metauninstall.sh post-fs-data.sh service.sh; do
                if [ -e "$_mod/$_script" ]; then
                    printf 'MODULE_SCRIPT=%s\n' "$_script"
                    if [ "$_script" = metainstall.sh ] || [ "$_script" = metamount.sh ]; then
                        grep -oE "$_FONT_PATH_PATTERN" "$_mod/$_script" 2>/dev/null | sort -u | while IFS= read -r _ref; do
                            printf 'META_FONT_REF=%s\n' "$_ref"
                        done
                    fi
                fi
            done
            for _rel in \
                system/fonts \
                system/etc/fonts.xml \
                system/etc/font_fallback.xml \
                system/etc/fonts_customization.xml \
                product/fonts \
                product/etc/fonts.xml \
                product/etc/fonts_customization.xml \
                system_ext/fonts \
                system_ext/etc/fonts.xml \
                vendor/fonts \
                mi_ext \
                mi_ext/fonts \
                mi_ext/product/fonts
            do
                if [ -e "$_mod/$_rel" ]; then
                    printf 'MODULE_FONT_OVERRIDE=%s\n' "$_rel"
                fi
            done
        done
    else
        printf 'MODULE_BASE_STATE=<missing-or-unreadable>\n'
    fi
done
section_end root_and_metamodule

# ---------------------------------------------------------------------------
# 3. mounts
# ---------------------------------------------------------------------------
section_start mounts
printf 'MOUNT_FILTER=font|overlay|adb|module|theme|miui|mi_ext|system/etc\n'
printf 'PROC_MOUNTS_BEGIN\n'
grep -E 'font|overlay|adb|module|theme|miui|mi_ext|system/etc' /proc/mounts 2>/dev/null
printf 'PROC_MOUNTS_END\n'
printf 'PROC_MOUNTINFO_BEGIN\n'
grep -E 'font|overlay|adb|module|theme|miui|mi_ext|system/etc' /proc/self/mountinfo 2>/dev/null
printf 'PROC_MOUNTINFO_END\n'
section_end mounts

# ---------------------------------------------------------------------------
# 4. theme_and_data_fonts
# ---------------------------------------------------------------------------
section_start theme_and_data_fonts
for _p in \
    /data/system/theme/fonts \
    /data/system/theme \
    /data/fonts \
    /data/system/fonts \
    /data/system/fonts/theme_webview
do
    printf 'THEME_PATH=%s\n' "$_p"
    printf 'THEME_LINK=%s\n' "$(safe_readlink_target "$_p")"
    printf 'THEME_REALPATH=%s\n' "$(safe_readlink "$_p")"
    if [ -d "$_p" ]; then
        printf 'THEME_LIST_BEGIN\n'
        ls -la "$_p" 2>/dev/null
        printf 'THEME_LIST_END\n'
    else
        printf 'THEME_STATE=<missing-or-unreadable>\n'
    fi
done
printf 'THEME_FONT_ITEMS_BEGIN\n'
ls -la /data/system/theme/ 2>/dev/null | grep -i font
printf 'THEME_FONT_ITEMS_END\n'
printf 'DATA_FONTS_TREE_BEGIN\n'
ls -laR /data/fonts 2>/dev/null
printf 'DATA_FONTS_TREE_END\n'
section_end theme_and_data_fonts

# ---------------------------------------------------------------------------
# 5. xml_configs
# ---------------------------------------------------------------------------
section_start xml_configs
for _p in \
    /system/etc/*font*.xml \
    /system_ext/etc/*font*.xml \
    /product/etc/*font*.xml \
    /vendor/etc/*font*.xml \
    /mi_ext/etc/*font*.xml \
    /mi_ext/product/etc/*font*.xml
do
    [ -e "$_p" ] || [ -L "$_p" ] || continue
    emit_xml "$_p"
done
section_end xml_configs

# ---------------------------------------------------------------------------
# 6. font_dirs
# ---------------------------------------------------------------------------
section_start font_dirs
set --
for _d in \
    /system/fonts \
    /product/fonts \
    /system_ext/fonts \
    /vendor/fonts \
    /mi_ext/fonts \
    /mi_ext/product/fonts \
    /data/fonts/files \
    /data/system/theme/fonts
do
    printf 'FONT_DIR=%s\n' "$_d"
    if [ -d "$_d" ]; then
        for _f in "$_d"/*; do
            [ -f "$_f" ] || [ -L "$_f" ] || continue
            printf 'FONT_ENTRY=%s|size=%s|link=%s|real=%s\n' \
                "$_f" "$(file_size "$_f")" "$(safe_readlink_target "$_f")" "$(safe_readlink "$_f")"
            if [ -f "$_f" ]; then
                set -- "$@" "$_f"
            fi
        done
    else
        printf 'FONT_DIR_STATE=<missing-or-unreadable>\n'
    fi
done
printf 'FONT_SHA256_BEGIN\n'
if [ "$#" -gt 0 ]; then
    sha256sum "$@" 2>/dev/null
fi
printf 'FONT_SHA256_END\n'
section_end font_dirs

# ---------------------------------------------------------------------------
# 7. runtime_state
# ---------------------------------------------------------------------------
section_start runtime_state
printf 'RUNTIME_DUMPSYS_FONT_BEGIN\n'
dumpsys font 2>/dev/null
printf 'RUNTIME_DUMPSYS_FONT_END\n'
printf 'RUNTIME_SETTINGS_SYSTEM_BEGIN\n'
settings list system 2>/dev/null | grep -iE 'font|weight|miui.*font'
printf 'RUNTIME_SETTINGS_SYSTEM_END\n'
printf 'RUNTIME_SETTINGS_SECURE_BEGIN\n'
settings list secure 2>/dev/null | grep -iE 'font|weight'
printf 'RUNTIME_SETTINGS_SECURE_END\n'
printf 'RUNTIME_GETPROP_BEGIN\n'
getprop 2>/dev/null | grep -iE 'font|misans|theme'
printf 'RUNTIME_GETPROP_END\n'
section_end runtime_state

printf '===HYPERFONTS_PROBE_COMPLETE===\n'
