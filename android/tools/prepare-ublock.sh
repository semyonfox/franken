#!/usr/bin/env bash
# downloads ublock origin, adds the franken bridge, and unpacks it into app assets
set -euo pipefail
PINNED=1.78.0
PINNED_SHA256=47351e2b1a14e7843153a2b8a7dc16d58b9152348abbf81562b631c818d06c2d
VERSION="${1:-$PINNED}"
READABILITY=0.6.0
READABILITY_SHA512=8ee1b9556878a808afcd301e333bd8f71b3d1d8e6b01caf613823bb624920a8911162ed7219080bbdd999124ec223d4e3dc78289f2f77297ed78fde90d3f7f41
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$ROOT/app/src/main/assets/ublock"
# built here first, on the same disk as the assets, so a failed run leaves the old copy alone
mkdir -p "$ROOT/build"
WORK="$(mktemp -d "$ROOT/build/ublock.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT
NEW="$WORK/ublock"

curl -sSfL -o "$WORK/ubo.xpi" \
  "https://github.com/gorhill/uBlock/releases/download/$VERSION/uBlock0_$VERSION.firefox.signed.xpi"
if [ "$VERSION" = "$PINNED" ]; then
  sha256sum -c --quiet - <<<"$PINNED_SHA256  $WORK/ubo.xpi"
else
  echo "warning: no checksum for ublock $VERSION, only $PINNED is verified" >&2
fi
# mozilla's readability powers reader mode, geckoview has no about:reader of its own
curl -sSfL -o "$WORK/readability.tgz" "https://registry.npmjs.org/@mozilla/readability/-/readability-$READABILITY.tgz"
sha512sum -c --quiet - <<<"$READABILITY_SHA512  $WORK/readability.tgz"

mkdir "$NEW"
unzip -q "$WORK/ubo.xpi" -d "$NEW"
# built-in extensions aren't signature checked, and the signature no longer matches once we add files
rm -rf "$NEW/META-INF"
tar -xzf "$WORK/readability.tgz" -C "$WORK" package/Readability.js
cp "$WORK/package/Readability.js" "$NEW/js/Readability.js"

cp "$ROOT"/blocker/franken-*.js "$NEW/js/"
sed -i 's#<script src="js/start.js" type="module"></script>#<script src="js/franken-bridge.js" type="module"></script>\n&#' "$NEW/background.html"
python3 -I - "$NEW/manifest.json" <<'PY'
import json, sys
path = sys.argv[1]
m = json.load(open(path))
for p in ("nativeMessaging", "geckoViewAddons"):
    if p not in m["permissions"]:
        m["permissions"].append(p)
m["content_scripts"].append({
    "matches": ["http://*/*", "https://*/*", "file://*/*"],
    "js": ["/js/franken-hidden-video.js"],
    "all_frames": True, "match_about_blank": True, "run_at": "document_start",
})
json.dump(m, open(path, "w"), indent=2)
PY
grep -q franken-bridge "$NEW/background.html"

mkdir -p "$(dirname "$OUT")"
rm -rf "$OUT"
mv "$NEW" "$OUT"
echo "ublock $VERSION ready in $OUT"
