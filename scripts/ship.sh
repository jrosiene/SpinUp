#!/usr/bin/env bash
# Build the debug APK and drop it in ~/spinup-dist, which `tailscale serve` exposes
# on the tailnet. One-time setup (needs root to serve a path):
#   sudo tailscale serve --bg --https=8444 ~/spinup-dist
set -euo pipefail

cd "$(dirname "$0")/.."
DIST="${SPINUP_DIST:-$HOME/spinup-dist}"
HOST="$(tailscale status --json | python3 -c 'import json,sys; print(json.load(sys.stdin)["Self"]["DNSName"].rstrip("."))')"
BASE_URL="https://$HOST:8444"

./gradlew -q :core:test :app:assembleDebug

version="$(grep -oP 'versionName = "\K[^"]+' app/build.gradle.kts)"
sha="$(git rev-parse --short HEAD)"
dirty="$(git diff --quiet HEAD -- . || echo -dirty)"
name="spinup-$version-$sha$dirty.apk"

mkdir -p "$DIST"
cp app/build/outputs/apk/debug/app-debug.apk "$DIST/$name"
cp "$DIST/$name" "$DIST/spinup-latest.apk"

# Plain index so the phone browser shows a tappable list, newest first.
{
  echo '<!doctype html><meta name="viewport" content="width=device-width"><title>Spin/Up builds</title>'
  echo '<h1>Spin/Up</h1><p><a href="spinup-latest.apk">spinup-latest.apk</a></p><ul>'
  ls -t "$DIST" | grep -E '^spinup-.*\.apk$' | grep -v latest | while read -r f; do
    echo "<li><a href=\"$f\">$f</a> — $(date -r "$DIST/$f" '+%Y-%m-%d %H:%M')</li>"
  done
  echo '</ul>'
} > "$DIST/index.html"

echo "Shipped $name"
echo "  $BASE_URL/$name"
echo "  $BASE_URL/   (index, latest at /spinup-latest.apk)"
