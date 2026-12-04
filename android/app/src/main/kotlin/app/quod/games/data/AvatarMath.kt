package app.quod.games.data

import java.io.IOException
import java.io.InputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The arithmetic behind avatar photos, apart from Android's bitmaps so it can be tested on the JVM.
 * It mirrors iOS's `SafeImage` and `AvatarCompressor` (ProfileViews.swift):
 *
 * - **Your own photo** (the picker): refuse a source over [PICK_SOURCE_LIMIT] px a side; decode a
 *   thumbnail of at most [PICK_THUMBNAIL] px; crop the centre square; scale it to at most
 *   [UPLOAD_SIDE] px; JPEG at falling [QUALITIES] until it fits in [UPLOAD_BYTES] (the server takes
 *   up to 256 KB and 1024 px).
 * - **Another player's photo**: never more than [REMOTE_MAX_BYTES] read, refused over
 *   [REMOTE_SOURCE_LIMIT] px a side, and decoded no larger than [REMOTE_MAX_PIXELS].
 */
object AvatarMath {
    const val PICK_SOURCE_LIMIT = 16_384
    const val PICK_THUMBNAIL = 1024
    const val UPLOAD_SIDE = 320
    const val UPLOAD_BYTES = 220_000
    /** The JPEG qualities tried in turn; the last resort after them is [LAST_QUALITY]. */
    val QUALITIES = listOf(85, 72, 58, 45, 32)
    const val LAST_QUALITY = 25

    const val REMOTE_SOURCE_LIMIT = 2048
    const val REMOTE_MAX_PIXELS = 480
    /** Twice the server's 256 KB upload limit: anything bigger is not an avatar it served. */
    const val REMOTE_MAX_BYTES = 512 * 1024

    /** A photo picked from the library can be large, but not unboundedly so. */
    const val PICK_MAX_BYTES = 64 * 1024 * 1024

    /** A header's size is decodable at all: positive, and no side beyond [limit]. */
    fun withinLimit(width: Int, height: Int, limit: Int): Boolean = width in 1..limit && height in 1..limit

    /**
     * The largest power-of-two `inSampleSize` that still leaves the longer side at least [target]
     * pixels, so decoding never allocates much more than the thumbnail needs.
     */
    fun sampleSize(width: Int, height: Int, target: Int): Int {
        val longer = max(width, height)
        if (longer <= target || target <= 0) return 1
        var sample = 1
        while (longer / (sample * 2) >= target) sample *= 2
        return sample
    }

    /** Scale factor (at most 1) that brings the longer side down to [maxSide]. */
    fun fitScale(width: Int, height: Int, maxSide: Int): Float {
        val longer = max(width, height)
        return if (longer <= maxSide) 1f else maxSide.toFloat() / longer
    }

    /** The size [width]×[height] has after [fitScale], each side at least 1. */
    fun fitted(width: Int, height: Int, maxSide: Int): Pair<Int, Int> {
        val scale = fitScale(width, height, maxSide)
        return max(1, (width * scale).roundToInt()) to max(1, (height * scale).roundToInt())
    }

    /** The centred square of a [width]×[height] image: left, top and side. */
    fun centerSquare(width: Int, height: Int): Triple<Int, Int, Int> {
        val side = min(width, height)
        return Triple((width - side) / 2, (height - side) / 2, side)
    }

    /** The side the uploaded square is drawn at: the crop's own side, but no more than [maxSide]. */
    fun uploadSide(cropSide: Int, maxSide: Int = UPLOAD_SIDE): Int = min(cropSide, maxSide)

    /**
     * Compress with each quality in turn and keep the first result within [maxBytes]; if none is,
     * the [LAST_QUALITY] attempt, as iOS falls back to quality 0.25.
     */
    fun firstThatFits(maxBytes: Int = UPLOAD_BYTES, compress: (quality: Int) -> ByteArray?): ByteArray? {
        for (quality in QUALITIES) {
            val data = compress(quality) ?: continue
            if (data.size <= maxBytes) return data
        }
        return compress(LAST_QUALITY)
    }

    /** Read at most [limit] bytes; more than that throws, so a hostile answer can't fill memory. */
    fun readCapped(input: InputStream, limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > limit) throw IOException("More than $limit bytes")
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }
}
