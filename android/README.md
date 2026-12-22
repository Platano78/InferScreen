# InferScreen: the Android app

The Android app behind InferScreen: a monitor for local llama.cpp, Ollama, llama-swap and LM Studio
servers, written in Kotlin. It reads only, unless the user switches on loading models. What it does and how to use it: the top-level [`README.md`](../README.md).
Settings, server kinds and seat states: [`docs/make-it-your-own.md`](../docs/make-it-your-own.md).

## Build

Requires JDK 17 and an Android SDK with platform 35; the build fetches the build tools it needs once the
SDK licences are accepted. The full path from a bare machine is in the top-level README under
Build from source. Put the SDK path in `android/local.properties` (`sdk.dir=...`) or set `ANDROID_HOME`;
`local.properties` is gitignored and must stay that way. The first Gradle run downloads Gradle 8.11.1 and
resolves the build's plugins and libraries.

```sh
cd android
./gradlew assembleOpenDebug
```

The APK is `app/build/outputs/apk/open/debug/app-open-debug.apk`. Install it with
`adb devices -l` to pick the device, then `adb -s <serial> install -r <that file>`. `adb` is `"$SDK/platform-tools/adb"`, where `SDK` is the path in `ANDROID_HOME` or in `sdk.dir` of `android/local.properties`, unless it is already on your `PATH`. If Android reports a
signature mismatch, the device holds a build signed with another key under the same id, and
reinstalling needs an uninstall that deletes the app's settings: do not do that without meaning to.

Unit tests are a separate command, for after a code change: `./gradlew testOpenDebugUnitTest`.

`./gradlew assembleDebug` builds all three flavors (`open`, `phone`, `echo`); only `open` is the
public app. The source holds code for `phone` and `echo` that talks to services that are not
published; they are not released or supported. `echo` and `open` share the application id
`app.inferscreen`, so they are alternatives, never installed together.

## Signed release

Put `storeFile`, `storePassword`, `keyAlias` and `keyPassword` in a properties file kept outside the
repository (an absolute path for the file, and an absolute path for `storeFile` inside it), then
`INFERSCREEN_SIGNING=/abs/path/signing.properties ./gradlew assembleOpenRelease`
(or pass `-Pinferscreen.signing=/abs/path/signing.properties`). With neither set, release builds
stay unsigned.

## What the public app contains

- Reads `GET` status routes of the servers you enter; see [`SECURITY.md`](../SECURITY.md) for every
  request and permission.
- A demo mode: bundled sample data, always badged DEMO DATA.
- One look, the Board: a split-flap departure board. (The source also holds two older looks, Classic and
  Patchbay, made for a different data feed; this build does not offer them.)
- Honesty rules: a missing reading is shown as unknown, never as `0`; a server that lists models but
  does not say it is llama.cpp's is shown as unrecognised, not guessed at.
