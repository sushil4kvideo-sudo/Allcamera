# Droid Space — Architecture, Audit, & Compatibility Report

## 1. Repository Audit & Repaired Defects

| Area | Original Defect Found | Repair Implemented |
|---|---|---|
| **Resource Merger (`packageDebugResources`)** | Duplicate `ic_launcher` / `ic_launcher_round` `.png` and `.webp` files across `mipmap-*` densities caused build failure. | Removed conflicting `.webp` launcher icons while preserving PNG densities and adaptive XML (`mipmap-anydpi-v26`). |
| **APK Execution (`VirtualEngine` / `VirtualContainerActivity`)** | Previously loaded `DexClassLoader` only to display diagnostic text without launching real `Application` or `Activity` UI. | Implemented `VirtualRuntimeRegistry`, `VirtualInstrumentation` (`ActivityThread.mInstrumentation` hook + internal `execStartActivity` routing), and `BaseStubActivity` fallback delegation (`StubActivityP0/P1/SingleTop/SingleTask`). |
| **APK Manifest Parsing (`ApkParser`)** | Used `activities[0]` fallback rather than inspecting `<intent-filter>` tags. | Implemented `BinaryXmlManifestParser` for compiled AXML chunks to extract true `MAIN`+`LAUNCHER` Activity, `<application>`, `<service>`, `<receiver>`, `<provider>` authorities, `<uses-permission>`, and `<uses-library>`. |
| **SharedPreferences & Storage Isolation (`VirtualContextWrapper`)** | `getSharedPreferences()` delegated to `super.getSharedPreferences()`, leaking data to host storage and across instances/devices. | Added file-backed `VirtualSharedPreferences` under `<virtualDataDir>/shared_prefs/` with canonical path checks, isolated `SQLiteOpenHelper` DB paths, and quota checks. |
| **Permission Mediation (`DroidSpaceRepository` & `PermissionSandboxManager`)** | Auto-granted non-camera/non-location permissions on install. | Normal install-time vs dangerous runtime vs privileged permission classification; dangerous permissions default to DENIED and require both sandbox approval and host OS grants. |
| **Device Identity (`DeviceIdentityVirtualizer`)** | Wrote JVM `System.setProperty()` and displayed static matrix assumptions as active. | Replaced with `VirtualPropertyScope`, `Configuration`/`DisplayMetrics` scaling, and explicit host-attestation boundary reporting (`Build.VERSION.SDK_INT` and Keystore attestation remain genuine host credentials). |
| **Component Virtualization (`VirtualComponentManagers`)** | No virtual `Service`, `BroadcastReceiver`, or `ContentProvider` dispatch. | Implemented `VirtualServiceManager` (`StubServiceP0`), `VirtualBroadcastRouter`, and `VirtualContentProviderHost` + `DroidSpaceProviderProxy`. |
| **Hardware IPC (`VirtualHardwareBridgeService`)** | Hardware checks ran only in host UI without Binder IPC policy checks for `:sandbox`. | Added `VirtualHardwareBridgeService` + `VirtualHardwareClient` mediating Camera2, Sensors, Location, and Audio by device policy and `PermissionSandboxManager`. |
| **Truthful Diagnostics (`DroidSpaceViewModel`)** | Hardcoded Camera2 & virtualization matrix stages to `WORKING`. | Added Room `VerificationCheckEntity` persistence; stages remain `NOT_TESTED` until verified at runtime or `UNSUPPORTED` when missing OS dependencies/permissions. |
| **GitHub Actions CI (`.github/workflows/android-ci.yml`)** | Included `assembleRelease \|\| assembleDebug` silent release fallback. | Runs `clean`, `:guest_sample:assembleDebug`, copies `sample_guest.apk` to assets, `:app:testDebugUnitTest`, `:app:assembleDebugAndroidTest`, `:app:assembleDebug`, and signed/unsigned `:app:assembleRelease`. |

---

## 2. Open-Source Virtualization Research & Android 16 Architecture

| Project / API | License | No-Root? | Android 14–16 Status | Role in Droid Space |
|---|---|---|---|---|
| **VirtualApp** (`ISEKHON/VirtualApp`) | Mixed | User-space | Legacy ART hooks crash on Android 14–16 | Audited; informed process/storage isolation layout only |
| **VirtualXposed** (`android-hacker/VirtualXposed`) | GPL | User-space | Broken on Android 14–16 ARM64 (YAHFA/SandHook) | Audited; rejected legacy native ART hooking |
| **BlackBox / NewBlackbox** | Apache 2.0 | Yes | Adapted manifest stubs + `DexClassLoader` patterns | Informed manifest stub slot pool (`StubActivityP0/P1/SingleTop/SingleTask`) and `ActivityThread` instrumentation replacement |
| **Android Virtualization Framework (AVF / crosvm)** | Apache 2.0 | **Privileged system apps only** (`MANAGE_VIRTUAL_MACHINE`) | Unavailable to ordinary unprivileged Play/sideloaded apps | Probed honestly via `AvfBackendProbe`; cannot run as primary unprivileged backend on Moto G96 / consumer devices |

---

## 3. Standalone Guest Verification App (`:guest_sample`)

Module `:guest_sample` (`com.droidspace.guestsample`) is compiled as a real Android APK and bundled as `app/src/main/assets/sample_guest.apk` for one-tap import and execution inside `:sandbox`. It exercises:
- `GuestSampleApplication` (`onCreate` counter)
- `GuestMainActivity` (`MAIN`/`LAUNCHER`) & `GuestSettingsActivity` (multi-activity transition)
- `SharedPreferences` isolation, `SQLiteOpenHelper` database I/O, and internal file I/O
- `GuestSampleService`, `GuestSampleReceiver` (manifest & dynamic broadcasts), `GuestSampleProvider` (via `DroidSpaceProviderProxy`)
- `CAMERA` runtime permission gate and `Build.SUPPORTED_ABIS` / native `.so` mapping inspection

---

## 4. Samsung Camera (`com.sec.android.app.camera`) Compatibility Matrix

Evaluated for non-Samsung Android 16 ARM64 hosts (e.g., Motorola moto g96 5G):
1. **APK Import & Binary AXML Scan**: Works via SAF `OpenDocument` + `BinaryXmlManifestParser` + DEX scanner.
2. **Samsung Camera Launch & UI Rendering**: **Unsupported** on non-Samsung hosts due to missing `/system/framework/semcamera.jar` (`SemCamera`), One UI `sep_basic` resources, and Samsung proprietary NPU/Gallery IPC services.
3. **Host Camera2 Bridge**: Enumerates front/rear/ultra-wide lenses via `CameraManager`; live preview, JPEG capture, and MP4 recording verify dynamically into `VerificationCheckEntity` before reporting `WORKING`.

---

## 5. Runtime Launch Verification (Important)

- **Static checks are not a launch guarantee**: the APK badge means only that archive, DEX/ABI, and known OEM dependency checks passed. It does not certify that a guest Activity can run.
- **Activity hook is non-SDK**: guest Activity execution uses the private `ActivityThread.mInstrumentation` field. Android releases and OEM builds can block or change this hook. Droid Space now verifies installation before launching a guest and shows a diagnostic instead of proceeding through an incomplete manually attached Activity fallback.
- **Runtime proof is separate**: an APK is only considered runtime-working after its guest Activity lifecycle is observed. App-specific framework, resource, service, provider, and native-library dependencies can still cause a statically valid APK to fail.

## 6. Honest No-Root Security & Isolation Boundaries
- **Compatibility Container, Not UID Isolation**: Because ordinary non-root apps share a single Linux UID across `:sandbox` and the main process, `:sandbox` isolates Java ClassLoaders, `VirtualContextWrapper` filesystem/SQLite/SharedPreferences paths, permissions, and crash containment, rather than kernel SELinux/Linux-UID VM boundaries.
- **Read-Only Code Loading**: Extracted APKs, split APKs, and ARM64 `.so` files are marked `setReadOnly()` before loading to satisfy Android 14–16 DCL requirements.
- **No Credential Forging**: `Build.VERSION.SDK_INT`, IMEI, verified boot state, and hardware-backed Keystore attestation remain genuine host values and are never forged.
