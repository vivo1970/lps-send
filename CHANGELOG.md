# Changelog

All notable changes to Live Photo Show Send are listed here.

## [1.0.0] - 2027-01-02

The first complete version: from Android 6, the settings as text where the WebView is too old. Its devices appear in
Live Photo Show Manager (Live Photo Show Basic 1.0.0, Windows and Linux).

### Added

- **Android 6 and later** (was 9): tested on two Samsung Galaxy S5 mini (Android 6.0.1) and a Motorola Moto C Plus
  (Android 7.0). Launcher icons for Android 6 and 7.
- **Settings as text when the WebView is too old**: the settings page needs Android System WebView 86 or later (on
  Android 7 to 9: Chrome); with an older one the plain text editor opens, saying so.

### Fixed

- **Settings page**: the chosen option of a group is highlighted also in older WebViews; the back button and
  gesture of Android 13 and later.

## [0.3.5] - 2027-01-02

The settings page is a form (the same page as Live Photo Show Basic), the Devices list and copying the settings to
other phones, a clear sign that sending is on, and Android 9. (0.3.4 was a test build for phones only.)

### Added

- Settings schema (`settings-schema.json`): every setting with its type, range, default, explanation and examples,
  the first step towards settings through a web form (`docs/SETTINGS-DESIGN.md`). Problems are attached to their
  setting, with errors (not saved) and warnings (shown).
- **Settings form**: Settings opens a form built from the schema (explanations, examples, the right field for each
  setting, less common settings folded), checked while typing; errors are shown on the settings concerned with what
  can be written, and Save stays off until they are corrected. Expert mode: the whole file, checked the same way.
- **Settings from a computer**: `[Web] enabled`, `port` (8080) and `password` open the same page from a browser on
  the local network (password asked, private addresses only), to set up many phones from one PC; hold Settings for
  the address and its QR code. `[Device] name` is shown in the title of the page.
- **Export / Import** on the settings page: Export saves the settings in a file you choose
  (`LPS-Send_Settings_YYYYMMDD_HHMMSS.ini`, with the Android Save dialog) or keeps a copy in the app; Import opens
  such a file or copy and shows it in the form, nothing saved until Save. Back asks before leaving with changes not
  saved. The page is the same as in Live Photo Show Basic (logo and website in its title).
- **Devices** on the settings page: the Live Photo Show programs on the same network (other phones, Live Photo
  Show Basic on a Raspberry Pi, PC or phone) with a link to each settings page; this phone answers while its page
  is on the network (UDP port 48080, local network only).
- **Copy the settings to other phones** from the Devices list: the saved settings of this phone go to the other
  phones with Live Photo Show Send that you tick, with their page password; each phone checks them and saves them
  only without errors, and the page shows the result for each one. The phone name and the page settings are not
  copied (the page password only if you tick it).
- The settings page shows the **phone name** as its title, large at the top (the same page as Live Photo Show Basic).
- **Starting page password `livephotoshow`**, the same as Live Photo Show Basic: "Allow from the network" is on from
  the start with this password, and the form reminds you to change it. 4 to 64 characters of any kind; empty =
  `livephotoshow`.
- Small HTTP server of the page (inside the phone on 127.0.0.1 with a token made at each start; on the network only
  when allowed), with conflict detection when two people save at the same time.
- **After Start sending, a message says to take the photos now with the camera app** (*Sending is on*), with
  **Open the camera** and **OK**; and while sending is on, a **red border blinks** all around the main screen, so
  it is clear that the photos taken now go to the display.
- **Android 9 (Pie)**: the app now runs from Android 9 (before: Android 10). Android 9 has no folder column in its
  photo library, so the newest photo of `DCIM/Camera` is found by its file path there; the Wi-Fi button opens the
  Wi-Fi settings (the Wi-Fi panel is Android 10 and later). Tested on a Huawei Y6 2019 (Android 9): test connection,
  Start sending, the message and the red border, a new photo sent in 0.1 s, the settings page.

### Changed

- `[Server] user` must not be empty; `[Photos] extensions` accepts only jpg, jpeg, heic, heif and hif. HEIC/HEIF
  in `extensions` gives a warning: only Live Photo Show Basic on Windows or Android shows them.
- Connection problems in plain words, the same at each try (for example "no answer in 10 s: is the server on, and
  on a network of this phone?") instead of the system text with a port number that changed each time.
- **Export and Import**: **Send to another device** opens the Android share menu (e-mail, Google Drive, another
  cloud, Bluetooth...) instead of saving in another folder of the same phone; **Choose a file on this device**; a
  **Delete** button next to each copy kept in the app. The questions of the page are the app's own dialogs.
- **A Home button** (a house) at the top left of the settings page goes back to the main screen, after asking when
  there are changes not saved.
- Version 0.3.4 (the number of Live Photo Show Basic).

### Fixed

- The buttons of the main screen no longer move every 20 seconds: the automatic retest of the connection keeps the
  last result on screen ("Testing..." only for a new server or the Test connection button).
- The passwords of the settings form are no longer offered for saving in the phone's password manager.
- **Devices** listed this phone once for each of its networks: now once, with the address of its main network.

## [0.3.3] - 2026-12-30

First release. The version follows the numbering of Live Photo Show Basic (0.3.3 adds the QR code cards that this
app scans).

### Added

- Sends the newest photo of `DCIM/Camera` to an FTP server (Live Photo Show Basic) as soon
  as it is taken; only the newest photo when several are waiting.
- Foreground service with a notification (Stop button), woken by the media library and every 5 seconds as a
  safety net; failed uploads tried again every 3 seconds while the photo is still the newest.
- Upload over the Wi-Fi network of the server even without Internet (Raspberry Pi access point); default route for
  a computer on the phone's hotspot.
- `lps-send.ini` settings with the editor of Live Photo Show Basic (errors with line numbers, Defaults).
- Send newest photo now; request to be left out of battery optimization; "all photos" check on Android 14.
- Host checks: settings, only-the-newest logic, subnets, FTP upload to a test server on 127.0.0.1.
- Notice when the newest photo has a type that is not sent (for example HEIC from a Samsung camera), with how to
  set the camera to JPEG (the Raspberry Pi edition of Live Photo Show Basic shows JPEG only).
- Connection in two steps on the main screen (1 Wi-Fi, 2 FTP server) with **Scan QR codes**: a built-in scanner
  (ZXing, camera asked only when scanning) reads the Wi-Fi and the LPS Send QR codes of the start screen of
  Live Photo Show Basic, also both in one frame. The Wi-Fi is saved with the Android dialog (Android 11+; Android
  10: password copied, Wi-Fi list); the server is written into `lps-send.ini` keeping its comments, choosing the
  address on a network of the phone, and tested. **Test connection**: connect and log in as the sending does.
- One-screen layout: the QR scan box (Wi-Fi, LPS Send), Test connection, Start/Stop sending, Send newest photo now
  and Settings side by side, and Background sending, each with a coloured state dot; the buttons that need the
  server stay grey until the test succeeds. The server's welcome text is shown as its name; the test repeats
  every 20 seconds.
- Documentation: user guide (`docs/USER-GUIDE.md`), privacy policy (`PRIVACY.md`), Google Play publishing notes
  (`docs/GOOGLE-PLAY.md`).
- Release workflow: APK and Google Play bundle (AAB) signed with the project key, draft GitHub release.

### Tested

- Samsung Galaxy A50 (Android 11): real camera photos sent to a test FTP server over USB and to the Raspberry Pi
  over its Wi-Fi without Internet while mobile data was the default network; about 1 s from the saved photo to the
  upload, about 2 s to the display of the Pi; server down and back: only the newest photo sent.
