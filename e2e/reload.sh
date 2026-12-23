#!/usr/bin/env sh
# e2e: force-stop and restart MOP on a connected device; persisted state (chats.json,
# last-open marks) survives, so use it to verify reads/badges/handoffs around restarts.
# Usage: reload.sh

die() { echo "e2e-error: $*" >&2; exit 1; }
command -v adb >/dev/null || die "adb not found in PATH"

adb shell am force-stop dev.pausa.mop
adb shell monkey -p dev.pausa.mop -c android.intent.category.LAUNCHER 1 >/dev/null
echo "e2e: mop restarted (cold start; state loaded from chats.json)"
