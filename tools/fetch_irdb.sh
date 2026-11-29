#!/bin/bash
# Lädt die TV-Dateien der eingebauten Marken aus Flipper-IRDB (CC0) in einen Ordner.
# Aufruf: tools/fetch_irdb.sh <zielordner>   danach: python3 tools/gen_codes.py <zielordner>
set -euo pipefail
DEST="${1:?Zielordner fehlt}"; mkdir -p "$DEST"
gh api "repos/Lucaslhm/Flipper-IRDB/git/trees/main?recursive=1" --jq '.tree[].path' |
  grep -iE '^TVs/(Samsung|LG|Sony|Philips|Panasonic|TCL|Hisense|Grundig)/.*\.ir$' |
  while read -r p; do
    out="$DEST/$(echo "$p" | sed 's#^TVs/##; s#/#__#; s# #_#g')"
    curl -sf -o "$out" "https://raw.githubusercontent.com/Lucaslhm/Flipper-IRDB/main/$(python3 -c 'import urllib.parse,sys;print(urllib.parse.quote(sys.argv[1]))' "$p")"
  done
ls "$DEST" | wc -l
