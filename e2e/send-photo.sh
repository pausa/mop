#!/usr/bin/env sh
# e2e: publish a photo as a Telegram bot -> lands on the phone -> MOP must capture
# the image and render it in the chat (notification attachment, not just placeholder text).
# Usage: send-photo.sh <local-image-path-or-URL> [caption] [chat_id]
#   secrets: TELEGRAM_BOT_TOKEN, TELEGRAM_CHAT_ID (default chat; override group ids via arg 3)

HERE="$(cd "$(dirname "$0")" && pwd)"
. "$HERE/common.sh"

load_secrets
[ $# -ge 1 ] || die "usage: $0 <image-path-or-url> [caption] [chat_id]"
photo="$1"
caption="${2-}"
chat_id="${3-}"
[ -n "$chat_id" ] || { chat_id="$TELEGRAM_CHAT_ID"; }
require TELEGRAM_BOT_TOKEN
[ -n "$chat_id" ] || die "no chat id (arg 3 or TELEGRAM_CHAT_ID in secrets.env)"

if [ -f "$photo" ]; then
  resp=$(curl -sS "https://api.telegram.org/bot$TELEGRAM_BOT_TOKEN/sendPhoto" \
    -F "chat_id=$chat_id" \
    -F "caption=$caption" \
    -F "photo=@$photo") || die "curl failed"
else
  resp=$(curl -sS "https://api.telegram.org/bot$TELEGRAM_BOT_TOKEN/sendPhoto" \
    --data-urlencode "chat_id=$chat_id" \
    --data-urlencode "caption=$caption" \
    --data-urlencode "photo=$photo") || die "curl failed"
fi
echo "$resp"
case "$resp" in
  *'"ok":true'*) echo "e2e: telegram photo ok (to $chat_id)" ;;
  *) die "telegram API rejected the send" ;;
esac
