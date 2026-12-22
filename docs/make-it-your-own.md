# Making it your own

InferScreen was built as one person's panel for one set of machines. The public build, flavor `open`,
is the generic part: it watches your own llama.cpp, Ollama, llama-swap and LM Studio servers and needs nothing
else. This file says how to point it at them and what it can and cannot show.

## The shape of the thing

**The app is a client.** It polls the servers you give it with `GET` requests and renders the
answers. It discovers nothing unless you press FIND MY SERVERS or SCAN MY NETWORK. Polling has no
request meant to load, unload or start a model, and it never calls llama.cpp's `/slots`, which would wake a sleeping server.

```
monitoring:  your llama.cpp / Ollama / llama-swap / LM Studio  <--GET--  the app  -->  the screen
```

Loading or unloading a model from the Board is a separate path, off by default, that you switch on in settings:
see [Loading models](../README.md#loading-models-off-by-default) in the top-level README.

## The ways to start

There are two ways to start, and they are alternatives, not a sequence: the demo (way 1) or your own servers on
the welcome screen (way 2). Choosing the demo ends the first run, and the welcome screen does not come back;
afterwards your servers go in through settings (below).

## Way 1: see it run first

Press **SEE THE DEMO** on the welcome screen. It renders bundled sample data (two made-up hosts,
`host-a` and `host-b`) with no network, and the screen wears a **DEMO DATA** badge. Settings >
SOURCE > **Demo** does the same later. To move from the demo to your servers: touch the screen, tap the gear,
choose SOURCE > **Local servers**, type the addresses and press **SAVE**. The screen clears to no data when the
source changes, and fills with your own hosts when the first answer arrives.

## Way 2: first run on your network

With nothing configured the build opens a welcome screen with three buttons. **FIND MY SERVERS**
starts a scan only when you press it. For each private IPv4 address the device has on an active
network interface (10/8, 172.16/12, 192.168/16) it takes that address's `/24`, whatever the real
network size, and tries every address from `.1` to `.254` except the device's own, on ports 8080,
8081, 1234 and 11434: a TCP connect first (up to 0.4 seconds), then read-only `GET` requests only to the
ports that answered. After 30 seconds, on Back, or when the app stops, the scan is cancelled: it stops starting new work, late
answers are discarded, and an operation that had already passed its cancellation check can still open a
connection or send one request (each connect and read waits up to 2.5 seconds). Only llama.cpp, Ollama, llama-swap and LM Studio servers
are listed, with a first guess at what each can show; a row can appear even if a status route later
fails or returns something the app cannot use. Rows start ticked. While the scan runs **CONTINUE** is disabled
and the scan button reads **STOP SCAN**; wait for the scan to finish, or press **STOP SCAN** (same as Back: no new
work starts). Then untick any row you do not want, review any typed address, and press **CONTINUE**. Nothing
is added to the list after the scan has ended or stopped.
**ADD BY ADDRESS** opens the same screen with no scan: opening it and typing an address sends nothing.
**CONTINUE** saves the addresses and immediately starts polling them. The subnet scan starts only if
you press **SCAN MY NETWORK** there. Settings stay the way to change any of it later, and on an
already configured install the welcome screen does not come back: use the gear.

## Pointing it at your servers (settings)

In settings choose **SOURCE: Local servers** and enter one or more servers, separated by commas or
new lines, each `http://host:port` with an optional `=label`, up to 12:

```
http://10.0.1.50:8080=desk, http://10.0.1.50:11434
```

Enter `http://host[:port]` or `https://host[:port]`, optionally followed by `=label`. The port
defaults to 80 for `http` and 443 for `https`; the scan only uses `http`. Four kinds of server are
recognised automatically, one address each: llama.cpp (`llama-server`), Ollama, llama-swap and LM Studio. You
never say which; the app asks `/running` first (llama-swap's own route), then `/api/version`
(Ollama), and treats a `404` on `/running`, or a `200` that is not llama-swap's list, as "not
llama-swap" and carries on, taking anything that is not Ollama for llama.cpp, unless `/v1/models` is not llama.cpp's list and `/api/v0/models` is LM Studio's (every entry has an `id` and a `state`). LM Studio answers HTTP 200 to every path, with an error body on the unknown ones, so a 200 alone proves nothing there. Any other answer on
`/running` (for example `401` or `500`) stops the detection and the seat is unknown.
Once it knows the kind it asks only that kind's paths: llama.cpp gets `/v1/models`, and `/props` and
`/metrics` only when that cycle's `/v1/models` list says `"owned_by":"llamacpp"` (never `/slots`, which wakes a
sleeping server); a server that answers `/v1/models` without saying so is not asked `/props` or `/metrics` and, after
detection, gets `/v1/models` only; Ollama gets `/api/ps`; llama-swap gets `/running`; LM Studio gets `/api/v0/models` and nothing else. Each cycle starts five seconds after
the previous one finished. The kind is detected again on the first poll after five minutes, or sooner when
the main request returns anything other than HTTP 200 or 503, so replacing one server with another on
the same port is noticed. Nothing it was not told is invented: a value the server
did not give is blank, not zero.

| Server says | Seat shows |
|---|---|
| model listed (llama.cpp, one model) or loaded (Ollama, llama-swap, LM Studio) | SERVING, with the model name |
| llama.cpp router mode: a model whose status is `loaded` | SERVING, one seat per loaded model |
| llama.cpp router mode: status `loading`, or any value containing `load` other than exactly `loaded` or `unloaded` (such as `unloading`) | LOADING |
| llama.cpp router mode: status `unloaded` | no seat; if no model has a seat at all, one EMPTY seat |
| llama.cpp router mode: any other status | unknown, never SERVING |
| llama-swap model still starting | LOADING |
| LM Studio model with state `loaded` / `loading` | SERVING / LOADING, one seat per model |
| LM Studio model with state `not-loaded` or `unloaded` | no seat; if no model has a seat at all, one EMPTY seat |
| LM Studio model with any other state | unknown, never SERVING (reason `LM Studio: state <value>`) |
| HTTP 503 on `/v1/models` (llama.cpp loading a model) | LOADING. llama.cpp answers 503 to every route while it loads, `/running` first: the app then asks `/v1/models`, and does not remember the kind, so the next poll detects again |
| HTTP 503 on `/running`, then anything but llama.cpp's own list or 503 on `/v1/models` | unknown |
| connection refused | EMPTY (nothing is serving there) |
| empty model list | EMPTY |
| timeout (connect and read each wait up to 2.5 s) | UNREACHABLE (cannot tell); if every server times out, the whole feed shows as unavailable |
| a model list that does not say it is llama.cpp's | unknown, "unrecognised server" |
| anything else, including HTTP 401 or 403 | unknown |

llama.cpp router mode (a `/v1/models` list in which entries carry a status) is supported: it shows the models
that are loaded, one seat each, and the app does not ask `/props` or `/metrics` there, because the router's
answers do not describe a loaded model. A single-model llama.cpp server gives one seat per address. Ollama, llama-swap and LM Studio show which models are loaded, one seat per model, and no slot, busy or speed numbers: the app does not read them from those servers. LM Studio serves only this computer unless its "Serve on Local Network" setting is on; turn it on so the phone can reach it. Its `/v1/models` lists every downloaded model, loaded or not, so the app reads `/api/v0/models`, whose `state` says which are loaded. A
llama-swap model is SERVING when its state is `ready` and LOADING while it is `starting`. For llama.cpp,
`/props` gives the slot count, and `/metrics` (`requests_processing`) gives the busy slots. A server that `/props`
reports as asleep (idle sleep, `is_sleeping`) is shown as an empty seat with the reason `asleep (idle)`, is not asked
`/metrics`, and is left asleep.
`/metrics` needs `llama-server --metrics`; with it the seat also shows a decode rate (decode calls per
second between two readings), which is left out until there are two readings and whenever the counter
goes down, for example after the server restarts. The slot count (`/props`) and the busy count and rate (`/metrics`) are
separate: either can be present without the other. There are no temperatures or memory pools from this
source, and the load gauge stays off: it has no calibrated ceiling to measure against. A server that
asks for a key (HTTP 401 or 403) is shown as unknown: keys are not supported yet.

## What the screen draws for a problem

The app keeps a reason with every seat (`HTTP 401`, `timed out`, `unrecognised server`), but **the screen does not draw
that text**: only the state is drawn. On the **Board**: `SERVING` and `LOADING` rows, one `NO MODEL` row
for servers with nothing loaded (it reads `LOAD MODEL` once loading is switched on), `DOWN` for a server that did not answer (or `OFF`), and `?` for a seat the app
could not determine (an authentication error, an unsupported reply or an unreadable model list all look
the same). When every endpoint times out the header says `NO SIGNAL`.
To find the exact status, look at the server's or reverse proxy's own log.

## The look

There is one look, the **Board**: a split-flap departure board with a fixed palette, so settings has no look or
theme to choose. It groups empty seats (a server with nothing loaded, loading or unclear) into one row, with their labels beside it (the port, where you gave no label), and may fold extra
rows into `+N MORE`. The source also holds two older looks, Classic and Patchbay, made for a different data feed;
this build does not offer them.

## Running it on other hardware

The `open` build has `minSdk = 26` (Android 8.0) and builds for `arm64-v8a` and `armeabi-v7a`.

## The rule that saves the most time

**Check it on the device.** Unit tests prove the logic, not that the screen looks right. Look at the
panel.
