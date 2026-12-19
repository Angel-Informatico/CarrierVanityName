# Carrier Vanity Name (Android 16/17 Fork)

A minimal Android app to set a custom carrier display name on **unrooted** devices, updated for **Android 16 QPR2+ and Android 17** (tested on Samsung Galaxy Z Flip 7 / One UI on Android 17).

This is an updated fork of [nullbytepl/CarrierVanityName](https://github.com/nullbytepl/CarrierVanityName).

## What changed in this fork?

Starting with late-2025 security patches (**CVE-2025-48617**, Android 16 QPR2+, and Android 17), Android tightened `CarrierConfigLoader.overrideConfig`:
- Calling `overrideConfig` directly from the `shell` UID (such as via `ShizukuBinderWrapper`) is rejected (`overrideConfig cannot be invoked by shell`).
- Passing `persistent = true` is restricted to system apps (`overrideConfig with persistent=true only can be invoked by system app`).
- Older versions of `HiddenApiBypass` (`4.3`) and deprecated hidden telephony APIs also fail on Android 16/17.

To work reliably on Android 17 without root, this fork:
1. **Uses in-process `Instrumentation` + `UiAutomation`:** launches `CarrierConfigInstrumentation` via `am instrument -w --no-restart`, temporarily adopts `MODIFY_PHONE_STATE` via `UiAutomation.adoptShellPermissionIdentity()`, and invokes `CarrierConfigManager.overrideConfig(subId, bundle, false)` from the **app's own UID** (not `SHELL_UID`).
2. **Non-persistent by design (`persistent = false`):** changes live only in memory and are **automatically reverted on reboot** (or immediately via the **Reset** button). Nothing is written to system or telephony disk files.
3. **Carrier name ONLY:** intentionally modifies **only** `KEY_CARRIER_NAME_OVERRIDE_BOOL` and `KEY_CARRIER_NAME_STRING`. SIM country ISO spoofing and VoLTE/IMS overrides were removed to avoid unintended side effects.
4. **Works with Shizuku OR standalone ADB:** uses a Shizuku `UserService` (`13.1.5`) for one-tap execution, and also includes an **ADB-only mode** that generates a ready-to-run `adb shell am instrument` command if you don't use Shizuku.
5. **Modernized toolchain & APIs:** updated to Gradle 9.3.1, AGP 9.1.1, `compileSdk`/`targetSdk` 37, `HiddenApiBypass 6.1`, and public `SubscriptionManager.getSubscriptionId()` / `TelephonyManager.createForSubscriptionId()` APIs.

## Usage

### Option 1: With Shizuku (on-device, no PC needed after Shizuku is running)
1. Start [Shizuku](https://shizuku.rikka.app/) (or an Android 17-compatible fork) via Wireless Debugging.
2. Open **Carrier Vanity Name** and grant Shizuku permission.
3. Select your SIM, enter the desired carrier name, and tap **Aplicar** (Apply).
4. Tap **Restaurar** (Reset) or reboot your phone to revert to the original carrier name.

### Option 2: Without Shizuku (ADB from PC)
1. Open the app and tap **Continuar sin Shizuku (modo ADB)**.
2. Select your SIM, enter the desired name (or leave it empty to generate the reset command), and tap **Copiar comando ADB**.
3. Run the copied command on your computer:
   ```bash
   adb shell am instrument -w --no-restart \
     -e action set \
     -e subId <SUB_ID> \
     -e name_b64 <BASE64_UTF8_NAME> \
     gay.nullby.carriername/gay.nullby.carriername.CarrierConfigInstrumentation
   ```

## Download

Prebuilt APKs are available on the [Releases page](https://github.com/Angel-Informatico/CarrierVanityName/releases).

## Building

Requires JDK 17+ and Android SDK Platform 37 (`android-37.0`).

```bash
./gradlew assembleDebug
```

## Disclaimer

This app interacts with internal Android telephony configuration APIs. Although overrides are strictly in-memory (`persistent = false`) and reset on reboot, use it at your own risk.

## Credits

- Original app: [nullbytepl/CarrierVanityName](https://github.com/nullbytepl/CarrierVanityName)
- Original carrier config override inspiration: [kyujin-cho/pixel-volte-patch](https://github.com/kyujin-cho/pixel-volte-patch)
