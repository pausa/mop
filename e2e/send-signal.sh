#!/usr/bin/env sh
# e2e: publish a message via signal-cli -> lands on the phone -> MOP must capture it.
# Needs signal-cli installed and registered (https://github.com/AsamK/signal-cli).
# Usage: send-signal.sh "message" [recipient]
#   secrets: SIGNAL_CLI_USERNAME, SIGNAL_RECIPIENT

HERE="$(cd "$(dirname "$0")" && pwd)"
. "$HERE/common.sh"

load_secrets
[ $# -ge 1 ] || die "usage: $0 \"message\" [recipient]"
msg="$1"
rcpt="${2-}"
[ -n "$rcpt" ] || { rcpt="$SIGNAL_RECIPIENT"; }
require SIGNAL_CLI_USERNAME
[ -n "$rcpt" ] || die "no recipient (arg 2 or SIGNAL_RECIPIENT in secrets.env)"
command -v signal-cli >/dev/null || die "signal-cli not found in PATH"

signal-cli -u "$SIGNAL_CLI_USERNAME" send "$rcpt" -m "$msg"
echo "e2e: signal ok (to $rcpt)"
