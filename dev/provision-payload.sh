#!/bin/bash
# Provision the complete offline payload (sounds, playlists, pages, rules,
# js/css assets) onto a kiosk device via adb. The payload source tree is NOT
# part of this repository (several GB); it is produced by the fetch scripts
# and configured in dev/.env as PAYLOAD_SRC. The transfer uses adb push
# --sync, so an interrupted run simply continues when re-run - already
# transferred files are skipped. Ends with a device-side verification count
# and a marker file the app can trust.
#
# Usage: bash dev/provision-payload.sh [--serial <adb-serial>] [--force] [--dry-run]

set -euo pipefail

cd "$(dirname "$0")" && cd "$(git rev-parse --show-toplevel)"

show_help() {
    cat <<'EOF'
Usage: bash dev/provision-payload.sh [options]

Provisions the offline payload onto one connected Android device.

Options:
  --serial <serial>   adb serial of the target device (needed when several
                      devices are connected)
  --force             provision even when the local payload tree looks
                      incomplete (missing downloads)
  --dry-run, --dry    show what would be transferred, touch nothing
  -h, --help          this help

Configuration in dev/.env (see dev/.env.example):
  PAYLOAD_SRC   local path of the payload tree containing www/ and ext/
EOF
}

SERIAL=""
FORCE=0
DRYRUN=0
while [ $# -gt 0 ]; do
    case "$1" in
        --serial)
            shift
            SERIAL="${1:-}"
            if [ -z "$SERIAL" ]; then
                echo "error: --serial needs a value" >&2
                exit 1
            fi
            ;;
        --serial=*)
            SERIAL="${1#--serial=}"
            ;;
        --force)
            FORCE=1
            ;;
        --dry-run|--dry)
            DRYRUN=1
            ;;
        -h|--help)
            show_help
            exit 0
            ;;
        *)
            echo "error: unknown option: $1" >&2
            show_help
            exit 1
            ;;
    esac
    shift
done

done_bell() {
    if [ "$1" = "0" ]; then
        printf '\a'
    else
        printf '\a'; sleep 0.3; printf '\a'; sleep 0.3; printf '\a'
    fi
}
trap 'rc=$?; done_bell "$rc"' EXIT

PKG="org.screenlite.webkiosk"
DEST="/sdcard/Android/data/$PKG/files/payload"

# --- payload source -------------------------------------------------------
if [ -f dev/.env ]; then
    set -a; source dev/.env; set +a
fi
PAYLOAD_SRC="${PAYLOAD_SRC:-/var/tmp/devin/projects/meludia/payload}"
if [ ! -d "$PAYLOAD_SRC/www" ]; then
    echo "error: payload source not found at $PAYLOAD_SRC/www" >&2
    echo "set PAYLOAD_SRC in dev/.env (see dev/.env.example)" >&2
    exit 1
fi

echo "==> checking local payload tree"
TOTAL_FILES=$(find "$PAYLOAD_SRC/www" -type f 2>/dev/null | wc -l)
# partial package trees (build-packages.py module packages) do not have
# every subtree; a missing find path must not trip pipefail+errexit
SOUND_FILES=$(find "$PAYLOAD_SRC/www/audio" -type f 2>/dev/null | wc -l || true)
PLAYLIST_FILES=$(find "$PAYLOAD_SRC/www/playlists" -type f 2>/dev/null | wc -l || true)
PAGE_FILES=$(find "$PAYLOAD_SRC/www/de" -type f 2>/dev/null | wc -l || true)
echo "    files total: $TOTAL_FILES (audio $SOUND_FILES, playlists $PLAYLIST_FILES, pages/rules $PAGE_FILES)"

# a complete tree has ~76000 sounds, 1251 playlists and ~1300 pages+rules
COMPLETE=1
[ "$SOUND_FILES" -lt 75000 ] && COMPLETE=0
[ "$PLAYLIST_FILES" -lt 1200 ] && COMPLETE=0
[ "$PAGE_FILES" -lt 1200 ] && COMPLETE=0
if [ "$COMPLETE" = 0 ] && [ "$FORCE" = 0 ]; then
    echo "error: payload tree looks incomplete - re-run the fetch scripts or pass --force" >&2
    exit 1
fi
[ "$COMPLETE" = 0 ] && echo "    warning: tree incomplete, --force given, continuing"

if [ -d "$PAYLOAD_SRC/ext" ]; then
    EXT_FILES=$(find "$PAYLOAD_SRC/ext" -type f | wc -l)
    echo "    foreign assets (ext): $EXT_FILES"
fi

# --- device selection -----------------------------------------------------
echo "==> selecting device"
mapfile -t DEVICES < <(adb devices | awk 'NR>1 && $2=="device" {print $1}')
if [ -n "$SERIAL" ]; then
    FOUND=0
    for d in ${DEVICES[@]+"${DEVICES[@]}"}; do [ "$d" = "$SERIAL" ] && FOUND=1; done
    if [ "$FOUND" = 0 ]; then
        echo "error: device $SERIAL not connected (or unauthorized)" >&2
        exit 1
    fi
elif [ "${#DEVICES[@]}" = 1 ]; then
    SERIAL="${DEVICES[0]}"
elif [ "${#DEVICES[@]}" = 0 ]; then
    echo "error: no device connected" >&2
    exit 1
else
    echo "error: several devices connected, pick one with --serial:" >&2
    printf '    %s\n' "${DEVICES[@]}" >&2
    exit 1
fi
echo "    device: $SERIAL"
ADB=(adb -s "$SERIAL")

echo "==> keeping screen on while usb-connected (kiosk default)"
if [ "$DRYRUN" = 0 ]; then
    "${ADB[@]}" shell svc power stayon usb || true
fi

# --- transfer -------------------------------------------------------------
echo "==> transferring payload to $SERIAL:$DEST"
echo "    adb push --sync skips files already present - re-running after an"
echo "    interruption continues where the last run stopped"
if [ "$DRYRUN" = 1 ]; then
    echo "    [dry-run] would push $PAYLOAD_SRC/www and $PAYLOAD_SRC/ext"
    exit 0
fi

pctbar() {
    local pct=$1
    local w=40
    local f=$((w * pct / 100))
    local c=31
    [ "$pct" -ge 34 ] && c=33
    [ "$pct" -ge 67 ] && c=32
    printf '\033[%sm[%-*s] %3d%%\033[0m' "$c" "$f" "$(printf '%*s' "$f" '' | tr ' ' '#')" "$pct"
}

push_with_progress() {
    # adb push prints one line per transferred file; the exact format varies
    # by version, so progress is approximated from output line count.
    local src="$1"
    local totalhint="$2"
    local logfile
    logfile=$(mktemp /var/tmp/devin/projects/meludia/push-log.XXXXXX)
    "${ADB[@]}" push --sync "$src" "$DEST/" >"$logfile" 2>&1 &
    local pid=$!
    local count=0
    while kill -0 "$pid" 2>/dev/null; do
        count=$(wc -l <"$logfile" 2>/dev/null || echo 0)
        count="${count//[[:space:]]/}"
        local pct=$((count * 100 / (totalhint + 1)))
        [ "$pct" -gt 95 ] && pct=95
        if [ -t 1 ]; then
            printf '\r%s (%s/%s files)' "$(pctbar "$pct")" "$count" "$totalhint"
        fi
        sleep 2
    done
    wait "$pid" || { cat "$logfile" >&2; rm -f "$logfile"; return 1; }
    grep -iE 'error|failed' "$logfile" >&2 && { rm -f "$logfile"; return 1; }
    if [ -t 1 ]; then
        printf '\r%s%*s\n' "$(pctbar 100)" 30 ""
    fi
    tail -1 "$logfile"
    rm -f "$logfile"
}

"${ADB[@]}" shell "mkdir -p '$DEST'"

echo "==> transferring www tree (sounds, playlists, pages, assets)"
push_with_progress "$PAYLOAD_SRC/www" "$TOTAL_FILES"

if [ -d "$PAYLOAD_SRC/ext" ]; then
    EXT_COUNT=$(find "$PAYLOAD_SRC/ext" -type f | wc -l)
    echo "==> transferring foreign assets (cdn mirrors)"
    push_with_progress "$PAYLOAD_SRC/ext" "$EXT_COUNT"
fi

# shell-pushed files land with owner shell and no world access; the app
# can not read them until the tree is opened up. chmod as shell works
# without root because shell owns the files.
echo "==> opening read access for the app"
"${ADB[@]}" shell "chmod -R a+rX '$DEST'" >/dev/null

# --- verification ---------------------------------------------------------
echo "==> verifying on device"
DEVICE_COUNT=$("${ADB[@]}" shell "find '$DEST/www' -type f 2>/dev/null | wc -l" | tr -d '\r')
echo "    files on device: $DEVICE_COUNT / $TOTAL_FILES"
if [ "$DEVICE_COUNT" -lt "$TOTAL_FILES" ]; then
    echo "error: device count below local count - re-run the script to continue the sync" >&2
    exit 1
fi

echo "==> writing completion marker"
MARKER="provisioned $(date -Iseconds) files=$DEVICE_COUNT"
"${ADB[@]}" shell "echo '$MARKER' > '$DEST/.complete'"
echo "==> provisioning complete"
