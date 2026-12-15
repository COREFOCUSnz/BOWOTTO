package nz.corefocus.firewall

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import nz.corefocus.firewall.crypto.Crypto
import nz.corefocus.firewall.crypto.DeviceGuard
import nz.corefocus.firewall.crypto.MapKeyStorage
import nz.corefocus.firewall.crypto.VaultKeyManager
import nz.corefocus.firewall.game.SpaceFlightScreen
import nz.corefocus.firewall.game.TetrisScreen
import nz.corefocus.firewall.lock.PasscodeScreen
import nz.corefocus.firewall.ui.FirewallTheme
import nz.corefocus.firewall.vault.ThumbnailCache
import nz.corefocus.firewall.vault.VaultIndex
import nz.corefocus.firewall.vault.VaultRepository
import nz.corefocus.firewall.vault.VaultScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Renders the real screens on a device and saves what they look like.
 *
 * Not assertions about correctness - the other tests do that - but the only
 * way anyone gets to see this app without installing it. CI pulls the PNGs off
 * the emulator and attaches them to the run.
 */
@RunWith(AndroidJUnit4::class)
class ScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private fun save(name: String, waitForIdle: Boolean = true) {
        if (waitForIdle) compose.waitForIdle()
        val directory = File(context.getExternalFilesDir(null), "shots").apply { mkdirs() }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /**
     * The game runs a frame loop for as long as it is on screen, so it is
     * never "idle" and waiting for that would wait forever. The clock is
     * driven by hand instead: a few frames, then the picture.
     */
    @Test
    fun spaceFlightDecoy() {
        compose.mainClock.autoAdvance = false
        compose.setContent { FirewallTheme { SpaceFlightScreen(onSecretItem = {}) } }
        compose.mainClock.advanceTimeBy(200)
        save("1-space-flight", waitForIdle = false)
    }

    @Test
    fun blockfallDecoy() {
        compose.setContent { FirewallTheme { TetrisScreen(onSecretItem = {}) } }
        save("2-blockfall")
    }

    @Test
    fun passcodePad() {
        val keys = VaultKeyManager(MapKeyStorage(), DeviceGuard.PASSTHROUGH)
        compose.setContent { FirewallTheme { PasscodeScreen(keyManager = keys, onUnlocked = {}, onGiveUp = {}) } }
        save("3-passcode")
    }

    @Test
    fun vaultWithFoldersPhotosAndAVideo() {
        File(context.filesDir, "vault").listFiles()?.forEach { it.delete() }
        val repository = VaultRepository(context, Crypto.randomKey())

        val ids = listOf(
            0xFF2E4A63 to 0xFFC9D6DE, 0xFF4A3550 to 0xFFE0B49A, 0xFF1F3B34 to 0xFFA8C49A,
            0xFF3A3A52 to 0xFFB7B3D6, 0xFF5A3B2A to 0xFFDCC08C,
        ).mapIndexed { i, (from, to) -> repository.import(gradient(i, from.toInt(), to.toInt()))!! }

        val clip = File(context.cacheDir, "clip_small.mp4")
        instrumentation.context.assets.open("clip_small.mp4").use { input -> clip.outputStream().use { input.copyTo(it) } }
        runBlocking { repository.importVideo(Uri.fromFile(clip)) }

        val holidays = (repository.createFolder("Holidays") as VaultIndex.NameResult.Ok).id
        repository.createFolder("Work")
        repository.moveItem(ids[0], holidays)
        repository.moveItem(ids[1], holidays)
        repository.renameItem(ids[0], "Beach at dusk")

        compose.setContent {
            FirewallTheme {
                VaultScreen(
                    repository = repository,
                    thumbnails = ThumbnailCache(),
                    allowScreenshots = true,
                    onAllowScreenshotsChange = {},
                    onAddPhotos = {},
                    onExport = {},
                    onLock = {},
                    videoEnabled = true,
                )
            }
        }
        compose.waitUntil(timeoutMillis = 15_000) {
            compose.onAllNodesWithText("6 items").fetchSemanticsNodes().isNotEmpty()
        }
        // Thumbnails decrypt off the main thread; give them a moment to land.
        Thread.sleep(1500)
        save("4-vault")

        compose.onNodeWithText("Holidays").performClick()
        compose.waitUntil(timeoutMillis = 15_000) {
            compose.onAllNodesWithText("2 items").fetchSemanticsNodes().isNotEmpty()
        }
        Thread.sleep(500)
        save("5-vault-folder-open")
    }

    /** A plain two-colour gradient. Stands in for a photograph; is not one. */
    private fun gradient(index: Int, from: Int, to: Int): Uri {
        val bitmap = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply {
            shader = LinearGradient(0f, 0f, 600f, 600f, from, to, Shader.TileMode.CLAMP)
        }
        Canvas(bitmap).apply {
            drawRect(0f, 0f, 600f, 600f, paint)
            drawCircle(420f, 180f, 60f, Paint().apply { color = Color.argb(60, 255, 255, 255) })
        }
        val file = File(context.cacheDir, "shot-$index.jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        return Uri.fromFile(file)
    }
}
