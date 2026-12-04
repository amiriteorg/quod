package app.quod.games.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

class AvatarMathTest {
    @Test fun sourcesBeyondTheLimitAreRefused() {
        assertTrue(AvatarMath.withinLimit(4032, 3024, AvatarMath.PICK_SOURCE_LIMIT))
        assertFalse(AvatarMath.withinLimit(40_000, 40_000, AvatarMath.PICK_SOURCE_LIMIT))
        assertFalse(AvatarMath.withinLimit(0, 10, AvatarMath.PICK_SOURCE_LIMIT))
        assertTrue(AvatarMath.withinLimit(2048, 2048, AvatarMath.REMOTE_SOURCE_LIMIT))
        assertFalse(AvatarMath.withinLimit(2049, 10, AvatarMath.REMOTE_SOURCE_LIMIT))
    }

    @Test fun subsamplingNeverGoesBelowTheTarget() {
        assertEquals(1, AvatarMath.sampleSize(800, 600, 1024))
        assertEquals(1, AvatarMath.sampleSize(1024, 1024, 1024))
        assertEquals(2, AvatarMath.sampleSize(2048, 1536, 1024))
        // A 48 MP photo (8064 px wide) decodes at an eighth: 1008 px would be under, so a quarter.
        assertEquals(4, AvatarMath.sampleSize(8064, 6048, 1024))
        assertTrue(8064 / AvatarMath.sampleSize(8064, 6048, 1024) >= 1024)
        assertEquals(4, AvatarMath.sampleSize(2048, 2048, 480))
    }

    @Test fun fittingKeepsTheAspectAndNeverEnlarges() {
        assertEquals(1024 to 768, AvatarMath.fitted(4032, 3024, 1024))
        assertEquals(300 to 200, AvatarMath.fitted(300, 200, 1024))
        assertEquals(1 to 480, AvatarMath.fitted(1, 2000, 480))
    }

    @Test fun theCropIsTheCentredSquare() {
        assertEquals(Triple(128, 0, 768), AvatarMath.centerSquare(1024, 768))
        assertEquals(Triple(0, 100, 300), AvatarMath.centerSquare(300, 500))
        assertEquals(320, AvatarMath.uploadSide(768))
        assertEquals(200, AvatarMath.uploadSide(200))
    }

    @Test fun theUploadIsTheFirstQualityThatFits() {
        val tried = ArrayList<Int>()
        val data = AvatarMath.firstThatFits(1000) { q -> tried += q; ByteArray(if (q >= 58) 5000 else 900) }
        assertEquals(listOf(85, 72, 58, 45), tried)
        assertEquals(900, data!!.size)
        val fallback = AvatarMath.firstThatFits(10) { q -> ByteArray(q) }
        assertEquals(AvatarMath.LAST_QUALITY, fallback!!.size)
    }

    @Test fun theUploadLimitsAreWithinTheServers() {
        assertTrue(AvatarMath.UPLOAD_BYTES <= 256 * 1024)
        assertTrue(AvatarMath.UPLOAD_SIDE <= 1024)
        assertTrue(AvatarMath.PICK_THUMBNAIL <= 1024)
    }

    @Test fun readingStopsPastTheCap() {
        val small = ByteArray(1000) { it.toByte() }
        assertArrayEquals(small, AvatarMath.readCapped(ByteArrayInputStream(small), 1000))
        try {
            AvatarMath.readCapped(ByteArrayInputStream(ByteArray(1001)), 1000)
            fail("read past the cap")
        } catch (_: IOException) {
        }
    }

    @Test fun cacheFileNamesAreHashes() {
        val name = AvatarImages.cacheKey("http://10.0.2.2:8787/v1/users/ada/avatar?v=../../x")
        assertEquals(64, name.length)
        assertTrue(name.all { it in '0'..'9' || it in 'a'..'f' })
    }
}
