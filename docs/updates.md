# Solar Master 3.x · legacy .NET updates and recovery

This guide applies only to the existing `com.stevexyz.solarbmsmonitor` installation. For current Android development, open [native/](../native/README.md). The separate native preview cannot update the .NET package. Never use its APK as a signing or version reference for these scripts.

## Legacy development

Run the following from the repository root when maintaining the .NET solution. The visual replay and benchmark commands are optional.

Use .NET 10 SDK 10.0.301 or a later 10.0 feature band, MAUI Android, JDK 21, Android SDK 36 and Build Tools 36.0.0. Set `JAVA_HOME` and `ANDROID_HOME`. The minimum supported Android version is 8.0 (API 26).

```bash
dotnet workload install maui-android
dotnet restore
dotnet build src/SolarBmsMonitor.App -r android-x64 -p:EmbedAssembliesIntoApk=true
dotnet test tests/SolarBmsMonitor.Tests
dotnet format --verify-no-changes
python3 tests/test_update.py
SOLAR_BENCH=1 dotnet test tests/SolarBmsMonitor.Tests -c Release --logger 'console;verbosity=detailed'
python3 tests/replay.py
```

The visual replay runs outside the app and requires Playwright for Python and `/usr/bin/chromium`. For an authorized legacy ARM64 update, use the original signing key and the last distributed APK.

```bash
scripts/build-update.sh /path/to/previous-release.apk
```

## Install 3.1.0 over 3.0.x

1. **Keep the existing app installed.** If it opens, use **Sistema → Datos locales** to save a backup in another folder on your phone.
2. Open the ARM64 APK in Files. Check that Android offers **Update** (**Actualizar**). An in-place update preserves private storage, including the database and preferences. If Android rejects the update, keep the app and its data intact.
3. Open **Sistema** and verify **v3.1.0 (7)** at the top. If installation failed, keep the exact error message. Android requires the same application ID and a compatible signing certificate. Ask the original distributor for a build signed with the previous key. Increasing the version code alone cannot resolve a signature mismatch.

The 3.0.0 test APK (5) from this workspace used certificate SHA-256 `8d06480fa589de70f737cbec07ecb74b72f223cc648cf438d5a96c9551764bce`. The 3.0.1 test APK uses the same certificate. Signatures of 2.x APKs from other sources remain unverified. Use a separate production signing process for public distribution.

## 3.1.0 verification

The ARM64 test APK uses the same signing identity as the 3.0.1 APK. The package ID is unchanged. The version code advances from 6 to 7. The file SHA-256 is `18cad6c607245682e0f4657e89b6ddc88ff8bdc073af8ea6a180a25ce378d64c`.

The clean Release APK passed the startup export, certificate, Android version, CPU support, v2/v3 signature and 16 KiB ZIP alignment checks. The packaged HTML, JavaScript and CSS matched the files used by the visual replay byte for byte. An incremental x86_64 build again omitted a startup export and failed verification. Always use the clean build script for distribution.

On the Android 9 x86_64 emulator, installing the 3.1 update over 3.0.1 preserved the dark theme, user ID 10067 and first installation time 2026-12-12 05:38:35. There were no real battery readings on the emulator. Native Bluetooth discovery and the physical ARM64 upgrade still need acceptance on a phone.

When switching a development checkout from the old bitmap splash screen to the vector asset, an incremental Debug build can report a missing drawable. Clean the previous output or use a fresh `--artifacts-path` for the build.

## Recover after a crash

**Recuperación** (Recovery) may appear after an interrupted launch or a recorded managed exception. Save a backup if possible. Copy the diagnostic report and tap **Abrir sin reconexión automática** to reopen the dashboard. Solar remembers the device and leaves automatic reconnection off until you enable it again.

The report stays on your phone and excludes exception messages, addresses and readings. The first successful dashboard update clears the startup marker. An external process interruption before that point can also trigger recovery.

If Android stops the process before startup code runs, recovery may never appear. Record the phone model, Android version, last action and Android error. On a test phone connected through ADB, run `adb logcat -b crash -d` after the crash. Review the output for personal information and share only Solar's exception.

## Build the next update

Keep the last distributed APK outside `bin/` and `artifacts/`. Store the original signing key securely and separately. Increment `ApplicationVersion` and `ApplicationDisplayVersion` in `SolarBmsMonitor.App.csproj`. Configure .NET Android on the build machine to use the same signing identity. Each machine can generate a different debug certificate under the same filename. Never commit keystores or passwords.

```bash
python3 tests/test_update.py
scripts/build-update.sh /path/to/previous-release.apk
```

The script builds in a fresh temporary directory. It uses GNU binutils `nm` to inspect `libxamarin-app.so` for every packaged architecture. Both `MauiApplication` and `MauiAppCompatActivity` must export their JNI startup methods. It checks signatures with `apksigner` and metadata with `aapt` from Android Build Tools 36.0.0.

Only a verified APK is copied to `artifacts/`. The script rejects a non-increasing version code, a different certificate or application ID, and any reduction in CPU or Android compatibility. Test on a dedicated device with `adb install -r candidate.apk`. Compare history, settings, version, `firstInstallTime` and `userId` before and after installation. Solar does not download updates automatically or request package installation privileges.

## Why 3.0.0 crashed

The distributed ARM64 library exported just one Java symbol, for `TypeManager`. MAUI expected a static JNI startup method. An incremental x86_64 build reproduced the same failure. Android logged the following exception before the first activity opened.

```text
java.lang.UnsatisfiedLinkError: No implementation found for void crc6488302ad6e9e4df1a.MauiApplication.n_onCreate()
```

This occurs before managed recovery can intervene. The clean control build contained the missing function. Both compilation and signature verification had succeeded on the broken build, which is why the release script now inspects the final native library.

## 3.0.1 verification

- Android 9 emulator, API 28, x86_64, WebView 66. Updating a Release build of 3.0.0 with `pm install -r` returned `Success`. The version code advanced from 5 to 6. Both installations had `userId` 10067 and `firstInstallTime` 2026-12-12 05:38:35. The emulator held no real battery readings.
- The connection screen in 3.0.0 was blank. Android reported a 16,777,215 × 16,777,215 container in a 480 × 756 fragment. An initial incremental 3.0.1 candidate also reproduced the startup crash. The clean 3.0.1 build installed over that candidate, retained the dark theme set in 3.0.0 and opened the dashboard and scanner. The final scanner measured 480 × 756 with a 68-pixel header.
- Both clean Release builds completed with zero warnings and errors. Separate checks of the ARM64 APK covered v2/v3 signatures, 16 KiB ZIP alignment, 1,306 exported Java symbols and both JNI startup methods. File SHA-256 is `1964f54b0d49f710b57156b0dcaf0fd5e532805ba0c4bfa75e06af529bf913d6`.
- All 73 .NET tests and three distribution tests passed, along with formatting and visual replay. The native symbol check rejected both the original ARM64 APK and the failing x86_64 incremental build.
- The emulator lacked physical BLE. Physical ARM64 installation and recovery from a damaged database remain untested. A trace from the affected phone was unavailable, so a separate device-specific cause remains possible.

| Connection in 3.0.0 | Dashboard in 3.0.1 | Connection in 3.0.1 |
|---|---|---|
| ![Content outside the frame](qa/301/before.png) | ![Retained dark theme](qa/301/dashboard.png) | ![Visible scanner without BLE](qa/301/connection.png) |
