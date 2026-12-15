package nz.corefocus.firewall

import nz.corefocus.firewall.vault.Mp4Scrubber
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

/**
 * The video metadata scrubber, run against a real clip: one second of H.264
 * and AAC written by ffmpeg, tagged with a location, a title that spells the
 * coordinates out, a camera name and a creation time.
 */
class Mp4ScrubberTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun clip(): File {
        val bytes = javaClass.getResourceAsStream("/clip_small.mp4")!!.use { it.readBytes() }
        return folder.newFile("clip.mp4").also { it.writeBytes(bytes) }
    }

    private fun scrub(file: File) = RandomAccessFile(file, "rw").use { Mp4Scrubber.scrub(it) }

    /** The fixture has to be carrying something, or passing means nothing. */
    @Test
    fun `the fixture really is tagged`() {
        val raw = String(clip().readBytes(), Charsets.ISO_8859_1)
        assertTrue(raw.contains("FILMED-AT-41.2865S-174.7762E"))
        assertTrue(raw.contains("FictionalCam"))
        assertTrue(raw.contains("udta"))
    }

    @Test
    fun `location, title and camera are gone after scrubbing`() {
        val file = clip()
        val result = scrub(file)
        assertNotNull("a real MP4 was not recognised", result)
        assertTrue("nothing was scrubbed", result!!.boxesScrubbed > 0)

        val raw = String(file.readBytes(), Charsets.ISO_8859_1)
        assertFalse("the coordinates survived", raw.contains("41.2865"))
        assertFalse("the camera name survived", raw.contains("FictionalCam"))
        assertFalse("a udta box is still there", raw.contains("udta"))
        assertFalse("a 3GPP location box is still there", raw.contains("loci"))
    }

    /**
     * Why boxes are retyped and zeroed rather than cut out: the sample tables
     * hold absolute offsets into the media data. The length must not change
     * and the media data must not move or alter by a single byte.
     */
    @Test
    fun `the file keeps its length and its media data exactly`() {
        val file = clip()
        val before = file.readBytes()
        scrub(file)
        val after = file.readBytes()

        assertEquals(before.size, after.size)
        val mdat = indexOf(before, "mdat".toByteArray())
        assertTrue(mdat > 0)
        assertArrayEquals(
            "the video and audio data changed",
            before.copyOfRange(mdat, before.size),
            after.copyOfRange(mdat, after.size),
        )
        // The sample tables are untouched too.
        val stco = indexOf(before, "stco".toByteArray())
        assertTrue(stco > 0)
        assertArrayEquals(before.copyOfRange(stco, stco + 24), after.copyOfRange(stco, stco + 24))
    }

    @Test
    fun `creation times are cleared in every header`() {
        val file = clip()
        val result = scrub(file)!!
        // One movie header, and a track and media header for each of two tracks.
        assertEquals(5, result.timestampsCleared)

        val after = file.readBytes()
        val mvhd = indexOf(after, "mvhd".toByteArray())
        // type(4) + version/flags(4), then creation and modification, 4 bytes each.
        assertArrayEquals(ByteArray(8), after.copyOfRange(mvhd + 8, mvhd + 16))
    }

    @Test
    fun `scrubbing twice changes nothing more`() {
        val file = clip()
        scrub(file)
        val once = file.readBytes()
        scrub(file)
        assertArrayEquals(once, file.readBytes())
    }

    /** Anything this cannot vouch for must be refused, not stored as clean. */
    @Test
    fun `things that are not mp4 are refused`() {
        val text = folder.newFile("notes.txt").also { it.writeText("this is not a video, it is a note") }
        assertNull(scrub(text))

        val empty = folder.newFile("empty.mp4")
        assertNull(scrub(empty))

        // Starts like an MP4 and then lies about a box size.
        val broken = clip()
        val bytes = broken.readBytes()
        val moov = indexOf(bytes, "moov".toByteArray())
        bytes[moov - 4] = 0x7F
        broken.writeBytes(bytes)
        assertNull(scrub(broken))
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }
}
