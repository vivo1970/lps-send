# Live Photo Show Send - Google Play publishing notes

Texts and answers for the Google Play Console, kept here so that they match the app. The app is built and signed by
the Release workflow (`.github/workflows/release.yml`). The GitHub Release holds both files of the same build:
`LPS-Send-X.Y.Z-google-play.aab` for the upload to Google Play and `LPS-Send-X.Y.Z-android.apk` for installing by
hand. 1.0.0: <https://github.com/vivo1970/lps-send/releases/tag/v1.0.0>.

## App identity

| Field | Value |
|---|---|
| App name | Live Photo Show Send |
| Package | `com.andreavivoda.lps.send` |
| Default language | English (United States) - en-US |
| App or game | App |
| Free or paid | Free |
| Category | Photography |
| Contact e-mail | info@andreavivoda.com |
| Website | https://www.andreavivoda.com/ |
| Privacy policy URL | https://github.com/vivo1970/lps-send/blob/main/PRIVACY.md |
| Ads | No |
| In-app purchases | No |

## Store listing

**Short description** (max 80 characters):

```
Send each new camera photo over Wi-Fi to a live photo show display, at once.
```

**Full description** (max 4000 characters):

```
Live Photo Show Send turns your phone into the camera of a live photo show. Every photo you take with the phone's
camera app is sent at once, over Wi-Fi, to the display of Live Photo Show Basic - a TV or monitor connected to a
Raspberry Pi, a Windows computer or an Android device - or to any FTP server on your network.

No cables, no account, no cloud. The photos go only to the server you choose.

CONNECT IN SECONDS
The start screen of Live Photo Show Basic shows coloured QR codes. Scan the blue one and the phone joins the Wi-Fi
of the display; scan the green one and the server is set and tested. You can also write any FTP server by hand.

ALWAYS THE LATEST SHOT
Only the newest photo is sent. Photos taken during an upload, or while the display cannot be reached, are skipped
except the newest one, so the show always follows the camera.

WORKS ON A WI-FI WITHOUT INTERNET
The Raspberry Pi edition of Live Photo Show Basic has its own Wi-Fi with no Internet. Live Photo Show Send sends the
photos over that Wi-Fi even while the phone uses mobile data for the Internet.

RUNS IN THE BACKGROUND
Sending goes on with the screen off and while you use the camera app. A notification shows that sending is on and
has a Stop button.

CLEAR AT A GLANCE
One screen with a coloured dot for each step: Wi-Fi, server, connection test, sending and battery saving.

FEATURES
- Built-in QR code scanner for the Wi-Fi and server codes of Live Photo Show Basic
- Automatic connection test every 20 seconds, with the server's name
- "Send newest photo now" for a quick test
- Settings file with an editor that explains each line and refuses settings with errors
- JPEG photos; HEIC for the Windows and Android editions of Live Photo Show Basic
- Free and open source (MIT License)

PRIVACY
No account, no ads, no analytics. The camera is used only to read the QR codes. Photos are sent only to the FTP
server in the settings. FTP is not encrypted: use it on your own local network.

Live Photo Show Basic, the display program, is free and open source too:
https://github.com/vivo1970/lps-basic
```

**Release notes for 1.0.0** (max 500 characters):

```
Version 1.0.0
- Runs from Android 6.
- On phones with an old Android System WebView the settings open as text.
- Export / Import of the settings, copy to other devices, a Sending dialog and a red border while sending.
- Works with Live Photo Show Manager (Windows and Linux PC).
```

**Release notes for 0.3.3**:

```
First release of Live Photo Show Send.
- Sends each new camera photo to Live Photo Show Basic or any FTP server, only the newest one.
- Scan the Wi-Fi and LPS Send QR codes on the display to connect.
- One screen with state dots, automatic connection test, sending in the background.
```

## Graphics to prepare

| Asset | Size | Source |
|---|---|---|
| App icon | 512 x 512 PNG, 32-bit | ready: `assets/google-play/icon-512.png` |
| Feature graphic | 1024 x 500 PNG or JPEG | ready: `assets/google-play/feature-graphic-1024x500.png` |
| Phone screenshots | 2 to 8; the long side at most twice the short side (a 1080 x 2340 phone screenshot must be cropped, for example to 1080 x 2160 without the status and navigation bars) | to be taken: main screen connected, scanner, sending, settings |

## App content (Policy > App content)

- **Privacy policy:** the URL above.
- **Ads:** the app contains no ads.
- **App access:** all functions are available without login. Note for the review: "The app needs an FTP server on
  the local network. Any FTP server works (address, user and password in Settings). The QR codes are shown by
  Live Photo Show Basic, free at https://github.com/vivo1970/lps-basic."
- **Content rating:** questionnaire, category *Utility / Productivity / Communication / Other*: no violence, no
  sexual content, no user-to-user communication, no sharing of location, no purchases. Expected: *Everyone / PEGI 3*.
- **Target audience:** 18 and over (the app is not designed for children).
- **News app:** no. **Government app:** no. **Financial features:** none. **Health:** none.

## Data safety

The developer receives no data. Photos and the FTP login go only to the server the user writes in the settings,
which the user runs. Google counts data sent off the phone as "collected" even when it is not the developer who
receives it, so the safe declaration is:

| Question | Answer |
|---|---|
| Does the app collect or share user data? | Yes |
| Data types | **Photos and videos > Photos** |
| Collected / shared | Collected: yes. Shared: no (sent to the user's own server at the user's request, not to a third party) |
| Processed ephemerally? | Yes (the app keeps no copy) |
| Required or optional | Required for the app's main function (the user chooses the server and starts sending) |
| Purpose | App functionality |
| Encrypted in transit | **No** (FTP) |
| Users can request deletion | Not applicable: the developer holds no data; the photos are on the user's own server |
| Account creation | None |
| Independent security review | No |

Not collected: location, personal info, contacts, messages, audio, files and docs, calendar, health, financial info,
app activity, web browsing, app info and performance, device or other IDs. The camera frames of the QR code scanner
are analysed in memory and not kept or sent.

## Permission declarations

| Permission | Declaration in Play Console | Text |
|---|---|---|
| `READ_MEDIA_IMAGES` | **Photo and video permissions** form | "Core function: the app watches the camera folder and uploads each new photo, as soon as it is taken, to the user's photo display during a live event. The Android photo picker cannot be used: the photos do not exist yet when sending starts and must be sent without user interaction, one by one, for hours." |
| `FOREGROUND_SERVICE_SPECIAL_USE` | **Foreground service** form, type *special use*, with a short video | "Sends each new photo of the camera to a photo display on the local network as soon as it is taken (live photo show). Started by the user with Start sending, visible in a notification with a Stop button, stopped by the user. No other foreground service type fits: dataSync is limited to 6 hours a day on Android 15 and an event lasts longer; the uploads are small and user-initiated." |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | none (reviewed by policy) | Asked only when the user presses Background sending; the app works without it. If the review refuses it, remove the request and open the battery settings list instead (`ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`). |
| `CAMERA` | none | QR code scanner only, asked when the user presses a scan button. |
| `CHANGE_WIFI_STATE`, `ACCESS_WIFI_STATE` | none | Wi-Fi suggestion from the scanned Wi-Fi QR code (Android asks the user). |

Video for the foreground service (30 - 60 s, unlisted YouTube link): open the app, scan or show the connected server,
press Start sending, show the notification, take a photo with the camera app, show it arriving on the display, press
Stop in the notification.

## Signing and upload

1. The Release workflow signs the APK and the AAB with the project key (repository secrets). Google Play always uses
   **Play App Signing**: Google signs the copies it delivers. When the app is created, choose the app signing key:
   - **Use the project key** ("Export and upload a key from Java keystore", with Google's PEPK tool): the Play version
     and the APK on GitHub have the same signature, and a phone can update from one to the other.
   - **Let Google create the key** (simpler): the AAB signed with the project key is the **upload key**; the Play
     version and the GitHub APK then differ, and switching from one to the other needs an uninstall first.
2. Each new upload needs a higher `versionCode` (`app/build.gradle.kts`).
3. Personal developer accounts created after November 2023: before the first production release, a **closed test**
   with at least 12 testers for at least 14 days is required.

## Checklist for a release

1. `versionName` and `versionCode` in `app/build.gradle.kts`, the version in `README.md`, `docs/USER-GUIDE.md` and
   `CHANGELOG.md` (`## [X.Y.Z] - date`).
2. `scripts/run-host-checks.ps1`: 0 failed.
3. Commit, tag `vX.Y.Z`, push the tag: the Release workflow makes a draft release with the signed APK and the AAB
   artifact.
4. Test the APK on a phone, publish the draft (`gh release edit vX.Y.Z --draft=false`).
5. Upload the AAB to the Play Console (internal or closed test first), with the release notes above.
