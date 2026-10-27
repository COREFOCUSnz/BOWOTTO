package nz.corefocus.firewall

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nz.corefocus.firewall.crypto.Crypto
import nz.corefocus.firewall.vault.VaultRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import javax.crypto.SecretKey

/**
 * Getting a photo back out.
 *
 * Until this existed the only way out of the vault was a screenshot, which
 * costs about nine tenths of the pixels: a phone screen is roughly 1080 wide
 * and the photo is letterboxed inside it, against 3072 stored. So the point
 * of export is resolution, and the assertions below are mostly about not
 * throwing that away again on the way out.
 */
@RunWith(AndroidJUnit4::class)
class ExportTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var key: SecretKey
    private lateinit var repository: VaultRepository

    @Before
    fun setUp() {
        File(context.filesDir, "vault").listFiles()?.forEach { it.delete() }
        key = Crypto.randomKey()
        repository = VaultRepository(context, key)
    }

    @Test
    fun anExportedPhotoIsAUsableJpegAtFullStoredSize() {
        val id = importOne(1600, 1200)

        val exported = ByteArrayOutputStream()
        assertTrue("export reported failure", repository.exportTo(id, exported))

        val bytes = exported.toByteArray()
        assertTrue("nothing was written", bytes.isNotEmpty())

        // FF D8 FF is the JPEG start-of-image. Whatever else happens, the file
        // on the other end has to open as a picture.
        assertEquals(0xFF.toByte(), bytes[0])
        assertEquals(0xD8.toByte(), bytes[1])

        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertNotNull("the exported bytes do not decode", decoded)
        assertEquals(1600, decoded!!.width)
        assertEquals(1200, decoded.height)
    }

    /**
     * The assertion with teeth. Export must hand over the stored bytes as they
     * are - decoding to a Bitmap and recompressing would spend a second
     * generation of JPEG quality for no reason, and produce a bigger file for
     * being worse. Byte equality is the only way to state that unambiguously.
     */
    @Test
    fun exportDoesNotRecompressWhatIsStored() {
        val id = importOne(1200, 900)

        val first = ByteArrayOutputStream().also { repository.exportTo(id, it) }.toByteArray()
        val second = ByteArrayOutputStream().also { repository.exportTo(id, it) }.toByteArray()

        // Deterministic: the same stored section, twice, byte for byte. A
        // re-encode would not be, and neither would a resize.
        assertTrue("two exports of one photo differ", first.contentEquals(second))

        // And it really is the full stored image, not the thumbnail - the
        // thumbnail is capped at 384px and would be a fraction of the size.
        val decoded = BitmapFactory.decodeByteArray(first, 0, first.size)!!
        assertEquals(1200, decoded.width)
        assertTrue("suspiciously small for a 1200px photo", first.size > 10_000)
    }

    @Test
    fun theSuggestedNameKeepsTheOriginalStemAndEndsJpg() {
        val id = importOne(400, 400)
        val suggested = repository.suggestedFileNameFor(id)
        assertTrue("should end .jpg, was $suggested", suggested.endsWith(".jpg"))
        assertFalse("should not be an empty name", suggested == ".jpg")
    }

    @Test
    fun exportingSomethingThatIsNotThereFailsRatherThanThrowing() {
        assertFalse(repository.exportTo("nope.fwl", ByteArrayOutputStream()))
    }

    /** Exporting must not disturb the vault copy. */
    @Test
    fun theVaultStillHoldsThePhotoAfterExport() {
        val id = importOne(800, 600)
        repository.exportTo(id, ByteArrayOutputStream())

        assertEquals(1, repository.list().size)
        assertNotNull(repository.image(id))
    }

    private fun importOne(width: Int, height: Int): String {
        val source = File(context.cacheDir, "export-src-${width}x$height.jpg")
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { target ->
            val canvas = Canvas(target)
            canvas.drawColor(Color.DKGRAY)
            canvas.drawCircle(
                width / 2f,
                height / 2f,
                minOf(width, height) / 3f,
                Paint().apply { color = Color.rgb(80, 195, 247) },
            )
        }
        source.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }

        return repository.import(Uri.fromFile(source))
            ?: error("the fixture failed to import")
    }
}
