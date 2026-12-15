package nz.corefocus.firewall.vault

import nz.corefocus.firewall.crypto.Crypto
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.UUID
import javax.crypto.SecretKey

/**
 * How the vault is organised: the folders, which item sits in which, and any
 * name the owner has given an item.
 *
 * It lives in one small sealed file beside the media rather than inside each
 * `.fwl`, for two reasons. Renaming or moving something then rewrites a few
 * hundred bytes instead of a file that may be a gigabyte of video, and nothing
 * about the media files changes - so photos already in a vault are untouched
 * by any of this, and an older build can still read them.
 *
 * Folder names are as private as the photos, so the whole index is AES-GCM
 * under the vault key like everything else. Lose this file and the worst that
 * happens is that everything is unfiled again under its original name; no
 * media depends on it.
 *
 * Plain java.io and JCE, so it is tested on a desktop JVM.
 */
class VaultIndex(private val file: File, private val key: SecretKey) {

    data class Folder(val id: String, val name: String, val createdAtEpochMillis: Long)

    private data class ItemNote(val name: String?, val folderId: String?)

    sealed interface NameResult {
        data class Ok(val id: String) : NameResult
        data object Empty : NameResult
        data object TooLong : NameResult
        data object Taken : NameResult
        data object NoSuchFolder : NameResult
    }

    private val folders = LinkedHashMap<String, Folder>()
    private val items = HashMap<String, ItemNote>()

    init {
        load()
    }

    fun folders(): List<Folder> = folders.values.sortedBy { it.name.lowercase() }

    fun folderOf(itemId: String): String? = items[itemId]?.folderId

    /** The owner's name for an item, or null if they never gave it one. */
    fun nameOf(itemId: String): String? = items[itemId]?.name

    fun createFolder(name: String, now: Long = System.currentTimeMillis()): NameResult {
        val clean = name.trim()
        check(clean, exceptFolderId = null)?.let { return it }
        val id = UUID.randomUUID().toString()
        folders[id] = Folder(id, clean, now)
        save()
        return NameResult.Ok(id)
    }

    fun renameFolder(id: String, name: String): NameResult {
        val existing = folders[id] ?: return NameResult.NoSuchFolder
        val clean = name.trim()
        check(clean, exceptFolderId = id)?.let { return it }
        folders[id] = existing.copy(name = clean)
        save()
        return NameResult.Ok(id)
    }

    /**
     * Removes a folder. What was in it is not deleted - it goes back to being
     * unfiled. Deleting a folder and deleting photos are different acts, and
     * only one of them should ever cost anyone a photo.
     */
    fun deleteFolder(id: String): Boolean {
        if (folders.remove(id) == null) return false
        items.entries.toList().forEach { (itemId, note) ->
            if (note.folderId == id) put(itemId, note.copy(folderId = null))
        }
        save()
        return true
    }

    /** Files an item under [folderId], or unfiles it when that is null. */
    fun moveItem(itemId: String, folderId: String?): Boolean {
        if (folderId != null && folderId !in folders) return false
        val current = items[itemId] ?: ItemNote(null, null)
        put(itemId, current.copy(folderId = folderId))
        save()
        return true
    }

    fun renameItem(itemId: String, name: String): NameResult {
        val clean = name.trim()
        if (clean.isEmpty()) return NameResult.Empty
        if (clean.length > MAX_NAME_LENGTH) return NameResult.TooLong
        val current = items[itemId] ?: ItemNote(null, null)
        put(itemId, current.copy(name = clean))
        save()
        return NameResult.Ok(itemId)
    }

    /** Called when an item is deleted from the vault, so nothing dangles. */
    fun forget(itemId: String) {
        if (items.remove(itemId) != null) save()
    }

    private fun put(itemId: String, note: ItemNote) {
        // An entry that says nothing is not worth keeping.
        if (note.name == null && note.folderId == null) items.remove(itemId) else items[itemId] = note
    }

    private fun check(clean: String, exceptFolderId: String?): NameResult? = when {
        clean.isEmpty() -> NameResult.Empty
        clean.length > MAX_NAME_LENGTH -> NameResult.TooLong
        folders.values.any { it.id != exceptFolderId && it.name.equals(clean, ignoreCase = true) } ->
            NameResult.Taken
        else -> null
    }

    private fun load() {
        if (!file.isFile) return
        try {
            val plain = Crypto.decrypt(key, file.readBytes(), AAD)
            DataInputStream(plain.inputStream()).use { input ->
                if (input.readInt() != FORMAT) return
                repeat(input.readInt()) {
                    val folder = Folder(input.readUTF(), input.readUTF(), input.readLong())
                    folders[folder.id] = folder
                }
                repeat(input.readInt()) {
                    val itemId = input.readUTF()
                    val name = input.readUTF().ifEmpty { null }
                    val folderId = input.readUTF().ifEmpty { null }
                    // A folder id that no longer exists is treated as unfiled.
                    put(itemId, ItemNote(name, folderId?.takeIf { it in folders }))
                }
            }
        } catch (e: Exception) {
            // Wrong key, truncated, or tampered with. Start empty rather than
            // refuse to open the vault: the media does not depend on this.
            folders.clear()
            items.clear()
        }
    }

    private fun save() {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            out.writeInt(FORMAT)
            out.writeInt(folders.size)
            folders.values.forEach { folder ->
                out.writeUTF(folder.id)
                out.writeUTF(folder.name)
                out.writeLong(folder.createdAtEpochMillis)
            }
            out.writeInt(items.size)
            items.forEach { (itemId, note) ->
                out.writeUTF(itemId)
                out.writeUTF(note.name ?: "")
                out.writeUTF(note.folderId ?: "")
            }
        }

        // Staged and renamed, so a crash mid-write leaves the old index, not
        // half of a new one.
        val staging = File(file.parentFile, file.name + ".part")
        staging.writeBytes(Crypto.encrypt(key, buffer.toByteArray(), AAD))
        if (!staging.renameTo(file)) {
            file.delete()
            staging.renameTo(file)
        }
    }

    companion object {
        const val MAX_NAME_LENGTH = 60
        const val FILE_NAME = "index.fwx"
        private const val FORMAT = 1
        private val AAD = "fwl/index".toByteArray()
    }
}
