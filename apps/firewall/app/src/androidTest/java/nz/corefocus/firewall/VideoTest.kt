package nz.corefocus.firewall

import android.media.MediaPlayer
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import nz.corefocus.firewall.crypto.Crypto
import nz.corefocus.firewall.vault.Media3Downsizer
import nz.corefocus.firewall.vault.VaultRepository
import nz.corefocus.firewall.vault.VideoImporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * Video, end to end on a device: a real clip in, sealed in chunks, and played
 * back by the platform's own player straight out of the vault.
 *
 * The fixtures are one second of H.264 written by ffmpeg, tagged with a
 * location, a title spelling the coordinates out, and a camera name.
 */
@RunWith(AndroidJUnit4::class)
class VideoTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private lateinit var key: SecretKey
    private lateinit var repository: VaultRepository

    @Before
    fun setUp() {
        File(context.filesDir, "vault").listFiles()?.forEach { it.delete() }
        key = Crypto.randomKey()
        repository = VaultRepository(context, key)
    }

    /** Copies a clip out of the test APK to somewhere the importer can read. */
    private fun fixture(name: String): Uri {
        val file = File(context.cacheDir, name)
        instrumentation.context.assets.open(name).use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        return Uri.fromFile(file)
    }

    private fun importSmall(): String =
        runBlocking { repository.importVideo(fixture("clip_small.mp4")) } ?: error("the clip failed to import")

    @Test
    fun aVideoImportsAndIsListedAsOne() {
        val id = importSmall()

        val entry = repository.list().single()
        assertEquals(id, entry.id)
        assertTrue("not marked as a video", entry.isVideo)
        assertEquals(320, entry.width)
        assertEquals(240, entry.height)
        assertTrue("duration was ${entry.durationMillis}", entry.durationMillis in 800..1300)
    }

    @Test
    fun aVideoGetsAThumbnailFromItsFirstFrame() {
        val id = importSmall()
        val thumbnail = repository.thumbnail(id)
        assertNotNull("no thumbnail", thumbnail)
        assertTrue(thumbnail!!.width > 0 && thumbnail.height > 0)
        // A photo-style full image must not be attempted for a clip.
        assertNull(repository.image(id))
    }

    /**
     * The statement that matters: the platform's own player opens the clip
     * through the decrypting data source and agrees it is a video. No
     * temporary file exists for it to be reading instead.
     */
    @Test
    fun thePlatformPlayerCanPlayItStraightOutOfTheVault() {
        val id = importSmall()
        val source = repository.openVideo(id)
        assertNotNull("could not open the video", source)

        val player = MediaPlayer()
        try {
            player.setDataSource(source!!)
            player.prepare()
            assertEquals(320, player.videoWidth)
            assertEquals(240, player.videoHeight)
            assertTrue("duration was ${player.duration}", player.duration in 800..1300)

            // Seeking is the reason the media is chunked at all.
            player.seekTo(500)
            player.start()
            Thread.sleep(300)
            assertTrue(player.currentPosition >= 0)
        } finally {
            player.release()
            source?.close()
        }
        assertTrue("a work file was left behind", workFiles().isEmpty())
    }

    @Test
    fun whatIsOnDiskIsNotAVideo() {
        val id = importSmall()
        val raw = String(File(File(context.filesDir, "vault"), id).readBytes(), Charsets.ISO_8859_1)
        assertTrue(raw.startsWith("FWL1"))
        // The box names any MP4 is full of.
        assertFalse(raw.contains("ftyp"))
        assertFalse(raw.contains("moov"))
        assertFalse(raw.contains("mdat"))
    }

    /** Location, title and camera must not survive into the stored clip. */
    @Test
    fun locationAndCameraDoNotSurviveTheImport() {
        val source = fixture("clip_small.mp4")
        val before = String(File(source.path!!).readBytes(), Charsets.ISO_8859_1)
        assertTrue("the fixture is not tagged", before.contains("FILMED-AT-41.2865S"))

        val id = runBlocking { repository.importVideo(source) }!!
        val exported = ByteArrayOutputStream().also { assertTrue(repository.exportTo(id, it)) }.toByteArray()
        val after = String(exported, Charsets.ISO_8859_1)

        assertTrue("the export is not an MP4", after.substring(4, 8) == "ftyp")
        assertFalse("the coordinates survived", after.contains("41.2865"))
        assertFalse("the camera name survived", after.contains("FictionalCam"))
        assertFalse("a metadata box survived", after.contains("udta"))
    }

    /** A saved-out clip is the stored one, the same every time, and plays. */
    @Test
    fun anExportedVideoIsAPlayableFile() {
        val id = importSmall()
        val first = ByteArrayOutputStream().also { repository.exportTo(id, it) }.toByteArray()
        val second = ByteArrayOutputStream().also { repository.exportTo(id, it) }.toByteArray()
        assertTrue(first.contentEquals(second))
        assertEquals("clip_small.mp4", repository.suggestedFileNameFor(id))

        val out = File(context.cacheDir, "exported.mp4").also { it.writeBytes(first) }
        val player = MediaPlayer()
        try {
            player.setDataSource(out.absolutePath)
            player.prepare()
            assertEquals(320, player.videoWidth)
        } finally {
            player.release()
            out.delete()
        }
    }

    @Test
    fun somethingThatIsNotAVideoIsRefusedAndLeavesNothingBehind() {
        val notVideo = File(context.cacheDir, "notes.mp4").apply { writeText("this is not a video at all") }
        assertNull(runBlocking { repository.importVideo(Uri.fromFile(notVideo)) })
        assertTrue(repository.list().isEmpty())
        assertTrue("a work file was left behind", workFiles().isEmpty())
    }

    @Test
    fun photosAndVideosLiveInTheSameVault() {
        val video = importSmall()
        val photoFile = File(context.cacheDir, "still.jpg")
        photoFile.outputStream().use {
            android.graphics.Bitmap.createBitmap(200, 100, android.graphics.Bitmap.Config.ARGB_8888)
                .compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it)
        }
        val photo = repository.import(Uri.fromFile(photoFile))!!

        val entries = repository.list()
        assertEquals(2, entries.size)
        assertTrue(entries.first { it.id == video }.isVideo)
        assertFalse(entries.first { it.id == photo }.isVideo)
        assertNotNull(repository.image(photo))
    }

    /**
     * Downsizing. A 1280x960 clip has a short edge of 960, over the 720
     * target, so it should come out 960x720 - and still be scrubbed and
     * playable afterwards.
     */
    @Test
    fun aLargeVideoIsDownsizedOnTheWayIn() {
        assertEquals(720, VideoImporter.evenTargetHeight(1280, 960))
        assertEquals(1280, VideoImporter.evenTargetHeight(1080, 1920))

        val id = runBlocking {
            repository.importVideo(fixture("clip_large.mp4"), Media3Downsizer(context))
        }
        assertNotNull("the large clip failed to import", id)

        val entry = repository.list().single()
        assertEquals("was not downsized: ${entry.width}x${entry.height}", 720, minOf(entry.width, entry.height))
        assertEquals(960, maxOf(entry.width, entry.height))

        val exported = ByteArrayOutputStream().also { repository.exportTo(id!!, it) }.toByteArray()
        assertFalse(String(exported, Charsets.ISO_8859_1).contains("FILMED-AT"))
        assertTrue("a work file was left behind", workFiles().isEmpty())
    }

    private fun workFiles(): List<File> =
        File(context.cacheDir, "import").listFiles()?.toList() ?: emptyList()
}
