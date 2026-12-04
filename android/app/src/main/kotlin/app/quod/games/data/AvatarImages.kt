package app.quod.games.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Decodes images without ever allocating a full-size bitmap: Android's `SafeImage`. The header is
 * read first; anything claiming more than `sourceLimit` pixels a side is refused, and the rest is
 * decoded subsampled, oriented as its EXIF says, and scaled to at most `maxPixels` on its longer side.
 */
object SafeBitmap {
    /** The pixel size the header claims, or null when the bytes are not an image. */
    fun size(data: ByteArray): Pair<Int, Int>? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, options)
        return if (options.outWidth > 0 && options.outHeight > 0) options.outWidth to options.outHeight else null
    }

    fun decode(data: ByteArray, maxPixels: Int, sourceLimit: Int): Bitmap? {
        val (width, height) = size(data) ?: return null
        if (!AvatarMath.withinLimit(width, height, sourceLimit)) return null
        val options = BitmapFactory.Options().apply { inSampleSize = AvatarMath.sampleSize(width, height, maxPixels) }
        val decoded = BitmapFactory.decodeByteArray(data, 0, data.size, options) ?: return null
        val oriented = orient(decoded, data)
        val (w, h) = AvatarMath.fitted(oriented.width, oriented.height, maxPixels)
        if (w == oriented.width && h == oriented.height) return oriented
        val scaled = Bitmap.createScaledBitmap(oriented, w, h, true)
        if (scaled !== oriented) oriented.recycle()
        return scaled
    }

    /** Apply the EXIF orientation of a camera JPEG (BitmapFactory ignores it). */
    private fun orient(bitmap: Bitmap, data: ByteArray): Bitmap {
        val orientation = try {
            ExifInterface(ByteArrayInputStream(data)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
            else -> return bitmap
        }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }
}

/** A picked photo made into an avatar upload, as iOS's `AvatarCompressor.prepareJPEG` does. */
object AvatarCompressor {
    /** A centre-cropped square JPEG of at most [maxSide] px and [maxBytes] bytes, or null when the bytes are not a usable image. */
    suspend fun prepareJpeg(data: ByteArray, maxSide: Int = AvatarMath.UPLOAD_SIDE, maxBytes: Int = AvatarMath.UPLOAD_BYTES): ByteArray? =
        withContext(Dispatchers.Default) {
            val thumbnail = SafeBitmap.decode(data, AvatarMath.PICK_THUMBNAIL, AvatarMath.PICK_SOURCE_LIMIT) ?: return@withContext null
            val (left, top, side) = AvatarMath.centerSquare(thumbnail.width, thumbnail.height)
            val target = AvatarMath.uploadSide(side, maxSide)
            val square = Bitmap.createBitmap(target, target, Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(square).apply {
                drawColor(android.graphics.Color.WHITE) // a transparent PNG gets a white ground, as a JPEG must
                drawBitmap(
                    thumbnail,
                    android.graphics.Rect(left, top, left + side, top + side),
                    android.graphics.Rect(0, 0, target, target),
                    android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG),
                )
            }
            thumbnail.recycle()
            val jpeg = AvatarMath.firstThatFits(maxBytes) { quality ->
                ByteArrayOutputStream().use { out ->
                    if (square.compress(Bitmap.CompressFormat.JPEG, quality, out)) out.toByteArray() else null
                }
            }
            square.recycle()
            jpeg
        }
}

/**
 * Avatar photos, decoded for display and kept: iOS's `AvatarImageCache`. Remote photos are fetched
 * once (their URLs carry the version, so they never change), with the limits of [AvatarMath], and
 * kept in memory and on disk under [cacheDir] (the system may clear it; it is never backed up).
 * Use it from the main thread.
 */
class AvatarImages(private val cacheDir: File) {
    private val memory = LruCache<String, ImageBitmap>(64)
    private val inFlight = HashMap<String, CompletableDeferred<ImageBitmap?>>()

    fun cached(url: String): ImageBitmap? = memory.get(url)

    /** Your own photo, just uploaded: show it under its new URL at once. */
    suspend fun store(url: String, data: ByteArray) {
        val image = decodeRemote(data) ?: return
        memory.put(url, image)
        withContext(Dispatchers.IO) { runCatching { diskFile(url).apply { parentFile?.mkdirs() }.writeBytes(data) } }
    }

    /** The photo at [url], or null when it can't be had or isn't a safe image. Concurrent calls share one fetch. */
    suspend fun load(url: String): ImageBitmap? {
        memory.get(url)?.let { return it }
        inFlight[url]?.let { return it.await() }
        val pending = CompletableDeferred<ImageBitmap?>()
        inFlight[url] = pending
        val image = try {
            fetchOrDisk(url)
        } catch (e: kotlinx.coroutines.CancellationException) {
            pending.complete(null)
            inFlight.remove(url)
            throw e
        } catch (_: Exception) {
            null
        }
        if (image != null) memory.put(url, image)
        pending.complete(image)
        inFlight.remove(url)
        return image
    }

    private suspend fun fetchOrDisk(url: String): ImageBitmap? = withContext(Dispatchers.IO) {
        val file = diskFile(url)
        if (file.isFile && file.length() <= AvatarMath.REMOTE_MAX_BYTES) {
            decodeRemote(file.readBytes())?.let { return@withContext it }
            file.delete()
        }
        val data = fetch(url) ?: return@withContext null
        val image = decodeRemote(data) ?: return@withContext null
        runCatching { file.parentFile?.mkdirs(); file.writeBytes(data) }
        image
    }

    private fun fetch(url: String): ByteArray? {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "image/*")
            if (connection.responseCode !in 200..299) return null
            if (connection.contentLengthLong > AvatarMath.REMOTE_MAX_BYTES) return null
            connection.inputStream.use { AvatarMath.readCapped(it, AvatarMath.REMOTE_MAX_BYTES) }
        } finally {
            connection.disconnect()
        }
    }

    private fun decodeRemote(data: ByteArray): ImageBitmap? =
        SafeBitmap.decode(data, AvatarMath.REMOTE_MAX_PIXELS, AvatarMath.REMOTE_SOURCE_LIMIT)?.asImageBitmap()

    private fun diskFile(url: String): File = File(File(cacheDir, "avatars"), cacheKey(url))

    companion object {
        /** A file name for a URL: its SHA-256, so nothing in the URL reaches the file system. */
        fun cacheKey(url: String): String =
            MessageDigest.getInstance("SHA-256").digest(url.encodeToByteArray()).joinToString("") { "%02x".format(it) }
    }
}
