#!/usr/bin/env bash
# Run the real UI in an isolated copy, without adding Robolectric or synthetic BLE to the APK.
set -euo pipefail
qa=$(cd "$(dirname "$0")" && pwd)
native=$(cd "${1:-$qa/../..}" && pwd)
test -f "$native/app/src/main/AndroidManifest.xml"
work=$(mktemp -d "${TMPDIR:-/tmp}/solar-render.XXXXXXXX")
printf 'Rendering from %s\nOutput in %s/screens\n' "$native" "$work"
mkdir -p "$work/app/src/test/java/solar/preview" "$work/screens" "$work/robot-cache"
cp -R "$native"/{build.gradle.kts,settings.gradle.kts,gradle.properties,gradle,gradlew} "$work/"
cp "$native/app/build.gradle.kts" "$work/app/"
cp -R "$native/app/src/main" "$work/app/src/"
cp "$native/app/src/androidTest/assets/legacy.sql" "$work/screens/"
cp "$native/app/src/androidTest/assets/solar-311.db3.gz.b64" "$work/screens/"
cp "$qa"/Render*.kt "$work/app/src/test/java/solar/preview/"
cat "$qa/overlay.gradle.kts" >> "$work/app/build.gradle.kts"
cd "$work"
sed -i 's/Xmx3072m/Xmx1800m -XX:ActiveProcessorCount=3/;s/workers.max=4/workers.max=2/' gradle.properties
find app/src/main -type f -print0 | sort -z | xargs -0 sha256sum > screens/source.sha256
v=15-robolectric-12650502-i7
artifact=android-all-instrumented-$v.jar
sha=87bdd0341838f5f630e1ff412ab29cb2f06e0f8cb7751f14679d11b4ee6084873001f8f6a8581ae6e139fa7c9a654b632412827430f984ebecc3c2588674f7e7
if [[ -n ${ROBOLECTRIC_ANDROID_JAR:-} ]]; then
    cp "$ROBOLECTRIC_ANDROID_JAR" "robot-cache/$artifact"
else
    curl --fail --location --retry 2 "https://repo.maven.apache.org/maven2/org/robolectric/android-all-instrumented/$v/$artifact" -o "robot-cache/$artifact"
fi
printf '%s  %s\n' "$sha" "robot-cache/$artifact" | sha512sum -c -
"${GRADLE:-./gradlew}" :app:testDebugUnitTest --tests 'solar.preview.RenderTest*' | tee screens/run.log
cp app/build/test-results/testDebugUnitTest/TEST-solar.preview.RenderTest.xml screens/
printf 'Complete. See %s/screens\n' "$work"
