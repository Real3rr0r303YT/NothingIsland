# NothingIsland

**A live island around your phone's camera, in Nothing style.** A black pill sits on the punch-hole
camera and morphs to show what's happening: music, volume, charging and notifications.

[![Android CI](https://github.com/Real3rr0r303YT/NothingIsland/actions/workflows/android.yml/badge.svg)](https://github.com/Real3rr0r303YT/NothingIsland/actions/workflows/android.yml)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

![NothingIsland preview: volume, charging, AirPods, screen recording, music, player, notification](docs/preview.gif)

## What it shows

| State | What you see | Interaction |
|---|---|---|
| Idle | Small black pill around the camera | Hold for the control card, pull down for quick settings |
| Flashlight (hold the free island) | Like iOS 18: the lamp at the bottom throws a soft light cone upwards that ends in a curved line; brighter = longer, wider beam = wider curve | Swipe up/down for strength, left/right to narrow or widen the cone (picture only: Android cannot steer the beam), tap for on/off |
| Flashlight on | Torch icon and strength ring stay in the island, however it was switched on | Tap to open the card; a tap anywhere outside the island switches it off |
| Glyph lights (Nothing phones) | Optional switch: the back Glyphs light up with the flashlight and follow its strength | Phone (1), (2), (2a), (2a) Plus, (3a), (3a) Pro, Android 14+ |
| Do Not Disturb | Like iOS: a purple moon with "On" / "Off" when Do Not Disturb is switched | all |
| Low battery | Like iOS: a red battery with the percentage when the phone warns about low battery | all |
| Unlock | Fingerprint phones: padlock opens while a green ring closes around a check. Face-unlock phones without fingerprint: Face ID style square with a green check | Can be switched off |
| Any compact state | Only the pill takes touches; beside it the status bar works as usual | Pull down on the pill to open quick settings |
| Ring / silent | Switching the ringer shows a bell with "Ring", "Vibrate" or a red crossed bell with "Silent" | Can be switched off |
| Voice recording | While an app records from the microphone: red waveform, recording time and a stop ring | Can be switched off |
| Two at once | Two lasting states (music, timer, flashlight, recording) split the island: the second one drips out into a small bubble | Tap the bubble to swap |
| Gaming mode | The island hides while a game is in front and while the phone is held sideways, so landscape games and videos stay clear (only a ringing call still shows). Games are found by their category, their publisher (Supercell, Roblox, ...) or a game engine inside the APK (Unity, Unreal, Godot, ...) | Switch it off in the app |
| Music (Spotify, YouTube Music, any player) | Album art on the left, a waveform in the cover's own colour on the right, like the iPhone | Tap to open the player |
| Player | Cover, title, artist, coloured waveform, thin progress bar with elapsed and remaining time, ⏮ ⏯ ⏭ plus open app and volume | Swipe left/right for next/previous, swipe up to close |
| TikTok, Instagram, browser audio | Same pill, even without a media session | ⏮ ⏯ ⏭ are sent as media keys |
| Notification | Avatar, name, message, app icon on see-through liquid glass | Tap opens the chat, swipe up hides it |
| Headphones (AirPods, Nothing Ear/Buds, ...) | Pairing ping animation, device name, battery ring | Tap to hide |
| Screen recording | Pulsing red dot, REC and a running timer | Stays until the recording stops |
| Phone call | Caller, **Decline** / **Answer**; during the call a green handset with the duration | Tap the pill for **Hang up** |
| Timer / stopwatch / alarm | Clock icon and the running time; a ringing alarm shows its buttons | Tap to open the card |
| Volume / charging | 16-dot level bar | — |

Every morph uses a springy overshoot, like a real island. Width, height and top offset are adjustable,
so the pill fits any camera cutout. Every part can be switched off.

## Install

1. Download `NothingIsland-vX.Y.Z.apk` from [Releases](https://github.com/Real3rr0r303YT/NothingIsland/releases/latest)
   (or get it with [NothingStore](https://github.com/Real3rr0r303YT/NothingStore)).
2. Open the app and grant **Notification access**, **Nearby devices** (headphone animation) and turn on NothingIsland under **Accessibility**.
   The accessibility layer is what puts the island *above* the clock and status icons, like the real one; it reads no screen content,
   only which app is in front, so gaming mode knows when a game runs.
   If the switch is greyed out: App info → ⋮ → *Allow restricted settings*. Without it the island falls back to **Draw over other apps**, below the status bar.
3. Tap **PREVIEW ALL STATES** to see every animation once.
4. Adjust the sliders until the pill sits on your camera.
5. Optional, **Only island notifications**: hides Android's own pop-ups so each message shows once, on the island's glass.
   Android lets an app change that only after one command from a PC (USB debugging on):
   `adb shell pm grant com.real3rr0r303yt.nothingisland android.permission.WRITE_SECURE_SETTINGS`.
   The pop-ups come back while gaming mode hides the island and when the island or the switch is off. Turn the switch off before uninstalling.

Android 8.0+ · tiny APK, no AndroidX, no Google libraries.

## Privacy

- **No INTERNET permission**: nothing can leave your phone.
- Notification access is used only to show the island and control the current media session. Nothing is stored.
- Screen recording is detected with Android 15's recording callback, and on older versions from the recorder's own notification.

## Build

```powershell
./gradlew testDebugUnitTest assembleDebug
```

The build fetches Nothing's [Glyph Developer Kit](https://github.com/Nothing-Developer-Programme/Glyph-Developer-Kit) AAR into `app/libs/` (pinned by SHA-256, not committed: Nothing ships it without a licence).

Push a tag like `v1.0.0` and GitHub Actions publishes the APK and `SHA256SUMS.txt` as a release.

## Notes

- The island does not appear on the lock screen (Android does not allow overlays there).
- From v1.1.0 releases are signed with a fixed release key, so updates install over the old version. Coming from v1.0.0, uninstall once.
- Headphone battery shows when the headset reports it to Android; not every model does.

## Support

☕ [Buy me a coffee](https://buymeacoffee.com/3rr0r303yt) · More apps: [NothingFanPage](https://github.com/Real3rr0r303YT/NothingFanPage)

**Made by 3rr0r303YT on TikTok** · [GPL-3.0](LICENSE)

## License

Copyright (C) 2026 Real3rr0r303YT

Licensed under the GNU General Public License v3.0 (GPLv3). See [LICENSE](LICENSE).
