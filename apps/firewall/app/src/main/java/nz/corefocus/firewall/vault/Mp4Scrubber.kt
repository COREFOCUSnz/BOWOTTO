package nz.corefocus.firewall.vault

import java.io.RandomAccessFile

/**
 * Removes identifying metadata from an MP4 in place, without touching the
 * video or audio.
 *
 * A phone writes a good deal into a clip besides the picture: GPS coordinates
 * (`moov/udta/©xyz`), device make and model, capture settings, sometimes an
 * XMP packet, and creation times in several headers. None of it is needed to
 * play the file.
 *
 * The obvious way to remove a box is to cut it out - and that breaks the file,
 * because the sample tables hold absolute byte offsets into the media data and
 * every one of them would be wrong by the size of the hole. So nothing is
 * removed. A box to be scrubbed has its type rewritten to `free`, which every
 * player skips, and its contents overwritten with zeros. The file stays the
 * same length, every offset stays true, and the bytes that said where the clip
 * was filmed are gone rather than merely hidden.
 *
 * Works on a [RandomAccessFile], with no Android types, so it is tested on a
 * desktop JVM against a real clip.
 */
object Mp4Scrubber {

    data class Result(val boxesScrubbed: Int, val timestampsCleared: Int)

    private val CONTAINERS = setOf("moov", "trak", "mdia")

    /** Boxes whose whole purpose is description. Scrubbed wherever they sit. */
    private val METADATA = setOf("udta", "meta")

    /**
     * Returns what was scrubbed, or null if this is not an MP4 this walker can
     * trust - in which case the caller must not store the file as though it
     * had been cleaned.
     */
    fun scrub(file: RandomAccessFile): Result? {
        val length = file.length()
        if (length < 16) return null

        var sawFileType = false
        var sawMovie = false
        var scrubbed = 0
        var cleared = 0

        fun walk(start: Long, end: Long, depth: Int): Boolean {
            var at = start
            while (at + 8 <= end) {
                file.seek(at)
                var size = file.readInt().toLong() and 0xFFFFFFFFL
                val type = readType(file)
                var header = 8L
                if (size == 1L) {
                    if (at + 16 > end) return false
                    size = file.readLong()
                    header = 16L
                } else if (size == 0L) {
                    size = end - at
                }
                if (size < header || at + size > end) return false

                val bodyStart = at + header
                val bodyEnd = at + size
                when {
                    depth == 0 && type == "ftyp" -> sawFileType = true

                    // XMP lives in a top-level uuid box, and nothing a player
                    // needs does.
                    depth == 0 && type == "uuid" -> {
                        neutralise(file, at, bodyStart, bodyEnd)
                        scrubbed++
                    }

                    type in METADATA && depth > 0 -> {
                        neutralise(file, at, bodyStart, bodyEnd)
                        scrubbed++
                    }

                    type == "mvhd" || type == "tkhd" || type == "mdhd" -> {
                        if (clearTimes(file, bodyStart, bodyEnd)) cleared++
                    }

                    type in CONTAINERS -> {
                        if (type == "moov") sawMovie = true
                        if (!walk(bodyStart, bodyEnd, depth + 1)) return false
                    }
                }
                at += size
            }
            return true
        }

        if (!walk(0, length, 0)) return null
        if (!sawFileType || !sawMovie) return null
        return Result(scrubbed, cleared)
    }

    private fun readType(file: RandomAccessFile): String {
        val raw = ByteArray(4)
        file.readFully(raw)
        return String(raw, Charsets.ISO_8859_1)
    }

    /** Retypes the box as `free` and zeroes everything inside it. */
    private fun neutralise(file: RandomAccessFile, boxStart: Long, bodyStart: Long, bodyEnd: Long) {
        file.seek(boxStart + 4)
        file.write("free".toByteArray(Charsets.ISO_8859_1))

        val zeros = ByteArray(64 * 1024)
        var at = bodyStart
        file.seek(at)
        while (at < bodyEnd) {
            val chunk = minOf(zeros.size.toLong(), bodyEnd - at).toInt()
            file.write(zeros, 0, chunk)
            at += chunk
        }
    }

    /**
     * Creation and modification times sit straight after the version and flags
     * in all three header boxes: four bytes each in version 0, eight in
     * version 1.
     */
    private fun clearTimes(file: RandomAccessFile, bodyStart: Long, bodyEnd: Long): Boolean {
        if (bodyEnd - bodyStart < 4) return false
        file.seek(bodyStart)
        val version = file.read()
        val width = if (version == 1) 16 else 8
        if (bodyStart + 4 + width > bodyEnd) return false
        file.seek(bodyStart + 4)
        file.write(ByteArray(width))
        return true
    }
}
