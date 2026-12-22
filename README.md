# InferScreen

<img src="docs/media/icon.png" alt="The InferScreen launcher icon: the letter I on a cyan split-flap tile" width="96">

A monitor for the AI models running on your own machines. It reads only, unless you switch on loading (off by default, see [Loading models](#loading-models-off-by-default)). Install the app on an Android
phone or tablet, point it at your local model servers (llama.cpp, Ollama, llama-swap or LM Studio), and it
shows what each one is serving, on a screen you can leave on a stand.

| | |
|---|---|
| ![The welcome screen](docs/media/welcome.png) | ![The Board look showing demo data](docs/media/board-demo.png) |
| The welcome screen on a first run. | The Board look on the demo data: two made-up hosts, with a DEMO DATA badge. |

No account and no cloud: the app talks only to the servers you choose, and looks for others only when you
press a scan button. InferScreen uses Internet access and shows no runtime permission prompt; it requests no
camera, microphone, Bluetooth or location permission. Unless you switch on loading, the app only sends `GET` requests to status endpoints, and it never calls llama.cpp's `/slots`, which would wake a sleeping server.

## Who this is for

- You run one or more local model servers: `llama-server` (llama.cpp), Ollama, llama-swap or LM Studio.
- You have an Android phone or tablet (**Android 8.0 or newer**) on the same network as those
  servers.
- You do **not** need to run anything else. There is no companion server.

**Old hardware is fine.** The app was tested on a 2018 phone (Sony Xperia XZ2 Compact) and on an Amazon Echo Show 5
(first generation: 1 GB of RAM, a 960x480 screen) that had been reflashed with LineageOS 18.1 (Android 11), where it
makes a small always-on board. Putting Android on an Echo Show is your own project: this repository has no ROM and
no instructions for it.

## Quick start (about 5 minutes)

### 1. Get the file

(If the release files are not available, skip to [Build from source](#build-from-source).)

From this repository's [Releases](../../releases) page, open the **v0.2.0** release and download both
files into one folder:

- `InferScreen-0.2.0.apk`, the app (MIT licence, [`LICENSE`](LICENSE); a copy is inside the APK)
- `InferScreen-0.2.0.apk.sha256`, its checksum

In that folder, check the download (on macOS use `shasum -a 256 -c`):

```sh
sha256sum -c InferScreen-0.2.0.apk.sha256
```

The line must say `InferScreen-0.2.0.apk: OK`. If it says the file cannot be found, check the file name
and the folder you are in. If it says `FAILED`, the file is damaged or altered: download it again.

### 2. Install it on the phone

Either copy the APK to the phone and open it (Android asks you to allow installs from that app
once), or with USB debugging on, from the same folder:

```sh
adb install InferScreen-0.2.0.apk
```

`adb` prints `Success`. The package is `app.inferscreen`. If more than one device is connected,
`adb devices -l` lists them and `adb -s <serial> install ...` picks one.

### 3. First run: the demo, or your own servers

The first screen is a welcome with three buttons:

- **SEE THE DEMO** shows bundled sample data (two made-up hosts) and uses no network. The screen
  wears a **DEMO DATA** badge while it does, so sample data cannot be mistaken for your machines.
- **FIND MY SERVERS** looks for servers on your network, only when you press it (the scan is
  described below). Servers it recognises are listed with what each can show; they start ticked.
  While the scan runs, **CONTINUE** is disabled and the scan button reads **STOP SCAN**. Wait for the
  scan to finish, or press **STOP SCAN** (it stops starting new work); then untick any row you do not
  want, review the typed addresses, and press **CONTINUE** to start polling. Nothing is added to the
  list after the scan has ended or stopped.
- **ADD BY ADDRESS** opens the same screen with no scan: type a server address, for example
  `http://10.0.1.50:8080`. Opening the screen and typing sends no traffic at all. **CONTINUE** saves
  the addresses and immediately starts polling them. The subnet scan starts only if you press the
  screen's **SCAN MY NETWORK** button.

The phone must be able to reach the address, so a server that listens only on `127.0.0.1` will not
work. You can type any `http://` or `https://` address, including one outside your own network; the
app contacts whatever you enter.

**What the scan does.** FIND MY SERVERS, SCAN MY NETWORK and SCAN AGAIN probe addresses you did not
enter, so only you press them. For each private IPv4 address the device has on an active network interface
(the 10/8, 172.16/12 and 192.168/16 ranges), the scan takes that address's `/24` (the first three
numbers, whatever the real network size) and tries every address from `.1` to `.254` except the
device's own, on ports 8080, 8081, 1234 and 11434. For each it opens a plain TCP connection first (waiting up
to 0.4 seconds), and only where a port accepts does it send read-only `GET` requests to find out what is
there. It works on 32 addresses at a time. After 30 seconds, when you go back, or when the app stops, the scan
is cancelled: it stops starting new work, results that arrive later are discarded, and an operation that
had already passed its cancellation check can still open a connection or send one request (each connect
and each read waits up to 2.5 seconds). The rows are
preliminary: a listed server can still fail on a later request or return something the app cannot use.

### 4. Change it later

Touch the screen anywhere; a gear appears top-right for 5 seconds. Tap it for settings:

- **SOURCE**: **Local servers** (your servers) or **Demo**.
- **Servers**: up to 12, separated by commas or new lines, each `http://host[:port]` or
  `https://host[:port]` with an optional `=label`, for example
  `http://10.0.1.50:8080=desk, http://10.0.1.50:11434`. The port defaults to 80 for `http` and 443
  for `https`. An entry that cannot be used is refused with its reason, and nothing is saved until it
  is fixed.
- **Allow loading and unloading models**: off by default; shown only for **Local servers**. See
  [Loading models](#loading-models-off-by-default).

Nothing is written until **SAVE**. [`docs/make-it-your-own.md`](docs/make-it-your-own.md) says
what each kind of server can show and what the seat states mean.

## What it shows, per server

| Server | What it shows | What it cannot |
|---|---|---|
| llama.cpp (`llama-server`) | the model; the slot count from `/props`; busy slots and a decode rate from `/metrics` (`llama-server --metrics`). A server that has gone to sleep when idle shows as an empty seat (reason `asleep (idle)`) and is left asleep. In router mode, every model that is loaded, one seat each | busy slots and speed need `--metrics`; the decode rate needs two readings in a row; in router mode there are no slot or speed numbers |
| Ollama | the loaded models, one seat per model | slots and speed: the app does not read them from Ollama |
| llama-swap | the running models, one seat per model | slots and speed: the app does not read them from llama-swap |
| LM Studio | the loaded models, one seat per model | slots and speed: LM Studio does not offer them to the app |

LM Studio serves only this computer unless its "Serve on Local Network" setting is on; the app needs the server reachable from the phone, so turn that setting on.

You never say which kind a server is: the app detects it per address. A server that lists models
without saying it is llama.cpp's is not shown as serving: the app cannot tell which model is loaded, so it does not guess. Servers that
ask for a key (HTTP 401 or 403) are not supported yet; they show as unknown. On the Board,
`?` means the app could not determine the state, and `DOWN` means the server did not answer;
[`docs/make-it-your-own.md`](docs/make-it-your-own.md) lists everything the Board draws.

## Loading models (off by default)

By default the app reads only. You can let it load and unload models on three kinds of server that offer this
themselves: a llama.cpp router (`llama-server` in router mode), llama-swap and Ollama. The app talks to no helper
service for this.

1. In settings, with **Local servers** as the source and your server's address already in the box, tick
   **Allow loading and unloading models** and press **SAVE**.
2. On the Board, tap the server's row (or the `LOAD MODEL` row when nothing is loaded there). If it asks which
   server, choose one; the sheet's title shows the address you are acting on.
3. In the sheet, press **LOAD** or **UNLOAD** next to a model. The list is the server's own: a server that lists
   no models has nothing to load.
4. Confirm and wait for the sheet's message (`Asked. Watch the board.` or `Done.` when the request went through;
   any other message says what happened instead). Then press **CLOSE**: the Board shows the change at its next
   poll after the server finishes, normally within a few seconds.

![The model sheet for a llama-swap server: three models, each with a LOAD or UNLOAD button](docs/media/load-sheet.png)

Loading a model may unload what is running on that server now; the confirmation says so. LM Studio, a single-model
llama.cpp server, a server that asks for a key and anything the app does not recognise cannot do this: a sheet opened
for one such server says why, and the list of servers to choose from leaves them out. If your setup is several
separate `llama-server` processes, let [llama-swap](https://github.com/mostlygeek/llama-swap) start and stop them and
add its address to the app; [`AGENTS.md`](AGENTS.md) has a config.

### Details

Which rows. Tap a row on the Board. A tap on a server's row opens a
sheet for that server. (When a row matches more than one server on a machine, for example the same model id on two of them, it asks which server.) A tap on the `LOAD MODEL` row (it reads `NO MODEL` while the setting is off) or a `+N MORE` row checks the configured addresses on the hosts the Board
is showing, and then asks which one: the list keeps the supported servers whose model list the app could read (a list
can be empty), and when only one is left its sheet opens directly. A tap needs a Board that has data: if every server
times out, wait for a poll that succeeds. Opening or refreshing a sheet sends read requests only: the detection requests and the server's
model list.

The sheet lists the models the server itself lists (the first 40; it counts the rest, which have no buttons in the app), each as LOADED, LOADING or
NOT LOADED, with one button each: LOAD for NOT LOADED, UNLOAD for the other two. A llama.cpp router status the app does
not know is shown as LOADING. A button opens a confirmation that names the model and the server ("Load TINY-B on
10.0.1.50:8080?"); no load or unload request is sent until you press its LOAD or UNLOAD button. There is no "don't ask
again". Loading may unload what is running on that server now, and the confirmation says so.

After you confirm, the app asks the server again what it is and what it lists (read requests), and sends no load or
unload request if it cannot confirm the same kind of server and the same model in its list; a read that fails at that
moment usually has the same effect (the sheet says so; press REFRESH). The id it sends is
exactly one the server listed; an id with a path part made only of dots is never listed. While the app stays open it
keeps one action request outstanding per configured address, and a second press meanwhile is refused. An action you confirmed is not
cancelled by closing the sheet or switching the setting off, and the server may keep working after the app has
stopped waiting. The setting is one switch for all your Local servers.

The requests, one line each (the polling requests in [SECURITY.md](SECURITY.md) are unchanged):

| Server | Reads the list with | Load | Unload |
|---|---|---|---|
| llama.cpp router | `GET /v1/models` (already polled) | `POST /models/load` with `{"model":"<id>"}` | `POST /models/unload` with `{"model":"<id>"}` |
| llama-swap | `GET /v1/models` | `GET /upstream/<id>/health` (answers when the model is ready) | `POST /api/models/unload/<id>` |
| Ollama | `GET /api/tags` | `POST /api/generate` with `{"model":"<name>"}` | `POST /api/generate` with `{"model":"<name>","keep_alive":0}` |

A load on llama-swap or Ollama waits up to 2 minutes for the server's answer, the other actions 10 seconds (a limit
on each read, not on the whole request; connecting has its own 2.5-second limit). When a llama-swap or Ollama load
connected and then did not answer in time, the sheet says "Still loading. Watch the board."; when another action did
not, or the connection failed, it says "No answer from the server." Unless the connection failed, the
outcome is not known and the server may still be working: look at the Board or press REFRESH before you try again.
After an attempt that sent a request has returned, the open sheet checks the server once by itself; the Board shows the change on its next
poll (a cycle starts five seconds after the previous one finished). The requests use the address as you typed it, so
over `http://` they are unencrypted: see [SECURITY.md](SECURITY.md).

## Build from source

You need JDK 17 and the Android SDK (platform 35). If you have Android Studio, open the `android/` folder in
it and let it install what it asks for; the steps below do the same from a shell. Check Java and the SDK
separately:

- **Java.** `java -version` must say 17. A newer Java does not work with this Gradle version: the build then stops with nothing but a version number (for example `25.0.5.1`) under "What went wrong". If it does not, install a JDK 17 first (your system's package
  manager, or Eclipse Temurin) and set `JAVA_HOME` to it before running `sdkmanager` or Gradle; both need it.
- **SDK.** Look for an existing one (`ANDROID_HOME`, or `sdk.dir` in `android/local.properties`, which stays out
  of git) with platform 35 installed; if you have one, the first two lines of the block below set `SDK` to it (skip the `unzip`, `mv` and `sdkmanager`
  lines that install it). If there is none, download Google's **Command line tools only** zip for
  your system from the Android Studio downloads page (it is under the Android SDK licence), then:

```sh
SDK="${ANDROID_HOME:-$(sed -n 's/^sdk\.dir=//p' android/local.properties 2>/dev/null || true)}"
SDK="${SDK:-$HOME/android-sdk}"
mkdir -p "$SDK/cmdline-tools"
if [ ! -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]; then
  unzip -q "$HOME/Downloads"/commandlinetools-*_latest.zip -d "$SDK/cmdline-tools"
  mv "$SDK/cmdline-tools/cmdline-tools" "$SDK/cmdline-tools/latest"
fi
"$SDK/cmdline-tools/latest/bin/sdkmanager" --licenses
"$SDK/cmdline-tools/latest/bin/sdkmanager" "platforms;android-35"
export ANDROID_HOME="$SDK"
cd android
./gradlew assembleOpenDebug     # app/build/outputs/apk/open/debug/app-open-debug.apk
```

`sdkmanager --licenses` shows each licence and asks you to read and accept it; accepting is your decision, so
run it yourself. The build fetches the build tools it needs once the licences are accepted.

The first `./gradlew` run downloads Gradle 8.11.1 and then resolves the plugins and libraries the build
uses (from Maven Central, Google's Maven repository and the Gradle plugin portal), so it needs a network
connection and some time. If you are an agent acting for someone, ask before running it. If `adb` is not on your
`PATH`, install Platform-Tools with the `sdkmanager` of that SDK: `"$SDK/cmdline-tools/latest/bin/sdkmanager" "platform-tools"`,
or through Android Studio's SDK Manager; `adb` is then `"$SDK/platform-tools/adb"`.

The unit tests are a separate command, for after a code change:

```sh
./gradlew testOpenDebugUnitTest
```

Install the debug build, from `android/`, with `"$SDK/platform-tools/adb" install -r app/build/outputs/apk/open/debug/app-open-debug.apk`
(or plain `adb` when it is already on your `PATH`).
Details: [`android/README.md`](android/README.md).

For a signed release build, put `storeFile`, `storePassword`, `keyAlias` and `keyPassword` in a
properties file outside the repository. Use an absolute path for the properties file and an absolute
path for `storeFile` inside it, then run
`INFERSCREEN_SIGNING=/abs/path/signing.properties ./gradlew assembleOpenRelease`
(or pass `-Pinferscreen.signing=/abs/path/signing.properties`). Without either, the release build is
unsigned.

## What else is in the source

The source tree also holds code for two other build flavors, `phone` and `echo`. They talk to
services that are not published here. **They are not released and not supported, and the public APK
cannot reach what they add.** There is no runbook for them. The `echo` flavor and the `open` flavor
share the application id `app.inferscreen`, so they are alternatives, never installed together.

## Layout

| | |
|---|---|
| `android/` | the app (Kotlin), flavors `open`, `phone` and `echo` |
| `art/` | one file, a unit-test fixture: a scene manifest with no media. The app's tests read it; there is nothing to install |
| `docs/` | [`docs/make-it-your-own.md`](docs/make-it-your-own.md) and the screenshots above |

## Licence

The app's code is MIT ([`LICENSE`](LICENSE)). The fonts and libraries it bundles are listed in
[`NOTICE-ASSETS.md`](NOTICE-ASSETS.md). Security: [`SECURITY.md`](SECURITY.md).
