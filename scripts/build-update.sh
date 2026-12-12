#!/usr/bin/env bash
# The previous APK is the trust anchor. Never substitute a rebuild of that version.
set -euo pipefail
previous=$(realpath "${1:?Supply the path to the last distributed APK}")
test -f "$previous"
cd "$(dirname "$0")/.."
app=src/SolarBmsMonitor.App
# Incremental Android builds can reuse Java wrappers without their JNI exports.
build=$(mktemp -d)
trap 'rm -rf -- "$build"' EXIT
dotnet build "$app" --artifacts-path "$build" -m:1 -c Release -r android-arm64 -p:AndroidPackageFormats=apk \
  -p:RunAOTCompilation=false -p:PublishTrimmed=false
signed=$(find "$build/bin" -name 'com.stevexyz.solarbmsmonitor-Signed.apk' -print)
test -f "$signed"
python3 scripts/verify-update.py "$previous" "$signed"
version=$(sed -n 's/.*<ApplicationDisplayVersion>\(.*\)<\/ApplicationDisplayVersion>.*/\1/p' "$app/SolarBmsMonitor.App.csproj")
mkdir -p artifacts
output="artifacts/Solar-Master-$version-arm64.apk"
cp "$signed" "$output"
sha256sum "$output"
