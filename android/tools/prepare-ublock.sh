#!/usr/bin/env bash
# downloads ublock origin, adds the franken bridge, and unpacks it into app assets
set -euo pipefail
VERSION="${1:-1.77.4}"
READABILITY=0.6.0
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$ROOT/app/src/main/assets/ublock"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

curl -sSfL -o "$WORK/ubo.xpi" \
  "https://github.com/gorhill/uBlock/releases/download/$VERSION/uBlock0_$VERSION.firefox.signed.xpi"
rm -rf "$OUT"
mkdir -p "$OUT"
unzip -q "$WORK/ubo.xpi" -d "$OUT"
# built-in extensions aren't signature checked, and the signature no longer matches once we add files
rm -rf "$OUT/META-INF"

# mozilla's readability powers reader mode, geckoview has no about:reader of its own
curl -sSfL -o "$WORK/readability.tgz" "https://registry.npmjs.org/@mozilla/readability/-/readability-$READABILITY.tgz"
tar -xzf "$WORK/readability.tgz" -C "$WORK" package/Readability.js
cp "$WORK/package/Readability.js" "$OUT/js/Readability.js"

cp "$ROOT/blocker/franken-bridge.js" "$OUT/js/franken-bridge.js"
sed -i 's#<script src="js/start.js" type="module"></script>#&\n<script src="js/franken-bridge.js" type="module"></script>#' "$OUT/background.html"
python3 -I - "$OUT/manifest.json" <<'PY'
import json, sys
path = sys.argv[1]
m = json.load(open(path))
for p in ("nativeMessaging", "geckoViewAddons"):
    if p not in m["permissions"]:
        m["permissions"].append(p)
json.dump(m, open(path, "w"), indent=2)
PY
grep -q franken-bridge "$OUT/background.html"
echo "ublock $VERSION ready in $OUT"
