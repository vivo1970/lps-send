# Live Photo Show Send 1.0.0 for Android - user guide

Live Photo Show Send turns an Android phone into the camera of a live photo show: each photo taken with the phone's
camera app is sent at once, over Wi-Fi, to the display of
[Live Photo Show Basic](https://github.com/vivo1970/lps-basic) (Raspberry Pi, Windows or Android), or to any other FTP
server. No cables, no account, no cloud: the photos go only to the server you choose on your local network.

## Contents

1. [What you need](#1-what-you-need)
2. [Install](#2-install)
3. [Connect with the QR codes](#3-connect-with-the-qr-codes)
4. [Send the photos](#4-send-the-photos)
5. [The main screen](#5-the-main-screen)
6. [Sending with the screen off (battery saving)](#6-sending-with-the-screen-off-battery-saving)
7. [Settings](#7-settings)
8. [Photo formats (JPEG and HEIC)](#8-photo-formats-jpeg-and-heic)
9. [Troubleshooting](#9-troubleshooting)
10. [Privacy](#10-privacy)

## 1. What you need

- An Android phone with Android 6 or later and a camera app that saves into `DCIM/Camera` (Samsung, Google Pixel and
  most phones). On Android 6 to 8 the settings page needs Android System WebView 86 or later (on Android 7 and 8:
  Chrome), updated in Google Play; with an older one the settings open as text (the same settings file).
- Live Photo Show Basic 0.3.3 or later running on the display (it shows the QR codes on its start screen), or any FTP
  server on the same network.
- Wi-Fi between the phone and the display:
  - **Raspberry Pi:** the Pi has its own Wi-Fi (`LPS-Basic`, no Internet): the phone joins it.
  - **Windows:** the computer joins the phone's hotspot, or both are on the same Wi-Fi.

## 2. Install

- **Google Play:** search for *Live Photo Show Send* (when published there).
- **From GitHub:** download `LPS-Send-1.0.0-android.apk` from the
  [Releases page](https://github.com/vivo1970/lps-send/releases), open it on the phone and allow installing apps from
  that source when Android asks. The `.sha256` file next to it is the checksum.

The icon is called **LPS Send**.

## 3. Connect with the QR codes

Start Live Photo Show Basic on the display. Its start screen shows coloured QR code cards:

| Card | Colour | Used by Live Photo Show Send |
|---|---|---|
| **Wi-Fi** | blue | yes: the Wi-Fi of the display (Raspberry Pi; Android with a hotspot) |
| **LPS Send** | green | yes: address, port, user and password of the built-in FTP server |
| **Settings** | orange | no: the web page with the settings of Live Photo Show Basic |

On the phone, open **LPS Send**. In the box **Scan QR codes**:

1. Press **Wi-Fi** and point the camera at the blue card. Android asks **"Save this network?"**: choose **Save**.
   The phone joins the Wi-Fi of the display. (Android 6 to 10: the password is copied and the Wi-Fi list opens; choose
   the network and paste the password.)
2. Press **LPS Send** and point the camera at the green card. The server is written into the settings and tested
   at once.

When both QR codes are in the picture, both are read in one go. The camera is asked for only when you press a scan
button; nothing is recorded or kept.

When the test succeeds, **Test connection** shows a green dot and *Connected to 192.168.50.1:21* with the name of the
server.

> **Windows:** Live Photo Show Basic on Windows shows no Wi-Fi card (the Wi-Fi is usually the phone's own hotspot).
> Turn on the hotspot of the phone, connect the computer to it, then scan only the green LPS Send card.

> **No QR code?** Press **Settings** and write the server by hand (see [Settings](#7-settings)).

## 4. Send the photos

1. Press **Start sending**. The first time, allow:
   - access to the photos: choose **Allow all** (with "some photos only" the new photos cannot be seen);
   - notifications: the notification *Sending photos to ...* shows that sending is on and has a **Stop** button.
   A message *Sending is on* then says what to do next: **Open the camera** opens the camera app (if the phone has
   more than one, Android asks which one), **OK** closes the message. While sending is on, a **red border blinks**
   all around the Live Photo Show Send screen.
2. Open the camera app and take photos. Each new photo appears on the display, usually within two seconds.
3. Press **Stop sending** (or **Stop** in the notification) at the end.

Only the **newest** photo is sent. Photos taken while an upload is running, or while the server cannot be reached,
are skipped except the newest one: the display always shows the latest shot. A failed upload is tried again every
3 seconds as long as the photo is still the newest.

**Send newest photo now** sends the newest photo of the camera folder again: a quick test without taking a photo.

## 5. The main screen

Each line has a coloured dot: **green** = ready / on, **yellow** = waiting, not tested yet or limited, **red** = a problem,
**grey** = stopped.

| Item | What it shows |
|---|---|
| **Scan QR codes**: Wi-Fi, LPS Send | the Wi-Fi or hotspot the phone is on, and the server of the settings |
| **Test connection** | the result of connecting and logging in to the server; repeated by itself every 20 seconds |
| **Start sending / Stop sending** | whether sending is on, and to which server and network; while it is on, a red border blinks around the screen |
| **Send newest photo now**, **Settings** | send once; open the settings file |
| **Background sending** | whether the app is left out of the phone's battery saving |
| Status | the last photo sent and the number of photos sent |

**Start sending** and **Send newest photo now** stay grey and do nothing until the server is connected.

## 6. Sending with the screen off (battery saving)

Android may stop apps in the background to save battery. For a photo show of several hours:

- press **Background sending** and allow the app to run without battery limits;
- the dot turns green: *Not limited: sending goes on with the screen off*.

To go back to the phone's normal battery saving for this app: press **Background sending** again, **Open the list**,
choose **All apps**, then **LPS Send**, then **Optimize**.

Some phones have extra battery managers (for example Samsung: Settings, Battery, Background usage limits). If sending
stops with the screen off, add LPS Send to the apps that are never put to sleep.

## 7. Settings

**Settings** opens a form: each setting with an explanation, the right kind of field (switch, check boxes, number,
password with "Show") and examples. The less common settings are under **More settings**.

- Every change is checked at once. A wrong value or two settings that cannot go together are shown in red next to
  the settings concerned, with what you can write, and listed at the top; **Save** stays off until they are
  corrected. Notes in yellow (for example HEIC photos) do not stop saving.
- **Undo** puts back the saved values, **Defaults** loads the original values (the phone name and the settings of
  the page are kept); nothing is written until **Save**.
- After **Save**, sending restarts with the new settings when it is on.
- **Expert mode** shows the whole settings file `lps-send.ini`, with an explanation above each line. It is checked
  with the same rules: a file with errors is not saved.
- **Export**: **Send to another device** hands the settings file (`LPS-Send_Settings_YYYYMMDD_HHMMSS.ini`) to the
  app you choose in the Android share menu (e-mail, Google Drive, another cloud, Bluetooth...); **Save a copy on**
  the phone keeps it in the app (the newest 20 copies are kept). **Import** opens a file (**Choose a file on this
  device**) or one of those copies and shows its settings in the form, with any errors on their fields: nothing is
  saved until **Save**. **Delete** next to a copy removes it. The file contains the passwords: keep it safe.
- **Back** asks before leaving when there are changes not saved.
- **Devices** lists the Live Photo Show programs found on the same network (other phones with Live Photo Show Send,
  Live Photo Show Basic on a Raspberry Pi, Windows PC or phone), each with a link to its settings page. A device is
  listed while its page is on the network ("Allow from the network", on from the start); this phone answers too while
  its page is. UDP port 48080, local network only.
- **Copy the settings to these devices** (in the Devices list, when it finds other phones with Live Photo Show Send):
  sends the saved settings of this phone to the ones you tick, with their page password (one for all; empty =
  livephotoshow). Each phone checks them and saves them only without errors; the list says for each one whether they
  were copied, already the same, refused (with the reason) or not reached. Not copied: the phone name and the
  settings of this page (the page password only if you tick "Also give them the page password").

| Section | Setting | Meaning |
|---|---|---|
| FTP server | Server address, Port | the FTP server (Raspberry Pi: `192.168.50.1`, port `21`) |
| | User, Password | as in `[FTP server]` of Live Photo Show Basic (default `camera` / `camera`) |
| | Folder on the server | empty = the folder the server opens after the login |
| | Wait for the server | seconds before trying again (2 - 120) |
| Photos | Camera folder | `DCIM/Camera` on most phones |
| | File types sent | jpg, jpeg; heic, heif, hif only for Live Photo Show Basic on Windows or Android |
| | Send the newest photo at Start | also send the newest photo already in the folder |
| This phone | Phone name | shown in the title of the page (empty = the phone model) |
| Settings from a computer | Allow from the network, Port, Password | see below |

The scan of the green QR code fills the FTP server settings by itself.

### Settings from a computer (many phones)

To set up the phones from one computer on the same network (for example the Wi-Fi of the Raspberry Pi):

1. On each phone: **Settings**, check that **Allow from the network** is on (the default), change the **Password of
   the page** (every Live Photo Show device starts with `livephotoshow`, which everyone can know; 4 to 64 characters
   of any kind), give a **Phone name**, **Save**.
2. Hold **Settings** on the main screen: the address of the page (for example `http://192.168.50.23:8080/`) and a QR
   code of it.
3. Open the address in the browser of the computer; the browser asks for the password (any user name). The page is
   the same form, with the phone name in the title.

The page answers only while the app is open or sending, only to devices on the local network, and only with the
password. **It uses plain HTTP, like FTP: use it on your own network.**

The file can also be edited on a computer over USB:
`Android/data/com.andreavivoda.lps.send/files/lps-send.ini`.

**The FTP password and the page password are stored in plain text in this file, and FTP sends its password without
encryption.** Use the app on your own local network with passwords used nowhere else.

## 8. Photo formats (JPEG and HEIC)

Many phones save HEIC (HEIF) photos to save space. The Raspberry Pi edition of Live Photo Show Basic shows **JPEG
only**: set the camera to JPEG (on Samsung: Camera settings, Picture formats, HEIF pictures off). Live Photo Show Send
tells you when the newest photo has a type it does not send.

Live Photo Show Basic on Windows or Android can show HEIC too: add `heic, heif` to `extensions` both here and in
`[Source] extensions` of Live Photo Show Basic.

## 9. Troubleshooting

| Problem | What to do |
|---|---|
| *Not connected to ...: timeout* | The phone is not on the Wi-Fi of the display. Check the Wi-Fi line; on the Pi's Wi-Fi Android may say "no Internet": choose to stay connected. |
| *login refused (user or password)* | Scan the green card again, or check `user` and `password` against `[FTP server]` of Live Photo Show Basic. |
| The phone leaves the Pi's Wi-Fi | The Pi's Wi-Fi has no Internet; in the Wi-Fi settings of the phone turn off "switch to mobile data" / "auto reconnect to better networks" for it. Photos are sent over that Wi-Fi even while mobile data is used for the Internet. |
| Nothing is sent | Is **Start sending** green? Is access to **all** photos allowed? Does the camera save into `DCIM/Camera`? Is the photo HEIC? |
| Sending stops with the screen off | See [Battery saving](#6-sending-with-the-screen-off-battery-saving). |
| *The camera is busy* | Close the camera app and scan again. |
| The orange card was scanned | That is the web page of Live Photo Show Basic: scan the blue and green cards. |

## 10. Privacy

Live Photo Show Send has no account, no advertising and no analytics. It sends the photos only to the FTP server
written in its settings, normally on your local network, and nothing to the developer or to third parties. The
camera is used only to read the QR codes. See the full [privacy policy](../PRIVACY.md).

---

Live Photo Show Send - Copyright (c) 2026 Andrea Vivoda - MIT License - <https://www.andreavivoda.com/>
