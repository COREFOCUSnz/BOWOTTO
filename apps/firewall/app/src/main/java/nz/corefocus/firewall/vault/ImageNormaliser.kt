package nz.corefocus.firewall.vault

import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import kotlin.math.sqrt

/**
 * Turns whatever the photo picker hands back into what the vault stores.
 *
 * Photos are kept at their original resolution. They were capped at 3072px for
 * a while, which was a memory decision rather than a privacy one, and it cost
 * a 12MP phone photo about half its pixels permanently - the stored copy is
 * the only copy once the original leaves Gallery. Video is the case where
 * downsizing earns its keep; a still is not.
 *
 * There are two paths, and which one runs decides whether the import costs any
 * quality at all:
 *
 *  1. **Lossless.** An upright JPEG - which is nearly every photo a phone
 *     takes - keeps its compressed data exactly as it is, with the metadata
 *     segments cut out by [JpegMetadata]. No decode, no re-encode, no
 *     generation lost, and no large allocation either.
 *  2. **Re-encode.** Anything else: HEIC, PNG, or a JPEG whose EXIF says it
 *     needs rotating. Decoded, turned upright, and written back out as a JPEG
 *     at full resolution. That spends one generation of quality, which is the
 *     price of correctness - the rotation has to go into the pixels, because
 *     the EXIF tag that described it is about to be removed.
 *
 * The second path is also the only one that can run out of memory, so it is
 * the only one with a ceiling, and the ceiling is computed from the heap
 * rather than guessed at.
 */
object ImageNormaliser {

    const val THUMBNAIL_EDGE = 384
    const val IMAGE_QUALITY = 95
    const val THUMBNAIL_QUALITY = 80

    /**
     * Never decode a bitmap larger than the heap can stand. A 108MP frame at
     * four bytes a pixel is over 400MB; phone heaps are a fraction of that.
     */
    const val MIN_DECODE_EDGE = 2048
    const val MAX_DECODE_EDGE = 12_000

    data class Normalised(
        val meta: VaultFormat.Meta,
        val imageJpeg: ByteArray,
        val thumbnailJpeg: ByteArray,
        /** False when the import had to re-encode, so the caller can say so. */
        val wasLossless: Boolean,
    )

    fun normalise(context: Context, source: Uri): Normalised? {
        val resolver = context.contentResolver

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            resolver.openInputStream(source)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        } catch (e: Exception) {
            Log.w(TAG, "could not measure source image", e)
            return null
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val rotation = readOrientation(context, source)
        val thumbnailJpeg = buildThumbnail(context, source, bounds, rotation) ?: return null

        val name = displayNameOf(context, source)
            ?: source.lastPathSegment?.takeIf { it.isNotBlank() }
            ?: "Photo"
        val sourceSize = sizeOf(context, source)

        // The lossless path, taken whenever it can be: an upright JPEG keeps
        // its own compressed bytes.
        if (rotation == 0) {
            val original = readAllBytes(context, source)
            val stripped = original?.let { JpegMetadata.strip(it) }
            if (stripped != null) {
                return Normalised(
                    meta = VaultFormat.Meta(
                        displayName = name,
                        width = bounds.outWidth,
                        height = bounds.outHeight,
                        sourceBytes = sourceSize,
                        capturedAtEpochMillis = System.currentTimeMillis(),
                    ),
                    imageJpeg = stripped,
                    thumbnailJpeg = thumbnailJpeg,
                    wasLossless = true,
                )
            }
        }

        // Everything else: decode, turn upright, re-encode at full size.
        val decoded = decodeWithin(context, source, bounds, safeDecodeEdge()) ?: return null
        val upright = applyRotation(decoded, rotation)
        val imageJpeg = upright.toJpeg(IMAGE_QUALITY)

        val meta = VaultFormat.Meta(
            displayName = name,
            width = upright.width,
            height = upright.height,
            sourceBytes = sourceSize,
            // Deliberately now, not the EXIF capture date. The capture date is
            // part of what the owner is hiding, and it is about to be dropped.
            capturedAtEpochMillis = System.currentTimeMillis(),
        )

        if (upright !== decoded) upright.recycle()
        decoded.recycle()

        return Normalised(meta, imageJpeg, thumbnailJpeg, wasLossless = false)
    }

    /**
     * The largest square bitmap worth decoding on this device: a quarter of the
     * maximum heap, at four bytes a pixel.
     *
     * Pure, so the arithmetic is testable without a device.
     */
    internal fun safeDecodeEdge(
        maxHeapBytes: Long = Runtime.getRuntime().maxMemory(),
    ): Int {
        val budgetPixels = (maxHeapBytes / 4) / 4
        val edge = sqrt(budgetPixels.toDouble()).toInt()
        return edge.coerceIn(MIN_DECODE_EDGE, MAX_DECODE_EDGE)
    }

    /** Largest power-of-two sample size that still leaves the long edge at or above [maxEdge]. */
    internal fun sampleSizeFor(width: Int, height: Int, maxEdge: Int): Int {
        var sample = 1
        var longEdge = maxOf(width, height)
        while (longEdge / 2 >= maxEdge) {
            longEdge /= 2
            sample *= 2
        }
        return sample
    }

    /**
     * The thumbnail is always decoded, on both paths, but sampled hard on the
     * way in - so a 108MP source costs a few megabytes here, not four hundred.
     */
    private fun buildThumbnail(
        context: Context,
        source: Uri,
        bounds: BitmapFactory.Options,
        rotation: Int,
    ): ByteArray? {
        val decoded = decodeWithin(context, source, bounds, THUMBNAIL_EDGE) ?: return null
        val upright = applyRotation(decoded, rotation)
        val scaled = scaleToFit(upright, THUMBNAIL_EDGE)
        val jpeg = scaled.toJpeg(THUMBNAIL_QUALITY)

        if (scaled !== upright) scaled.recycle()
        if (upright !== decoded) upright.recycle()
        decoded.recycle()
        return jpeg
    }

    private fun decodeWithin(
        context: Context,
        source: Uri,
        bounds: BitmapFactory.Options,
        maxEdge: Int,
    ): Bitmap? {
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, maxEdge)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return try {
            context.contentResolver.openInputStream(source)
                ?.use { BitmapFactory.decodeStream(it, null, options) }
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "out of memory decoding source image")
            null
        } catch (e: Exception) {
            Log.w(TAG, "could not decode source image", e)
            null
        }
    }

    private fun readAllBytes(context: Context, source: Uri): ByteArray? =
        try {
            context.contentResolver.openInputStream(source)?.use { it.readBytes() }
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "source image is too large to hold in memory")
            null
        } catch (e: Exception) {
            Log.w(TAG, "could not read source image", e)
            null
        }

    private fun readOrientation(context: Context, source: Uri): Int =
        try {
            context.contentResolver.openInputStream(source)?.use { stream ->
                when (ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0
        } catch (e: Exception) {
            0
        }

    private fun applyRotation(bitmap: Bitmap, degrees: Int): Bitmap {
        if (degrees == 0) return bitmap
        val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun scaleToFit(bitmap: Bitmap, maxEdge: Int): Bitmap {
        val longEdge = maxOf(bitmap.width, bitmap.height)
        if (longEdge <= maxEdge) return bitmap
        val ratio = maxEdge.toFloat() / longEdge
        return Bitmap.createScaledBitmap(
            bitmap,
            maxOf(1, (bitmap.width * ratio).toInt()),
            maxOf(1, (bitmap.height * ratio).toInt()),
            true,
        )
    }

    private fun Bitmap.toJpeg(quality: Int): ByteArray =
        ByteArrayOutputStream().also { compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()

    private fun displayNameOf(context: Context, uri: Uri): String? =
        queryColumn(context, uri, OpenableColumns.DISPLAY_NAME) { it.getString(0) }

    private fun sizeOf(context: Context, uri: Uri): Long =
        queryColumn(context, uri, OpenableColumns.SIZE) { it.getLong(0) } ?: 0L

    private fun <T> queryColumn(context: Context, uri: Uri, column: String, read: (Cursor) -> T): T? =
        try {
            context.contentResolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) read(cursor) else null
            }
        } catch (e: Exception) {
            null
        }

    private const val TAG = "Vault"
}
