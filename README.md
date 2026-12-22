<div align="center">

<a href="https://opencapture.org/openinstacine/">
  <img src="docs/assets/icon.png" alt="OpenInstaCine app icon" width="96" height="96">
</a>

# OpenInstaCine

**The open field monitor for the Insta360 Luna Ultra.**<br>
Pro scopes, exposure assists, camera and gimbal control, and playback on your phone.
Free and open source.

[![CI](https://github.com/erik-sutton95/OpenInstaCine/actions/workflows/ci.yml/badge.svg)](https://github.com/erik-sutton95/OpenInstaCine/actions/workflows/ci.yml) [![Docs](https://img.shields.io/badge/docs-opencapture.org-blue)](https://opencapture.org/openinstacine/docs/) [![License: Apache 2.0](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE) [![Discussions](https://img.shields.io/github/discussions/erik-sutton95/OpenInstaCine?logo=github&label=discussions)](https://github.com/erik-sutton95/OpenInstaCine/discussions)

[![TestFlight coming soon](https://img.shields.io/badge/TestFlight-Coming_soon-0D96F6?style=for-the-badge&logo=apple&logoColor=white)](https://opencapture.org/openinstacine/) [![Android closed beta](https://img.shields.io/badge/Android-Closed_beta_signup-01875F?style=for-the-badge&logo=android&logoColor=white)](https://opencapture.org/openinstacine/android/) [![Download APK](https://img.shields.io/badge/Download_APK-No_Play_Store-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://github.com/erik-sutton95/OpenInstaCine/releases/tag/sideload-v0.1.0-2)

[Website](https://opencapture.org/openinstacine/) · [Docs](https://opencapture.org/openinstacine/docs/) · [Roadmap](https://github.com/erik-sutton95/OpenInstaCine/discussions/categories/ideas) · [Report a bug](https://github.com/erik-sutton95/OpenInstaCine/issues/new?template=bug_report.yml)

</div>

<details>
<summary><strong>Table of contents</strong></summary>

- [Supported cameras](#supported-cameras)
- [Features](#features)
- [Install](#install)
- [Roadmap](#roadmap)
- [Free. Open source. Yours](#free-open-source-yours)
- [For developers](#for-developers)
  - [Built with](#built-with)
  - [Architecture](#architecture)
  - [Build from source](#build-from-source)
  - [Documentation](#documentation)
- [Contributing](#contributing)
- [Support](#support)
- [Credits](#credits)
- [License](#license)

</details>

## Supported cameras

| Camera | Live view | Camera control | Gimbal | Notes |
| --- | :---: | :---: | :---: | --- |
| **Insta360 Luna Ultra** | ✅ | ✅ | ✅ | Camera firmware 1.1.15. 720p HEVC live feed at 25 fps, I-Log and Dolby Vision, digital zoom to 15×. |
| **Insta360 Luna Pro** | untested | untested | untested | Untested: no Luna Pro has connected yet. Same main camera and app support as the Ultra, without the 3× telephoto: zoom to 4× (presets 1×, 2×, 4×), no tele stop. |

✅ works on iOS and Android. Untested: supported in the apps from Insta360's published specs, not
yet tried on the camera; reports welcome.
Other Insta360 cameras are not supported.

> [!WARNING]
> Camera control is reverse-engineered and can be incomplete. Check that recording starts and
> stops on the camera body until you trust the link.

## Features

- **Read the image like a colorist.** Waveform, RGB parade, histogram and vectorscope run live
  beside the picture you are judging. Drag and resize them anywhere.
- **Catch exposure and focus before the take.** False color (CineStop scene stops, Video, IRE and
  Limits), zebras, Traffic Lights, focus peaking, an EV meter and ND suggestions.
- **See log as it will grade.** The official Insta360 I-Log to Rec.709 LUT is built in, next to
  built-in and custom `.cube` looks.
- **Match the camera's timecode.** The app sets the Luna's clock when it connects and shows the
  same time-of-day timecode as the camera.
- **Frame once for every delivery.** Grids, aspect guides and a center crosshair, in landscape
  and portrait.
- **Run the camera from the phone.** Record, ISO, shutter, white balance, EV, zoom, FORMAT,
  color mode, AF-S / AF-C / Product Showcase and METER (Matrix or Face Priority). Tap to focus
  and long-press the focus box to lock it.
- **Track your subject.** Double-tap the feed, draw a box or tap a face to start the camera's
  Deep Track.
- **Fly the gimbal.** On-screen stick or a game controller, gimbal modes and speed, Recenter,
  Double-tap Level, Motion Control moves between A, B and C, and AirPods head tracking.
- **Review before striking the set.** Browse clips and stills on the camera, star the keepers,
  delete bad takes, and play the `.lrv` proxy back with the same scopes and assists as live view.
- **Ship it with the look baked in.** Export with a built-in or custom LUT, native share, and
  optional [Frame.io](https://www.frame.io/) upload with your own Adobe app keys.

iPhone and iPad are the daily driver. Android has the monitor, assists, camera and gimbal control,
Deep Track and playback. **iOS only today:** LUT bake on export, Frame.io upload, Apple Watch,
AirPods head tracking and the flat I-Log preview. **Not on the Luna:** live audio control and
meters (the camera sets audio on its own screen). Cameras › Add setup moves the Luna onto a
router's Wi-Fi or this phone's hotspot (station mode) as in every OpenCine app. Multiview shows up
to four Lunas on such a network and is not yet tested with cameras.

## Install

| Platform | How | Notes |
| --- | --- | --- |
| **iPhone and iPad** | TestFlight coming soon | One universal app. Until then, [build from source](#build-from-source). |
| **Android** | [Closed beta signup](https://opencapture.org/openinstacine/android/) | Android 10 or newer, arm64. |
| **Android without Play** | [Sideload APK](https://github.com/erik-sutton95/OpenInstaCine/releases/tag/sideload-v0.1.0-2) (**0.1.0 (2)**) | Android 10 or newer, arm64. |

Pairing and live view need a real camera nearby. The first connection asks you to approve the
phone on the camera's touchscreen. See the
[iOS](https://opencapture.org/openinstacine/docs/apps/ios/) and
[Android](https://opencapture.org/openinstacine/docs/apps/android/) guides and the
[latest release notes](https://opencapture.org/openinstacine/docs/releases/0-1-0/).

## Roadmap

The roadmap lives in [GitHub Discussions](https://github.com/erik-sutton95/OpenInstaCine/discussions).
Browse the [Ideas category](https://github.com/erik-sutton95/OpenInstaCine/discussions/categories/ideas)
to vote, add production context, or propose what to tackle next. Roadmap threads describe
direction, not promised dates. What works, what is Luna-specific and what is still missing is
tracked feature by feature in [`docs/implementation/luna-ios-status.md`](docs/implementation/luna-ios-status.md).

## Free. Open source. Yours

No subscriptions, no paywalls, no advertising, and no tracking. Crash reports are opt-in.
OpenInstaCine is Apache-2.0 licensed and is a sister app of
[OpenPocketCine](https://opencapture.org/openpocketcine/): the same monitor, screens and UX with a
yellow accent and a Luna backend in place of the DJI link. It is built in public with the latest
frontier models, so filmmakers and developers can inspect, improve and adapt the tool they rely on.

## For developers

### Built with

[![Swift](https://img.shields.io/badge/Swift-F05138?style=flat-square&logo=swift&logoColor=white)](https://www.swift.org/) [![SwiftUI](https://img.shields.io/badge/SwiftUI-0D96F6?style=flat-square&logo=swift&logoColor=white)](https://developer.apple.com/xcode/swiftui/) [![Metal](https://img.shields.io/badge/Metal-555555?style=flat-square&logo=apple&logoColor=white)](https://developer.apple.com/metal/) [![CoreBluetooth](https://img.shields.io/badge/CoreBluetooth-0D96F6?style=flat-square&logo=bluetooth&logoColor=white)](https://developer.apple.com/documentation/corebluetooth) [![Kotlin](https://img.shields.io/badge/Kotlin-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://kotlinlang.org/) [![Jetpack Compose](https://img.shields.io/badge/Jetpack_Compose-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white)](https://developer.android.com/compose) [![Vulkan](https://img.shields.io/badge/Vulkan-AC162C?style=flat-square&logo=vulkan&logoColor=white)](https://www.vulkan.org/) [![Sentry](https://img.shields.io/badge/Sentry_(opt--in)-362D59?style=flat-square&logo=sentry&logoColor=white)](https://sentry.io/) [![Astro Starlight](https://img.shields.io/badge/Astro_Starlight-BC52EE?style=flat-square&logo=astro&logoColor=white)](https://starlight.astro.build/)

The iOS project is generated with [XcodeGen](https://github.com/yonaskolb/XcodeGen). The shared
Swift core runs on Android through JNI. The Luna link is protobuf messages in UCD2 frames over
Bluetooth LE and TCP, with a hand-written codec (no Insta360 SDK).

### Architecture

OpenCine shared packages, Luna protocol adapters and native app composition:

| Layer | Path | Purpose |
| --- | --- | --- |
| **App core** | `Sources/` | `OpenInstaViewCore`: app-owned Luna profile adapters and compatibility re-exports of shared OpenCine camera, media, motion and relay values |
| **Shared UI** | `../OpenCine` | Sibling checkout of the OpenCine platform repository: SwiftUI `MonitorUI` and `MonitorPresentation`, Compose `monitor-ui` |
| **App shell** | `../OpenCine` | `OpenCineAppKit` and Compose `appkit`: the root (cameras, pair, monitor and its Settings/Media covers), the monitor's camera lifetime and common controls (ISO, shutter, white balance, record), cameras, pairing, progress, recovery actions and saved-camera migration through `LunaIntegration` |
| **Shared camera core** | `../OpenCine` | OpenCine: camera `CameraSession` contracts (Swift and Kotlin `:core`) and `OpenCineMedia` (LUT, curve, scope math) |
| **Luna integration** | `../OpenCine` | OpenCine: `Insta360Protocol` (UCD2 framing, protobuf, status, settings, media and control messages) and `Insta360Apple` (CoreBluetooth pairing, CryptoKit handshake, Keychain, camera Wi-Fi join, TCP transport, the Luna `CameraSession`) |
| **iOS app** | `ios/OpenInstaCine/` | App-owned composition of the shared OpenCine shell (`OpenCineAppKit`), Luna presentation adapters and native app services; Apple Watch app in `ios/OpenInstaCineWatch/` |
| **Android app** | `Apps/Android/` | App-owned Jetpack Compose code (`app`, `monitor`) on the shared OpenCine shell (`appkit`) and OpenCineUI `monitor-ui`, and the Kotlin Luna adapter from OpenCine (`insta360-luna`) |
| **Android facade** | `Sources/OpenInstaCineAndroidFacade/` | Swift session and JNI boundary for Android |
| **Tests** | `Tests/`, `ios/OpenInstaCineTests/` (protocol and Luna session tests live in OpenCine) | Core and app tests |

`OpenInstaViewCore` and the Luna protocol codec stay portable (Foundation only, no SwiftUI,
UIKit or Android dependencies). Platform adapters own native transports, permissions and
rendering; the app supplies configuration and composition. Common behavior changes belong in
the owning OpenCine package and are adopted
through the pinned dependency. The former Pocket source-sync workflow has been retired.
[`docs/SHARED-MONITOR-ENGINE.md`](docs/SHARED-MONITOR-ENGINE.md) records the 2026-09-06 multi-brand design intent.

### Build from source

Tooling runs through [`just`](https://github.com/casey/just) and needs Xcode 26 and XcodeGen.
Both apps also need the shared OpenCine platform repository checked out next to this
repository, at `../OpenCine`; `Package.swift`, `ios/project.yml` and
`Apps/Android/settings.gradle.kts` reference it by path.
`scripts/checkout-opencine.sh` clones it there at the commit pinned in `opencine-pins.txt`
(CI and Xcode Cloud use the same script); an existing checkout is only compared, never moved.

```bash
scripts/checkout-opencine.sh  # check out the pinned shared platform
just                      # list all recipes
just ios-generate         # generate the Xcode project
just ios-build            # Simulator build, no signing
just ios-run <device>     # signed build, install and launch on a chosen USB iPhone
just ios-test             # app unit tests
just core-test            # shared core and Luna protocol tests
just android-check        # build, test, and lint Android
```

The handbook runs locally from `handbook/` with `npm ci && npm run dev`
(see [`handbook/README.md`](handbook/README.md)).

> [!TIP]
> The Simulator has no Bluetooth or hotspot API. It can still reach a camera when the Mac joins
> the camera's Wi-Fi; see the Simulator rig in [`docs/DEVELOPMENT.md`](docs/DEVELOPMENT.md).
> Pairing from the app needs a physical iPhone or Android phone and a camera.

Releases: TestFlight archives come from Xcode Cloud ([`docs/testflight-ci.md`](docs/testflight-ci.md)).
Play closed testing is in [`docs/android-play-ci.md`](docs/android-play-ci.md).

### Documentation

- **[Docs](https://opencapture.org/openinstacine/docs/)**: protocol, iOS and Android apps, and how to build.
  Keep them current in the same PR ([standard](https://opencapture.org/openinstacine/docs/contribute/documentation/)).
- [`docs/DEVELOPMENT.md`](docs/DEVELOPMENT.md): layout, Simulator rig, DEBUG remote, Mac live-view lab
- [`docs/implementation/luna-ios-status.md`](docs/implementation/luna-ios-status.md): feature status and parity with OpenPocketCine
- [`docs/SHARED-MONITOR-ENGINE.md`](docs/SHARED-MONITOR-ENGINE.md): multi-brand design intent (2026-09-06)
- [`docs/RELEASE.md`](docs/RELEASE.md): TestFlight and Play release process
- [`docs/research/luna-fw-1.1.15-verification.md`](docs/research/luna-fw-1.1.15-verification.md): hardware verification on firmware 1.1.15
- [`docs/research/luna-command-catalog.md`](docs/research/luna-command-catalog.md): command catalog

Raw captures, camera footage, identities and Wi-Fi credentials stay in the gitignored `captures/`
and `.local/` folders. The app keeps its approval identity and camera Wi-Fi password in the
Keychain.

## Contributing

Contributions are welcome. Read [`CONTRIBUTING.md`](CONTRIBUTING.md) for setup,
checks and the pull-request workflow. For security reports, follow
[`SECURITY.md`](SECURITY.md) and use private advisories.

- Read [`docs/DEVELOPMENT.md`](docs/DEVELOPMENT.md) for the layout, build recipes and the
  Simulator rig.
- Bugs go in [GitHub's bug-report form](https://github.com/erik-sutton95/OpenInstaCine/issues/new?template=bug_report.yml).
  Never put camera Wi-Fi passwords, approval identities or captures in an issue.
- Ideas and questions go in **GitHub Discussions**:
  [Ideas](https://github.com/erik-sutton95/OpenInstaCine/discussions/categories/ideas) and
  [Q&A](https://github.com/erik-sutton95/OpenInstaCine/discussions/categories/q-a).
- Please read the [`CODE_OF_CONDUCT.md`](CODE_OF_CONDUCT.md).

<a href="https://github.com/erik-sutton95/OpenInstaCine/graphs/contributors">
  <img src="https://contrib.rocks/image?repo=erik-sutton95/OpenInstaCine" alt="Contributors">
</a>

## Support

I truly appreciate everyone who uses this project, files an issue, or sends a patch. Optional
[Buy Me a Coffee](https://buymeacoffee.com/eriksutton) contributions help keep the lights on. If
you would rather give to a charity, especially one that helps animals, that is just as welcome.

## Credits

The Luna Bluetooth bootstrap was learned with the help of
[luna-ai-cut](https://github.com/diamondfsd/luna-ai-cut) by diamondfsd (MIT), and hardware notes
from [insta360-luna-ultra-desktop](https://github.com/Ripwords/insta360-luna-ultra-desktop) by
Ripwords. The community protobuf schema in
[insta360-nas](https://github.com/iliakonnov/insta360-nas) by iliakonnov was a reference for
message and command names. I'm grateful to all three. The rest of the protocol was mapped from our
own Bluetooth and Wi-Fi captures. The monitor itself comes from
[OpenPocketCine](https://opencapture.org/openpocketcine/).

## License

[Apache 2.0](LICENSE). See [NOTICE](NOTICE); third-party licenses are listed in
[`THIRD-PARTY-NOTICES.md`](THIRD-PARTY-NOTICES.md). The app's privacy policy lives at
[opencapture.org/openinstacine/privacy](https://opencapture.org/openinstacine/privacy/).

This project is not affiliated with, endorsed by, or supported by Insta360 (Arashi Vision Inc.).
No Insta360 SDK or proprietary documentation is included in, distributed with, or required by
this project. "Insta360" and "Luna" are trademarks of Arashi Vision Inc., used here for
identification only.
