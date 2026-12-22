# Changelog

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project
adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [0.2.0] - 2026-12-21

First public release: a monitor that talks directly to your local model servers. It reads only, unless you switch on loading.

### Added

- **The `open` build**, the public APK (`InferScreen-0.2.0.apk`, package `app.inferscreen`, Android 8.0
  and newer). It uses Internet access, requests no camera, microphone, Bluetooth or location permission,
  and shows no runtime permission prompt. It carries none of the private art, and a copy of the MIT licence.
- **Local servers as a source, no companion server.** llama.cpp (`llama-server`, including router
  mode, which shows the models that are loaded), Ollama,
  llama-swap and LM Studio (the loaded models, from `GET /api/v0/models`; no slots or speed) are recognised automatically, one address each, and polled with `GET` status requests only;
  polling never calls llama.cpp's `/slots`, which would wake a sleeping server. Up to 12 servers. Each cycle starts five
  seconds after the previous one finished; the kind of each server is detected again on the first poll after
  5 minutes, or sooner when its main request returns something other than HTTP 200 or 503.
- **Requests are limited to what is confirmed.** `/props` and `/metrics` go only to a server whose `/v1/models`
  list says it is llama.cpp's; a server that cannot be identified receives the detection requests and then only
  `/v1/models`. A llama.cpp server that is still loading (HTTP 503 on every route) shows LOADING on the Board, and the
  scan lists it as llama.cpp when its 503 body is llama.cpp's loading error.
- **First run.** A welcome screen with SEE THE DEMO, FIND MY SERVERS and ADD BY ADDRESS. The scan runs
  only when pressed, on the `/24` of each private address the device has, ports 8080, 8081, 1234 and 11434,
  and it is cancelled after 30 seconds (it stops starting new work; an operation already past its check can still send one request). It lists what it recognised with what each server can
  show. While a scan runs CONTINUE is disabled and the scan button reads STOP SCAN; the selection is final once
  the scan has ended or been stopped. ADD BY ADDRESS opens the same screen with no scan.
- **A launcher icon** for the public build: a split-flap tile showing the letter I on cyan (AI-generated artwork, see `NOTICE-ASSETS.md`).
- **The Board**: a split-flap departure board, a row per loaded model (extra rows fold into `+N MORE`).
- **Demo data**, always with a DEMO DATA badge.
- **Loading and unloading models, off by default.** A setting, **Allow loading and unloading models**, lets a tap
  on a Board row open a sheet that loads or unloads a model on llama.cpp router, llama-swap and Ollama servers,
  using each server's own API and no helper service. Every action asks first, and only a model id the server just
  listed is sent. With the setting off, tapping a Board row sends no request. The requests are in `README.md`.

### Also in the source, not released

- Code for the `phone` and `echo` flavors, which talk to services that are not published. They are not
  supported, and the public APK cannot reach what they add.

### Not supported yet

- Servers that ask for a key (HTTP 401 or 403) show as unknown (the reason is kept by the app, but the screen does not draw it).
