package nz.corefocus.firewall.vault

import java.io.ByteArrayOutputStream

/**
 * Removes the metadata segments from a JPEG without touching its pixels.
 *
 * This exists because photo import stopped downsizing. While every import was
 * decoded and re-encoded, losing EXIF was free - a fresh encode simply has no
 * metadata to carry. Keeping the original compressed data means keeping
 * whatever the camera attached to it, so the stripping has to be done on
 * purpose, and it has to be done here rather than by re-encoding, or the
 * losslessness is gone again.
 *
 * A JPEG is a stream of segments: `FF D8` to start, then marker segments, then
 * the entropy-coded scan, then `FF D9`. Dropping the segments that carry
 * metadata and copying the rest byte for byte leaves the compressed image data
 * untouched, so this costs no quality at all - unlike a decode and re-encode,
 * which spends a generation every time.
 *
 * Pure byte manipulation with no Android types, so it is unit tested on a
 * desktop JVM. Worth noting given this project's history: every fault that
 * ever reached a phone was in code that could only run on one.
 */
object JpegMetadata {

    private const val MARKER = 0xFF

    // Start and end of image, and the start of the compressed scan.
    private const val SOI = 0xD8
    private const val EOI = 0xD9
    private const val SOS = 0xDA

    /**
     * The segments that carry identifying information.
     *
     * APP1 is EXIF - GPS, capture time, camera make and model, lens, and the
     * camera's own embedded preview, which otherwise survives cropping. It is
     * also where XMP lives. APP13 is the Photoshop/IPTC block: captions,
     * credits, locations. COM is a free-text comment.
     *
     * Everything else is kept deliberately. APP0 is JFIF (density, aspect),
     * APP2 carries the ICC colour profile, and APP14 the Adobe colour
     * transform - dropping those would change how the photo looks, which is a
     * strange thing for a metadata stripper to do.
     */
    private val DROP = setOf(0xE1, 0xED, 0xFE)

    /** Markers that stand alone with no length field: RST0-7 and TEM. */
    private fun isStandalone(marker: Int) = marker in 0xD0..0xD7 || marker == 0x01

    fun looksLikeJpeg(bytes: ByteArray): Boolean =
        bytes.size >= 2 &&
            (bytes[0].toInt() and 0xFF) == MARKER &&
            (bytes[1].toInt() and 0xFF) == SOI

    /**
     * Returns [bytes] with the metadata segments removed, or null if this is
     * not a JPEG or is too damaged to walk - in which case the caller should
     * fall back to a re-encode rather than store something unexamined.
     */
    fun strip(bytes: ByteArray): ByteArray? {
        if (!looksLikeJpeg(bytes)) return null

        val out = ByteArrayOutputStream(bytes.size)
        out.write(MARKER)
        out.write(SOI)

        var i = 2
        while (i + 1 < bytes.size) {
            if ((bytes[i].toInt() and 0xFF) != MARKER) {
                // Not sitting on a marker boundary: the file is malformed, or
                // this parser is wrong about it. Either way, do not guess.
                return null
            }

            // A marker may be preceded by any number of FF fill bytes.
            var markerAt = i
            while (markerAt + 1 < bytes.size && (bytes[markerAt + 1].toInt() and 0xFF) == MARKER) {
                markerAt++
            }
            if (markerAt + 1 >= bytes.size) return null
            val marker = bytes[markerAt + 1].toInt() and 0xFF

            when {
                marker == EOI -> {
                    out.write(MARKER)
                    out.write(EOI)
                    return out.toByteArray()
                }

                // The scan runs from here to the end of the file. Everything
                // past this point is compressed image data and is copied
                // verbatim - no metadata lives beyond it.
                marker == SOS -> {
                    out.write(bytes, markerAt, bytes.size - markerAt)
                    return out.toByteArray()
                }

                isStandalone(marker) -> {
                    out.write(MARKER)
                    out.write(marker)
                    i = markerAt + 2
                }

                else -> {
                    if (markerAt + 3 >= bytes.size) return null
                    val length = ((bytes[markerAt + 2].toInt() and 0xFF) shl 8) or
                        (bytes[markerAt + 3].toInt() and 0xFF)
                    // The length counts its own two bytes, so anything under 2
                    // is nonsense and would not advance the cursor.
                    if (length < 2 || markerAt + 2 + length > bytes.size) return null

                    if (marker !in DROP) {
                        out.write(bytes, markerAt, 2 + length)
                    }
                    i = markerAt + 2 + length
                }
            }
        }

        // Ran off the end without an EOI. Tolerated: some cameras truncate the
        // final marker, and the scan data copied above is still complete.
        return out.toByteArray()
    }
}
