# NothingIsland

**A live island around your phone's camera, in Nothing style.** A black pill sits on the punch-hole
camera and morphs to show what's happening: music, volume, charging and notifications.

[![Android CI](https://github.com/Real3rr0r303YT/NothingIsland/actions/workflows/android.yml/badge.svg)](https://github.com/Real3rr0r303YT/NothingIsland/actions/workflows/android.yml)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

## What it shows

| State | What you see | Interaction |
|---|---|---|
| Idle | Small black pill around the camera | — |
| Music | Pulsing red dot + equalizer while something plays | Tap to expand: title, artist, progress, ⏮ ⏯ ⏭ |
| Notification | App, title and text for 4.5 s | Tap opens it, long-press hides it |
| Volume | 16-dot level bar when media volume changes | — |
| Charging | Battery % with dot bar when you plug in | — |

Width, height and top offset are adjustable, so the pill fits any camera cutout. Every part can be switched off.

## Install

1. Download `NothingIsland-vX.Y.Z.apk` from [Releases](https://github.com/Real3rr0r303YT/NothingIsland/releases/latest)
   (or get it with [NothingStore](https://github.com/Real3rr0r303YT/NothingStore)).
2. Open the app and grant **Draw over other apps** and **Notification access**.
3. Adjust the sliders until the pill sits on your camera.

Android 8.0+ · tiny APK, no AndroidX, no Google libraries.

## Privacy

- **No INTERNET permission**: nothing can leave your phone.
- Notification access is used only to show the island and control the current media session. Nothing is stored.

## Build

```powershell
./gradlew testDebugUnitTest assembleDebug
```

Push a tag like `v1.0.0` and GitHub Actions publishes the APK and `SHA256SUMS.txt` as a release.

## Notes

- The island does not appear on the lock screen (Android does not allow overlays there).
- Release APKs are signed with the CI debug key, so uninstall before installing a new version.

## Support

☕ [Buy me a coffee](https://buymeacoffee.com/3rr0r303yt) · More apps: [NothingFanPage](https://github.com/Real3rr0r303YT/NothingFanPage)

**Made by 3rr0r303YT on TikTok** · [GPL-3.0](LICENSE)
