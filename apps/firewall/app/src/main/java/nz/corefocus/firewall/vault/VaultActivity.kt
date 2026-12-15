package nz.corefocus.firewall.vault

import android.app.Activity
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nz.corefocus.firewall.BuildConfig
import nz.corefocus.firewall.ui.FirewallTheme
import nz.corefocus.firewall.util.AppSettings
import nz.corefocus.firewall.util.ScreenPrivacy
import nz.corefocus.firewall.util.VaultSession

/**
 * The vault itself. Only ever reached with an unlocked [VaultSession].
 */
class VaultActivity : ComponentActivity() {

    private lateinit var repository: VaultRepository
    private lateinit var settings: AppSettings
    private lateinit var screenPrivacy: ScreenPrivacy
    private val thumbnails = ThumbnailCache()

    private var onImportFinished: (() -> Unit)? = null

    /** Which entry SAVE OUT was pressed on, while the file picker is up. */
    private var pendingExport: VaultRepository.Entry? = null

    private val pickPhotos = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_PER_IMPORT),
    ) { uris ->
        if (uris.isEmpty()) {
            // Dismissed without picking. The screen is waiting to hear back
            // either way; skipping this left it mid-import forever, with its
            // controls hidden and no route out but leaving the vault.
            finishImport()
        } else {
            importAll(uris)
        }
    }

    // Storage Access Framework, not a write into Gallery. MediaStore would
    // need WRITE_EXTERNAL_STORAGE below API 29 - a permission this app does
    // not hold and whose arrival CI treats as a build failure. CreateDocument
    // needs none on any version, and the owner picks the destination, so the
    // bytes go straight there with no plaintext temp file in between.
    private val saveOut = registerForActivityResult(
        ActivityResultContracts.CreateDocument("image/jpeg"),
    ) { destination ->
        val entry = pendingExport
        pendingExport = null

        if (destination == null || entry == null) {
            // Cancelled the picker. Nothing to say and nothing to clean up.
            return@registerForActivityResult
        }
        writeExport(entry, destination)
    }

    // The same again for a clip. The contract fixes its MIME type when it is
    // registered, so a photo and a video each need their own.
    private val saveVideoOut = registerForActivityResult(
        ActivityResultContracts.CreateDocument("video/mp4"),
    ) { destination ->
        val entry = pendingExport
        pendingExport = null
        if (destination == null || entry == null) return@registerForActivityResult
        writeExport(entry, destination)
    }

    private val confirmOriginalDelete = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        val removed = result.resultCode == Activity.RESULT_OK
        toast(if (removed) "Originals removed from Gallery" else "Originals left in Gallery")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Screenshots follow the owner's setting; the recents thumbnail never
        // does. Installed before setContent so the first frame is already right.
        settings = AppSettings(this)
        screenPrivacy = ScreenPrivacy(this) { settings.allowScreenshots }
        screenPrivacy.install()
        lifecycle.addObserver(screenPrivacy)

        val key = VaultSession.keyOrNull()
        if (key == null) {
            // Belt and braces: onResume enforces this too, but a process death
            // and restore could land us here with no session at all.
            finish()
            return
        }
        repository = VaultRepository(this, key)

        setContent {
            FirewallTheme {
                VaultScreen(
                    repository = repository,
                    thumbnails = thumbnails,
                    allowScreenshots = settings.allowScreenshots,
                    onAllowScreenshotsChange = { allowed ->
                        settings.allowScreenshots = allowed
                        // Takes effect now rather than on the next unlock.
                        screenPrivacy.refresh()
                    },
                    onExport = { entry ->
                        pendingExport = entry
                        // Same reason as the photo picker: the file picker is
                        // another app, so without this the vault locks itself
                        // behind the owner's back mid-export.
                        VaultSession.allowBriefAbsence()
                        val name = repository.suggestedFileNameFor(entry.id)
                        if (entry.isVideo) saveVideoOut.launch(name) else saveOut.launch(name)
                    },
                    onAddPhotos = { onFinished ->
                        onImportFinished = onFinished
                        // The picker is another app, so the process goes to the
                        // background and the auto-lock would fire. Excuse it.
                        VaultSession.allowBriefAbsence()
                        pickPhotos.launch(
                            PickVisualMediaRequest(
                                if (BuildConfig.VIDEO_ENABLED) {
                                    ActivityResultContracts.PickVisualMedia.ImageAndVideo
                                } else {
                                    ActivityResultContracts.PickVisualMedia.ImageOnly
                                },
                            ),
                        )
                    },
                    onLock = {
                        VaultSession.lock()
                        thumbnails.clear()
                        finish()
                    },
                    videoEnabled = BuildConfig.VIDEO_ENABLED,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // If the vault locked while we were away, there is nothing to show.
        if (!VaultSession.isUnlocked) {
            thumbnails.clear()
            finish()
        }
    }

    override fun onDestroy() {
        thumbnails.clear()
        super.onDestroy()
    }

    private fun importAll(uris: List<Uri>) {
        lifecycleScope.launch {
            val downsizer = Media3Downsizer(applicationContext)
            val imported = try {
                withContext(Dispatchers.IO) {
                    var count = 0
                    for (uri in uris) {
                        // The picker can hand back either; each takes its own path.
                        val isVideo = contentResolver.getType(uri)?.startsWith("video/") == true
                        val id = if (isVideo && BuildConfig.VIDEO_ENABLED) {
                            repository.importVideo(uri, downsizer)
                        } else {
                            repository.import(uri)
                        }
                        if (id != null) count++
                    }
                    count
                }
            } finally {
                // In a finally so a throw mid-import still releases the screen.
                finishImport()
            }

            if (imported == 0) {
                toast("Could not read what you picked")
                return@launch
            }
            toast(
                if (imported < uris.size) {
                    "Added $imported of ${uris.size}; the rest could not be read"
                } else {
                    "Added $imported to the vault"
                },
            )
            offerToDeleteOriginals(uris)
        }
    }

    private fun writeExport(entry: VaultRepository.Entry, destination: Uri) {
        lifecycleScope.launch {
            val written = withContext(Dispatchers.IO) {
                try {
                    contentResolver.openOutputStream(destination)?.use { out ->
                        repository.exportTo(entry.id, out)
                    } ?: false
                } catch (e: Exception) {
                    Log.w(TAG, "export failed", e)
                    false
                }
            }
            toast(if (written) "Saved. That copy is not encrypted." else "Could not save that")
        }
    }

    /**
     * The other half of the job: a copy in the vault is worth little while the
     * original still sits in Samsung Gallery for anyone to scroll past.
     *
     * From Android 11 this is a single system dialog that needs no storage
     * permission at all. Below that, deleting another app's media requires the
     * broad storage permission, which this app deliberately does not hold - so
     * it says so and leaves the originals alone rather than asking for a
     * permission that would itself look suspicious in the app's settings page.
     */
    private fun offerToDeleteOriginals(uris: List<Uri>) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            toast("Delete the originals in Gallery when you are ready")
            return
        }
        try {
            val sender: IntentSender = MediaStore.createDeleteRequest(contentResolver, uris).intentSender
            VaultSession.allowBriefAbsence()
            confirmOriginalDelete.launch(IntentSenderRequest.Builder(sender).build())
        } catch (e: Exception) {
            Log.w(TAG, "could not build a delete request", e)
            toast("Delete the originals in Gallery when you are ready")
        }
    }

    /** Releases the screen's importing state. Safe to call more than once. */
    private fun finishImport() {
        onImportFinished?.invoke()
        onImportFinished = null
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    companion object {
        private const val TAG = "Vault"

        /** A ceiling on one import so a stray "select all" cannot wedge the app. */
        private const val MAX_PER_IMPORT = 30
    }
}
