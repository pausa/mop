#!/usr/bin/env sh
# Shared helpers for the e2e send scripts. Sourced, not run directly.

HERE="$(cd "$(dirname "$0")" && pwd)"

die() {
  echo "e2e-error: $*" >&2
  exit 1
}

# Source <repo>/e2e/secrets.env (plain KEY=value lines, gitignored).
load_secrets() {
  [ -f "$HERE/secrets.env" ] \
    || die "missing $HERE/secrets.env — copy secrets.env.example to secrets.env and fill it in"
  # shellcheck disable=SC1091
  . "$HERE/secrets.env"
}

# require VAR — fail unless VAR is set to something non-empty.
require() {
  eval "val=\${$1-}"
  [ -n "$val" ] || die "$1 is not set in secrets.env"
}

# Escape a (single-line) string for embedding inside a JSON string literal.
json_str() {
  printf '%s' "$1" | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g' -e "s/$(printf '\t')/ /g"
}
