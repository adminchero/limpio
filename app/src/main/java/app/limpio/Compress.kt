package app.limpio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs

private const val PHOTO_QUALITY = 80
private const val MIN_PHOTO = 1_000_000L
private const val MIN_VIDEO = 10_000_000L

/** Con menos ahorro no vale la pena perder calidad. */
fun worthReplacing(before: Long, after: Long) = after in 1..before * 8 / 10

/** Fotos JPG y videos MP4 pesados. Deja fuera Android/ (WhatsApp ya comprime lo suyo) y las carpetas ocultas. */
fun findCompressible(root: File, onFile: () -> Unit = {}): List<Item> =
    root.walkTopDown()
        .onEnter { it == root || (!it.name.startsWith(".") && it != File(root, "Android") && it != File(root, "WhatsApp")) }
        .onEach { onFile() }
        .filter {
            it.isFile && !it.name.startsWith(".") && when (it.extension.lowercase()) {
                "jpg", "jpeg" -> it.length() >= MIN_PHOTO
                "mp4" -> it.length() >= MIN_VIDEO
                else -> false
            }
        }
        .map { Item(it.path, it.length(), it.lastModified()) }
        .toList()

// Fotos

/** Escribe en [output] la foto más liviana, con la misma resolución. Devuelve false si no se puede sin perder algo más. */
fun compressPhoto(file: File, output: File): Boolean {
    val original = file.readBytes()
    // Las fotos con movimiento llevan un video dentro, que se perdería.
    if (original.contains("MotionPhoto")) return false
    val options = BitmapFactory.Options().apply { inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB) }
    val bitmap = try {
        BitmapFactory.decodeByteArray(original, 0, original.size, options)
    } catch (_: OutOfMemoryError) {
        null
    } ?: return false
    val compressed = ByteArrayOutputStream()
    val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, PHOTO_QUALITY, compressed)
    bitmap.recycle()
    if (!ok) return false
    output.writeBytes(withExif(original, compressed.toByteArray()))
    return true
}

private fun ByteArray.contains(text: String): Boolean {
    val wanted = text.toByteArray()
    return (0..size - wanted.size).any { start -> wanted.indices.all { this[start + it] == wanted[it] } }
}

/** Copia a [compressed] la fecha, la ubicación y la orientación de [original], tal como estaban. */
fun withExif(original: ByteArray, compressed: ByteArray): ByteArray {
    fun byte(i: Int) = original[i].toInt() and 255
    var at = 2
    while (at + 10 < original.size && byte(at) == 0xFF && byte(at + 1) != 0xDA) {
        val end = at + 2 + (byte(at + 2) shl 8) + byte(at + 3)
        if (byte(at + 1) == 0xE1 && end <= original.size && String(original, at + 4, 4, Charsets.ISO_8859_1) == "Exif") {
            return compressed.copyOf(2) + original.copyOfRange(at, end) + compressed.copyOfRange(2, compressed.size)
        }
        at = end
    }
    return compressed
}

// Videos

class VideoInfo(val millis: Long, val bitrate: Long, val target: Int, val hasAudio: Boolean) {
    val estimated get() = millis * (target + 128_000L) / 8000
}

/** Devuelve null si está dañado o si es cámara lenta, que perdería fluidez. */
fun videoInfo(file: File): VideoInfo? = try {
    MediaMetadataRetriever().use { reader ->
        reader.setDataSource(file.path)
        fun number(key: Int) = reader.extractMetadata(key)!!.toLong()
        val millis = number(MediaMetadataRetriever.METADATA_KEY_DURATION)
        val frames = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT) * 1000.0 / millis
        val pixels = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH) * number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
        if (frames > 70) null
        else VideoInfo(
            millis, file.length() * 8000 / millis, targetBitrate(pixels, frames),
            reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != null,
        )
    }
} catch (_: Exception) {
    null
}

/** 0,08 bits por punto y cuadro: unos 5 Mbps en Full HD a 30 cuadros. */
fun targetBitrate(pixels: Long, framesPerSecond: Double) = (pixels * framesPerSecond * 0.08).toInt()

/** Usa el codificador del celular, con la misma resolución. Se detiene si [stopped] pasa a ser true. */
@OptIn(UnstableApi::class)
suspend fun compressVideo(
    context: Context, file: File, output: File, onProgress: (Float) -> Unit, stopped: () -> Boolean,
): Boolean {
    val info = videoInfo(file) ?: return false
    val finished = withContext(Dispatchers.Main) {
        val result = CompletableDeferred<Boolean>()
        val encoder = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(info.target).build())
            .build()
        val transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H265)
            .setEncoderFactory(encoder)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    result.complete(true)
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    result.complete(false)
                }
            })
            .build()
        try {
            transformer.start(EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(file))).build(), output.path)
            val progress = ProgressHolder()
            while (!result.isCompleted && !stopped()) {
                if (transformer.getProgress(progress) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(progress.progress / 100f)
                withTimeoutOrNull(300) { result.await() }
            }
            result.isCompleted && result.await()
        } finally {
            if (!result.isCompleted) transformer.cancel()
        }
    }
    if (!finished) return false
    // Antes de cambiar nada se comprueba que el video nuevo esté completo.
    return withContext(Dispatchers.IO) {
        val new = videoInfo(output)
        new != null && abs(new.millis - info.millis) < 1000 && new.hasAudio == info.hasAudio && copyMovieDate(file, output)
    }
}

/** Copia la fecha de grabación, para que la galería no lo muestre como un video de hoy. */
fun copyMovieDate(from: File, to: File): Boolean = RandomAccessFile(from, "r").use { source ->
    RandomAccessFile(to, "rw").use { target ->
        val date = source.movieDate() ?: return false
        val place = target.movieHeader() ?: return false
        target.seek(place)
        val long = target.readInt() ushr 24 == 1
        repeat(2) { if (long) target.writeLong(date) else target.writeInt(date.toInt()) } // Creación y modificación.
        true
    }
}

fun RandomAccessFile.movieDate(): Long? {
    seek(movieHeader() ?: return null)
    return if (readInt() ushr 24 == 1) readLong() else readInt().toLong() and 0xFFFFFFFFL
}

/** Posición del contenido de moov/mvhd, donde un MP4 guarda su fecha. */
private fun RandomAccessFile.movieHeader(): Long? {
    var at = 0L
    var end = length()
    while (at + 8 <= end) {
        seek(at)
        val short = readInt().toLong() and 0xFFFFFFFFL
        val type = ByteArray(4).also { readFully(it) }.toString(Charsets.ISO_8859_1)
        val header = if (short == 1L) 16 else 8
        val size = when (short) {
            1L -> readLong()
            0L -> end - at
            else -> short
        }
        if (size < header) return null
        when (type) {
            "mvhd" -> return at + header
            "moov" -> {
                end = at + size
                at += header
            }
            else -> at += size
        }
    }
    return null
}
