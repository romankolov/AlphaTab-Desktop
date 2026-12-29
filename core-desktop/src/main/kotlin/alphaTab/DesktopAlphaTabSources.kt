package alphaTab

import alphaTab.collections.DoubleList
import alphaTab.core.ecmaScript.Uint8Array
import alphaTab.model.Track
import java.io.File
import java.io.InputStream
import java.net.URL
import java.nio.file.Path

/**
 * The content of a stream [open] returns, e.g. of a file the app opens itself or of a download.
 * [open] is called off the main thread and the stream is closed afterwards. Two sources are
 * equal when they hold the same function instance.
 */
public fun AlphaTabSource.Companion.open(open: () -> InputStream): AlphaTabSource = platform(open)

/**
 * The content of a file in any format alphaTab reads, see [AlphaTabSource.bytes]. The array must not
 * change afterwards.
 */
public fun AlphaTabSource.Companion.bytes(data: ByteArray): AlphaTabSource = bytes(Uint8Array(data))

/** The file at [url], read and parsed on a background thread. */
public fun AlphaTabSource.Companion.url(url: URL): AlphaTabSource = url(url.toString())

/** The given [file], read and parsed on a background thread. */
public fun AlphaTabSource.Companion.platform(file: File): AlphaTabSource = platform(file as Any)

/** The file at [path], read and parsed on a background thread. */
public fun AlphaTabSource.Companion.platform(path: Path): AlphaTabSource = platform(path as Any)

/**
 * The tracks with the given indexes (`Track.index`), see [TrackSelection.indexes].
 */
public fun TrackSelection.Companion.indexes(vararg indexes: Int): TrackSelection =
    TrackSelection.indexes(indexes.asIterable())

/**
 * The tracks with the given indexes (`Track.index`), see [TrackSelection.indexes].
 */
public fun TrackSelection.Companion.indexes(indexes: Iterable<Int>): TrackSelection =
    TrackSelection.indexes(DoubleList().also { list -> indexes.forEach { list.push(it.toDouble()) } })

/**
 * The given tracks, e.g. tracks picked from `Score.tracks`, see [TrackSelection.tracks].
 */
public fun TrackSelection.Companion.tracks(tracks: Iterable<Track>): TrackSelection =
    TrackSelection.indexes(DoubleList().also { list -> tracks.forEach { list.push(it.index) } })
