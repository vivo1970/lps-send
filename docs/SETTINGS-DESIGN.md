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
| From a PC | `[Web]` settings: `enabled` (default false), `port` (default 8080), `password` (needed before the page answers on the network); the main screen shows the address and a QR code of it |
| Many phones | `[Device] name` (default: the phone model) in the title of the page; later the Devices list of Live Photo Show Basic |
| Form page | `assets/settings.html`; it becomes the shared page of Live Photo Show Basic (`shared/settings-ui/`) in step 3, and this copy is then checked by a hash |

Files: `SettingsApi.kt` (the API, no Android classes), `SettingsHttp.kt` (HTTP server and who may ask, no Android
classes), `SettingsServer.kt` (runs it in the app with the file and the assets), `SettingsActivity.kt` (the WebView),
`res/xml/network_security_config.xml` (plain HTTP only to 127.0.0.1). Rules may carry a `form_message` for the
form next to the `message` of the parser. Host checks: "Settings API and page server" (values, checks, saving,
conflicts, expert mode, defaults, token, password, private addresses, cross-site POST, real sockets).
