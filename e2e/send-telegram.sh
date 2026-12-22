#!/usr/bin/env sh
# e2e: publish a message as a Telegram bot -> lands on the phone -> MOP must capture it.
# Usage: send-telegram.sh "message" [chat_id]
#   secrets: TELEGRAM_BOT_TOKEN, TELEGRAM_CHAT_ID (default chat; override group ids via arg 2)

HERE="$(cd "$(dirname "$0")" && pwd)"
. "$HERE/common.sh"

load_secrets
[ $# -ge 1 ] || die "usage: $0 \"message\" [chat_id]"
msg="$1"
chat_id="${2-}"
[ -n "$chat_id" ] || { chat_id="$TELEGRAM_CHAT_ID"; }
require TELEGRAM_BOT_TOKEN
[ -n "$chat_id" ] || die "no chat id (arg 2 or TELEGRAM_CHAT_ID in secrets.env)"

resp=$(curl -sS "https://api.telegram.org/bot$TELEGRAM_BOT_TOKEN/sendMessage" \
  --data-urlencode "chat_id=$chat_id" \
  --data-urlencode "text=$msg") || die "curl failed"
echo "$resp"
case "$resp" in
  *'"ok":true'*) echo "e2e: telegram ok (to $chat_id)" ;;
  *) die "telegram API rejected the send" ;;
esac
