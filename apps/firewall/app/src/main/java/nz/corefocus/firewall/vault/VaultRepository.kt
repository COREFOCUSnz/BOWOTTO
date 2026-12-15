package nz.corefocus.firewall.vault

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.UUID
import javax.crypto.SecretKey

/**
 * The gallery behind the lock.
 *
 * Everything lives in `filesDir/vault`, which is private app storage: no other
 * app can read it, the media scanner never indexes it, and nothing in it shows
 * up in Samsung Gallery, Files, or a USB browse of the phone. A .fwl there is
 * also unreadable to us without the vault key, so a rooted device or an adb
 * backup yields only noise.
 */
class VaultRepository(context: Context, private val key: SecretKey) {

    private val appContext = context.applicationContext
    private val directory = File(appContext.filesDir, DIRECTORY).apply { mkdirs() }

    /**
     * Where a video sits, in the clear, for the few seconds between leaving
     * the picker and being sealed. App-private cache, and emptied every time
     * the vault opens in case a crash ever left something behind.
     */
    private val workDirectory = File(appContext.cacheDir, WORK_DIRECTORY).apply {
        mkdirs()
        listFiles()?.forEach { VideoImporter.wipe(it) }
    }

    /** Folders, and the names and places the owner has given things. */
    private val index = VaultIndex(File(directory, VaultIndex.FILE_NAME), key)

    /** One row in the grid. The media itself stays on disk until asked for. */
    data class Entry(
        val id: String,
        val displayName: String,
        val width: Int,
        val height: Int,
        val addedAtEpochMillis: Long,
        val sizeOnDisk: Long,
        val isVideo: Boolean = false,
        val durationMillis: Long = 0L,
        /** Null when the item is not in any folder. */
        val folderId: String? = null,
    )

    /**
     * Lists the vault, newest first. A file that fails to parse or decrypt is
     * skipped rather than thrown: one bad file must not make the whole gallery
     * unopenable, and the owner can still delete it from the grid.
     */
    @Synchronized
    fun list(): List<Entry> =
        (directory.listFiles { f -> f.isFile && f.extension == VaultFormat.EXTENSION } ?: emptyArray())
            .mapNotNull { file ->
                try {
                    RandomAccessFile(file, "r").use { raf ->
                        val header = VaultFormat.readHeader(raf)
                        val meta = VaultFormat.readMeta(raf, key, header)
                        Entry(
                            id = file.name,
                            // The owner's name for it, if they gave it one.
                            displayName = index.nameOf(file.name) ?: meta.displayName,
                            width = meta.width,
                            height = meta.height,
                            addedAtEpochMillis = header.createdAtEpochMillis,
                            sizeOnDisk = file.length(),
                            isVideo = header.isVideo,
                            durationMillis = meta.durationMillis,
                            folderId = index.folderOf(file.name),
                        )
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "skipping unreadable vault file")
                    null
                }
            }
            .sortedByDescending { it.addedAtEpochMillis }

    fun thumbnail(id: String): Bitmap? = read(id) { raf, header ->
        VaultFormat.readThumbnail(raf, key, header).toBitmap()
    }

    fun image(id: String): Bitmap? = read(id) { raf, header ->
        VaultFormat.readImage(raf, key, header).toBitmap()
    }

    // -- organising ---------------------------------------------------------
    // All of this rewrites one small sealed index and never a media file, so
    // renaming a two-gigabyte video is as instant as renaming a photo.

    @Synchronized
    fun folders(): List<VaultIndex.Folder> = index.folders()

    @Synchronized
    fun createFolder(name: String): VaultIndex.NameResult = index.createFolder(name)

    @Synchronized
    fun renameFolder(id: String, name: String): VaultIndex.NameResult = index.renameFolder(id, name)

    /** Removes the folder only. Whatever was in it becomes unfiled. */
    @Synchronized
    fun deleteFolder(id: String): Boolean = index.deleteFolder(id)

    @Synchronized
    fun moveItem(itemId: String, folderId: String?): Boolean = index.moveItem(itemId, folderId)

    @Synchronized
    fun renameItem(itemId: String, name: String): VaultIndex.NameResult = index.renameItem(itemId, name)

    // -- video --------------------------------------------------------------

    /**
     * Imports one video. Returns the new entry id, or null if it could not be
     * read, or is not a file this app can vouch for having cleaned.
     *
     * Unlike a photo, a clip is too large to handle in memory, so it passes
     * through a private work file: copied in, downsized if it is larger than
     * it needs to be, scrubbed of location and device metadata, then sealed
     * into the vault in chunks. The work file is wiped whatever happens.
     */
    suspend fun importVideo(source: Uri, downsizer: VideoDownsizer? = null): String? {
        val prepared = VideoImporter.prepare(appContext, source, workDirectory, downsizer) ?: return null

        val id = "${UUID.randomUUID()}.${VaultFormat.EXTENSION}"
        val target = File(directory, id)
        val staging = File(directory, "$id$TEMP_SUFFIX")

        return try {
            val meta = VaultFormat.Meta(
                displayName = prepared.displayName,
                width = prepared.width,
                height = prepared.height,
                sourceBytes = prepared.sourceBytes,
                capturedAtEpochMillis = System.currentTimeMillis(),
                durationMillis = prepared.durationMillis,
                fileId = ChunkedMedia.newFileId(),
            )
            staging.outputStream().buffered().use { out ->
                prepared.file.inputStream().use { media ->
                    VaultFormat.writeVideo(
                        out = out,
                        key = key,
                        meta = meta,
                        thumbnail = prepared.thumbnailJpeg,
                        media = media,
                        plainMediaLength = prepared.file.length(),
                    )
                }
            }
            if (!staging.renameTo(target)) throw IOException("could not commit $id")
            id
        } catch (e: Exception) {
            Log.w(TAG, "video import failed", e)
            staging.delete()
            target.delete()
            null
        } finally {
            VideoImporter.wipe(prepared.file)
        }
    }

    /**
     * Opens a video for playback. The caller owns the result and must close
     * it; decryption happens chunk by chunk as the player asks for bytes.
     */
    fun openVideo(id: String): VaultMediaDataSource? {
        val file = File(directory, id)
        if (!file.isFile) return null
        val raf = RandomAccessFile(file, "r")
        return try {
            val header = VaultFormat.readHeader(raf)
            val meta = VaultFormat.readMeta(raf, key, header)
            VaultMediaDataSource(raf, VaultFormat.openVideo(raf, key, header, meta))
        } catch (e: Exception) {
            Log.w(TAG, "could not open video")
            raf.close()
            null
        }
    }

    /**
     * Writes one photo out of the vault, into a stream the caller opened.
     *
     * Deliberately the stored bytes, verbatim - no decode to a Bitmap and
     * recompress on the way out. The stored JPEG already cost one generation
     * of quality at import; re-encoding it here would spend a second one for
     * nothing, and the file would be larger for being worse.
     *
     * Note what this means: the result is an ordinary, unencrypted JPEG
     * wherever the caller pointed it. That is the whole point of exporting,
     * and it is also the moment the vault stops protecting that copy.
     */
    fun exportTo(id: String, destination: OutputStream): Boolean {
        val file = File(directory, id)
        if (!file.isFile) return false
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val header = VaultFormat.readHeader(raf)
                if (header.isVideo) {
                    // Streamed, a chunk at a time: a clip does not fit in memory.
                    val meta = VaultFormat.readMeta(raf, key, header)
                    VaultFormat.openVideo(raf, key, header, meta).copyTo(destination)
                } else {
                    destination.write(VaultFormat.readImage(raf, key, header))
                }
            }
            destination.flush()
            true
        } catch (e: Exception) {
            Log.w(TAG, "could not write the export", e)
            false
        }
    }

    /**
     * A filename to suggest when saving [id] out. The stored name where there
     * is one, always ending .jpg, because that is what the bytes are whatever
     * the original was called.
     */
    fun suggestedFileNameFor(id: String): String {
        val entry = list().firstOrNull { it.id == id }
        val stored = entry?.displayName?.trim()
        // Only strip an extension if there is one; a name the owner typed, like
        // "Beach at dusk", has no dot and must not lose anything.
        val stem = stored?.let { name ->
            val dot = name.lastIndexOf('.')
            if (dot > 0 && name.length - dot <= 5) name.substring(0, dot) else name
        }
        val base = stem
            ?.takeIf { it.isNotEmpty() }
            ?.replace(Regex("[^A-Za-z0-9 ._-]"), "_")
            ?: if (entry?.isVideo == true) "video" else "photo"
        return if (entry?.isVideo == true) "$base.mp4" else "$base.jpg"
    }

    /**
     * Imports one picture. Returns the new entry id, or null if the source
     * could not be read or decoded.
     *
     * The bytes that land in the vault are a re-encode, not a copy: the source
     * is decoded to pixels and written back out as a fresh JPEG. That is what
     * the app is doing when it "takes a screenshot" of the photo - and the
     * side effect is the point, because every EXIF block goes with it. No GPS
     * coordinates, no camera serial, no original timestamp, no thumbnail
     * embedded by the camera that could survive a crop.
     */
    fun import(source: Uri): String? {
        val decoded = ImageNormaliser.normalise(appContext, source) ?: return null

        val id = "${UUID.randomUUID()}.${VaultFormat.EXTENSION}"
        val target = File(directory, id)
        val staging = File(directory, "$id$TEMP_SUFFIX")

        return try {
            // Write to a staging name and rename on success, so a crash or a
            // full disk mid-write can never leave a half file in the grid.
            staging.outputStream().use { out ->
                VaultFormat.write(
                    out = out,
                    key = key,
                    meta = decoded.meta,
                    thumbnail = decoded.thumbnailJpeg,
                    image = decoded.imageJpeg,
                )
            }
            if (!staging.renameTo(target)) throw IOException("could not commit $id")
            id
        } catch (e: Exception) {
            Log.w(TAG, "import failed", e)
            staging.delete()
            target.delete()
            null
        }
    }

    /**
     * Removes a file from the vault. Overwrites it with random bytes first:
     * on a flash filesystem that is not a guarantee the old blocks are gone,
     * but it does mean the file's own extent no longer holds ciphertext, and
     * it costs nothing.
     */
    fun delete(id: String): Boolean {
        val file = File(directory, id)
        if (!file.isFile || file.parentFile != directory) return false
        try {
            RandomAccessFile(file, "rw").use { raf ->
                val scratch = ByteArray(64 * 1024)
                var remaining = raf.length()
                raf.seek(0)
                while (remaining > 0) {
                    val chunk = minOf(remaining, scratch.size.toLong()).toInt()
                    java.security.SecureRandom().nextBytes(scratch)
                    raf.write(scratch, 0, chunk)
                    remaining -= chunk
                }
                raf.fd.sync()
            }
        } catch (e: Exception) {
            Log.w(TAG, "overwrite before delete failed; deleting anyway")
        }
        val deleted = file.delete()
        if (deleted) synchronized(this) { index.forget(id) }
        return deleted
    }

    fun count(): Int = list().size

    fun bytesUsed(): Long =
        directory.listFiles()?.sumOf { it.length() } ?: 0L

    private fun <T> read(id: String, block: (RandomAccessFile, VaultFormat.Header) -> T): T? {
        val file = File(directory, id)
        if (!file.isFile) return null
        return try {
            RandomAccessFile(file, "r").use { raf -> block(raf, VaultFormat.readHeader(raf)) }
        } catch (e: Exception) {
            Log.w(TAG, "could not read vault file")
            null
        }
    }

    private fun ByteArray.toBitmap(): Bitmap? = BitmapFactory.decodeByteArray(this, 0, size)

    companion object {
        private const val TAG = "Vault"
        private const val DIRECTORY = "vault"
        private const val WORK_DIRECTORY = "import"
        private const val TEMP_SUFFIX = ".part"
    }
}
