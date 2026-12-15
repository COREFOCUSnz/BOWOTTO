package nz.corefocus.firewall.vault

import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID

/**
 * Gets a video ready to be sealed: copied in, made smaller if it is bigger
 * than it needs to be, stripped of what identifies where and on what it was
 * filmed, and measured.
 *
 * The order matters. Scrubbing comes after downsizing, not before, because a
 * transcode writes a new file and may carry some of the original's metadata
 * across into it; whatever ends up being stored is the thing that gets
 * scrubbed.
 */
object VideoImporter {

    /** Clips whose short edge is above this are transcoded down to it. */
    const val TARGET_SHORT_EDGE = 720
    const val THUMBNAIL_EDGE = 384

    class Prepared(
        val file: File,
        val displayName: String,
        val width: Int,
        val height: Int,
        val durationMillis: Long,
        val sourceBytes: Long,
        val thumbnailJpeg: ByteArray,
        val wasDownsized: Boolean,
    )

    private class Probe(val width: Int, val height: Int, val durationMillis: Long)

    suspend fun prepare(
        context: Context,
        source: Uri,
        workDirectory: File,
        downsizer: VideoDownsizer?,
    ): Prepared? {
        workDirectory.mkdirs()
        var working = File(workDirectory, "in-${UUID.randomUUID()}.mp4")
        try {
            val copied = context.contentResolver.openInputStream(source)?.use { input ->
                working.outputStream().use { input.copyTo(it, 256 * 1024) }
            } ?: return fail(working, "could not open the source video")
            if (copied <= 0) return fail(working, "the source video is empty")
            val sourceBytes = copied

            var probe = probe(working) ?: return fail(working, "not a video this device can read")
            var downsized = false

            val shortEdge = minOf(probe.width, probe.height)
            if (downsizer != null && shortEdge > TARGET_SHORT_EDGE) {
                val smaller = File(workDirectory, "out-${UUID.randomUUID()}.mp4")
                val targetHeight = evenTargetHeight(probe.width, probe.height)
                val worked = try {
                    downsizer.downsize(working, smaller, targetHeight)
                } catch (e: Exception) {
                    Log.w(TAG, "downsizing threw", e)
                    false
                }
                val smallerProbe = if (worked) probe(smaller) else null
                if (smallerProbe != null) {
                    wipe(working)
                    working = smaller
                    probe = smallerProbe
                    downsized = true
                } else {
                    // Not an error. The clip is kept at the size it arrived.
                    wipe(smaller)
                }
            }

            // If this cannot vouch for the file, it does not go in the vault
            // with its location still attached.
            val scrubbed = RandomAccessFile(working, "rw").use { Mp4Scrubber.scrub(it) }
                ?: return fail(working, "not an MP4 this app can clean")
            Log.i(TAG, "scrubbed ${scrubbed.boxesScrubbed} boxes, ${scrubbed.timestampsCleared} timestamps")

            return Prepared(
                file = working,
                // A picker URI answers the name query; a plain file URI does
                // not, but its last path segment is the file's name.
                displayName = displayNameOf(context, source)
                    ?: source.lastPathSegment?.takeIf { it.isNotBlank() }
                    ?: "Video",
                width = probe.width,
                height = probe.height,
                durationMillis = probe.durationMillis,
                sourceBytes = sourceBytes,
                thumbnailJpeg = thumbnail(working, probe),
                wasDownsized = downsized,
            )
        } catch (e: Exception) {
            return fail(working, "video import failed: ${e.message}")
        }
    }

    /**
     * The output height that puts the short edge at [TARGET_SHORT_EDGE]. For a
     * portrait clip the short edge is the width, so the height comes out
     * larger than the target. Encoders want even numbers.
     */
    internal fun evenTargetHeight(width: Int, height: Int): Int {
        val shortEdge = minOf(width, height)
        val scaled = (height.toLong() * TARGET_SHORT_EDGE / shortEdge).toInt()
        return if (scaled % 2 == 0) scaled else scaled - 1
    }

    /** Overwrites a work file before unlinking it; it held a video in the clear. */
    fun wipe(file: File) {
        try {
            if (file.isFile) {
                RandomAccessFile(file, "rw").use { raf ->
                    val zeros = ByteArray(256 * 1024)
                    var remaining = raf.length()
                    raf.seek(0)
                    while (remaining > 0) {
                        val chunk = minOf(remaining, zeros.size.toLong()).toInt()
                        raf.write(zeros, 0, chunk)
                        remaining -= chunk
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "could not overwrite a work file; deleting it anyway")
        }
        file.delete()
    }

    private fun fail(working: File, why: String): Prepared? {
        Log.w(TAG, why)
        wipe(working)
        return null
    }

    /** Dimensions as the clip is displayed, with any rotation already applied. */
    private fun probe(file: File): Probe? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            if (width == null || height == null || width <= 0 || height <= 0) return null
            if (rotation == 90 || rotation == 270) Probe(height, width, duration) else Probe(width, height, duration)
        } catch (e: Exception) {
            null
        } finally {
            try {
                retriever.release()
            } catch (e: Exception) {
                // Nothing useful to do; the retriever is finished either way.
            }
        }
    }

    private fun thumbnail(file: File, probe: Probe): ByteArray {
        val retriever = MediaMetadataRetriever()
        val frame = try {
            retriever.setDataSource(file.absolutePath)
            retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } catch (e: Exception) {
            null
        } finally {
            try {
                retriever.release()
            } catch (e: Exception) {
                // As above.
            }
        }

        // A clip whose first frame will not decode still gets a tile: a plain
        // dark one of the right shape, rather than failing the import.
        val picture = frame ?: Bitmap.createBitmap(
            maxOf(1, probe.width / 8),
            maxOf(1, probe.height / 8),
            Bitmap.Config.ARGB_8888,
        ).also { it.eraseColor(Color.rgb(16, 21, 30)) }

        val longEdge = maxOf(picture.width, picture.height)
        val scaled = if (longEdge <= THUMBNAIL_EDGE) {
            picture
        } else {
            val ratio = THUMBNAIL_EDGE.toFloat() / longEdge
            Bitmap.createScaledBitmap(
                picture,
                maxOf(1, (picture.width * ratio).toInt()),
                maxOf(1, (picture.height * ratio).toInt()),
                true,
            )
        }
        return ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
    }

    private fun displayNameOf(context: Context, uri: Uri): String? =
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor: Cursor -> if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null }
        } catch (e: Exception) {
            null
        }

    private const val TAG = "Vault"
}
