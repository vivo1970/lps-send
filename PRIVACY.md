# Live Photo Show Send - privacy policy

Effective date: 30 December 2026. Applies to Live Photo Show Send for Android (package `com.andreavivoda.lps.send`),
version 0.3.3 and later, distributed on Google Play and on GitHub.

Developer: Andrea Vivoda - info@andreavivoda.com - <https://www.andreavivoda.com/>

## In short

Live Photo Show Send sends the photos you take to **an FTP server that you choose**, normally the display of
Live Photo Show Basic on your own local network. The developer receives **nothing**: there is no account, no
advertising, no analytics, no crash reporting and no server of the developer.

## What the app uses, and why

| Data or permission | Use | Leaves the phone? |
|---|---|---|
| **Photos** (read access to the media library) | The newest photo in the camera folder (`DCIM/Camera`, set in the settings) is uploaded to the FTP server of the settings, only while sending is on or when you press "Send newest photo now". Other photos and files are not read or sent. | Yes, only to the FTP server you set. |
| **Camera** | Only after you press a "Scan QR codes" button, to read the QR codes on the screen of Live Photo Show Basic. The images are analysed in memory and discarded; nothing is recorded or saved. | No. |
| **Wi-Fi network from a scanned QR code** (name and password) | Handed to Android, which asks you whether to save the network. | No (stored by Android like any saved Wi-Fi). |
| **FTP server settings** (address, port, user, password, folder) | Stored in the app's settings file `lps-send.ini` on the phone and used to connect to the server. | Only the user and password, to that server, when logging in. |
| **Network state** | To send over the Wi-Fi network of the server (also a Wi-Fi without Internet). | No. |
| **Notifications, foreground service, wake lock, battery optimization exemption** | To keep sending with the screen off and show that sending is on. The battery exemption is asked for only when you press "Background sending". | No. |

The app does not use location, contacts, microphone, phone identifiers or advertising identifiers, and contains no
third-party SDKs that collect data. The only library is ZXing core (QR code decoding, runs on the phone).

## Transfer and security

The photos are sent with FTP, the protocol of the built-in server of Live Photo Show Basic. **FTP is not encrypted**:
the photos, the user name and the password travel in clear text on the network between the phone and the server.
Use the app on a network you trust, such as the Wi-Fi of the Raspberry Pi or your phone's own hotspot, and use an FTP
password that you use nowhere else.

What happens to the photos on the server (display, storage, deletion) depends on that server and on who runs it.
With Live Photo Show Basic, the photos are kept in its photo folder until you delete them there.

## Storage and deletion

The settings file stays in the app's own folder on the phone (`Android/data/com.andreavivoda.lps.send/files`,
also reachable from a computer over USB). Uninstalling the app, or "Clear storage" in the
app's information page of Android, deletes it. The app keeps no copy of the photos it sends.

## Children

The app is not directed at children and collects no personal data from anyone.

## Changes

A change to this policy is published in this file in the repository
<https://github.com/vivo1970/lps-send/blob/main/PRIVACY.md> with a new effective date.

## Contact

Questions about privacy: info@andreavivoda.com
