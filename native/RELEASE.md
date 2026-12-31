# Solar Master 4 for Android

| Installation | Android application ID | Data and updates |
|---|---|---|
| Solar Master 4 | `com.stevexyz.solarmaster` | Update 4.0.0 (9) to 4.0.1 (10) with the same owner certificate. |
| Development | `com.stevexyz.solarmaster.debug` | Local debug certificate. Keep this build off production phones. |
| Previous preview | `com.stevexyz.solarmaster.preview` | Existing installation and history stay in place. |
| Solar Master 3 | `com.stevexyz.solarbmsmonitor` | Independent .NET [update process](../docs/updates.md). |

A first native installation opens disconnected with empty history, new preferences and automatic reconnection off. An update retains the existing native installation and its data. To bring over Solar 3 history, select a **copy** of a [SQLite backup](STORAGE.md). Settings and permissions remain separate between packages. Never uninstall or clear storage to address an update failure. Stop monitoring and disconnect all other readers before connecting one app.

## Release identity

Use the **existing Solar Master 4.0.0 (9) owner certificate and signing key** on the trusted Mac. Retain its protected backup. If the original signing identity is unavailable, stop and recover it. Never generate a replacement, use the Solar 3 or debug key, or put private material in chat, the checkout, logs or artifacts.

The verifier pins the public certificate SHA-256 from the original signed 4.0.0 APK to `466c548613fa302eed736192a7a3d3106eeed93cee312562b84f79827c274a3f`. If you also export an independently recorded `SOLAR_NATIVE_CERT_SHA256`, it must match that pin. Keep this fingerprint separate from APK file checksums.

The Linux CI job runs `scripts/check-android.sh`, including the GNU-based host rendering tests. The emulator job uses Android's test certificate for two consecutive version codes on a disposable runner. It cannot prove the actual owner-signed upgrade. CI never publishes an installer.

## Mac handoff for 4.0.1 (10)

Use a fresh `/bin/bash` session on the owner's Mac with JDK 21, Android SDK Platform Tools, platform 36 and Build Tools 36.0.0, Git and Python 3. Run both blocks in that session, beginning in the Solar repository root. Use the full 40-character reviewed **merge commit** from the release handoff as `SOLAR_NATIVE_REV`. If available, set `SOLAR_NATIVE_PREVIOUS_APK` to the absolute path of the original signed 4.0.0 file for an additional check.

### Build and check the unsigned APK

```bash
set -euo pipefail
umask 077
export JAVA_HOME="$(/usr/libexec/java_home -v 21)"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
rev=${SOLAR_NATIVE_REV:?Missing reviewed merge commit}
[[ $rev =~ ^[0-9a-f]{40}$ ]]
git fetch origin master
git merge-base --is-ancestor "$rev" FETCH_HEAD
root="$HOME/Library/Application Support/Solar Master/Releases"
mkdir -p "$root"
out=$(mktemp -d "$root/$rev.XXXXXXXX")
echo "Private release directory $out"
git worktree add --detach "$out/source" "$rev"
cd "$out/source"
test "$(git rev-parse HEAD)" = "$rev"
test -z "$(git status --porcelain)"
git rev-parse HEAD > "$out/commit.txt"
if [[ -n ${SOLAR_NATIVE_PREVIOUS_APK:-} ]]; then
    scripts/verify-native-release.sh --check-previous "$SOLAR_NATIVE_PREVIOUS_APK"
fi
(cd native && ./gradlew clean :app:assembleRelease)
test -z "$(git status --porcelain)"
unsigned="$out/Solar-Master-4.0.1-unsigned.apk"
cp native/app/build/outputs/apk/release/app-release-unsigned.apk "$unsigned"
scripts/verify-native-release.sh --check-unsigned "$unsigned"
shasum -a 256 "$unsigned" > "$out/unsigned.sha256"
```

The detached checkout leaves the original worktree untouched. A separate Linux build can have a different hash. Verify the signed file against this exact Mac input.

### Owner-only signing and verification

Only the owner runs the next block. Use the existing protected signing tool or the interactive Android example below. For the example, set `SOLAR_NATIVE_KEYSTORE` to the existing protected external path and `SOLAR_NATIVE_ALIAS` to the owner's existing alias. Enter passwords only at the private console prompt. Keep tracing off.

```bash
shasum -a 256 -c "$out/unsigned.sha256"
signed="$out/Solar-Master-4.0.1.apk"
"$ANDROID_HOME/build-tools/36.0.0/apksigner" sign \
  --ks "${SOLAR_NATIVE_KEYSTORE:?}" --ks-key-alias "${SOLAR_NATIVE_ALIAS:?}" \
  --v1-signing-enabled false --v2-signing-enabled true --v4-signing-enabled false \
  --out "$signed" "$unsigned"
scripts/verify-native-release.sh "$unsigned" "$signed" | tee "$out/verification.txt"
```

Require a successful verifier exit. It checks the certificate, package, launcher, exact version, alignment and ZIP contents. The private directory retains the input, output, commit, fingerprints, file hashes and signed byte count. Keep failed outputs private. Only the verified signed APK is installable.

### Check the real upgrade

On a disposable emulator with no real radios or data, install the original owner-signed 4.0.0, import a synthetic SQLite copy and change a preference. Record its installation time and UID. Install the verified 4.0.1 APK with `adb -s "$EMULATOR_SERIAL" install -r "$signed"` after setting `EMULATOR_SERIAL` to that same disposable emulator’s serial. Launch `com.stevexyz.solarmaster/solar.master.MainActivity` from the launcher. Confirm code 10, unchanged UID and first installation time, settings and per-device history after restart. Do not claim upgrade validation if the original installer is unavailable. Test a fresh installation on a separate disposable emulator.

Complete the [Galaxy S22 and MUST checks](../docs/hardware-validation.md) separately. Keep distribution private. No workflow deploys a release.
