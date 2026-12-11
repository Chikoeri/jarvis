#!/usr/bin/env bash
# Contract gate (spec Section 10).
# Case-insensitive recursive search over the whole repository, excluding .git/, build/ and .gradle/.
# Every forbidden pattern is a plain substring except one, which is matched as a whole word.
# The patterns are written below as adjacent quoted fragments so that this script does not
# match its own text; bash joins the fragments into the exact pattern before the search runs.
# Each pattern is checked against file contents and against file paths.
# Any match: print file, line number and line, exit non-zero. No match: print CONTRACT_GATE_PASS, exit 0.
# There is no override flag, no skip variable and no bypass path.
set -u
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT" || exit 2

SUBSTRING_PATTERNS=(
  'ser''ver/'
  'ver''cel'
  're''lay'
  'Bridge''Client'
  'server''Url'
  'device''Token'
  'DEFAULT_SER''VER_URL'
  'DEFAULT_DEV''ICE_TOKEN'
  'JARVIS_DEV''ICE_TOKEN'
  '*.ver''cel.app'
  'on''nx'
  'Speech''Recognizer'
  'TextTo''Speech'
  'canonical_''face_model'
  'core/''holo'
  'never''Automatic'
  'refuse''Reason'
  'rate''Limit'
  'pro''vision'
)
WHOLE_WORD_PATTERN='wa''ke'

EXCLUDES=(--exclude-dir=.git --exclude-dir=build --exclude-dir=.gradle)
status=0

report() {
  echo "CONTRACT_GATE_FAIL pattern: $1"
  echo "$2"
  status=1
}

paths() {
  find . \( -name .git -o -name build -o -name .gradle \) -prune -o -print | sed 's#^\./##'
}

for p in "${SUBSTRING_PATTERNS[@]}"; do
  hits="$(grep -r -n -i -F "${EXCLUDES[@]}" -e "$p" . 2>/dev/null)"
  [ -n "$hits" ] && report "$p" "$hits"
  phits="$(paths | grep -n -i -F -e "$p")"
  [ -n "$phits" ] && report "$p (path)" "$phits"
done

hits="$(grep -r -n -i -E "${EXCLUDES[@]}" -e "\\b${WHOLE_WORD_PATTERN}\\b" . 2>/dev/null)"
[ -n "$hits" ] && report "\\b${WHOLE_WORD_PATTERN}\\b" "$hits"
phits="$(paths | grep -n -i -E -e "\\b${WHOLE_WORD_PATTERN}\\b")"
[ -n "$phits" ] && report "\\b${WHOLE_WORD_PATTERN}\\b (path)" "$phits"

if [ "$status" -ne 0 ]; then
  exit 1
fi
echo "CONTRACT_GATE_PASS"
exit 0
