# InferScreen

<img src="docs/media/icon.png" alt="The InferScreen launcher icon, a letter I on a cyan split-flap tile" width="96">

See at a glance which models your local servers are running. Leave an old Android phone, tablet or reflashed Echo Show on a stand and use it as a status board for llama.cpp, Ollama, llama-swap and LM Studio.

Load and unload models from the same screen without typing a command or asking an agent. Tap a row, choose **LOAD** or **UNLOAD**, and confirm. [Model controls](#loading-models-off-by-default) are off by default and ask for confirmation every time. They work with llama.cpp in router mode, llama-swap and Ollama. Single-model `llama-server` and LM Studio are for monitoring only.

| Welcome screen | Board with demo data | Model sheet |
|---|---|---|
| ![The first-run welcome screen](docs/media/welcome.png) | ![The Board showing two sample hosts and the DEMO DATA label](docs/media/board-demo.png) | ![The llama-swap model sheet with LOAD and UNLOAD buttons](docs/media/load-sheet.png) |

The app connects directly to your servers. It needs no account, cloud service or companion server.

## Who this is for

- You run one or more local model servers: `llama-server` (llama.cpp), Ollama, llama-swap or LM Studio.
- You switch models often and would rather tap a screen than type the command or ask an agent to do it.
- You have an Android phone or tablet (**Android 8.0 or newer**) that can reach those servers. For a local setup, put
  it on the same network.
- You do **not** need to run anything else. There is no companion server.

**Old hardware is fine.** The app was tested on a 2018 Sony Xperia XZ2 Compact and on a first-generation Amazon Echo Show 5 with 1 GB of RAM and a 960x480 screen. The Echo Show had already been reflashed with LineageOS 18.1 (Android 11) and served as a small always-on Board. Putting Android on an Echo Show is your own project: this repository has no ROM and no reflashing instructions.

## Quick start (about 5 minutes)

### 1. Download and check the APK

Open **v0.2.0** on the [Releases](../../releases) page and download both files into the same folder. If the files are unavailable, [build from source](#build-from-source).

- `InferScreen-0.2.0.apk`, the app. A copy of its MIT licence is inside the APK. [`LICENSE`](LICENSE)
- `InferScreen-0.2.0.apk.sha256`, the checksum file.

In that folder, run the following command. On macOS, use `shasum -a 256 -c` in place of `sha256sum -c`.

```sh
sha256sum -c InferScreen-0.2.0.apk.sha256
```

Expect `InferScreen-0.2.0.apk: OK`. If the checker cannot find a file, check the filename and the folder. If it prints `FAILED`, the file may be damaged or altered. Download it again.

### 2. Install the app

Copy the APK to the Android device and open it. Android asks you once to allow installs from the app you used to open the file. With USB debugging enabled, you can also install from the download folder:

```sh
adb install InferScreen-0.2.0.apk
```

`adb` prints `Success`. The package name is `app.inferscreen`. If more than one device is connected, use `adb devices -l` to list them and `adb -s <serial> install ...` to pick one.

### 3. Try the demo or connect to your servers

On a fresh install, the welcome screen offers three choices.

- **SEE THE DEMO** shows bundled sample data from two made-up hosts without using the network. The Board displays **DEMO DATA** while the demo is active.
- **ADD BY ADDRESS** lets you type an address such as `http://10.0.1.50:8080`. Opening the screen and typing sends no traffic. Press **CONTINUE** to save the addresses and start polling them immediately. To scan from this screen, press **SCAN MY NETWORK**.
- **FIND MY SERVERS** starts a scan when you press it. The list shows recognised servers and what each can show. New rows start ticked. While scanning, **CONTINUE** is disabled and the scan button reads **STOP SCAN**. Wait for the scan to finish or press **STOP SCAN**. Then untick any servers you want to leave out and review any addresses you typed. Press **CONTINUE** to save the selection and start polling. No rows are added after the scan finishes or stops.

Use an address the device can reach. A server listening only on `127.0.0.1` is reachable only from the machine running it. You can enter an HTTP or HTTPS server address outside your local network. The app contacts the address you enter.

### 4. Change your servers or enable model controls

Touch the Board anywhere. A gear appears at the top right for five seconds. Tap it to open settings.

- Choose **Local servers** or **Demo** under **SOURCE**.
- Enter up to 12 addresses in **Servers**, separated by commas or new lines. Use `http://host[:port]` or `https://host[:port]` and add `=label` if you want a name. For example, `http://10.0.1.50:8080=desk, http://10.0.1.50:11434`. The default ports are 80 for HTTP and 443 for HTTPS. An invalid entry shows its reason and blocks saving until you fix it.
- With **Local servers** selected, you can tick **Allow loading and unloading models**. It starts off. See [Loading models](#loading-models-off-by-default).

Changes take effect when you press **SAVE**. Saving with **Local servers** selected starts polling immediately, even if the addresses stayed the same. Reopening an app already set up for local servers resumes polling its saved addresses.

## Loading models (off by default)

InferScreen uses the controls built into llama.cpp router mode, llama-swap and Ollama. The setting applies to all your **Local servers** that support these controls.

1. Open settings and select **Local servers**. With your server's address in the box, tick **Allow loading and unloading models** and press **SAVE**.
2. Tap the server's row on the Board, or tap **LOAD MODEL** when nothing is loaded. Choose a server if asked. The model sheet shows the server's address at the top.
3. Tap **LOAD** or **UNLOAD** beside a model. Check the model and server in the confirmation, then press **LOAD** or **UNLOAD** again. Loading may unload a model that is already running on that server. The confirmation warns you.
4. Wait for the sheet's message. `Done.` means the server reported completion. If it says `Asked. Watch the board.`, check the Board for the result. Press **CLOSE** to return to it. The change appears once a poll sees it. Each poll cycle starts five seconds after the previous one finishes.

A sheet opened for a single-model llama.cpp server, LM Studio, a server that requires a key or an unrecognised server explains why controls are unavailable. The server chooser leaves these servers out. If you run several separate `llama-server` processes, you can let llama-swap start and stop its own processes and add its address to the app. See [llama-swap](https://github.com/mostlygeek/llama-swap) and the example in [AGENTS.md](AGENTS.md).

### Which rows open the model sheet

A tap on a model row checks the server for that row. If several servers on the same machine match the row, the app checks those servers. A tap on **LOAD MODEL** or **+N MORE** checks the configured addresses on the hosts the Board is showing. The chooser lists supported servers whose model list could be read, including servers that returned an empty list. If several addresses were checked and only one is eligible, its sheet opens directly.

The sheet needs a successful poll. If every server times out, wait for a poll that succeeds. When model controls are off, tapping a Board row sends no request and **LOAD MODEL** reads **NO MODEL**. Opening the sheet or pressing **REFRESH** sends only read requests to identify the server and get its model list.

### What appears in the sheet

The sheet shows the first 40 eligible models from the server's own list. It counts any extra models, which have no buttons in the app. An empty list gives you nothing to load.

| Status | Button |
|---|---|
| NOT LOADED | LOAD |
| LOADING | UNLOAD |
| LOADED | UNLOAD |

An unfamiliar llama.cpp router status appears as **LOADING** in the sheet. The app excludes model IDs with a slash-separated part made only of dots.

### What happens after you confirm

Every action requires a confirmation that names the model and server. You can cancel there. There is no "don't ask again" option.

After confirmation, the app reads the server's status and model list again. It sends the action only if it can verify the same kind of server and find the exact model ID in the current list. A failed read can prevent the action. If the sheet says it could not confirm the server kind or the model, press **REFRESH** to check again.

While the app stays open, it allows one outstanding action per configured address and refuses a second action while the first is pending. Closing the sheet or turning model controls off does not cancel an action you already confirmed.

| Server | Read model list | Load | Unload |
|---|---|---|---|
| llama.cpp router | `GET /v1/models`, also used for polling | `POST /models/load` with `{"model":"<id>"}` | `POST /models/unload` with `{"model":"<id>"}` |
| llama-swap | `GET /v1/models` | `GET /upstream/<id>/health`, which starts the model and can wait for it to be ready | `POST /api/models/unload/<id>` |
| Ollama | `GET /api/tags` | `POST /api/generate` with `{"model":"<name>"}` | `POST /api/generate` with `{"model":"<name>","keep_alive":0}` |

The connection timeout is 2.5 seconds. Each read can wait up to two minutes for a load on llama-swap or Ollama and up to 10 seconds for any other action. These are per-read limits, with no deadline for the whole request.

If a llama-swap or Ollama load connects but hits its read timeout, the sheet says `Still loading. Watch the board.` Other action timeouts and connection failures show `No answer from the server.` If the connection succeeded, the server may keep working after the app stops waiting. Check the Board or press **REFRESH** before trying again. After an action attempt reaches the request stage, the sheet checks the server again automatically if it is still open.

The app sends no key. If the action returns HTTP 401 or 403, the sheet tells you to check the Board. On llama-swap, that reply can come from the model's own server after it has started. Actions use the HTTP or HTTPS address you entered. HTTP traffic is unencrypted. See [SECURITY.md](SECURITY.md).

## What the Board shows

| Server | What you see |
|---|---|
| llama.cpp (`llama-server`), single model | The model name, a busy indicator when available, and a decode rate on the detailed Board when available. A server in idle sleep appears as empty and is left asleep. |
| llama.cpp router | One seat per loaded model. No slot or speed figures. |
| Ollama | One seat per loaded model. The app reads no slot or speed figures from Ollama. |
| llama-swap | One seat per running model. The app reads no slot or speed figures from llama-swap. |
| LM Studio | One seat per loaded model. No slot or speed figures. Turn on **Serve on Local Network** so the phone can reach the server. |

For a single-model llama.cpp server, the app reads the slot count from `/props` and uses `/metrics` for busy status and decode rate. The metrics need `llama-server --metrics`. The Board uses busy slots for the indicator and does not display raw slot counts. The decode rate needs two readings in a row. If `/props` reports that the server is asleep, the app skips `/metrics` and records the reason as `asleep (idle)`.

The app detects the server type at each address. A server that simply lists models without identifying itself as llama.cpp or another supported server is shown as unknown. The app cannot tell which model is loaded from that list alone.

The Board can group empty seats into one **NO MODEL** or **LOAD MODEL** row and fold extra rows into **+N MORE**. `?` means the app could not determine the state. Servers that ask for a key (HTTP 401 or 403) are not supported yet; they show this way. `DOWN` means a server did not answer. If every server times out, the Board shows **NO SIGNAL**. For the full list of states, see [Making it your own](docs/make-it-your-own.md).

## Network access and scanning

InferScreen uses Internet access and shows no runtime permission prompt. It requests no camera, microphone, Bluetooth or location permission.

Polling always uses `GET` requests to read status, including when model controls are on. It never calls llama.cpp's `/slots`, which would wake a sleeping server and reload its model. The only requests meant to change which models are running are the confirmed actions listed above. Status and model-list requests have separate 2.5-second timeouts for each connection and each read. The app follows no HTTP redirects. See [SECURITY.md](SECURITY.md) for the requests used to detect and poll each server.

**FIND MY SERVERS**, **SCAN MY NETWORK** and **SCAN AGAIN** probe addresses you did not enter. The app scans only when you press one of these buttons.

- The scan uses the `/24` of each private IPv4 address on an active network interface. Private ranges are `10/8`, `172.16/12` and `192.168/16`. A `/24` here means the first three numbers of the device's address, regardless of the network's actual size. The scan tries `.1` to `.254` in each such range and skips the device's own addresses.
- It checks ports 8080, 8081, 1234 and 11434, working on up to 32 addresses at a time. It first tries a plain TCP connection with a 0.4-second timeout. Only ports that accept the connection receive read-only HTTP `GET` requests, with 2.5-second timeouts for each connection and each read.
- The scan is cancelled after 30 seconds, when you go back, when the app leaves the foreground or when you press **STOP SCAN**. It stops starting new work and discards late results. An operation already past its cancellation check may still open a connection or send one request.

Scan results are preliminary. A listed server can fail a later request or return data the app cannot use.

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

The public APK uses the `open` build flavor. The source also contains `phone` and `echo`, which use services that are unpublished and inaccessible to the public APK. Those flavors are unreleased and unsupported, with no setup guide. `echo` and `open` share the package name `app.inferscreen`, so only one can be installed at a time.

## Layout

| Folder | Contents |
|---|---|
| `android/` | The Kotlin app, with `open`, `phone` and `echo` build flavors |
| `art/` | A scene manifest used by unit tests. It contains no media and needs no installation. |
| `docs/` | The screenshots and [Making it your own](docs/make-it-your-own.md) |

## Licence

The app's code is under the MIT licence. [LICENSE](LICENSE)

The bundled fonts and libraries are listed in [NOTICE-ASSETS.md](NOTICE-ASSETS.md). For network behaviour or vulnerability reporting, see [SECURITY.md](SECURITY.md).