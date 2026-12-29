package alphaTab.desktop.sample

import alphaTab.AlphaTabSource
import alphaTab.LayoutMode
import alphaTab.compose.AlphaTab
import alphaTab.compose.rememberAlphaTabComposeState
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
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

/**
 * A small desktop app on the alphaTab Compose control: opens score files (Guitar Pro,
 * MusicXML, alphaTex, Capella, TablEdit), plays them through the synthesizer and lets the
 * user seek by clicking, select a playback range by long-press-dragging, zoom and switch
 * the layout mode. It starts with a built-in alphaTex demo so it shows a score right away.
 */
fun main() = application {
    val windowState = rememberWindowState(width = 1280.dp, height = 800.dp)
    Window(
        onCloseRequest = ::exitApplication,
        title = "alphaTab Desktop (Compose) - sample",
        state = windowState
    ) {
        MaterialTheme {
            Sample()
        }
    }
}

@androidx.compose.runtime.Composable
private fun Sample() {
    val state = rememberAlphaTabComposeState()
    var source by remember { mutableStateOf<AlphaTabSource?>(AlphaTabSource.tex(DEMO_TEX)) }
    var scale by remember { mutableDoubleStateOf(1.0) }
    var layoutMode by remember { mutableStateOf(LayoutMode.Page) }
    var looping by remember { mutableStateOf(false) }

    val score by state.score.collectAsState()
    val playerState by state.playerState.collectAsState()
    val isReady by state.isReadyForPlayback.collectAsState()
    val error by state.error.collectAsState()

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
            contentPadding = PaddingValues(16.dp)
        )
    }
}

private val DEMO_TEX = """
    \title AlphaTab Desktop Demo
    \artist Unofficial Compose Desktop port
    \tempo 112
    .
    0.6.4 2.5.4 4.4.4 5.3.4 | 7.2.4 5.3.4 3.4.4 2.5.4
""".trimIndent()
