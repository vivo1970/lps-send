# Live Photo Show Send

An Android app that sends each new photo of the phone's camera to
[Live Photo Show Basic](https://github.com/vivo1970/lps-basic) as soon as it is taken: the phone becomes the camera
of a live photo show, without cables and without an FTP app on the camera.

It runs in the background (with the notification "Sending photos to ..."), watches the camera folder
(`DCIM/Camera`) and uploads the **newest** photo to the configured FTP server, usually the built-in FTP server of
Live Photo Show Basic on a Raspberry Pi or a Windows computer. When several photos are taken during an upload, or
while the server cannot be reached, only the newest one is sent: the display always shows the latest shot.

| | |
|---|---|
| Release | **0.1.0** (prototype, not released yet) |
| Android | 10 or later |
| Photos | JPEG. HEIC/HEIF only for Live Photo Show Basic on Windows or Android (add them to `extensions` here and there); the Raspberry Pi shows JPEG only |
| License | MIT |

## Connect in two steps: scan the QR codes

The start screen of Live Photo Show Basic shows coloured QR code cards: **Wi-Fi** (blue), **LPS Send** (green) and
**Settings** (orange, the web page; not for this app). Press **Scan QR codes** and point the phone at the screen:

1. **Wi-Fi** (blue card): the phone saves and joins the Wi-Fi of Live Photo Show Basic (Android asks
   "Save this network?"). On Android 10 the password is copied and the Wi-Fi list opens.
2. **FTP server** (green card): address, port, user and password are written into the settings, then tested.

Each button scans for its own QR code (a scan of the other one is also kept if it is in the picture). The main
screen fits without scrolling and shows each state with a coloured dot: on which Wi-Fi or hotspot the phone is,
the server of the settings, the result of **Test connection** (connect and log in, with the server's name when it
gives one; repeated by itself every 20 seconds), and the state of the sending. **Start sending** and **Send newest
photo now** stay grey and do nothing until the server is connected. Start sending watches the camera folder and
sends each new photo (an FTP connection is opened for each photo, not kept open).

**Background sending** always shows whether the app is left out of the phone's battery saving. To go back to the
phone's setting: tap it, open the list, choose "All apps", then this app, then "Optimize".

- **Raspberry Pi:** the phone joins the Wi-Fi of the Pi (`LPS-Basic`); the server is `192.168.50.1`. That Wi-Fi has
  no Internet: Live Photo Show Send still sends the photos there, even when the phone uses mobile data for the
  Internet. If the phone asks, choose to stay connected to that Wi-Fi.
- **Windows:** the computer joins this phone's hotspot (or both are on the same Wi-Fi); scan the green LPS Send QR
  code (Windows shows no Wi-Fi card: the Wi-Fi is the phone's own hotspot).

The camera is used only to read the QR codes and only after **Scan QR codes** (nothing is recorded). Without
scanning, write the server in Settings: any FTP server works.

## Quick start

1. Install the APK and open **LPS Send**.
2. **Scan QR codes** on the start screen of Live Photo Show Basic (or write `[Server]` in **Settings**).
3. **Allow sending in the background** (the button disappears when it is allowed).
4. **Start**, and allow access to the photos (all photos) and the notification.
5. Take a photo with the camera app: it appears on the display of Live Photo Show Basic.

Many phones save HEIC (HEIF) photos. With the Raspberry Pi set the camera to JPEG (on Samsung: Camera settings,
Picture formats, HEIF pictures off). Live Photo Show Send says so when the newest photo has a type it does not send.

**Send newest photo now** sends the newest photo of the folder again: a quick test of the connection.

## Settings

`lps-send.ini`, edited with the Settings button or on a computer over USB
(`Android/data/com.andreavivoda.lps.send/files/lps-send.ini`). Same style as Live Photo Show Basic: a file with
errors is not saved, and each error says the line and what to write.

```ini
[Server]
address = 192.168.50.1
port = 21
user = camera
password = camera
folder =
timeout_seconds = 10

[Photos]
location = DCIM/Camera
extensions = jpg, jpeg
send_newest_at_start = false
```

## Build from source

- JDK 17 and the Android SDK (platform 36, build tools 36.0.0).
- `gradlew assembleDebug`: the test build installs next to the real app as **LPS Send test**.
- `scripts/run-host-checks.ps1`: the platform-independent checks (settings, "only the newest photo", FTP upload on
  127.0.0.1, reading the connection QR codes) on the computer, without Android.
- QR code reading: [ZXing](https://github.com/zxing/zxing) core (Apache License 2.0), downloaded by Gradle.

## Development and acknowledgements

Live Photo Show Send was conceived, designed and directed by Andrea Vivoda.

The software was developed with the assistance of artificial intelligence tools, including:

- Anthropic Claude — software development, architecture, debugging, testing and distribution.

Project direction, design decisions, functional validation and release approval remain under the responsibility of
Andrea Vivoda.

## License

Live Photo Show Send is distributed under the [MIT License](LICENSE). Copyright (c) 2026 Andrea Vivoda.
See the [Changelog](CHANGELOG.md).
