package nz.corefocus.firewall

import nz.corefocus.firewall.crypto.Crypto
import nz.corefocus.firewall.vault.VaultIndex
import nz.corefocus.firewall.vault.VaultIndex.NameResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Folders, moves and renames. All of it lives in one sealed index file, so
 * the things worth proving are that it survives being closed and reopened,
 * that nothing in it is readable on disk, and that organising can never cost
 * anyone a photo.
 */
class VaultIndexTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val key = Crypto.randomKey()
    private fun indexFile() = File(folder.root, VaultIndex.FILE_NAME)
    private fun open() = VaultIndex(indexFile(), key)

    private fun VaultIndex.make(name: String): String =
        (createFolder(name) as NameResult.Ok).id

    @Test
    fun `folders survive closing and reopening the vault`() {
        val first = open()
        val holidays = first.make("Holidays")
        first.make("Work")
        first.moveItem("a.fwl", holidays)
        first.renameItem("a.fwl", "Beach at dusk")

        val reopened = open()
        assertEquals(listOf("Holidays", "Work"), reopened.folders().map { it.name })
        assertEquals(holidays, reopened.folderOf("a.fwl"))
        assertEquals("Beach at dusk", reopened.nameOf("a.fwl"))
    }

    /** Folder names are as private as what is in them. */
    @Test
    fun `nothing in the index is readable on disk`() {
        val index = open()
        val id = index.make("Private weekend")
        index.moveItem("photo-one.fwl", id)
        index.renameItem("photo-one.fwl", "Do not show anyone")

        val raw = String(indexFile().readBytes(), Charsets.ISO_8859_1)
        assertFalse("a folder name is in the clear", raw.contains("Private weekend"))
        assertFalse("an item name is in the clear", raw.contains("Do not show anyone"))
        assertFalse("an item id is in the clear", raw.contains("photo-one"))
    }

    @Test
    fun `another key sees an empty index rather than failing`() {
        open().make("Holidays")
        val stranger = VaultIndex(indexFile(), Crypto.randomKey())
        assertTrue(stranger.folders().isEmpty())
    }

    @Test
    fun `folder names are trimmed and checked`() {
        val index = open()
        assertEquals(NameResult.Empty, index.createFolder("   "))
        assertEquals(NameResult.TooLong, index.createFolder("x".repeat(VaultIndex.MAX_NAME_LENGTH + 1)))

        index.make("  Holidays  ")
        assertEquals("Holidays", index.folders().single().name)
        // Two folders that differ only by case would be a trap.
        assertEquals(NameResult.Taken, index.createFolder("holidays"))
    }

    @Test
    fun `a folder can be renamed, including to a different case of itself`() {
        val index = open()
        val id = index.make("holidays")
        index.make("Work")

        assertTrue(index.renameFolder(id, "Holidays") is NameResult.Ok)
        assertEquals(NameResult.Taken, index.renameFolder(id, "work"))
        assertEquals(NameResult.NoSuchFolder, index.renameFolder("nope", "Anything"))
        assertEquals(listOf("Holidays", "Work"), open().folders().map { it.name })
    }

    /**
     * Deleting a folder and deleting photos are different acts. What was in
     * the folder goes back to unfiled, with the name it was given intact.
     */
    @Test
    fun `deleting a folder unfiles its contents and deletes nothing`() {
        val index = open()
        val id = index.make("Holidays")
        index.moveItem("a.fwl", id)
        index.renameItem("a.fwl", "Beach")
        index.moveItem("b.fwl", id)

        assertTrue(index.deleteFolder(id))

        val reopened = open()
        assertTrue(reopened.folders().isEmpty())
        assertNull(reopened.folderOf("a.fwl"))
        assertNull(reopened.folderOf("b.fwl"))
        assertEquals("Beach", reopened.nameOf("a.fwl"))
    }

    @Test
    fun `an item can be moved between folders and back out`() {
        val index = open()
        val one = index.make("One")
        val two = index.make("Two")

        assertTrue(index.moveItem("a.fwl", one))
        assertTrue(index.moveItem("a.fwl", two))
        assertEquals(two, open().folderOf("a.fwl"))

        assertTrue(index.moveItem("a.fwl", null))
        assertNull(open().folderOf("a.fwl"))
        assertFalse("moved into a folder that does not exist", index.moveItem("a.fwl", "nope"))
    }

    @Test
    fun `item names are checked and forgetting an item clears it`() {
        val index = open()
        assertEquals(NameResult.Empty, index.renameItem("a.fwl", ""))
        assertEquals(NameResult.TooLong, index.renameItem("a.fwl", "y".repeat(VaultIndex.MAX_NAME_LENGTH + 1)))
        assertTrue(index.renameItem("a.fwl", "Kept") is NameResult.Ok)

        index.forget("a.fwl")
        assertNull(open().nameOf("a.fwl"))
    }

    @Test
    fun `a damaged index opens empty instead of blocking the vault`() {
        open().make("Holidays")
        val bytes = indexFile().readBytes()
        bytes[bytes.size / 2] = (bytes[bytes.size / 2] + 1).toByte()
        indexFile().writeBytes(bytes)

        assertTrue(open().folders().isEmpty())
    }
}
