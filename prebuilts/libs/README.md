# Lawnchair prebuilt libraries

Launcher3 has some dependencies on internal AOSP modules. 
To build Lawnchair, you have to build AOSP and obtain these JARs.

## Usage

Lawnchair relies on these JARs:

| File                       | Command                 | Android Tag                 | Target Configuration                               |
|----------------------------|-------------------------|-----------------------------|----------------------------------------------------|
| framework-16.jar           | `m framework`           | android-16.0.0_r3           | `aosp_cf_x86_64_only_phone-aosp_current-userdebug` |
| SystemUI-statsd-16.jar     | `m SystemUI-statsd`     | android-16.0.0_r3           | `aosp_cf_x86_64_only_phone-aosp_current-userdebug` |
| WindowManager-Shell-16.jar | `m WindowManager-Shell` | android-16.0.0_r3           | `aosp_cf_x86_64_only_phone-aosp_current-userdebug` |
| SystemUI-core-16.jar       | `m SystemUI-core`       | android-16.0.0_r3           | `aosp_cf_x86_64_only_phone-aosp_current-userdebug` |
| framework-15.jar           | `m framework`           | android-15.0.0_r3           |                                                    |
| framework-14.jar           | `m framework`           | android14-release           |                                                    |
| framework-13.jar           | `m framework`           |                             |                                                    |
| framework-12.jar           | `m framework`           | android12-platform-release  |                                                    |
| framework-11.jar           | `m framework`           | android-11.0.0_r18          |                                                    |
| framework-10.jar           | `m framework`           |                             |                                                    |

Location of the generated JARs:

| Module              | Path                                                                                                                             |
|---------------------|----------------------------------------------------------------------------------------------------------------------------------|
| Framework           | ./soong/.intermediates/frameworks/base/framework/android_common/turbine-combined/framework.jar                                   |
| SystemUI-StatsD     | ./soong/.intermediates/frameworks/base/packages/SystemUI/shared/SystemUI-statsd/android_common/javac/SystemUI-statsd.jar         |
| WindowManager-Shell | ./soong/.intermediates/frameworks/base/libs/WindowManager/Shell/WindowManager-Shell/android_common/javac/WindowManager-Shell.jar |
| SystemUI-Core       | ./soong/.intermediates/frameworks/base/packages/SystemUI/SystemUI-core/android_common/javac/SystemUI-core.jar                    |

The 15 unused legacy JARs were removed in commit 24d40c0. Dev, Stable and F-Droid compilation succeeded in Actions run 45578003085.

## F-Droid review

The seven framework JARs (Android 10–16) and SystemUI-core-16 are compile-only inputs. SystemUI-statsd-16 and WindowManager-Shell-16 are also implementation dependencies. All ten Git blob identities match Lawnchair 16-dev at the time of the audit. See docs/FDROID-binary-audit.md.

The table above is inherited build documentation, not independent reproduction evidence. Android 10 and 13 source revisions and older target configurations remain unverified. Branch names for Android 12 and 14 must be resolved to immutable source revisions before claiming reproducibility. AOSP source: https://android.googlesource.com/platform/manifest . No scanner exceptions are applied; seek F-Droid reviewer guidance for these exact inputs.

## Experimental Maven framework migration

On feature/fdroid-support the five Android 10–12 and 14–15 framework JARs are replaced by pinned org.robolectric:android-all artifacts from Maven Central (versions in root build.gradle). They remain compile-only, non-transitive inputs and retain first position in Java/Kotlin compilation classpaths. These are candidate replacements, not byte-identical AOSP turbine stubs. Compilation and runtime compatibility must be validated; no F-Droid acceptance is claimed. Android 16 is temporarily restored from the original Git blob after run 46029438085 exposed missing internal APIs in the Maven candidate. Android 13 is likewise restored from its original Git blob after run 46032987667 exposed an incompatible getTaskSnapshot signature in the Robolectric Android 13 candidate. Both remain scanner blockers. The four Android 16 JARs remain pending separate resolution. The historical table above documents the original inputs.

## Provenance of the remaining local JARs

### Android 16

The [AOSP manifest for `android-16.0.0_r3`](https://android.googlesource.com/platform/manifest/+/551f738e53bda3d969e6a0d2022d29ab4c9d47de/default.xml) is pinned at commit `551f738e53bda3d969e6a0d2022d29ab4c9d47de`. Its `frameworks/base` project resolves to [commit `33b96ce8a122757002e5040ac59824bd7a262e00`](https://android.googlesource.com/platform/frameworks/base/+/33b96ce8a122757002e5040ac59824bd7a262e00/). The four files on this branch have the same Git blob IDs as the binaries in [Lawnchair commit `0a4c749`](https://github.com/LawnchairLauncher/lawnchair/commit/0a4c749ac4023cc85acfdb96ff963b590b4219e6), which records the AOSP tag, modules and build target.

| JAR | Soong definition | Git blob ID | SHA-256 of the current file |
| --- | --- | --- | --- |
| `framework-16.jar` | [framework](https://android.googlesource.com/platform/frameworks/base/+/33b96ce8a122757002e5040ac59824bd7a262e00/Android.bp#561) | `4b73c3a034a5d6f1c5a85adae211792582129c4f` | `0c814c296c3200e1da399b5b7c05486cbc9be8ec267ddf406b163c3bb16670de` |
| `SystemUI-core-16.jar` | [SystemUI-core](https://android.googlesource.com/platform/frameworks/base/+/33b96ce8a122757002e5040ac59824bd7a262e00/packages/SystemUI/Android.bp#452) | `141c1b24923990e961b9868bbbed7aac44945d49` | `ed2f60ded03ff3a2330f126ed9716a650d59653b4703d3563762e47622b0e7dd` |
| `SystemUI-statsd-16.jar` | [SystemUI-statsd](https://android.googlesource.com/platform/frameworks/base/+/33b96ce8a122757002e5040ac59824bd7a262e00/packages/SystemUI/shared/Android.bp#33) | `9cd41821a7646959c2b7319ccadbcc9d820f3001` | `073926bf35dffc3acf72b2215458bc0e91c1230bba802c16fc0f991fdcf46e98` |
| `WindowManager-Shell-16.jar` | [WindowManager-Shell](https://android.googlesource.com/platform/frameworks/base/+/33b96ce8a122757002e5040ac59824bd7a262e00/libs/WindowManager/Shell/Android.bp#128) | `6e90a87b280e8b2532ecae3e6c08101b70eaabb7` | `e5f26c556ca0670f32339237a6dd30268054cad0fa823d233e36bdb1e29c1753` |

The [experimental rebuild script](../../scripts/rebuild-aosp-jars.sh) takes an existing AOSP checkout, records its resolved manifest and runs these commands. The output paths are listed above.

```sh
source build/envsetup.sh
lunch aosp_cf_x86_64_only_phone-aosp_current-userdebug
m framework SystemUI-core SystemUI-statsd WindowManager-Shell
```

The hashes identify the existing prebuilts. An independent rebuild, comparison against the generated JARs, validation of the full build toolchain and acceptance of the packaging approach are still pending. See the [F-Droid review thread](https://gitlab.com/fdroid/rfp/-/work_items/4868#note_4341995192).

### Android 13

The current binary first appeared as `android.jar` in [Lawnchair commit `b199bfe`](https://github.com/LawnchairLauncher/lawnchair/commit/b199bfe8ba423786d43209b0732b61d4b1c6c1b6). [Commit `61d9ab5`](https://github.com/LawnchairLauncher/lawnchair/commit/61d9ab51ca97bf53d3e4cd04e1de39511053ffe2) reused the same blob as `framework-13.jar`. Its Git blob ID is `0e9085a68705bb508ca62507ced7ac66769c9c35` and its SHA-256 is `0fbec7abf23ffacbfbde192f9fe2d83e05d0b1420864e43a8355f34d60e579ac`. The embedded manifest declares Android 13 (`versionCode 33`). The original AOSP revision and build configuration remain unverified.
