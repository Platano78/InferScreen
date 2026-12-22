# Security

InferScreen is meant for a home network you control. This page says what the public APK (flavor
`open`) does on the network and on the device, so you can decide what to expose. The source tree also
holds code for two other flavors, `phone` and `echo`; they are not released and not supported, and
this page does not describe them.

## What the public APK does

- **Permissions.** It requests Internet access. It also declares AndroidX's own signature-level
  permission, `app.inferscreen.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, which the AndroidX library
  adds to every app that uses it; only apps signed with the same key can hold it. It requests no
  camera, microphone, Bluetooth or location permission and shows no runtime permission prompt. Audit a build
  with `aapt dump permissions <apk>`; the merged manifest, not the source manifest, is what counts.
- **Requests it sends.** Only `GET`, unless you switch on loading (next item), to the llama.cpp, Ollama, llama-swap and LM Studio addresses you enter
  (up to 12), to status endpoints only. It never calls llama.cpp's `/slots`, which would wake a sleeping
  server and reload its model. The exact requests per kind of server: detection sends `GET /running`, then,
  if that says it is not llama-swap, `GET /api/version`. A llama-swap server is then polled with `GET /running`
  only, an Ollama server with `GET /api/ps` only, an LM Studio server with `GET /api/v0/models` only (it is
  told apart from other servers while detecting: when `GET /v1/models` is not llama.cpp's list, one `GET /api/v0/models`
  is sent, and a reply is LM Studio's only if every entry has an `id` and a `state`), and a llama.cpp server with `GET /v1/models`, `GET /props`
  and `GET /metrics`, but only when that cycle's `GET /v1/models` showed the server to be llama.cpp's (its entries
  say `"owned_by":"llamacpp"`). A server that cannot be identified, including one that merely answers HTTP 200 on
  `/v1/models`, receives only the detection requests (`GET /running`, `GET /api/version`, `GET /v1/models`, and
  `GET /api/v0/models` when `/v1/models` is not llama.cpp's list) and afterwards only `GET /v1/models` until the
  next detection. A server that `/props` reports as asleep is not asked `/metrics`, and in router mode neither is
  asked. A llama.cpp server that is still loading a model answers HTTP 503 to `/running`: the app then asks
  `GET /v1/models` next, shows LOADING when that is 503 too, and detects again on the following poll. Polling sends no request that is meant to load, unload or start a model; what a server
  does with a `GET` is up to that server, and behaviour on these routes depends on the server. Each cycle starts five seconds after the previous one
  finished, and the kind of server found at an address is remembered for up to five minutes.
- **Loading and unloading models (off by default).** The setting **Allow loading and unloading models**
  is off until you tick it and press SAVE; it is one saved switch for all your Local servers. With it off, a tap on a Board row sends
  no request, and polling is as described above. With it on, a tap on a
  Board row opens a sheet, which offers load and unload only for a llama.cpp router, llama-swap or Ollama server (for any other server it says why not). Opening or refreshing
  the sheet sends read requests: the detection requests above and the list reads `GET /v1/models` or `GET /api/tags`;
  a tap on a grouped row (`LOAD MODEL`, `+N MORE`) checks the configured addresses on the hosts the Board is showing this way. Every action asks first, naming the model
  and the server, and there is no "don't ask again". After you confirm, the app detects the server's kind and reads its
  list again, and sends no load or unload request unless it can confirm the same kind and the same id in the list. The model id sent
  is only one the server just listed, compared exactly; in a JSON body it is written by a JSON writer, and in a
  llama-swap path each part between slashes is percent-encoded (the slashes stay), never joined as raw text. The
  requests are listed in `README.md`: `POST /models/load` and `POST /models/unload` (llama.cpp router),
  `GET /upstream/<id>/health` and `POST /api/models/unload/<id>` (llama-swap), `POST /api/generate` (Ollama). It sends
  no key and follows no redirect; a server whose model list is readable but whose load or unload route answers HTTP
  401 or 403 does so after you confirm, and the sheet says so (the reason is in the server's or proxy's
  log; on llama-swap that answer can come from the model's own server after it was started, so check the Board). A confirmed action is not cancelled by closing the
  sheet or switching the setting off, and while the app stays open it allows one outstanding action request per configured address. The
  requests use the scheme of the address you typed; over `http://` anyone on the network path can read or alter them.
  Anyone who can reach those servers can send the same requests with or without this app, so the setting
  adds no access that the network does not already give; it adds a convenient way to use it. Replies are not stored.
- **Where the requests go.** To the addresses you enter, and you can enter any `http://` or
  `https://` address, including one outside your network; the app has no allow-list. Pressing FIND MY
  SERVERS or SCAN MY NETWORK also sends requests to addresses you did not enter: it opens TCP
  connections to ports 8080, 8081, 1234 and 11434 on `.1` to `.254` of each `/24` the device's active
  private IPv4 addresses are in (skipping the device's own addresses), and sends the same read-only
  `GET` requests to the ports that answer. It runs only when pressed (FIND MY SERVERS, SCAN MY NETWORK
  or SCAN AGAIN). After 30 seconds, on Back, or when the activity stops it is cancelled: it stops starting new
  work and late answers are discarded, but an operation that had already passed its cancellation check can
  still open a connection or send one request. The
  rows it lists are preliminary. ADD BY ADDRESS opens that screen with no scan; typing an address sends
  nothing, and CONTINUE saves the addresses and starts polling them straight away. While a scan runs CONTINUE is
  disabled and the scan button reads STOP SCAN; the selection is final once the scan has ended or been stopped.
- **Redirects, time limits and bodies.** The app does not follow HTTP redirects. Each connect has a 2.5-second
  timeout. Each read has a 2.5-second timeout for status and list requests, 2 minutes for a load on llama-swap or
  Ollama, and 10 seconds for the other load and unload requests; there is no deadline for a whole request. It consumes at most 256 KiB of a
  reply body.
- **No account, no cloud.** There is no hosted backend, analytics, update check or crash reporter in
  the public build. It has no key or token support, so it sends no credentials, and a server that asks for one on its model list offers no loading.
- **Cleartext HTTP is allowed.** The manifest sets `android:usesCleartextTraffic="true"`, so a
  connection to an `http://` address is unencrypted and anyone on the same network path can read or
  alter it. Use an `https://` address where your server offers one.
- **Stored on the device.** The server addresses and settings you choose are saved in the app's private
  settings. Cloud backup is disabled (`allowBackup="false"`); some Android 12 and newer devices may still
  transfer app data directly between devices.
- **Entry points other apps can reach.** The launcher activity is exported, as every launcher icon
  is, and honours one test extra on its start intent in the public build: `demo` shows sample data (badged
  DEMO DATA) instead of your servers, for that run and without writing it to the settings. Other extras
  (such as `forced_intensity`, which overrides the displayed load) are ignored in the public build. The app also
  registers a debug broadcast receiver while it runs, protected by the `DUMP` permission, which is not granted to
  ordinary apps (adb's shell holds it). It handles display test commands such as a simulated event; its
  scene command, which writes a file, does nothing in the public build. The app opens no listening port.

## Verifying a download

Each release lists a `.sha256` file beside the APK. `sha256sum -c` confirms that the APK matches the digest
you downloaded; it does not prove who published either. For the first release, get both files from the
project's official release page and verify the APK's signature. With Android SDK Build Tools installed, run
`apksigner verify --print-certs InferScreen-0.2.0.apk` from the download folder (if `apksigner` is not on
`PATH`, use the one inside a version folder under `$ANDROID_HOME/build-tools/`) and compare
the printed SHA-256 digest with the release certificate's fingerprint:

```
43:00:F2:83:7F:7F:83:B5:2B:DA:88:ED:8D:DE:13:33:9E:7C:B4:D8:40:E6:10:BD:D6:D9:6E:B0:7E:E4:51:7A
```

(`apksigner` prints it without colons, in lower case.) This page ships in the same repository as the APK,
so for a stronger check also compare the fingerprint with one you got through another trusted channel, or
with a trusted earlier APK.

## Reporting a vulnerability

Please report it privately through GitHub: on this repository, open **Security**, then **Report a
vulnerability** ([direct link](../../security/advisories/new)). Do not open a public issue with details. If
the **Report a vulnerability** button is missing, open an issue that says only "security contact
requested", with no details, and a maintainer will arrange a private channel.
