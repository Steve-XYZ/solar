# Solar Master 4 for Android

| Installation | Android application ID | Data and updates |
|---|---|---|
| Solar Master 4 | `com.stevexyz.solarmaster` | Fresh install, 4.0.0 (9). Update with a higher code and the same owner certificate. |
| Development | `com.stevexyz.solarmaster.debug` | Local debug certificate. Keep this build off production phones. |
| Previous preview | `com.stevexyz.solarmaster.preview` | Existing installation and history stay in place. |
| Solar Master 3 | `com.stevexyz.solarbmsmonitor` | Independent .NET [update process](../docs/updates.md). |

The regular app opens disconnected with empty history, new preferences and automatic reconnection off. No uninstall or clearing storage is needed. To bring over history, select a **copy** of a [SQLite backup](STORAGE.md). Settings and permissions remain separate. Stop background monitoring and disconnect all other readers before connecting one app.

## Keep the signing identity permanent

The owner must provision and back up a dedicated Android release key in protected long-term storage outside the repository and build runners. Record its public certificate SHA-256 independently and check access to its recovery copy before the first signing. Retain the same certificate for updates. Do not reuse Solar 3 keys or debug certificates. Never upload a keystore or password to an issue, chat, CI log or artifact.

Pull requests build unsigned release and development APKs. On a fresh emulator, CI also builds two consecutive version codes in a temporary checkout, using Android’s test certificate for both. It checks storage, launcher, navigation and simulated telemetry. No signed installer is published or retained. This exercise cannot verify the owner's key or a physical phone.

## Private release procedure

1. Use the reviewed merge commit from `origin/master` in a fresh, clean checkout with JDK 21 and Android SDK 36. Run `scripts/check-android.sh` from the repository root. Record the exact commit and SHA-256 of `native/app/build/outputs/apk/release/app-release-unsigned.apk`.
2. Take that unsigned APK to the trusted signing host. Verify its checksum. Use the owner's protected signing tool or the interactive Linux example below. Set `SOLAR_NATIVE_KEYSTORE` to a protected external path, `SOLAR_NATIVE_ALIAS` to the owner's alias and `SOLAR_NATIVE_CERT_SHA256` to the independently recorded public fingerprint. Enter passwords only at the signing tool's private console prompt. Use a new private output directory.
3. Run the verification helper with the original unsigned APK and signed output from that same build. It checks signatures, owner pin, alignment, package ID, version format, launcher and ZIP entries. Confirm version 4.0.0 (9) for the first release. Record the final byte count, certificate fingerprint and SHA-256 alongside the commit.

```bash
set -euo pipefail
umask 077
unsigned=native/app/build/outputs/apk/release/app-release-unsigned.apk
out=$(mktemp -d)/Solar-Master-4.apk
"$ANDROID_HOME/build-tools/36.0.0/apksigner" sign \
  --ks "${SOLAR_NATIVE_KEYSTORE:?}" --ks-key-alias "${SOLAR_NATIVE_ALIAS:?}" \
  --v1-signing-enabled false --v2-signing-enabled true --v4-signing-enabled false \
  --out "$out" "$unsigned"
scripts/verify-native-release.sh "$unsigned" "$out"
```

4. On a disposable emulator, install the owner-signed build and launch `com.stevexyz.solarmaster/solar.master.MainActivity`. Check an empty start, offline navigation, a synthetic SQLite import and relaunch. Before shipping any update, install it over the preceding owner-signed build and check the certificate, higher code, original installation time, settings and per-device history. If Android rejects the signature, keep both the installation and data intact and recover the original signer.
5. Complete the [Galaxy S22 and MUST checks](../docs/hardware-validation.md) separately. Keep distribution private. No workflow deploys a release.
