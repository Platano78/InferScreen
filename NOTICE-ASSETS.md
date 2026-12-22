# Notice: what the app bundles

The MIT licence in `LICENSE` covers InferScreen's own code. The public APK contains these licence texts, in its
assets/licenses folder (the repository paths are given):

| Licence text | What it is |
|---|---|
| `android/app/src/open/assets/licenses/LICENSE-InferScreen-MIT.txt` | InferScreen's own MIT licence (identical to `LICENSE`) |
| `android/app/src/main/assets/licenses/OFL-Barlow.txt` and `android/app/src/main/assets/licenses/OFL-IBMPlex.txt` | the SIL Open Font License 1.1 texts for the two bundled fonts |
| `android/app/src/open/assets/licenses/Apache-2.0.txt` | the Apache License 2.0 text, which covers the libraries listed below |

## Fonts

| Font | Files | Licence text |
|---|---|---|
| Barlow Condensed (Medium, SemiBold), copyright 2017 The Barlow Project Authors | `android/app/src/main/res/font/barlow_condensed_medium.ttf`, `barlow_condensed_semibold.ttf` | `android/app/src/main/assets/licenses/OFL-Barlow.txt` |
| IBM Plex Mono (Regular, Medium), copyright 2017 IBM Corp., Reserved Font Name "Plex" | `android/app/src/main/res/font/ibm_plex_mono_regular.ttf`, `ibm_plex_mono_medium.ttf` | `android/app/src/main/assets/licenses/OFL-IBMPlex.txt` |

## Libraries

The app links AndroidX (core-ktx, appcompat, lifecycle-runtime-ktx) and OkHttp, and what those pull in
(Okio, the Kotlin standard library, kotlinx.coroutines). They are licensed under the Apache License 2.0, whose
text is the Apache-2.0 file above, bundled in the APK. The APK does not carry each library's own NOTICE text, if it has one.
`android/gradle/libs.versions.toml` lists the direct dependencies. To list the resolved components and their
versions, run from `android/`:

```sh
./gradlew :app:dependencies --configuration openReleaseRuntimeClasspath
```

That report names components and versions only. Take each library's licence text and any NOTICE from its own
distribution, and include them with an APK you redistribute.

## Launcher icon

The launcher icon (a split-flap tile showing the letter I on cyan; `android/app/src/open/res/mipmap-*/ic_launcher_background.png` and `docs/media/icon.png`) is AI-generated artwork, made with OpenAI's image model through ChatGPT, and ships with the app.

## Sample data

The demo data (two made-up hosts, `host-a` and `host-b`) is written for this project and is covered by
the MIT licence.
