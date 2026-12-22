# InferScreen: notes for a coding agent

You are helping someone run InferScreen: an Android app that watches the AI models running on their
own machines. The public build, flavor `open`, reads llama.cpp, Ollama, llama-swap and LM Studio servers
directly. It reads with `GET` requests only, unless the user switches on loading models (off by default). There is no companion server. Read `README.md` for the quick
start; this file adds the rules, the checks, and what each message means.

## First, know which path the user is on

If the request already says what they want, take that path. Ask them to pick only when it leaves
the path unclear:

| Path | What you do | Read |
|---|---|---|
| **A. Try it** | install the APK, press SEE THE DEMO | `README.md` Quick start |
| **B. Watch their own servers** | install the APK, then ADD BY ADDRESS (no scan) or FIND MY SERVERS (the user presses it) | `README.md`, `docs/make-it-your-own.md` |
| **C. Build the app** from source | JDK 17 (install it first if missing), Gradle, Android SDK 35 | `README.md` Build from source, `android/README.md` |

The source tree also holds code for the `phone` and `echo` flavors. They talk to services that are
not published, are not released and are not supported; do not set them up for the user, and say so
if asked. The `echo` flavor is a wall-panel build that needs a custom ROM that is not published.

**An Echo Show is still a valid device for the public app.** The released APK (flavor `open`) runs on any device with
Android 8.0 or newer, and was tested on an Amazon Echo Show 5 (first generation) that its owner had already reflashed
with LineageOS 18.1. If the user's Echo Show already runs Android and accepts `adb`, treat it as any other device on
paths A and B. If it still runs Amazon's software, say that the app cannot be installed on it as it is, and that this
repository has no ROM and no reflashing instructions: do not attempt to unlock, root or reflash the device.

## Rules

- **Ask once per top-level download, before it starts.** The top-level downloads are: a JDK 17, if `java -version` does not already say 17 (from your system's
  package manager or Eclipse Temurin; the reader installs it first); the app APK and
  its checksum file (MIT licence, from the repository's Releases page); the Android SDK (Google's
  command-line tools zip, then `sdkmanager` for `platforms;android-35`, under Google's Android SDK licence; the
  build fetches its build tools once the licences are accepted; Platform-Tools only if `adb` is missing); and Gradle with
  its dependencies (the Gradle wrapper fetches the Gradle distribution named in
  `android/gradle/wrapper/gradle-wrapper.properties`, and Gradle then resolves the libraries and plugins
  from Maven Central, Google's Maven repository and the Gradle plugin portal, mostly Apache-2.0). Name
  what you know (file, source, licence, size where it is published), say that Gradle resolves further
  files you cannot list in advance, and wait for a yes. Check what is already installed first (`java -version` for JDK 17, `ANDROID_HOME` or `sdk.dir`). The
  step-by-step path is in `README.md`, Build from source.
- **The scan is the user's call.** FIND MY SERVERS, SCAN MY NETWORK and SCAN AGAIN send traffic to
  every address from `.1` to `.254` of each `/24` the device is on (the exact scope is in `README.md`).
  Never press them for the user or script them; say what they do and let the user press. ADD BY ADDRESS
  sends nothing, and neither does typing an address.
- **Confirm before anything starts polling.** CONTINUE saves the addresses and starts polling them at once, and
  SAVE with Local servers selected rebuilds the source and polls again, even when no address changed. Launching or
  bringing to the foreground an install that is already configured resumes polling its saved servers. So confirm
  with the user before opening an existing install, and before every such SAVE. After a scan, wait for it to
  finish or press STOP SCAN (CONTINUE is disabled while it runs; rows start ticked and keep arriving until it
  ends), then review the final ticked rows and any typed addresses with the user before pressing CONTINUE.
- **Never commit configuration or secrets**: `android/local.properties`, a signing properties file
  or keystore, a token.
- **Build and tests are separate commands.** To build only: `cd android && ./gradlew assembleOpenDebug`.
  Run `./gradlew testOpenDebugUnitTest` only when asked, or after you changed code.
- **The app's unit tests read the one file under `art/`** (a scene manifest with no media, a fixture): do not edit or delete it.
- Settings live on the device. There is no config file to write; open them by touching the screen
  and tapping the gear top-right (not available during the first-run welcome).
- Polling sends only `GET` requests to status endpoints, and never llama.cpp's `/slots` (it wakes a sleeping server and reloads the model; `/props` and `/metrics` do not). Do not add a request to the polling path that could start, load or unload
  a model: `net/llamacpp/DirectProber.kt` explains the order of requests and why. The only changing requests are the ones in
  `net/llamacpp/ModelControl.kt`, behind the user's setting and a confirmation per action; keep them there.
- **Loading models is the user's setting.** Never switch **Allow loading and unloading models** on for the user, and never
  press LOAD or UNLOAD for them: loading can unload what is running on a server other people may be using. The same
  holds outside the app: do not send a load or unload request to the user's servers yourself, from a script or with
  `curl`, to test a setup. That includes llama-swap's `GET /upstream/<id>/health`, which reads like a status check and
  starts the model. To check a setup, use read requests (`GET /v1/models`, `GET /running`, `GET /api/tags`) and look at
  the Board after the user has acted.

## Install and verify (paths A and B)

| Step | Command or action | Success looks like |
|---|---|---|
| Get the files | the `v0.2.0` release on the repository's Releases page. If the release files are not available, build from source (path C) | `InferScreen-0.2.0.apk` and its `.sha256` in one folder |
| Verify the download | in the download folder: `sha256sum -c InferScreen-0.2.0.apk.sha256` | `InferScreen-0.2.0.apk: OK` (cannot find the file: check the name and folder; `FAILED`: download again) |
| Pick the device | `adb devices -l`; use `adb -s <serial>` if there is more than one | the intended device is listed as `device`. If it says `unauthorized`, ask the user to unlock the phone and accept the USB debugging prompt, then run it again. If `adb` is missing, offer the phone-only install (copy the APK to the phone and open it) or ask before downloading Google's Platform-Tools |
| Install | `adb -s <serial> install InferScreen-0.2.0.apk` | `Success` |
| If install fails with a signature mismatch (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`) | **stop and ask the user** | an app with the same id is already installed under a different signature; removing it is the only way to install this one, and that **deletes the app's settings on that device**. Never uninstall without a yes |
| Note the time | `adb -s <serial> shell "date '+%m-%d %H:%M:%S.000'"` (see the example below) | a device time such as `12-19 14:30:05.000` |
| Open | (on an install that is already configured, first confirm with the user: launching it resumes polling its saved servers) launch **InferScreen** | on a fresh install, a welcome screen with SEE THE DEMO, FIND MY SERVERS and ADD BY ADDRESS. On an install that is already configured the welcome screen never returns: the dashboard opens, and settings are gear, then SOURCE, then SAVE (keep the user's settings unless they approve removing them) |
| Demo | press SEE THE DEMO | the Board look with `host-a` and `host-b` and a **DEMO DATA** badge |
| Own servers, no scan | press ADD BY ADDRESS, type the address, CONTINUE (this saves it and polls it at once) | one seat per llama.cpp address, or one per model an Ollama, llama-swap or LM Studio server reports (a llama.cpp router shows one per loaded model), SERVING with the model name where the server says so. The Board may group empty seats or fold rows into `+N MORE` |
| Own servers, scan | the user presses FIND MY SERVERS, waits for the scan to end or presses STOP SCAN, reviews the ticked rows, CONTINUE | as above |
| Crash check | `adb -s <serial> logcat -d -t '12-19 14:30:05.000' AndroidRuntime:E '*:S'`, with the time you noted | no `FATAL EXCEPTION` for `app.inferscreen` since that time. Never clear the device's logs |
| Screenshot | `adb -s <serial> exec-out screencap -p > shot-<new name>.png` | look at the picture; use a new file name, because `>` overwrites an existing file, and prefer the demo data |

Example of the two log commands, with a made-up serial and time (use your own device's values; the second
time is the one the first command printed):

```sh
adb -s R58M12ABCDE shell "date '+%m-%d %H:%M:%S.000'"
adb -s R58M12ABCDE logcat -d -t '12-19 14:30:05.000' AndroidRuntime:E '*:S'
```

A passing check is not proof the screen is right. Ask the user to look at the screen, or take a
screenshot.

## The user wants to load models but their setup is custom

The app loads and unloads models only on servers that offer it themselves: a llama.cpp router, llama-swap and Ollama (see
`README.md`, Loading models). If the user runs something else, for example several separate `llama-server` processes, the
supported answer is to let [llama-swap](https://github.com/mostlygeek/llama-swap), an existing open-source tool, start and
stop those `llama-server` processes itself, then add llama-swap's address to the app as one more server. This configuration was run for real with two small models,
in llama-swap's own container image (`ghcr.io/mostlygeek/llama-swap:cpu`, where `llama-server` is `/app/llama-server`;
the model folder was mounted at `/m` and this file at `/app/config.yaml`):

```yaml
healthCheckTimeout: 60
models:
  tiny-a:
    cmd: /app/llama-server --port ${PORT} -m /m/tiny-a.gguf
  tiny-b:
    cmd: /app/llama-server --port ${PORT} -m /m/tiny-b.gguf
```

With this file llama-swap starts its own `llama-server` process for the model that is asked for, and stops the one it
started before. It does not take over `llama-server` processes that are already running, and the app never reads this
file: the app needs only llama-swap's address. Change the `cmd` lines to the user's own `llama-server` path, options and
model files (paths as llama-swap sees them), keep `${PORT}` as written, and give each model a name of their choice. Then:

- Ask the user before you install or download anything (llama-swap itself, a container image, model files): name the
  exact file or image and where it comes from, its size where the publisher states one, and the licence of each model
  file. This repository ships none of them; how to install and start llama-swap is in its own README.
- Save the config as a new file and do not overwrite one the user has. Starting llama-swap, and stopping a server the
  user already runs so that llama-swap can serve its model instead, each need the user's yes.
- Where llama-swap listens (which address and port it binds to, and whether other machines may reach it) is the user's choice, not yours.
- Add the llama-swap address in the app's settings (**Local servers**), as with any server, once the user agrees to it
  being polled. It is recognised automatically.
- Switching on **Allow loading and unloading models** (tick it, then SAVE) is the user's step, not yours, and so is every LOAD and UNLOAD.
  To check your work, `GET /running` on the llama-swap address returns a `running` list and `GET /v1/models` lists the
  names from the config, neither starting anything; then ask the user to tap the server's row on the Board (`LOAD MODEL`
  while nothing runs), load one and look for SERVING.

## Troubleshooting

The first-run and settings messages are exact. Seat states are the adapter's (`LlamaCppAdapter.kt`); the reason text is carried with the seat in code, but the screen does not draw it: the table says what you see on screen.

| Message | Where | Cause and fix |
|---|---|---|
| `Not on a local network` | first run, after a scan is pressed | the device has no private IPv4 address (10/8, 172.16/12, 192.168/16) on an active interface: join the Wi-Fi, or add servers by address |
| `No servers found on ports 8080, 8081, 1234 or 11434.` | first run, after a scan | nothing recognisable answered: the server may be on another port or in a different `/24`, may listen only on `127.0.0.1`, or a firewall blocks it. Use ADD BY ADDRESS |
| `Stopped after 30 seconds. Scan again, or add a server by address.` | first run | the scan limit; rows found so far are kept |
| `At most 12 servers. Untick some, or remove an address.` | first run | the limit is 12 servers; nothing is cut silently |
| `Enter at least one server, e.g. http://10.0.1.50:8080 or http://10.0.1.50:11434` | settings, servers box | Local servers is chosen but the box is empty |
| `<entry>: not a URL` / `only http or https` / `no credentials in the URL` / `missing host` / `no path, just host and port` / `no query or fragment` / `port out of range` / `more than 12 endpoints` | settings, servers box and the first-run address box | the entry named before the colon is refused with its reason; nothing is saved until every entry is valid. The form is `http://host[:port]` or `https://host[:port]` with an optional `=label`; the port defaults to 80 or 443 |
| `NO MODEL` (or `LOAD MODEL` once loading is switched on), from connection refused or an empty model list | the screen | the host refused the connection (nothing listens on that port), nothing is loaded, or a llama.cpp server with idle sleep has unloaded its model (it shows as empty and is left asleep) |
| `DOWN`, from a timeout | the screen | no answer: each connect and each read waits up to 2.5 s separately. Wrong address, host off or a firewall. If every server times out the header says `NO SIGNAL`, and rows already on screen say `NO DATA` (after a first poll that fails there are no rows) |
| seat state `LOADING` | the screen | llama.cpp answered HTTP 503 on `/v1/models` while loading a model, a llama.cpp router lists the model as loading, or llama-swap or LM Studio reports the model as starting |
| a llama.cpp server is missing from the scan while it loads a model | the scan | llama.cpp answers 503 to every route while it loads. The Board shows LOADING for a server that answers 503 on `/v1/models`; the scan is stricter and lists such a server only when the 503 body is llama.cpp's loading error. Wait until the model is ready and scan again, or add the address directly |
| `This server cannot load models on request: LM Studio` / `single-model llama.cpp server` / `needs a key` / `not a kind this app knows` | the model sheet | only a llama.cpp router, llama-swap and Ollama load on request. For another setup see the section above |
| `This server did not give a model list.` / `This server did not answer.` | the model sheet | the server was recognised but its list could not be read (`GET /v1/models` on llama-swap, `GET /api/tags` on Ollama; a 401 or 403 there has this effect too, and the app sends no key), or nothing answered. Check those requests from another machine |
| `Could not confirm this is still the same kind of server. No load or unload request sent.` / `Could not confirm the server still lists this model. No load or unload request sent.` | the model sheet, after confirming | the check made after the confirmation did not find the same kind of server or the same model in its list; a read that failed or timed out at that moment usually gives the same message. Press REFRESH and look again |
| `Still loading. Watch the board.` / `No answer from the server.` | the model sheet | the request went out and no answer came in time (2 minutes for a load on llama-swap or Ollama, 10 seconds for the other actions), or the server could not be reached (`No answer from the server.`). Unless the connection itself failed, the outcome is not known and the server may still be working: press REFRESH or watch the Board before trying again |
| `The server answered HTTP 401 or 403. The app sends no key. Check the board before trying again.` | the model sheet | the load or unload request was answered with HTTP 401 or 403; the server's or reverse proxy's log has the reason. On llama-swap the answer can come from the model's own server after it was started, so the model may be running. The app has no key support |
| `Another action on this server is still running.` | the model sheet | one action request per configured address at a time while the app stays open: wait for the first to finish |
| seat state unknown (reason: `unrecognised server: lists models, cannot tell which are loaded`) | the screen | the server lists models but does not say it is llama.cpp's own, so the app will not guess which is loaded |
| a seat drawn as `?`; the app's reason is `HTTP 401`, `HTTP 403`, `HTTP <code> on /running`, `unrecognised server`, `unreadable model list`, for llama.cpp router mode `llama.cpp router: status <value>` or, for LM Studio, `LM Studio: state <value>` | the screen | the app could not determine the state. **The screen does not draw the reason**; check the server's or reverse proxy's log for the exact status. A server that wants a key is not supported. An answer other than 200, 404 or 503 on `/running` (llama-swap's route) stops the app deciding what kind of server it is; after a 503 there the app asks `/v1/models` next |
| a seat with no busy or speed numbers on a llama.cpp server | the screen | busy slots come from `/metrics` (`llamacpp:requests_processing`) and need `llama-server --metrics`; the app never calls `/slots`. The decode rate needs `llama-server --metrics`, two readings in a row, and is left out when the counter goes down (for example after a restart) |

If `./gradlew` fails and "What went wrong" shows only a version number such as `25.0.5.1`, the Java on `PATH` is newer
than this Gradle supports: install JDK 17, point `JAVA_HOME` at it, and run the command again.

If the app was installed but nothing opens, check the device is Android 8.0 or newer: the app does
not install below that.

## Where things are

| Task | Files |
|---|---|
| Settings screen and validation | `android/app/src/main/java/app/inferscreen/ui/SetupScreen.kt`, `config/SettingsForm.kt` |
| What the `open` build offers (the Board only; sources) | `config/BuildKinds.kt`, `android/app/build.gradle.kts` |
| First run and the scan | `ui/firstrun/` |
| Reading the servers | `net/llamacpp/DirectProber.kt` (detection, GETs), `LlamaCppAdapter.kt` (seat states), `LlamaEndpoints.kt` (the address list) |
| Loading and unloading models | `net/llamacpp/ModelControl.kt` (the requests), `ModelController.kt` (what is checked before sending), `ui/board/ModelSheet.kt` (the sheet) |
| Permissions of the `open` build | `android/app/src/open/AndroidManifest.xml` removes the others; audit the merged manifest of a built APK (`aapt dump permissions`) |

Paths under `ui/`, `config/` and `net/` are in `android/app/src/main/java/app/inferscreen/`.

## House rules for code changes

- `--` is a build error inside an Android XML comment (`res/**/*.xml`); the Kotlin code uses it in
  comments freely. Use a single `-` in XML.
- A passing test suite says the logic is right, not that the device works: check on the phone.
