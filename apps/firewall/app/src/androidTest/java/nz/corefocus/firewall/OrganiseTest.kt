package nz.corefocus.firewall

import android.graphics.Bitmap
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nz.corefocus.firewall.crypto.Crypto
import nz.corefocus.firewall.vault.VaultIndex
import nz.corefocus.firewall.vault.VaultRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import javax.crypto.SecretKey

/**
 * Folders, moving and renaming, through the real repository on a device.
 *
 * The index logic itself is unit tested; what this proves is that it is wired
 * to real vault files, and that it survives the vault being closed and opened
 * again, which is what locking and unlocking does.
 */
@RunWith(AndroidJUnit4::class)
class OrganiseTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var key: SecretKey
    private lateinit var repository: VaultRepository

    @Before
    fun setUp() {
        File(context.filesDir, "vault").listFiles()?.forEach { it.delete() }
        key = Crypto.randomKey()
        repository = VaultRepository(context, key)
    }

    private fun reopened() = VaultRepository(context, key)

    private fun importPhoto(name: String): String {
        val file = File(context.cacheDir, name)
        file.outputStream().use {
            Bitmap.createBitmap(120, 90, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it)
        }
        return repository.import(Uri.fromFile(file)) ?: error("fixture failed to import")
    }

    private fun folder(name: String): String =
        (repository.createFolder(name) as VaultIndex.NameResult.Ok).id

    @Test
    fun aRenamedPhotoKeepsItsNameAfterTheVaultReopens() {
        val id = importPhoto("IMG_0001.jpg")
        assertTrue(repository.renameItem(id, "Beach at dusk") is VaultIndex.NameResult.Ok)

        assertEquals("Beach at dusk", reopened().list().single().displayName)
    }

    /** The name the owner typed is what a saved-out copy is called. */
    @Test
    fun aRenamedPhotoExportsUnderItsNewName() {
        val id = importPhoto("IMG_0002.jpg")
        repository.renameItem(id, "Beach at dusk")
        assertEquals("Beach at dusk.jpg", repository.suggestedFileNameFor(id))
    }

    @Test
    fun aPhotoMovedToAFolderIsStillThereAfterReopening() {
        val id = importPhoto("a.jpg")
        val other = importPhoto("b.jpg")
        val holidays = folder("Holidays")
        assertTrue(repository.moveItem(id, holidays))

        val after = reopened()
        assertEquals(listOf("Holidays"), after.folders().map { it.name })
        assertEquals(holidays, after.list().first { it.id == id }.folderId)
        assertNull(after.list().first { it.id == other }.folderId)
    }

    /** Deleting a folder must never cost a photo. */
    @Test
    fun deletingAFolderKeepsEverythingThatWasInIt() {
        val id = importPhoto("a.jpg")
        val holidays = folder("Holidays")
        repository.moveItem(id, holidays)

        assertTrue(repository.deleteFolder(holidays))

        val after = reopened()
        assertTrue(after.folders().isEmpty())
        assertEquals(1, after.list().size)
        assertNull(after.list().single().folderId)
        assertNotNull("the photo itself was lost", after.image(id))
    }

    @Test
    fun aFolderCanBeRenamedAndTheContentsFollow() {
        val id = importPhoto("a.jpg")
        val holidays = folder("Holidays")
        repository.moveItem(id, holidays)
        assertTrue(repository.renameFolder(holidays, "Summer 2026") is VaultIndex.NameResult.Ok)

        val after = reopened()
        assertEquals("Summer 2026", after.folders().single().name)
        assertEquals(holidays, after.list().single().folderId)
    }

    /** No stale names or folder entries left behind for a deleted item. */
    @Test
    fun deletingAPhotoClearsItsNameAndPlace() {
        val id = importPhoto("a.jpg")
        val holidays = folder("Holidays")
        repository.moveItem(id, holidays)
        repository.renameItem(id, "Beach")

        assertTrue(repository.delete(id))
        assertTrue(reopened().list().isEmpty())
        // The folder outlives its contents.
        assertEquals(1, reopened().folders().size)
    }

    /** Folder names are private; the index on disk must not spell them out. */
    @Test
    fun folderNamesAreNotReadableOnDisk() {
        folder("Private weekend")
        val raw = File(File(context.filesDir, "vault"), VaultIndex.FILE_NAME).readBytes()
        assertTrue(!String(raw, Charsets.ISO_8859_1).contains("Private weekend"))
    }
}
