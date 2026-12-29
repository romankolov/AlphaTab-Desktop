# AlphaTab Desktop — alphaTab for JetBrains Compose Desktop

An **unofficial** desktop port of the [alphaTab](https://github.com/CoderLine/alphaTab) music
notation control for **JetBrains Compose for Desktop** (Windows / Linux / macOS). It is not
affiliated with CoderLine, the makers of alphaTab. The score engine is not forked and not
re-implemented: everything platform-agnostic (data model, importers, layout, renderer, MIDI,
synthesizer) comes from the published JVM artifact `net.alphatab:alphaTab-core`, and only the
host/UI glue that the Android control provides is ported to the desktop Compose runtime.

With it you can load scores (`.gp`, `.gpx`, `.gp5`, MusicXML, alphaTex, Capella, TablEdit),
render them with alphaSkia into a Compose `Canvas`, scroll in 2D, seek by click, select a
playback range by long-press-drag, and play them through the built-in AlphaSynth synthesizer
on a real desktop audio device (Java Sound).

> alphaTab is © Daniel Kuschny and Contributors, licensed under MPL-2.0. This port is built
> on alphaTab; see [Licensing](#licensing). The alphaTab logo in rendered scores must stay
> visible (alphaTab's attribution rule) — this library never removes it.

## Quick start

```kotlin
@Composable
fun ScoreScreen() {
    val state = rememberAlphaTabComposeState()
    Column {
        Row {
            Button(onClick = { state.playPause() }) { Text("Play/Pause") }
            Button(onClick = { state.stop() }) { Text("Stop") }
        }
        AlphaTab(
            state = state,
            modifier = Modifier.fillMaxSize(),
            source = AlphaTabSource.platform(File("song.gp"))
        )
    }
}
```

See `sample-desktop` for a runnable app (file open dialog, play/pause/stop, loop, zoom,
layout-mode switch, status line).

## Demo

The sample app playing its built-in demo score ("Midnight Drive" — electric guitar, bass and
drums, generated from alphaTex by alphaTab itself). Recorded headlessly in CI: the
[demo workflow](.github/workflows/demo.yml) launches the sample under Xvfb with `--demo`,
records the screen with ffmpeg while it plays the score and selects a playback range, and
commits the media to `docs/`. Pushes to `main` that touch the app re-record it automatically.

![Demo recording: the playback cursor sweeps across the score, then playback pauses with bars 3–4 selected](docs/demo.gif)

A few seconds into playback (yellow beat/bar cursor):

![Playing](docs/screenshot-playing-start.png)

Further into the song:

![Playing further](docs/screenshot-playing.png)

Paused, with bars 3–4 selected as the playback range (blue):

![Playback range selection](docs/screenshot-range.png)

## Building and running

Requires JDK 17+.

```bash
./gradlew test                       # headless smoke tests (render + playback, no window)
./gradlew :sample-desktop:run        # interactive sample app
./gradlew :sample-desktop:createDistributable   # native app image in sample-desktop/build/compose/binaries
./gradlew :core-desktop:publishToMavenLocal     # the library artifact, for local consumption
```

CI (`.github/workflows/ci.yml`) builds and tests on Linux, Windows and macOS for every push.

## Using the library in your own Compose Desktop app

Gradle (after `publishToMavenLocal`, or from your own published repository):

```kotlin
dependencies {
    implementation("io.github.romankolov:alphatab-compose-desktop:0.1.0")
}
```

The library brings the alphaSkia native libraries for all three operating systems along;
`DesktopEnvironment` loads the one matching the running OS and architecture. That convenience
costs disk space: each OS artifact (`net.alphatab:alphaSkia-linux`, `-windows`, `-macos`)
bundles the JNI library for every architecture of that OS (Linux/Windows: x64, x86, arm64;
macOS: x64, arm64) — about 21 MB of jars in total (the base `alphaSkia` Java API artifact is
only 15 KB), roughly 7 MB per native binary, of which an app shipping for one OS and
architecture needs exactly one. If you ship for one OS only, exclude the other two artifacts
(the sample app does this for the OS it is packaged on):

```kotlin
dependencies {
    implementation("io.github.romankolov:alphatab-compose-desktop:0.1.0") {
        exclude(group = "net.alphatab", module = "alphaSkia-windows")
        exclude(group = "net.alphatab", module = "alphaSkia-macos")
    }
}
```

Public API mirrors the Android control (`alphaTab-compose`):

| Android | Desktop |
| --- | --- |
| `AlphaTabApi(context, settings)` | `DesktopAlphaTabApi(settings)` |
| `rememberAlphaTabComposeState(key, configureSettings)` | same signature |
| `AlphaTab(state, modifier, source, trackSelection, colors, contentPadding)` | same, minus `pauseOnBackground` (no lifecycle on desktop) |
| `AlphaTabComposeState` with `score`, `playerState`, `isReadyForPlayback`, `position`, `playbackRange`, `tracks`, `isRendering`, `error`, `play/pause/playPause/stop/updateSettings` | identical |
| `AlphaTabSource.url/asset/bytes/score/tex/platform`, `AlphaTabSource.Saver`, `TrackSelection.indexes/tracks` | identical; desktop adds `platform(File)`, `platform(Path)`, `url(URL)`, `open { InputStream }` |
| `IEventEmitter(OfT).asFlow()` | identical |

Desktop differences, deliberately:

* **Lifetime.** There is no `ViewModel`/`ViewModelStoreOwner` on desktop.
  `rememberAlphaTabComposeState()` ties the engine to the composition and destroys it
  (`api.destroy()`) when it leaves. For an engine that outlives a window, create
  `DesktopAlphaTabApi` in application state and wrap it in `AlphaTabComposeState(api)`; the
  control then never destroys it, exactly like the Android constructor path.
* **No process-death restore.** Scroll/playback state can still be saved and reapplied
  manually (`AlphaTabViewState` shape kept), but nothing is saved automatically.
* **No pause-on-background.** Desktop windows have no lifecycle stop event; pause yourself
  (e.g. from your window state) if you want it.
* **No audio-focus handling.** There is no Android `AudioFocusHandler` equivalent; playback
  goes to the default (or a selected) Java Sound output device. Output devices can be
  enumerated and selected through `api.enumerateOutputDevices()` etc.
* **Asset sources are classpath resources** (`/scores/song.gp`), falling back to a file of
  that path. The `alphaTab-soundfont` Maven artifact is an Android AAR, so the default
  SoundFont bytes (GeneralUser GS subset, 4.2 MB) are bundled in this library instead, at
  `/alphatab-desktop/default.sf3`. Override with the `alphatab.soundFont.path` system
  property or a classpath resource `/alphaTab/default.sf3`; load your own any time with
  `api.loadSoundFont(...)`.
* **Backing tracks** (embedded audio in scores) play through Java Sound: WAV/AIFF decode out
  of the box; MP3 needs a Java Sound service provider on the classpath (the JDK has none
  built in). Undecodable tracks are skipped with a warning instead of hanging playback.
* On a machine without any audio device (headless server/CI), playback still runs — silently,
  advancing by the wall clock — rather than failing.

Fonts: text is measured with the operating system's fonts by default. Set the
`alphatab.desktop.freeTypeFonts=true` system property to switch alphaSkia to its FreeType
font manager (platform-independent text, used by the tests here and by alphaTab's own JVM
tests). The bundled Bravura music font can be overridden with
`alphatab.desktop.bravura.path`.

## How it works / Strategy A vs B

`alphaTab-core` exposes its hosted-UI seam (`IPlatformFacade`, `PlatformBinding`,
`AlphaTabSurface`, `SurfaceConnection`, …) as Kotlin `internal`, and the Android control
modules compile against it via `friendPaths` (see `packages/kotlin/src/android/build.gradle.kts`
in CoderLine/alphaTab). This project does the same against the **published** jar (Strategy A
of the porting brief): the `alphaTabCoreFriend` configuration resolves
`net.alphatab:alphaTab-core` and every compilation of `:core-desktop` adds it to
`-Xfriend-paths`, so the copied control code (`AlphaTab`, `AlphaTabScroller`, the state
holder shape) compiles verbatim against core's internals and the desktop glue
(`DesktopPlatformFacade`, `DesktopRenderImages`, `DesktopSynthDevice`,
`DesktopBackingTrackSynthOutput`, `DesktopEnvironment`, `DesktopDataSource`) replaces only the
Android platform pieces.

The alternative (Strategy B: rebuild the host on the public low-level
`ScoreLoader`/`ScoreRenderer`/`AlphaSynth` API alone) would have meant reimplementing cursor,
scroll and seek coordination. Strategy A was verified to work against the pinned
`alphaTab-core 1.10.0`, so it is the implementation here. Trade-off: core's internals are a
volatile ABI — this project is pinned to alphaTab **1.10.0** / alphaSkia **4.1.157** and must
be re-verified before bumping.

Pinned versions: Kotlin 2.5.0 (the version alphaTab-core 1.10.0 is built with), Compose
Multiplatform 1.13.0, coroutines 1.11.0, Gradle 9.9.4, JDK 17.

Module map:

```
core-desktop/     the library (published as io.github.romankolov:alphatab-compose-desktop)
  alphaTab/                 DesktopAlphaTabApi, source extensions, EventFlows
  alphaTab/compose/         AlphaTab, AlphaTabComposeState, AlphaTabScroller, colors, savers
  alphaTab/platform/desktop/ facade, environment, render images, data source, backing track
  alphaTab/synth/           DesktopSynthDevice (Java Sound)
  src/main/resources/alphatab-desktop/  Bravura.otf (+ licences), default.sf3 (+ licence)
sample-desktop/   runnable Compose Desktop sample app
```

## Licensing

* This project and alphaTab: **MPL-2.0** (see `LICENSE`).
* Bravura music font (`Bravura.otf`): **SIL Open Font License 1.1** — licence and FONTLOG
  texts ship next to the font in `alphatab-desktop/`.
* Default SoundFont (`default.sf3`): **GeneralUser GS** — licence text ships next to it.
* Rendered scores contain the alphaTab logo; per alphaTab's attribution rules it must remain
  visible. This library does not alter rendered output.

See `THIRD-PARTY-NOTICES.md`.
