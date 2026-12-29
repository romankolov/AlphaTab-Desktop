@file:OptIn(ExperimentalUnsignedTypes::class)

package alphaTab.platform.desktop

import alphaTab.AlphaTabSource
import alphaTab.AlphaTabSourceKind
import alphaTab.core.ecmaScript.Uint8Array
import java.io.File
import java.io.InputStream
import java.net.URL
import java.nio.file.Path

/**
 * The binary data sources `load` and `loadSoundFont` accept on desktop: byte arrays, input
 * streams, functions opening an input stream (`AlphaTabSource.open`), [File]s, [Path]s, [URL]s,
 * URI strings (`http:`, `https:`, `file:` or a plain file path) and asset sources (a classpath
 * resource of the app, else a file of that path). The desktop counterpart of `AndroidDataSource`.
 */
internal object DesktopDataSource {
    private const val TIMEOUT_MILLIS = 30_000

    /**
     * Returns a function reading [data], or `null` if [data] is not a supported source. The
     * returned function may run on any thread; input streams are read (and closed) by it, so
     * callers must not read a passed stream themselves afterwards.
     */
    fun reader(data: Any?): (() -> Uint8Array)? = when (data) {
        is Uint8Array -> {
            { data }
        }

        is ByteArray -> {
            { Uint8Array(data) }
        }

        is UByteArray -> {
            { Uint8Array(data) }
        }

        is File -> {
            { Uint8Array(data.readBytes()) }
        }

        is Path -> {
            { Uint8Array(data.toFile().readBytes()) }
        }

        is URL -> {
            { Uint8Array(readUrl(data)) }
        }

        is InputStream -> {
            { Uint8Array(data.use { it.readBytes() }) }
        }

        is String -> {
            stringReader(data)
        }

        is Function0<*> -> {
            {
                Uint8Array(
                    when (val opened = data()) {
                        is InputStream -> opened.use { it.readBytes() }
                        is ByteArray -> opened
                        is File -> opened.readBytes()
                        is Path -> opened.toFile().readBytes()
                        else -> throw IllegalArgumentException("Unsupported score stream: $opened")
                    }
                )
            }
        }

        is AlphaTabSource -> when (data.kind) {
            AlphaTabSourceKind.Asset -> assetReader(data.value as String)
            AlphaTabSourceKind.Url -> stringReader(data.value as String)
            AlphaTabSourceKind.Bytes -> {
                val bytes = data.value as Uint8Array
                ({ bytes })
            }

            AlphaTabSourceKind.Platform -> reader(data.value)
            else -> null
        }

        else -> null
    }

    /** Whether reading [data] needs I/O (files, network, streams, classpath resources). */
    fun isDeferred(data: Any?): Boolean =
        data is File || data is Path || data is URL || data is String ||
            data is InputStream || data is Function0<*> || data is AlphaTabSource

    private fun stringReader(value: String): (() -> Uint8Array)? {
        val schemeEnd = value.indexOf("://")
        if (schemeEnd > 0) {
            return when (value.substring(0, schemeEnd).lowercase()) {
                "http", "https" -> {
                    { Uint8Array(readUrl(URL(value))) }
                }

                "file" -> {
                    val file = File(URL(value).toURI())
                    ({ Uint8Array(file.readBytes()) })
                }

                else -> null
            }
        }
        if (value.isEmpty()) {
            return null
        }
        // a plain path: taken as written (also keeps Windows drive letters like C:\ intact)
        val file = File(value)
        return { Uint8Array(file.readBytes()) }
    }

    private fun assetReader(path: String): (() -> Uint8Array)? {
        val resource = path.trimStart('/')
        return {
            val stream = DesktopDataSource::class.java.getResourceAsStream("/$resource")
                ?: File(resource).takeIf { it.exists() }?.inputStream()
                ?: throw java.io.FileNotFoundException(
                    "No classpath resource or file found for asset source '$path'"
                )
            Uint8Array(stream.use { it.readBytes() })
        }
    }

    private fun readUrl(url: URL): ByteArray {
        val connection = url.openConnection()
        connection.connectTimeout = TIMEOUT_MILLIS
        connection.readTimeout = TIMEOUT_MILLIS
        return connection.getInputStream().use { it.readBytes() }
    }
}
