#!/usr/bin/env bash
# Downloads the hev-socks5-tunnel Android library (tun2socks) pinned in gradle.properties to
# app/libs/hev-socks5-tunnel.aar and checks it against the pinned SHA-256.
set -euo pipefail
cd "$(dirname "$0")/.."

version=$(sed -n 's/^hev.version=//p' gradle.properties)
sha256=$(sed -n 's/^hev.sha256=//p' gradle.properties)
out=app/libs/hev-socks5-tunnel.aar

verify() {
  local hash
  if command -v shasum > /dev/null; then hash=$(shasum -a 256 "$1"); else hash=$(sha256sum "$1"); fi
  [ "${hash%% *}" = "$sha256" ]
}

if [ -f "$out" ] && verify "$out"; then
  exit 0
fi
mkdir -p "$(dirname "$out")"
# A download of its own, published only once its hash matches.
partial=$(mktemp "$out.XXXXXX")
trap 'rm -f "$partial"' EXIT
curl -fsSL -o "$partial" "https://github.com/heiher/hev-socks5-tunnel/releases/download/$version/hev-socks5-tunnel.aar"
if ! verify "$partial"; then
  echo "hev-socks5-tunnel $version does not match hev.sha256 in gradle.properties" >&2
  exit 1
fi
mv "$partial" "$out"
echo "downloaded $out (hev-socks5-tunnel $version)"
