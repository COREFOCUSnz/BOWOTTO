package nz.corefocus.firewall.vault

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encryption for media too large to hold in memory - which is to say, video.
 *
 * A photo is sealed as one AES-GCM blob and decrypted whole. That cannot work
 * for a clip: a minute of 4K is hundreds of megabytes, and GCM will not hand
 * back a single trustworthy byte until it has processed the entire ciphertext,
 * so there would be no seeking and no streaming either.
 *
 * So the media is cut into fixed-size chunks, each sealed on its own:
 *
 *     chunk := nonce (12) || ciphertext (<= chunkSize) || tag (16)
 *
 * and a player can ask for any byte range and have only the chunks covering it
 * decrypted. Each chunk is still authenticated, so tampering is still caught.
 *
 * What chunking gives up for free - and has to be put back by hand - is the
 * guarantee that the chunks are the right ones in the right order. Each
 * chunk's AAD therefore binds three things: a random id for the file, so a
 * chunk cannot be lifted into another file under the same key; its index, so
 * chunks cannot be reordered; and whether it is the last, so the tail cannot
 * be cut off unnoticed.
 */
object ChunkedMedia {

    const val DEFAULT_CHUNK_SIZE = 1024 * 1024
    const val FILE_ID_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val TAG_BYTES = 16
    const val OVERHEAD = NONCE_BYTES + TAG_BYTES

    private val random = SecureRandom()

    fun newFileId(): ByteArray = ByteArray(FILE_ID_BYTES).also(random::nextBytes)

    /** How many plaintext bytes a stored length holds. */
    fun plainLength(storedLength: Long, chunkSize: Int = DEFAULT_CHUNK_SIZE): Long {
        if (storedLength <= 0) return 0
        val chunks = chunkCount(storedLength, chunkSize)
        return storedLength - chunks * OVERHEAD
    }

    fun chunkCount(storedLength: Long, chunkSize: Int = DEFAULT_CHUNK_SIZE): Long {
        val full = (chunkSize + OVERHEAD).toLong()
        return (storedLength + full - 1) / full
    }

    /**
     * Streams [input] to [out] in sealed chunks and returns the number of
     * bytes written. Holds two chunks in memory at most, whatever the size of
     * the source.
     */
    fun encrypt(
        input: InputStream,
        out: OutputStream,
        key: SecretKey,
        fileId: ByteArray,
        chunkSize: Int = DEFAULT_CHUNK_SIZE,
    ): Long {
        require(fileId.size == FILE_ID_BYTES) { "file id must be $FILE_ID_BYTES bytes" }

        var current = ByteArray(chunkSize)
        var next = ByteArray(chunkSize)
        var currentLength = readFully(input, current)
        if (currentLength <= 0) throw IOException("nothing to encrypt")

        var index = 0L
        var written = 0L
        while (true) {
            // Reading one chunk ahead is the only way to know, while writing a
            // chunk, whether it is the last - and that has to go into its AAD.
            val nextLength = readFully(input, next)
            val isLast = nextLength <= 0

            val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BYTES * 8, nonce))
            cipher.updateAAD(aad(fileId, index, isLast))
            val sealed = cipher.doFinal(current, 0, currentLength)

            out.write(nonce)
            out.write(sealed)
            written += nonce.size + sealed.size

            if (isLast) break
            val swap = current
            current = next
            next = swap
            currentLength = nextLength
            index++
        }
        out.flush()
        return written
    }

    private fun readFully(input: InputStream, into: ByteArray): Int {
        var total = 0
        while (total < into.size) {
            val read = input.read(into, total, into.size - total)
            if (read < 0) break
            total += read
        }
        return total
    }

    private fun aad(fileId: ByteArray, index: Long, isLast: Boolean): ByteArray =
        ByteBuffer.allocate(PREFIX.size + FILE_ID_BYTES + 8 + 1)
            .put(PREFIX)
            .put(fileId)
            .putLong(index)
            .put(if (isLast) 1 else 0)
            .array()

    private val PREFIX = "fwl/chunk".toByteArray()

    /**
     * Random access over a chunked section. [readAt] is the shape a media
     * player wants: any offset, any length, as often as it likes.
     *
     * Players read the index at one end of a file and the frames at the other,
     * so a few decrypted chunks are kept rather than one - otherwise the two
     * would evict each other on every read.
     */
    class Reader(
        private val file: RandomAccessFile,
        private val mediaOffset: Long,
        private val storedLength: Long,
        private val key: SecretKey,
        private val fileId: ByteArray,
        private val chunkSize: Int = DEFAULT_CHUNK_SIZE,
    ) {
        val plainLength: Long = plainLength(storedLength, chunkSize)
        private val chunks: Long = chunkCount(storedLength, chunkSize)

        private val cache = object : LinkedHashMap<Long, ByteArray>(CACHED_CHUNKS, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?) =
                size > CACHED_CHUNKS
        }

        /** Returns the number of bytes copied, or -1 at or past the end. */
        @Synchronized
        fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position < 0) throw IOException("negative position")
            if (position >= plainLength) return -1
            if (size == 0) return 0

            var copied = 0
            var at = position
            while (copied < size && at < plainLength) {
                val index = at / chunkSize
                val chunk = chunk(index)
                val within = (at - index * chunkSize).toInt()
                val take = minOf(size - copied, chunk.size - within)
                if (take <= 0) break
                System.arraycopy(chunk, within, buffer, offset + copied, take)
                copied += take
                at += take
            }
            return copied
        }

        /** Copies the whole plaintext to [out]; used to export a video. */
        @Synchronized
        fun copyTo(out: OutputStream) {
            for (index in 0 until chunks) out.write(decrypt(index))
            out.flush()
        }

        private fun chunk(index: Long): ByteArray =
            cache[index] ?: decrypt(index).also { cache[index] = it }

        private fun decrypt(index: Long): ByteArray {
            if (index < 0 || index >= chunks) throw IOException("no such chunk $index")
            val storedChunk = (chunkSize + OVERHEAD).toLong()
            val start = index * storedChunk
            val length = minOf(storedChunk, storedLength - start).toInt()
            if (length <= OVERHEAD) throw IOException("chunk $index is too short to be real")

            val sealed = ByteArray(length)
            file.seek(mediaOffset + start)
            try {
                file.readFully(sealed)
            } catch (e: EOFException) {
                throw IOException("media section is truncated at chunk $index")
            }

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BYTES * 8, sealed, 0, NONCE_BYTES))
            cipher.updateAAD(aad(fileId, index, isLast = index == chunks - 1))
            return cipher.doFinal(sealed, NONCE_BYTES, sealed.size - NONCE_BYTES)
        }

        private companion object {
            const val CACHED_CHUNKS = 3
        }
    }
}
