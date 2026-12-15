package nz.corefocus.firewall

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nz.corefocus.firewall.crypto.Crypto
import nz.corefocus.firewall.vault.JpegMetadata
import nz.corefocus.firewall.vault.VaultRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import javax.crypto.SecretKey

/**
 * The import path, on a device, end to end: a real image file in, a real
 * `.fwl` on disk, real bitmaps back out.
 *
 * Written before anyone hit a bug in it, for once. Everything here runs on
 * Android's own imaging and EXIF stack and so had never executed on any
 * machine - the same shape as the two faults that did reach a phone
 * (`KeystoreDeviceGuard.seal`, and the gallery's empty-state layout). The
 * pattern was clear enough to act on rather than wait for.
 *
 * The EXIF assertion is the one that earns its place: docs/SECURITY.md claims
 * importing strips location and camera metadata, and until now that claim
 * rested entirely on the theory that re-encoding a bitmap cannot carry EXIF
 * with it.
 */
@RunWith(AndroidJUnit4::class)
class ImportTest {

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
    fun aPhotoImportsAndComesBackOut() {
        val id = repository.import(sourceImage(1200, 900))
        assertNotNull("import returned null", id)

        val entries = repository.list()
        assertEquals(1, entries.size)
        assertEquals(1200, entries[0].width)
        assertEquals(900, entries[0].height)

        assertNotNull("no thumbnail came back", repository.thumbnail(id!!))

        val full = repository.image(id)
        assertNotNull("no image came back", full)
        assertEquals(1200, full!!.width)
        assertEquals(900, full.height)
    }

    /**
     * Photos keep every pixel they arrived with. This asserted the opposite
     * while imports were capped at 3072px; that cap was a memory decision, and
     * it cost a phone photo about half its resolution permanently.
     */
    @Test
    fun aLargeFrameKeepsItsFullResolution() {
        val id = repository.import(sourceImage(5000, 2500))
        assertNotNull(id)

        val entry = repository.list().single()
        assertEquals(5000, entry.width)
        assertEquals(2500, entry.height)
    }

    /**
     * The lossless path, asserted the only way that actually settles it: the
     * stored bytes are the source's own compressed data with the metadata
     * segments cut out. Byte equality against [JpegMetadata.strip] cannot hold
     * if anything decoded and re-encoded along the way.
     */
    @Test
    fun anUprightJpegIsStoredWithoutReEncoding() {
        val file = File(context.cacheDir, "lossless.jpg")
        file.outputStream().use { bitmap(1400, 1050).compress(Bitmap.CompressFormat.JPEG, 95, it) }

        val id = repository.import(Uri.fromFile(file))
        assertNotNull(id)

        val stored = ByteArrayOutputStream().also { repository.exportTo(id!!, it) }.toByteArray()
        val expected = JpegMetadata.strip(file.readBytes())
        assertNotNull("the fixture was not recognised as a JPEG", expected)
        assertTrue(
            "the stored photo was re-encoded rather than kept",
            stored.contentEquals(expected!!),
        )
    }

    /**
     * The privacy claim, checked rather than assumed: GPS coordinates on the
     * way in, nothing on the way out.
     */
    @Test
    fun locationAndCameraMetadataDoNotSurviveTheImport() {
        val source = imageFileWithExif()

        // Sanity check the fixture first. If the source has no GPS, the
        // assertion below would pass for the wrong reason.
        ExifInterface(source.absolutePath).let { exif ->
            assertNotNull("the fixture never had GPS to strip", exif.latLong)
            assertEquals("FictionalCam", exif.getAttribute(ExifInterface.TAG_MAKE))
        }
        assertTrue(
            "the fixture should carry an APP1 segment to remove",
            JpegMetadata.strip(source.readBytes())!!.size < source.readBytes().size,
        )

        val id = repository.import(Uri.fromFile(source))
        assertNotNull(id)

        // Export the stored bytes verbatim. An earlier version of this test
        // decoded to a Bitmap and recompressed it first, which was useless:
        // Bitmap.compress never writes EXIF, so the file had no metadata
        // whatever the vault was holding, and the assertions below could not
        // fail. Now that imports keep the original compressed data, a fault in
        // the stripper would put real GPS in the vault - so this has to read
        // what is actually stored.
        val stored = File(context.cacheDir, "decrypted.jpg")
        stored.outputStream().use { out -> repository.exportTo(id!!, out) }

        ExifInterface(stored.absolutePath).let { exif ->
            assertNull("GPS survived the import", exif.latLong)
            assertNull("camera make survived", exif.getAttribute(ExifInterface.TAG_MAKE))
            assertNull("camera model survived", exif.getAttribute(ExifInterface.TAG_MODEL))
            assertNull("capture date survived", exif.getAttribute(ExifInterface.TAG_DATETIME))
        }
    }

    /** Nothing readable as an image may sit on disk. */
    @Test
    fun theFileOnDiskIsNotAnImage() {
        val id = repository.import(sourceImage(400, 400))
        assertNotNull(id)

        val onDisk = File(File(context.filesDir, "vault"), id!!).readBytes()
        assertTrue("does not start with the FWL1 magic", onDisk.copyOf(4).contentEquals("FWL1".toByteArray()))

        // A JPEG starts FF D8 FF. Ours must not, or a file manager would offer
        // to open it as a picture.
        assertTrue(
            "the vault file opens as a JPEG",
            !(onDisk[32] == 0xFF.toByte() && onDisk[33] == 0xD8.toByte()),
        )
    }

    @Test
    fun anUnreadableSourceIsRefusedRatherThanCrashing() {
        val notAnImage = File(context.cacheDir, "notes.txt").apply {
            writeText("this is not a photograph")
        }
        assertNull(repository.import(Uri.fromFile(notAnImage)))
        assertTrue("a failed import left a file behind", repository.list().isEmpty())
    }

    // -- fixtures ----------------------------------------------------------

    /** A recognisable gradient, so a decode fault would not read as a pass. */
    private fun bitmap(width: Int, height: Int): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { target ->
            val canvas = Canvas(target)
            canvas.drawColor(Color.DKGRAY)
            val paint = Paint().apply { color = Color.rgb(80, 195, 247) }
            canvas.drawCircle(width / 2f, height / 2f, minOf(width, height) / 3f, paint)
        }

    private fun sourceImage(width: Int, height: Int): Uri {
        val file = File(context.cacheDir, "source-${width}x$height.jpg")
        file.outputStream().use { bitmap(width, height).compress(Bitmap.CompressFormat.JPEG, 95, it) }
        return Uri.fromFile(file)
    }

    private fun imageFileWithExif(): File {
        val file = File(context.cacheDir, "with-exif.jpg")
        file.outputStream().use { bitmap(800, 600).compress(Bitmap.CompressFormat.JPEG, 95, it) }

        ExifInterface(file.absolutePath).apply {
            setAttribute(ExifInterface.TAG_MAKE, "FictionalCam")
            setAttribute(ExifInterface.TAG_MODEL, "FC-1")
            setAttribute(ExifInterface.TAG_DATETIME, "2026:01:02 03:04:05")
            setLatLong(-41.286461, 174.776230)
            saveAttributes()
        }
        return file
    }
}
