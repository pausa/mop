#!/usr/bin/env sh
# e2e: publish one message through every platform whose secrets are configured.
# Failed/missing platforms don't stop the others (they only matter for what you're testing).
# Usage: send-all.sh "message"

HERE="$(cd "$(dirname "$0")" && pwd)"
. "$HERE/common.sh"

load_secrets
[ $# -ge 1 ] || die "usage: $0 \"message\""
msg="$1"

"$HERE/send-telegram.sh" "$msg" || echo "(telegram failed)"
echo
"$HERE/send-whatsapp.sh" "$msg" || echo "(whatsapp failed)"
echo
"$HERE/send-signal.sh" "$msg" || echo "(signal failed)"
