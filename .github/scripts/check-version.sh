#!/usr/bin/env bash
# Fails when the iOS `Bugeye.version` and the Android `VERSION_NAME` differ (ignoring -SNAPSHOT).
set -euo pipefail

root="$(cd "$(dirname "$0")/../.." && pwd)"
swift_file="$root/ios/Sources/Bugeye/core/Bugeye.swift"
props_file="$root/android/gradle.properties"

ios="$(sed -nE 's/^[[:space:]]*(public )?static let version[[:space:]]*=[[:space:]]*"([^"]+)".*/\2/p' "$swift_file" | head -n1)"
android="$(sed -nE 's/^VERSION_NAME[[:space:]]*=[[:space:]]*([^[:space:]]+).*/\1/p' "$props_file" | head -n1)"

if [ -z "$ios" ]; then echo "error: no 'static let version' found in $swift_file" >&2; exit 2; fi
if [ -z "$android" ]; then echo "error: no VERSION_NAME found in $props_file" >&2; exit 2; fi

ios_base="${ios%-SNAPSHOT}"
android_base="${android%-SNAPSHOT}"

echo "iOS     Bugeye.version : $ios"
echo "Android VERSION_NAME   : $android"

if [ "$ios_base" != "$android_base" ]; then
  echo "error: version mismatch ($ios_base vs $android_base)" >&2
  exit 1
fi
echo "ok: both platforms are at $ios_base"
