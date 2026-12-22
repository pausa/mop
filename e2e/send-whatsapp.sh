#!/usr/bin/env sh
# e2e: publish a WhatsApp message via the Twilio Sandbox -> lands on the phone -> MOP must capture it.
# Precondition: the phone's WhatsApp texted "join <sandbox-code>" to the sandbox number once.
# Usage: send-whatsapp.sh "message" [to_number]
#   secrets: TWILIO_SID, TWILIO_AUTH_TOKEN, TWILIO_WHATSAPP_FROM (sandbox number),
#            TWILIO_WHATSAPP_TO (phone's number). Both E.164, e.g. +14155238886.

HERE="$(cd "$(dirname "$0")" && pwd)"
. "$HERE/common.sh"

load_secrets
[ $# -ge 1 ] || die "usage: $0 \"message\" [to_number]"
msg="$1"
to="${2-}"
[ -n "$to" ] || { to="$TWILIO_WHATSAPP_TO"; }
require TWILIO_SID
require TWILIO_AUTH_TOKEN
require TWILIO_WHATSAPP_FROM
[ -n "$to" ] || die "no recipient (arg 2 or TWILIO_WHATSAPP_TO in secrets.env)"


resp=$(curl -sS -X POST "https://api.twilio.com/2010-04-01/Accounts/$TWILIO_SID/Messages.json" \
  -u "$TWILIO_SID:$TWILIO_AUTH_TOKEN" \
  --data-urlencode "From=whatsapp:$TWILIO_WHATSAPP_FROM" \
  --data-urlencode "To=whatsapp:$to" \
  --data-urlencode "Body=$msg") || die "curl failed"
echo "$resp"
case "$resp" in
  *'"sid"'*) echo "e2e: whatsapp ok (to $to)" ;;
  *) die "twilio rejected the send (bad creds? forgotten join? phone must text 'join <code>' to the sandbox number)" ;;
esac
