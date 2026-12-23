#!/usr/bin/env sh
# e2e: publish a WhatsApp message via the Meta Cloud API -> lands on the phone -> MOP must capture it.
# Uses the free app TEST number (no messaging charges, up to 5 verified recipients).
# Precondition: the phone's WhatsApp has messaged the test number first (24h window),
# else the send fails with error 131047.
# Usage: send-whatsapp.sh "message" [to_number]
#   secrets: WA_TOKEN (Graph API access token), WA_PHONE_NUMBER_ID (test number id), WA_TO

HERE="$(cd "$(dirname "$0")" && pwd)"
. "$HERE/common.sh"

load_secrets
[ $# -ge 1 ] || die "usage: $0 \"message\" [to_number]"
msg="$1"
to="${2-}"
[ -n "$to" ] || { to="$WA_TO"; }
require WA_TOKEN
require WA_PHONE_NUMBER_ID
[ -n "$to" ] || die "no recipient (arg 2 or WA_TO in secrets.env)"

resp=$(curl -sS -X POST "https://graph.facebook.com/v23.0/$WA_PHONE_NUMBER_ID/messages" \
  -H "Authorization: Bearer $WA_TOKEN" \
  -H "Content-Type: application/json" \
  -d "{\"messaging_product\":\"whatsapp\",\"to\":\"$to\",\"type\":\"text\",\"text\":{\"body\":\"$(json_str "$msg")\"}}") \
  || die "curl failed"
echo "$resp"
case "$resp" in
  *'"messages"'*) echo "e2e: whatsapp ok (to $to)" ;;
  *) die "cloud API rejected the send (bad token? recipient not verified? 24h window closed — text the test number)" ;;
esac
