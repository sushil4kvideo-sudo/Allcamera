# Droid Space — Architecture, Open-Source Research & Compatibility Report

## 1. Open-Source Virtualization Research Summary

| Project | License | No-Root? | Android 14–16 Status | Architectural Takeaways Reused / Adapted |
|---|---|---|---|---|
| **VirtualApp** (`ISEKHON/VirtualApp`) | Mixed / Legacy commercialized forks | Yes (user-space) | **Broken** on Android 14–16 without heavy forks (ART hidden API & DCL restrictions) | Clean separation between host container, virtual `PackageManager`, per-app `data/` isolation, and stub activity routing |
| **VirtualXposed** (`android-hacker/VirtualXposed`) | GPL / Legacy | Yes | **Abandoned / Broken** on Android 14–16 (SandHook/YAHFA crash on modern ART & 64-bit-only hosts) | Confirmed hooking frameworks must not rely on legacy YAHFA/SandHook on Android 16 ARM64 |
| **BlackBox / NewBlackbox** | Apache 2.0 | Yes | Actively patched for Android 14/15 (`host_signing_fallback`, updated AMS/PMS proxies) | Multi-slot virtual package isolation, pre-declared `StubActivity` manifest slots, `DexClassLoader` + `VirtualContextWrapper` |
| **Twoyi** | MPL-2.0 | Yes | Containerized user-space Android rootfs | Inspired clear separation between host hardware bridges and virtual profile identity |
| **Android Virtualization Framework (AVF / crosvm)** | Apache 2.0 (AOSP) | Privileged system apps only (`MANAGE_VIRTUAL_MACHINE`) | Android 14–16 system API | Probed via `AvfBackendProbe`; cannot be assumed available for unprivileged Play/sideloaded apps, so user-space sandbox remains primary |

## 2. Samsung Camera (`com.sec.android.app.camera`) Compatibility Findings

Tested and analyzed for non-Samsung ARM64 hosts (e.g., Motorola moto g96 5G on Android 16):
1. **APK Import & Package Parsing**: **Working** via SAF (`OpenDocument`) + `PackageManager.getPackageArchiveInfo` + `ZipFile` DEX/AXML scanner.
2. **Application Launch & UI Rendering**: **Unsupported on non-Samsung hosts** — `com.sec.android.app.camera` fails with `NoClassDefFoundError` / `ClassNotFoundException` due to missing `/system/framework/semcamera.jar` (`com.samsung.android.camera.core.SemCamera`), One UI `sep_basic` resources, and Samsung-exclusive bound gallery/NPU services.
3. **Host Camera2 Bridge**: **Working** for standard Front, Rear, and Ultra-Wide lenses via `android.hardware.camera2.*` (live preview, JPEG still capture, MP4 video recording into isolated `media/` folders).
4. **Proprietary Samsung Camera Extensions (Single Take / Scene Optimizer)**: **Unsupported** on non-Samsung hardware.

## 3. Security & Attestation Boundaries
- Imported APKs are marked **read-only** (`setReadOnly()`) before `DexClassLoader` execution to comply with Android 14–16 dynamic code loading rules.
- Guest execution runs in an isolated `:sandbox` process with uncaught exception containment (`VirtualContainerActivity`).
- Hardware-backed Keystore attestation, IMEI, and verified boot state remain genuine host credentials and are never forged.
