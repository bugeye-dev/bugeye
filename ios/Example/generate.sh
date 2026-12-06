#!/bin/sh
# Regenerates BugeyeExample.xcodeproj from project.yml.
# XcodeGen names the local package folder after the checkout directory, so pin it to Bugeye.
set -e
cd "$(dirname "$0")"
xcodegen generate --quiet
root=$(basename "$(cd ../.. && pwd)")
[ "$root" = Bugeye ] || sed -i '' -E "s#/\* $root \*/#/* Bugeye */#g; s#name = \"?$root\"?; path = \.\./\.\.;#name = Bugeye; path = ../..;#" BugeyeExample.xcodeproj/project.pbxproj
