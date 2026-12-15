package nz.corefocus.firewall

import nz.corefocus.firewall.vault.JpegMetadata
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * The metadata stripper, tested on bytes rather than on a phone.
 *
 * This matters because of what it replaced. While import re-encoded every
 * photo, losing EXIF was a free side effect. Keeping the original compressed
 * data means the stripping is now deliberate code that can be wrong - and if
 * it is wrong, real GPS coordinates end up in the vault.
 *
 * Being pure byte manipulation, it can be exercised here instead of on an
 * emulator, which is worth something in a project where every fault that
 * reached a phone lived in code only a phone could run.
 */
class JpegMetadataTest {

    private val scan = byteArrayOf(0x12, 0x34, 0x56, 0x78, 0x55.toByte(), 0x00, 0x7F)

    @Test
    fun `an exif segment is removed`() {
        val source = jpeg(
            segment(0xE0, "JFIF\u0000".toByteArray()),
            segment(0xE1, "Exif\u0000\u0000GPS 41.28S 174.77E".toByteArray()),
            segment(0xDB, ByteArray(16) { it.toByte() }),
        )

        val stripped = JpegMetadata.strip(source)!!

        assertTrue("the APP1 marker survived", indexOf(stripped, byteArrayOf(0xFF.toByte(), 0xE1.toByte())) < 0)
        assertTrue("the GPS text survived", indexOf(stripped, "174.77E".toByteArray()) < 0)
        assertTrue("the file did not get smaller", stripped.size < source.size)
    }

    /**
     * The point of the whole exercise. Everything that is not metadata has to
     * come through untouched, or this is just a lossy re-encode with extra
     * steps.
     */
    @Test
    fun `the compressed scan and the image segments are untouched`() {
        val quantisation = ByteArray(16) { (it * 7).toByte() }
        val source = jpeg(
            segment(0xE0, "JFIF\u0000".toByteArray()),
            segment(0xE1, "Exif\u0000\u0000secrets".toByteArray()),
            segment(0xDB, quantisation),
        )

        val stripped = JpegMetadata.strip(source)!!

        // The quantisation table decides how the image decodes; losing it
        // would change the picture.
        assertTrue("the DQT table was lost", indexOf(stripped, quantisation) > 0)
        assertTrue("JFIF was lost", indexOf(stripped, "JFIF".toByteArray()) > 0)
        assertTrue("the scan data was altered", indexOf(stripped, scan) > 0)

        assertEquals(0xFF.toByte(), stripped[0])
        assertEquals(0xD8.toByte(), stripped[1])
        assertEquals(0xFF.toByte(), stripped[stripped.size - 2])
        assertEquals(0xD9.toByte(), stripped[stripped.size - 1])
    }

    /**
     * ICC and Adobe segments describe how colours are to be read. A metadata
     * stripper that drops them would quietly change how photos look.
     */
    @Test
    fun `colour profile segments are kept`() {
        val profile = "ICC_PROFILE\u0000fake colour data".toByteArray()
        val source = jpeg(
            segment(0xE1, "Exif\u0000\u0000drop me".toByteArray()),
            segment(0xE2, profile),
            segment(0xEE, "Adobe".toByteArray()),
        )

        val stripped = JpegMetadata.strip(source)!!

        assertTrue("the ICC profile was dropped", indexOf(stripped, profile) > 0)
        assertTrue("the Adobe segment was dropped", indexOf(stripped, "Adobe".toByteArray()) > 0)
    }

    @Test
    fun `the photoshop block and comments go too`() {
        val source = jpeg(
            segment(0xED, "Photoshop 3.0\u0000captions and credits".toByteArray()),
            segment(0xFE, "a comment naming someone".toByteArray()),
        )

        val stripped = JpegMetadata.strip(source)!!

        assertTrue(indexOf(stripped, "captions".toByteArray()) < 0)
        assertTrue(indexOf(stripped, "naming someone".toByteArray()) < 0)
    }

    /** Nothing to remove means nothing changes, byte for byte. */
    @Test
    fun `a clean jpeg comes back identical`() {
        val source = jpeg(
            segment(0xE0, "JFIF\u0000".toByteArray()),
            segment(0xDB, ByteArray(8) { it.toByte() }),
        )
        assertArrayEquals(source, JpegMetadata.strip(source))
    }

    @Test
    fun `anything that is not a jpeg is refused rather than guessed at`() {
        assertNull(JpegMetadata.strip("this is a text file".toByteArray()))
        assertNull(JpegMetadata.strip(ByteArray(0)))
        assertNull(JpegMetadata.strip(byteArrayOf(0xFF.toByte())))

        // A PNG signature. Storing this as though it were stripped JPEG would
        // put an unexamined file in the vault.
        assertNull(JpegMetadata.strip(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)))
    }

    /**
     * A truncated or lying segment length must not be walked past. Returning
     * null sends the caller to the re-encode path, which is lossy but safe.
     */
    @Test
    fun `a malformed segment is refused`() {
        // Claims a length that runs off the end of the file.
        val liar = ByteArrayOutputStream().apply {
            write(0xFF); write(0xD8)
            write(0xFF); write(0xE0); write(0x7F); write(0xFF)
            write(byteArrayOf(1, 2, 3))
        }.toByteArray()
        assertNull(JpegMetadata.strip(liar))

        // A length of zero would leave the cursor where it was, forever.
        val zeroLength = ByteArrayOutputStream().apply {
            write(0xFF); write(0xD8)
            write(0xFF); write(0xE0); write(0x00); write(0x00)
        }.toByteArray()
        assertNull(JpegMetadata.strip(zeroLength))
    }

    @Test
    fun `looksLikeJpeg only accepts the start of image marker`() {
        assertTrue(JpegMetadata.looksLikeJpeg(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x00)))
        assertTrue(!JpegMetadata.looksLikeJpeg(byteArrayOf(0xFF.toByte(), 0xD9.toByte())))
        assertTrue(!JpegMetadata.looksLikeJpeg(ByteArray(0)))
    }

    // -- fixtures ----------------------------------------------------------

    /** One marker segment: FF, marker, two-byte length counting itself. */
    private fun segment(marker: Int, payload: ByteArray): ByteArray =
        ByteArrayOutputStream().apply {
            val length = payload.size + 2
            write(0xFF)
            write(marker)
            write((length shr 8) and 0xFF)
            write(length and 0xFF)
            write(payload)
        }.toByteArray()

    /** SOI, the given segments, a start-of-scan, the scan data, then EOI. */
    private fun jpeg(vararg segments: ByteArray): ByteArray =
        ByteArrayOutputStream().apply {
            write(0xFF); write(0xD8)
            segments.forEach { write(it) }
            write(segment(0xDA, byteArrayOf(0x01, 0x00)))
            write(scan)
            write(0xFF); write(0xD9)
        }.toByteArray()

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || needle.size > haystack.size) return -1
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }
}
