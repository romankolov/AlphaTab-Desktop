package alphaTab.desktop.sample

import alphaTab.AlphaTabSource
import alphaTab.LayoutMode
import alphaTab.TrackSelection
import alphaTab.compose.AlphaTab
import alphaTab.compose.rememberAlphaTabComposeState
import alphaTab.synth.PlaybackRange
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.delay
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

/**
 * A small desktop app on the alphaTab Compose control: opens score files (Guitar Pro,
 * MusicXML, alphaTex, Capella, TablEdit), plays them through the synthesizer and lets the
 * user seek by clicking, select a playback range by long-press-dragging, zoom and switch
 * the layout mode. It starts with a built-in alphaTex demo so it shows a score right away.
 *
 * `--demo` runs a scripted showcase (used by the CI demo recording): the built-in demo
 * score starts playing as soon as the player is ready, and after a few bars it pauses
 * and highlights a playback range, so a screen recording shows render, playback cursor
 * and range selection without any interaction.
 */
fun main(args: Array<String>) = application {
    val demo = args.contains("--demo")
    val windowState = rememberWindowState(
        width = if (demo) 1600.dp else 1280.dp,
        height = if (demo) 1000.dp else 800.dp
    )
    Window(
        onCloseRequest = ::exitApplication,
        title = "alphaTab Desktop (Compose) - sample",
        state = windowState
    ) {
        MaterialTheme {
            Sample(demo)
        }
    }
}

@Composable
private fun Sample(demo: Boolean) {
    val state = rememberAlphaTabComposeState()
    var source by remember { mutableStateOf<AlphaTabSource?>(AlphaTabSource.tex(DEMO_TEX)) }
    var scale by remember { mutableDoubleStateOf(1.0) }
    var layoutMode by remember { mutableStateOf(LayoutMode.Page) }
    var looping by remember { mutableStateOf(false) }

    val score by state.score.collectAsState()
    val playerState by state.playerState.collectAsState()
    val isReady by state.isReadyForPlayback.collectAsState()
    val error by state.error.collectAsState()

    // Demo script: start playback once the player is ready, then pause after a few bars
    // and highlight bars 3-4 as the playback range (960 ticks per quarter, 4/4 here).
    var demoStarted by remember { mutableStateOf(false) }
    LaunchedEffect(isReady) {
        if (demo && isReady && !demoStarted) {
            demoStarted = true
            while (!state.api.play()) {
                delay(200)
            }
        }
    }
    LaunchedEffect(Unit) {
        if (demo) {
            delay(12_000)
            state.pause()
            state.api.playbackRange = PlaybackRange().apply {
                startTick = 7680.0
                endTick = 15360.0
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(onClick = {
                val chooser = JFileChooser().apply {
                    dialogTitle = "Open score"
                    fileFilter = FileNameExtensionFilter(
                        "Scores (Guitar Pro, MusicXML, alphaTex, Capella, TablEdit)",
                        "gp", "gpx", "gp3", "gp4", "gp5", "gp7", "musicxml", "mxl", "xml", "capx", "tef", "alphatex"
                    )
                }
                if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                    source = AlphaTabSource.platform(chooser.selectedFile)
                }
            }) {
                Text("Open…")
            }
            Spacer(Modifier.width(8.dp))
            Button(onClick = { state.playPause() }) {
                Text(if (playerState == alphaTab.synth.PlayerState.Playing) "Pause" else "Play")
            }
            Spacer(Modifier.width(4.dp))
            TextButton(onClick = { state.stop() }) {
                Text("Stop")
            }
            Spacer(Modifier.width(4.dp))
            TextButton(onClick = {
                looping = !looping
                state.api.isLooping = looping
            }) {
                Text(if (looping) "Loop: on" else "Loop")
            }
            Spacer(Modifier.width(4.dp))
            TextButton(onClick = {
                scale = (scale - 0.1).coerceAtLeast(0.3)
                state.updateSettings { display.scale = scale }
            }) {
                Text("Zoom −")
            }
            TextButton(onClick = {
                scale = (scale + 0.1).coerceAtMost(3.0)
                state.updateSettings { display.scale = scale }
            }) {
                Text("Zoom +")
            }
            Spacer(Modifier.width(4.dp))
            TextButton(onClick = {
                layoutMode = if (layoutMode == LayoutMode.Page) LayoutMode.Horizontal else LayoutMode.Page
                val mode = layoutMode
                state.updateSettings { display.layoutMode = mode }
            }) {
                Text(if (layoutMode == LayoutMode.Page) "Layout: page" else "Layout: horizontal")
            }
        }

        val status = buildString {
            append(playerState.name)
            if (isReady) append(" · ready") else append(" · loading player…")
            val title = score?.title
            if (!title.isNullOrBlank()) {
                append(" · ")
                append(title)
                val artist = score?.artist
                if (!artist.isNullOrBlank()) {
                    append(" — ")
                    append(artist)
                }
            }
            val scaleText = "%.1f".format(scale)
            append(" · zoom ")
            append(scaleText)
        }
        Text(
            text = if (error != null) "$status · ${error?.message}" else status,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.bodySmall
        )

        AlphaTab(
            state = state,
            modifier = Modifier.fillMaxSize(),
            source = source,
            trackSelection = TrackSelection.all,
            contentPadding = PaddingValues(16.dp)
        )
    }
}

// A small three-track rock groove (electric guitar, bass, drums) in alphaTex: quoted
// metadata values, three `\track` sections, a 4-string bass tuning and a percussion
// track by articulation numbers (36 kick, 38 snare, 42/46 hi-hats, 49 crash).
private val DEMO_TEX = """
    \title "Midnight Drive"
    \artist "The Compose Cats"
    \tempo 132
    .
    \track "Electric Guitar"
    (0.6 2.5).8 (0.6 2.5).8 0.6.8 2.6.8 0.6.8 0.6.8 3.6.8 2.6.8 |
    (0.6 2.5).8 (0.6 2.5).8 0.6.8 2.6.8 5.5.8 3.5.8 2.5.8 0.6.8 |
    (3.5 5.4).8 (3.5 5.4).8 3.5.8 5.5.8 3.5.8 3.5.8 5.5.8 7.5.8 |
    (5.4 7.3).8 (5.4 7.3).8 5.4.8 7.4.8 5.4.8 5.4.8 7.4.8 9.4.8 |
    (0.6 2.5).8 (0.6 2.5).8 0.6.8 2.6.8 0.6.8 0.6.8 3.6.8 2.6.8 |
    (0.6 2.5).8 (0.6 2.5).8 0.6.8 2.6.8 5.5.8 3.5.8 2.5.8 0.6.8 |
    (3.6 5.5).8 (3.6 5.5).8 3.6.8 5.6.8 3.6.8 3.6.8 5.6.8 7.6.8 |
    (5.6 7.5).8 (5.6 7.5).8 5.6.8 7.6.8 8.6.8 7.6.8 5.6.4
    \track "Bass Guitar"
    \staff{score tabs} \tuning G2 D2 A1 E1
    0.4.8 0.4.8 0.4.8 2.4.8 0.4.8 0.4.8 3.4.8 2.4.8 |
    0.4.8 0.4.8 0.4.8 2.4.8 0.4.8 0.4.8 5.4.8 3.4.8 |
    3.3.8 3.3.8 3.3.8 5.3.8 3.3.8 3.3.8 7.3.8 5.3.8 |
    5.3.8 5.3.8 5.3.8 7.3.8 5.3.8 5.3.8 9.3.8 7.3.8 |
    0.4.8 0.4.8 0.4.8 2.4.8 0.4.8 0.4.8 3.4.8 2.4.8 |
    0.4.8 0.4.8 0.4.8 2.4.8 0.4.8 0.4.8 5.4.8 3.4.8 |
    3.4.8 3.4.8 3.4.8 5.4.8 3.4.8 3.4.8 7.4.8 5.4.8 |
    5.4.8 5.4.8 5.4.8 7.4.8 8.4.8 7.4.8 5.4.4
    \track "Drums" \instrument "percussion"
    49.4 (36 42).8 42.8 (38 42).8 42.8 (36 42).8 42.8 |
    (36 42).8 42.8 (38 42).8 42.8 (36 42).8 38.8 (36 38).8 42.8 |
    (36 42).8 42.8 (38 42).8 42.8 (36 42).8 42.8 (38 42).8 38.8 |
    (36 42).8 42.8 (38 42).8 42.8 (36 42).8 42.8 (38 42).8 46.8 |
    49.4 (36 42).8 42.8 (38 42).8 42.8 (36 42).8 42.8 |
    (36 42).8 42.8 (38 42).8 42.8 (36 42).8 38.8 (36 38).8 42.8 |
    (36 42).8 42.8 (38 42).8 42.8 (36 42).8 42.8 (38 42).8 38.8 |
    (36 42).8 42.8 (38 42).8 42.8 (36 42).8 42.8 38.8 38.8
""".trimIndent()
