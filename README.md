# Live Photo Show Send

<img src="assets/LPS%20Send%20logo%20quadro%20256.png" width="96" alt="Live Photo Show Send logo">

An Android app that sends each new photo of the phone's camera to
[Live Photo Show Basic](https://github.com/vivo1970/lps-basic) as soon as it is taken: the phone becomes the camera
of a live photo show, without cables and without an FTP app on the camera.

It runs in the background (with the notification "Sending photos to ..."), watches the camera folder
(`DCIM/Camera`) and uploads the **newest** photo to the configured FTP server, usually the built-in FTP server of
Live Photo Show Basic on a Raspberry Pi or a Windows computer. When several photos are taken during an upload, or
while the server cannot be reached, only the newest one is sent: the display always shows the latest shot.

| | |
|---|---|
| Name | **Live Photo Show Send** (icon: **LPS Send**) |
| Release | **0.3.3** (same numbering as Live Photo Show Basic) |
| Android | 10 or later |
| Photos | JPEG. HEIC/HEIF only for Live Photo Show Basic on Windows or Android (add them to `extensions` here and there); the Raspberry Pi shows JPEG only |
| License | MIT |

## Documentation

- [User guide](docs/USER-GUIDE.md): install, connect with the QR codes, send, settings, troubleshooting.
- [Privacy policy](PRIVACY.md): no account, no ads, no analytics; photos go only to your FTP server.
- [Google Play publishing notes](docs/GOOGLE-PLAY.md): listing texts, data safety, permission declarations.
- [Changelog](CHANGELOG.md).

## Download

- **GitHub:** `LPS-Send-0.3.3-android.apk` on the [Releases page](https://github.com/vivo1970/lps-send/releases)
  (signed with the project key; open it on the phone and allow installing apps from that source).
- **Google Play:** planned.

## Quick start

1. Start Live Photo Show Basic on the display: its start screen shows coloured QR code cards.
2. Open **LPS Send** and, under **Scan QR codes**, press **Wi-Fi** and scan the blue card (the phone joins the Wi-Fi
   of the display), then **LPS Send** and scan the green card (the server is set and tested). The orange
   **Settings** card is the web page of Live Photo Show Basic, not for this app.
3. **Test connection** turns green: *Connected to 192.168.50.1:21*.
4. Press **Background sending** and allow it, so that sending goes on with the screen off.
5. Press **Start sending** and allow access to **all** photos and the notification.
6. Take a photo with the camera app: it appears on the display of Live Photo Show Basic.

- **Raspberry Pi:** the phone joins the Wi-Fi of the Pi (`LPS-Basic`, no Internet); the server is `192.168.50.1`.
  Photos are sent over that Wi-Fi even while the phone uses mobile data for the Internet.
- **Windows:** the computer joins this phone's hotspot (or both are on the same Wi-Fi); scan only the green
  LPS Send card (Windows shows no Wi-Fi card).
- **Any FTP server:** write it in **Settings** (`[Server]` address, port, user, password).

Many phones save HEIC (HEIF) photos. With the Raspberry Pi set the camera to JPEG (on Samsung: Camera settings,
Picture formats, HEIF pictures off). Live Photo Show Send says so when the newest photo has a type it does not send.

## Settings

**Settings** opens a form built from the settings schema: an explanation and examples for each setting, checked
while typing; a wrong value or two settings that cannot go together are shown next to the settings concerned and
are never saved. **Expert mode** shows the file itself (`lps-send.ini`, also on a computer over USB:
`Android/data/com.andreavivoda.lps.send/files/lps-send.ini`), checked the same way.

**Many phones:** with `[Web] enabled = true` (the default) and the page password (`livephotoshow` until changed), the same form opens from a browser on the local
network (hold Settings for the address and its QR code). See the [user guide](docs/USER-GUIDE.md#7-settings) and the
[design](docs/SETTINGS-DESIGN.md).

FTP and the settings page use no encryption: use the app on your own local network, with passwords used nowhere
else.

## Build from source

- JDK 17 and the Android SDK (platform 36, build tools 36.0.0).
- `gradlew assembleDebug`: the test build installs next to the real app as **LPS Send test**
  (`com.andreavivoda.lps.send.test`). Every push builds it on GitHub: Actions > Android build > artifact
  `lps-send-test-apk`.
- `scripts/run-host-checks.ps1`: the platform-independent checks (settings, "only the newest photo", FTP upload on
  127.0.0.1, reading the connection QR codes) on the computer, without Android.
- Release: push a tag `vX.Y.Z` (the version of `app/build.gradle.kts` and `CHANGELOG.md`). The Release workflow signs
  the APK and the Google Play bundle (AAB) with the project key from the repository secrets `LPS_KEYSTORE_BASE64`,
  `LPS_KEYSTORE_PASSWORD`, `LPS_KEY_ALIAS` and `LPS_KEY_PASSWORD`, and makes a draft release. Without the key
  variables, `assembleRelease` builds an unsigned APK. The key is never stored in the repository.
- QR code reading: [ZXing](https://github.com/zxing/zxing) core (Apache License 2.0), downloaded by Gradle.

## Development and acknowledgements

Live Photo Show Send was conceived, designed and directed by Andrea Vivoda.

The software was developed with the assistance of artificial intelligence tools, including:

- Anthropic Claude — software development, architecture, debugging, testing and distribution.

Project direction, design decisions, functional validation and release approval remain under the responsibility of
Andrea Vivoda.

## License

Live Photo Show Send is distributed under the [MIT License](LICENSE). Copyright (c) 2026 Andrea Vivoda.
