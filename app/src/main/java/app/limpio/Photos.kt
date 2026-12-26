package app.limpio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import kotlin.math.abs

private const val SIDE = 512
private const val HASH_W = 17
private const val HASH_H = 16
private const val MAX_DIFFERENT_BITS = 22 // De 256.
private const val BLURRY_BELOW = 100.0

/** [hash] es null en imágenes casi lisas, que se parecerían a cualquiera. [sharpness] es null si es pequeña. */
class Photo(val item: Item, val width: Int, val height: Int, val hash: LongArray?, val sharpness: Double?)

/** Imagen en grises, un valor de 0 a 255 por punto. */
class Gray(val width: Int, val height: Int, val pixels: IntArray)

fun isScreenshot(path: String) =
    path.contains("screenshot", ignoreCase = true) || path.contains("captura", ignoreCase = true)

fun listPhotos(root: File, kinds: Set<Kind> = setOf(Kind.FOTOS), onFile: () -> Unit = {}): List<Item> {
    val skipped = setOf(File(root, "Android/data"), File(root, "Android/obb"))
    return root.walkTopDown()
        .onEnter { it !in skipped && (it == root || !it.name.startsWith(".")) && !it.name.endsWith("Stickers") }
        .onEach { onFile() }
        .filter { it.isFile && Kind.of(it.name) in kinds && it.extension.lowercase() != "gif" && it.length() > 20_000 }
        .map { Item(it.path, it.length(), it.lastModified()) }
        .toList()
}

/** Devuelve null si el archivo está dañado. */
fun readPhoto(item: Item): Photo? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(item.path, options)
    val (width, height) = options.outWidth to options.outHeight
    val longest = maxOf(width, height)
    if (longest <= 0) return null
    options.inJustDecodeBounds = false
    options.inSampleSize = Integer.highestOneBit((longest / SIDE).coerceAtLeast(1))
    val decoded = BitmapFactory.decodeFile(item.path, options) ?: return null
    val scale = SIDE.toFloat() / maxOf(decoded.width, decoded.height)
    val bitmap = if (scale >= 1) decoded else Bitmap.createScaledBitmap(
        decoded, (decoded.width * scale).toInt().coerceAtLeast(1), (decoded.height * scale).toInt().coerceAtLeast(1), true,
    )
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    for (i in pixels.indices) {
        val p = pixels[i]
        pixels[i] = ((p shr 16 and 255) * 299 + (p shr 8 and 255) * 587 + (p and 255) * 114) / 1000
    }
    val gray = Gray(bitmap.width, bitmap.height, pixels)
    return Photo(item, width, height, hash(gray), if (longest >= 1000) sharpness(gray) else null)
}

/** Resume la imagen en 256 bits: si cada zona es más clara que la de su derecha. */
fun hash(gray: Gray): LongArray? {
    if (gray.width < HASH_W || gray.height < HASH_H) return null
    val sums = LongArray(HASH_W * HASH_H)
    val counts = IntArray(HASH_W * HASH_H)
    for (y in 0 until gray.height) for (x in 0 until gray.width) {
        val cell = y * HASH_H / gray.height * HASH_W + x * HASH_W / gray.width
        sums[cell] += gray.pixels[y * gray.width + x].toLong()
        counts[cell]++
    }
    val cells = IntArray(sums.size) { (sums[it] / counts[it]).toInt() }
    if (cells.max() - cells.min() < 30) return null
    val bits = LongArray(4)
    for (y in 0 until HASH_H) for (x in 0 until HASH_W - 1) {
        val bit = y * (HASH_W - 1) + x
        if (cells[y * HASH_W + x] > cells[y * HASH_W + x + 1]) bits[bit / 64] = bits[bit / 64] or (1L shl bit % 64)
    }
    return bits
}

/** Nitidez de la zona más nítida, para no confundir un fondo desenfocado a propósito con una foto movida. */
fun sharpness(gray: Gray, tiles: Int = 4): Double {
    var best = 0.0
    for (ty in 0 until tiles) for (tx in 0 until tiles) {
        var sum = 0.0
        var squares = 0.0
        var n = 0
        for (y in maxOf(1, ty * gray.height / tiles) until minOf(gray.height - 1, (ty + 1) * gray.height / tiles)) {
            for (x in maxOf(1, tx * gray.width / tiles) until minOf(gray.width - 1, (tx + 1) * gray.width / tiles)) {
                val i = y * gray.width + x
                val p = gray.pixels
                val edge = 4 * p[i] - p[i - 1] - p[i + 1] - p[i - gray.width] - p[i + gray.width]
                sum += edge
                squares += edge.toDouble() * edge
                n++
            }
        }
        if (n > 0) best = maxOf(best, squares / n - (sum / n) * (sum / n))
    }
    return best
}

private fun alike(a: Photo, b: Photo): Boolean {
    val x = a.hash!!
    val y = b.hash!!
    var different = 0
    for (i in x.indices) different += java.lang.Long.bitCount(x[i] xor y[i])
    return different <= MAX_DIFFERENT_BITS &&
        abs(a.width.toDouble() / a.height - b.width.toDouble() / b.height) < 0.05
}

/** En cada grupo la primera es la de mayor resolución y las demás se parecen a ella. */
fun similarPhotos(photos: List<Photo>): List<ItemGroup> {
    val groups = mutableListOf<MutableList<Photo>>()
    photos.filter { it.hash != null && !isScreenshot(it.item.path) }
        .sortedWith(compareByDescending<Photo> { it.width.toLong() * it.height }.thenByDescending { it.item.size })
        .forEach { photo ->
            val group = groups.find { alike(it.first(), photo) }
            if (group != null) group += photo else groups += mutableListOf(photo)
        }
    return groups.filter { it.size > 1 }
        .map { group -> ItemGroup(group.first().item.path, "${group.size} parecidas", "", group.map { it.item }) }
        .sortedByDescending { group -> group.items.drop(1).sumOf { it.size } }
}

/** De la más borrosa a la menos. */
fun blurryPhotos(photos: List<Photo>): List<ItemGroup> = oneGroup("Borrosas", photos
    .filter { it.sharpness != null && it.sharpness < BLURRY_BELOW && !isScreenshot(it.item.path) }
    .sortedBy { it.sharpness }.map { it.item })

/** De la más antigua a la más reciente. */
fun screenshots(photos: List<Photo>): List<ItemGroup> =
    oneGroup("Capturas", photos.map { it.item }.filter { isScreenshot(it.path) }.sortedBy { it.modified })

private fun oneGroup(title: String, items: List<Item>) =
    if (items.isEmpty()) emptyList() else listOf(ItemGroup(title, title, "", items))
