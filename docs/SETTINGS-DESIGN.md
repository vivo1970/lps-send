# Settings through a web form - Live Photo Show Send

The design shared by Live Photo Show Basic and Live Photo Show Send is in
[docs/SETTINGS-DESIGN.md of Live Photo Show Basic](https://github.com/vivo1970/lps-basic/blob/main/docs/SETTINGS-DESIGN.md):
a settings schema, structured problems, the same HTTP API and one form page on every edition, expert mode kept.
Live Photo Show Send is the pilot.

## Step 1 - schema and structured problems (done)

- `app/src/main/assets/settings-schema.json`: the 9 settings of `lps-send.ini` (type, range, default, basic or
  advanced, label, explanation, examples) and the rule `heic-not-on-pi` (a warning: HEIC/HEIF is shown only by
  Live Photo Show Basic on Windows or Android).
- `Config.check(text)` returns every `Problem` (`section`, `key`, `line`, `level`, `code`, `message`); `Config.parse`
  keeps the text form for the editor and the sending service.
- Stricter checks, to match the schema: `[Server] user` must not be empty; `[Photos] extensions` accepts only
  `jpg, jpeg, heic, heif, hif`.
- `Schema.kt` reads the schema and builds the "what you can write" hint of each setting; `Json.kt` reads and writes
  JSON without Android classes.
- Host checks (`scripts/run-host-checks.ps1`, "Settings schema"): the schema and the default file have the same
  settings, order and defaults; each range, option, empty value and rule gives the expected problem on its own
  setting; the hints; JSON.

## Step 2 - server, form and network access (done)

| Part | Content |
|---|---|
| HTTP server | small Kotlin server in the sending service process: `/api/info`, `/api/schema`, `/api/values`, `/api/validate`, `/api/save`, expert mode `/api/check` and `/api/save-text`, `/api/defaults` |
| In the app | the Settings button opens the form in a WebView on `127.0.0.1` with a token made at each start |
| From a PC | `[Web]` settings: `enabled` (default true), `port` (default 8080), `password` (default `livephotoshow`, the same on every Live Photo Show device; empty = `livephotoshow`; 4 to 64 characters of any kind); the main screen shows the address and a QR code of it |
| Many phones | `[Device] name` (default: the phone model) in the title of the page; later the Devices list of Live Photo Show Basic |
| Form page | `assets/settings.html`; since step 3 the page of Live Photo Show Basic is the shared one (see below) |

Files: `SettingsApi.kt` (the API, no Android classes), `SettingsHttp.kt` (HTTP server and who may ask, no Android
classes), `SettingsServer.kt` (runs it in the app with the file and the assets), `SettingsActivity.kt` (the WebView),
`res/xml/network_security_config.xml` (plain HTTP only to 127.0.0.1). Rules may carry a `form_message` for the
form next to the `message` of the parser. Host checks: "Settings API and page server" (values, checks, saving,
conflicts, expert mode, defaults, token, password, private addresses, cross-site POST, real sockets).

## Alignment with Live Photo Show Basic (after its step 5)

- `assets/settings.html` is a copy of `linux/lpsbasic/settings-form.html` of Live Photo Show Basic, the one form page
  of every edition: copy it again whenever it changes there. What the page shows depends on `/api/info` and the
  schema, so the same file works in both apps.
- `SettingsHttp.kt` is the same as in Live Photo Show Basic (only the texts and the realm name differ): public files
  (the logo, also the tab icon), JSON refusals, a POST without a body needs no JSON type, 512 KB at most.
- `SettingsApi.kt`: Export and Import (`features: export, import` in `/api/info`): `/api/download` (the saved file),
  `/api/export` (a copy `lps-send-<phone>-YYYYMMDD-HHMMSS.ini` in the app's folder `lps-send-exports`, at most 20),
  `/api/exports` and `/api/exports/<name>` (the copies, for Import).
- `SettingsActivity.kt`: Export with the Android Save dialog, Import with the file chooser, Back asks before losing
  changes, the page kept clear of the system bars.
- Host checks: download, copies, names, the logo, POST without a body.

## Step 6 of Live Photo Show Basic - the Devices list (done)

- `Discovery.kt` is the same file as in Live Photo Show Basic (the protocol is in its docs/SETTINGS-DESIGN.md,
  section 8): the phone answers `LPS-DISCOVER 1` on UDP port 48080 while its page is on the network ([Web] enabled,
  the default), with a Wi-Fi multicast lock (permission `CHANGE_WIFI_MULTICAST_STATE`) so that the broadcasts
  arrive also with the screen off; `/api/devices` lists the programs found (`features: devices`).
- Host checks: the same reply bytes, private addresses only, a real search on 127.0.0.1.
- **Copy the settings to other phones** (`POST /api/copy`, `features: copy`, with the Devices list): `SettingsCopy.kt`
  is the same file as in Live Photo Show Basic (the protocol is in its docs/SETTINGS-DESIGN.md, section 8), only to
  other phones with Live Photo Show Send. Not copied (`"copy": false` in the schema): `[Device] name` and the whole
  `[Web]` section (the page password only when the user ticks it).
