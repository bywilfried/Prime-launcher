<div align="center">

# Prime Launcher

<img src="docs/prime/prime-logo.svg" alt="Prime Launcher logo" width="144" height="144" />

### Your Device. Your home screen. Your style.

**An open-source Android launcher built for personalisation, control, and a home screen that feels like yours.**

</div>

<div align="center">

[![Latest release](https://img.shields.io/github/v/release/bywilfried/Prime-launcher?label=Latest%20release)](https://github.com/bywilfried/Prime-launcher/releases/latest)
[![Download APK](https://img.shields.io/badge/Download-APK-blue)](https://github.com/bywilfried/Prime-launcher/releases/latest)
![Android 8.0+ (API 26)](https://img.shields.io/badge/Android-8.0%2B-3ddc84)
[![License](https://img.shields.io/badge/License-Apache--2.0-blue)](LICENSE.txt)

[![Add to Obtainium](https://img.shields.io/badge/Obtainium-Add%20app-3949ab)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/bywilfried/Prime-launcher)
[![Add F-Droid / Neo Store repository](https://img.shields.io/badge/F--Droid%20%2F%20Neo%20Store-Add%20repository-287b45)](https://fdroid.link/#https://bywilfried-fdroid.netlify.app/fdroid/repo?fingerprint=45856715E3E255BF1C2347FD9AE9C6E660208785635F514634787F944B843C1F)

[Explore the source](https://github.com/bywilfried/Prime-launcher/tree/main) · [Releases](https://github.com/bywilfried/Prime-launcher/releases) · [Report an issue](https://github.com/bywilfried/Prime-launcher/issues) · [☕ Support development](https://buymeacoffee.com/bywilfried)

[Verify APK](#apk-signature-verification) · [Privacy policy](docs/PRIVACY.md) · [Other apps](https://apps.bywilfried.fr)

</div>

## Meet Prime Launcher

Prime Launcher is a customisable Android home screen experience, built on **Launcher3 (AOSP)** and the development branch of **Lawnchair 16**.

Prime takes that foundation in its own direction: a distinctive visual identity, detailed appearance controls, category-based app organisation, and more freedom to fine-tune everyday interactions. From the colour of a category tab to the spacing around a widget, the aim is to make your launcher feel deliberately yours.

## Screenshots

<div align="center">

<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/01.png" alt="Prime Launcher screenshot 1" width="19%" />
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/02.png" alt="Prime Launcher screenshot 2" width="19%" />
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/03.png" alt="Prime Launcher screenshot 3" width="19%" />
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/04.png" alt="Prime Launcher screenshot 4" width="19%" />
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/05.png" alt="Prime Launcher screenshot 5" width="19%" />

</div>

## Features

### 🔎 Prime Search

Search across **apps, contacts, files, calendar events, tasks, and notifications** from a unified, customisable interface. Prime Search supports a floating search mode, typo-tolerant matching, and configurable search categories.

Choose and reorder **web search sources** and use suggestions or shortcuts to continue searches with your preferred providers. Prime Search and app drawer search have independent settings, and Prime Search can also be launched through a gesture. App drawer search offers category-based result cards and expandable results. Online search suggestions are opt-in.

### 🌐 WebApps and browser shortcuts

Keep supported browser-created web shortcuts in your app drawer, find them through search, and customise their names and icons. Manage saved WebApps and repair unavailable shortcuts where supported.

### 🎨 Make every colour yours

Choose the colours of your home screen, dock, app drawer, folders, and interface elements. Prime supports theme-level customisation as well as **individual app drawer category colours**.

Automatic text colour options help maintain readability, including an option to let text adapt to its background instead of using a fixed colour. Custom themes can also be **exported, imported, and backed up**.

Available contrast options include:
- **Automatic black/white** chooses whichever of black or white contrasts best with the background.
- **Adaptive contrast** derives a readable text colour from the background's hue, targeting a 7:1 contrast ratio where achievable.

### 🗂️ An app drawer that fits your routine

Organise apps into **categories** and move between them using customisable tabs. Give categories their own colours and distinguish active and inactive tab states. Customise the appearance of individual categories and folders independently from the overall theme.

### 🧩 Fine-tune widgets

Adjust widget margins globally or per widget, with separate controls for each side. Make room for dense layouts or give your favourite widgets extra breathing space.

### 📱 Personalise your layout

Refine the appearance of icons, labels, folders, the home screen, dock, and drawer. Prime offers granular sizing and colour options rather than a single fixed look.

### 📳 Tailor haptic feedback

Adjust Prime Launcher's **haptic feedback** with vibration presets and individual intensity settings for supported interactions.

### 🏠 Control home screen navigation

Optionally **always return to the main home screen page**, including when coming back from another app. Customise how gestures interact with the home screen and app drawer, including pinch and two-finger gestures. Manage home screen pages directly from edit-mode previews.

### 🛠️ Built with iteration in mind

Prime Launcher is actively developed. Debug builds and diagnostic log export help investigate issues as the project evolves.

## Visual identity

The official Prime Launcher logo is preserved as an editable vector at [`docs/prime/prime-logo.svg`](docs/prime/prime-logo.svg). It features the original roof-and-P motif, including its four square windows, on a dark blue One UI-style background.

## Versioning

Development builds may contain experimental changes. Screenshots and feature descriptions may reflect the current development branch.

The shared version is defined in [`version.properties`](version.properties). Release builds display `vX.Y.Z`; development builds display `vX.Y.Z-dev buildNNNN`, using the GitHub Actions run number (at least four digits). The public version only changes when deliberately updated in that file. For local development, set `-PprimeBuildNumber=NNNN` to override the build number. Increase the numeric `VERSION_CODE` when releasing a new public version.

## APK signature verification

**Official release package:** `com.bywilfried.prime`

**SHA-256 signing certificate fingerprint:**

```text
14:B0:D1:4C:A4:D8:85:DB:55:35:6D:E0:BD:D9:E1:72:91:58:CB:4C:48:B8:F3:7C:BA:2B:FA:D5:D0:E6:A8:0B
```

With the Android SDK Build Tools installed, check the signature of your downloaded APK (replace the example filename with its actual local filename):

```bash
apksigner verify --verbose --print-certs "app.apk"
```

Verify that the command succeeds and that the SHA-256 certificate digest matches the expected value above. The signing certificate fingerprint remains the same while the same signing key is used; the SHA-256 checksum of the APK file itself generally changes with each build. This fingerprint is for the official release package, not the F-Droid repository signing certificate. Debug builds may have different signing keys.

Reference: [Published F-Droid catalogue manifest](https://github.com/bywilfried/fdroid-repo/blob/netlify/fdroid/repo/catalog-manifest.json) (v1.2.0).

## Open-source foundations and credits

Prime Launcher is an independent fork built on the work of [Launcher3 (AOSP)](https://source.android.com/) and [Lawnchair](https://github.com/LawnchairLauncher/lawnchair). Thanks to the maintainers and contributors of those projects.

Third-party licences and acknowledgements remain available in the source tree and in **Settings → About → Third-party licences**.

Prime Launcher is not an official Lawnchair or Google product.
