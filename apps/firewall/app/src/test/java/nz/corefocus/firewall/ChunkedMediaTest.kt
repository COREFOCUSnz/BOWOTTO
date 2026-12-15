package nz.corefocus.firewall

import nz.corefocus.firewall.crypto.Crypto
import nz.corefocus.firewall.vault.ChunkedMedia
import nz.corefocus.firewall.vault.VaultFormat
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile

/**
 * Video is stored in sealed chunks so it can be streamed and seeked. Chunking
 * gives up, for free, the guarantee that the pieces are the right ones in the
 * right order - so most of what is asserted here is that guarantee, put back.
 *
 * A small chunk size is used throughout so a few kilobytes exercise many
 * chunk boundaries.
 */
class ChunkedMediaTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val key = Crypto.randomKey()
    private val chunk = 1024

    private fun media(size: Int) = ByteArray(size) { (it * 31 + it / 7).toByte() }

    private class Stored(val file: File, val length: Long, val fileId: ByteArray)

    private fun store(plain: ByteArray, name: String = "m.bin"): Stored {
        val file = folder.newFile(name)
        val id = ChunkedMedia.newFileId()
        val length = file.outputStream().use { ChunkedMedia.encrypt(plain.inputStream(), it, key, id, chunk) }
        return Stored(file, length, id)
    }

    private fun reader(s: Stored, raf: RandomAccessFile, length: Long = s.length, id: ByteArray = s.fileId) =
        ChunkedMedia.Reader(raf, 0, length, key, id, chunk)

    private fun readAll(s: Stored): ByteArray = RandomAccessFile(s.file, "r").use { raf ->
        ByteArrayOutputStream().also { reader(s, raf).copyTo(it) }.toByteArray()
    }

    @Test
    fun `media comes back whole at every awkward size`() {
        // One byte, just under, exactly on and just over a chunk boundary.
        for (size in listOf(1, chunk - 1, chunk, chunk + 1, 3 * chunk, 5 * chunk + 17)) {
            val plain = media(size)
            val stored = store(plain, "m$size.bin")
            assertEquals("plain length for $size", size.toLong(), ChunkedMedia.plainLength(stored.length, chunk))
            assertArrayEquals(plain, readAll(stored))
        }
    }

    /** What a player does: any offset, any length, in any order. */
    @Test
    fun `any range can be read without reading the rest`() {
        val plain = media(7 * chunk + 300)
        val stored = store(plain)
        RandomAccessFile(stored.file, "r").use { raf ->
            val r = reader(stored, raf)
            for ((position, size) in listOf(0 to 10, chunk - 5 to 10, 5 * chunk to 2000, plain.size - 3 to 3, 17 to 4 * chunk)) {
                val buffer = ByteArray(size)
                val read = r.readAt(position.toLong(), buffer, 0, size)
                assertEquals(size, read)
                assertArrayEquals(plain.copyOfRange(position, position + size), buffer)
            }
            // Past the end is the end, not an error.
            assertEquals(-1, r.readAt(plain.size.toLong(), ByteArray(4), 0, 4))
            // A read that runs off the end returns what there is.
            val tail = ByteArray(100)
            assertEquals(20, r.readAt(plain.size - 20L, tail, 0, 100))
        }
    }

    @Test
    fun `the plaintext is not on disk`() {
        val plain = media(4 * chunk)
        val stored = store(plain)
        val raw = stored.file.readBytes()
        assertTrue(indexOf(raw, plain.copyOfRange(100, 164)) < 0)
    }

    @Test
    fun `a flipped byte is caught`() {
        val stored = store(media(3 * chunk))
        val raw = stored.file.readBytes()
        raw[chunk + 200] = (raw[chunk + 200] + 1).toByte()
        stored.file.writeBytes(raw)
        assertRejected(stored)
    }

    @Test
    fun `chunks cannot be reordered`() {
        val stored = store(media(3 * chunk))
        val raw = stored.file.readBytes()
        val size = chunk + ChunkedMedia.OVERHEAD
        val swapped = raw.copyOf()
        System.arraycopy(raw, size, swapped, 0, size)
        System.arraycopy(raw, 0, swapped, size, size)
        stored.file.writeBytes(swapped)
        assertRejected(stored)
    }

    /**
     * Cutting whole chunks off the end leaves every remaining chunk intact and
     * individually valid. Only the last-chunk flag in the AAD notices.
     */
    @Test
    fun `the tail cannot be cut off unnoticed`() {
        val stored = store(media(4 * chunk))
        val size = (chunk + ChunkedMedia.OVERHEAD).toLong()
        val truncated = 2 * size
        RandomAccessFile(stored.file, "rw").use { it.setLength(truncated) }

        RandomAccessFile(stored.file, "r").use { raf ->
            val r = reader(stored, raf, length = truncated)
            try {
                r.copyTo(ByteArrayOutputStream())
                fail("a truncated video was accepted")
            } catch (expected: Exception) {
                // Correct: the new last chunk was not sealed as a last chunk.
            }
        }
    }

    /** A chunk from one file must not open inside another under the same key. */
    @Test
    fun `chunks are bound to their own file`() {
        val a = store(media(2 * chunk), "a.bin")
        val b = store(media(2 * chunk), "b.bin")
        RandomAccessFile(a.file, "r").use { raf ->
            try {
                reader(a, raf, id = b.fileId).copyTo(ByteArrayOutputStream())
                fail("chunks opened under another file's id")
            } catch (expected: Exception) {
                // Correct.
            }
        }
    }

    @Test
    fun `a video file round trips through the container`() {
        val plain = media(6 * chunk + 99)
        val meta = VaultFormat.Meta(
            displayName = "clip.mp4",
            width = 1280,
            height = 720,
            sourceBytes = plain.size.toLong(),
            capturedAtEpochMillis = 1L,
            durationMillis = 4200L,
            fileId = ChunkedMedia.newFileId(),
        )
        val thumbnail = ByteArray(500) { it.toByte() }
        val file = folder.newFile("v.fwl")
        file.outputStream().use {
            VaultFormat.writeVideo(it, key, meta, thumbnail, plain.inputStream(), plain.size.toLong(), chunkSize = chunk)
        }

        RandomAccessFile(file, "r").use { raf ->
            val header = VaultFormat.readHeader(raf)
            assertTrue(header.isVideo)
            assertArrayEquals(thumbnail, VaultFormat.readThumbnail(raf, key, header))

            val read = VaultFormat.readMeta(raf, key, header)
            assertTrue(read.isVideo)
            assertEquals("clip.mp4", read.displayName)
            assertEquals(4200L, read.durationMillis)
            assertArrayEquals(meta.fileId, read.fileId)

            val out = ByteArrayOutputStream()
            VaultFormat.openVideo(raf, key, header, read).copyTo(out)
            assertArrayEquals(plain, out.toByteArray())
        }
    }

    /** Adding video must not change a single byte of how photos are stored. */
    @Test
    fun `photos are still version one`() {
        val file = folder.newFile("p.fwl")
        val meta = VaultFormat.Meta("p.jpg", 10, 10, 3L, 1L)
        file.outputStream().use { VaultFormat.write(it, key, meta, ByteArray(8), ByteArray(64)) }
        RandomAccessFile(file, "r").use { raf ->
            val header = VaultFormat.readHeader(raf)
            assertEquals(VaultFormat.VERSION, header.version)
            assertFalse(header.isVideo)
            assertFalse(VaultFormat.readMeta(raf, key, header).isVideo)
        }
    }

    @Test
    fun `a wrong promised length is refused rather than stored`() {
        val plain = media(2 * chunk)
        val meta = VaultFormat.Meta("c.mp4", 1, 1, 1L, 1L, 1L, ChunkedMedia.newFileId())
        try {
            VaultFormat.writeVideo(ByteArrayOutputStream(), key, meta, ByteArray(4), plain.inputStream(), plain.size + 500L, chunkSize = chunk)
            fail("a header that lies about the media length was written")
        } catch (expected: Exception) {
            // Correct.
        }
    }

    private fun assertRejected(stored: Stored) {
        try {
            readAll(stored)
            fail("tampered media was accepted")
        } catch (expected: Exception) {
            // Correct.
        }
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }
}
