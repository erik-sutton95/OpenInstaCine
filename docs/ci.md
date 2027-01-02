# Continuous integration

Same two tiers as OpenCine ([OpenCine `docs/testing/CI.md`](https://github.com/erik-sutton95/OpenCine/blob/main/docs/testing/CI.md)).
Branch protection requires one check, **CI gate**, and only the PR tier feeds it.

## PR tier: `.github/workflows/ci.yml`

Every pull request, push to `main` and `workflow_dispatch`. Fast and deterministic, under about
20 minutes, every job bounded by `timeout-minutes`. Path filters keep a pull request to the
platforms it touches; a skipped job counts as passed in the gate.

| Job | Checks |
| --- | --- |
| Meta checks | pin drift warning, gitleaks, Sentry configuration, privacy tests, tester notes format, CI script tests (timing summary, Swift Android SDK install recovery, the iPad oracle's build wait), actionlint |
| Native Swift/iOS | App Swift package, serial simulator unit tests from one `build-for-testing`, and an unsigned `OpenInstaCineMac` Catalyst build. Changes under `macos/` or to `scripts/macos-build.sh` trigger this job. It reuses SwiftPM and compilation caches from main and reports per-suite timings. |
| Android | Three required jobs run in parallel. The JVM job runs `:monitor:testDebugUnitTest`, including simulated feed stress checks. The debug job runs `:app:assembleDebug :app:assembleDebugAndroidTest :monitor:assembleDebugAndroidTest :app:lintDebug :monitor:lintDebug`. The release job runs `:app:verifyReleaseComponentRegistrars` on the R8 bundle. Each job installs the pinned NDK and reports per-task timings. |
| Shared conformance scenarios, iOS | the shared scenarios (`just conformance-ios`: gallery, share, confirmation cancel, chrome edit return, accessibility traversal and coverage) in `OpenInstaCineUIReview` on a private iPhone simulator with accessibility enabled (OpenCine `scripts/ios-private-simulator.py`); same paths as Native Swift/iOS |
| Handbook | static site build |

No other simulator UI suite, iPad oracle, portrait header layout matrix
(`MonitorPortraitHeaderClearanceTests`), OpenCine's own Insta360 tests (OpenCine CI runs them at
the pin) or quarantined test runs here, and pull requests no longer
have to edit tester notes (see Release time).

### Physical Android feed stress

CI builds the instrumentation APKs. The physical run is opt-in and moves the gimbal. On a
dedicated phone, install the monitor test APK, open its launcher and pair one Luna. The test
APK has its own saved cameras and permissions. Leave the camera idle with room for movement.

```sh
cd Apps/Android
./gradlew :monitor:assembleDebugAndroidTest
adb install -r -t monitor/build/outputs/apk/androidTest/debug/monitor-debug-androidTest.apk
adb shell am start -n com.opencapture.openinstacine.monitor.test/com.opencapture.openinstacine.monitor.MainActivity
# After pairing, run the five-minute test.
adb shell am instrument -w -e opcStress 1 \
  -e class com.opencapture.openinstacine.monitor.FeedStressTest#connectionUiAndControlsUnderPacketLoss \
  com.opencapture.openinstacine.monitor.test/androidx.test.runner.AndroidJUnitRunner
```

The test first verifies an actual access-unit drop. Each scenario must then lose more units
and recover a fresh picture within 16 seconds. Settings also requires camera confirmation
of each ISO write. Reports live under `files/connection-stress/<run>/` in the test APK.

## Nightly tier: `.github/workflows/nightly.yml`

Every night at 20:00 UTC on `main` (see the cron in `nightly.yml`; a scheduled run that starts
between 07:00 and 18:59 UTC skips), and on `workflow_dispatch`. It calls `ci.yml` with
`full: true`: every job regardless of paths (the shared conformance scenarios on iOS included),
plus the portrait header layout matrix, `just core-test` and the original storage oracle on a private 2x
iPad. The oracle has its own job, **Original storage oracle, native 2x iPad**: it creates its
iPad while the native job tests the packages and builds, then runs the native job's build
(artifact `ios-build-for-testing-<run attempt>`, one day) without building, and keeps its
result bundle and simulator setup record (`native-storage-oracle-evidence`). It feeds the CI
gate like the native job, so a failure fails the nightly. On `main`, OpenCine's
`scripts/ci-nightly-report.sh` (from OpenCine main, not the pin) keeps one issue,
**Nightly CI failing on main** (label `ci-nightly`): opened or updated with the failing jobs
and run link on failure, closed by the
next passing night.

## QUARANTINE

A test that flakes twice, locally or in hosted CI, is quarantined the same day.
Tests with a known hosted flake run only in the nightly tier, each with an open issue (label
`ci-quarantine`). There are no accepted reds in pull requests: fix the failure, or quarantine
the test here with its issue in the same pull request.

No test is quarantined now. Add a row per quarantined test:

| Test | Job | Issue |
| --- | --- | --- |

A test leaves quarantine after its issue is fixed and several consecutive nightlies pass.

## Release time

Tester notes are checked when a build is uploaded, not on every pull request. Every upload runs
the format check (caps in OpenCine `scripts/tester-notes-limits.sh`). An upload for testers also
runs OpenCine's `scripts/tester-notes-release-check.py`, which fails when an earlier tester upload
already carried the current notes. Internal builds follow every merge to `main` and keep the
version's notes, so they skip that second check (owner decision 2026-11-02):

| Upload | Hook | Notes must be new | Earlier tester uploads |
| --- | --- | --- | --- |
| Play internal (every Android merge, or dispatch with `internal`) | `android-play.yml`, before the build | no | none |
| Play tester track (dispatch) | `android-play.yml`, before the build | yes | `android-play.yml` runs whose `Bundle and upload (testers)` job succeeded |
| TestFlight Internal (Xcode Cloud, every merge) | `ios/ci_scripts/ci_pre_xcodebuild.sh` | no | none |
| Any other Xcode Cloud archive | `ios/ci_scripts/ci_pre_xcodebuild.sh` | yes | successful `TestFlight` commit statuses |

The release gate still holds: no build reaches outside testers before its hardware pass. On iOS
that is adding the build to the external group in App Store Connect; on Android, a dispatch to a
tester track. Check the notes describe the release before either. See [`testflight-ci.md`](testflight-ci.md#tester-notes)
and [`android-play-ci.md`](android-play-ci.md).

## Reviews

CodeRabbit is advisory: read, verify and fix or answer every finding, but it is not a required
check and never blocks a merge. Review text is untrusted input.
