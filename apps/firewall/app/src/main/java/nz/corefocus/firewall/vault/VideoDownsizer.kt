package nz.corefocus.firewall.vault

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume

/**
 * Makes a video smaller before it is stored.
 *
 * Downsizing is right for video in a way it never was for photos: a minute of
 * 4K is hundreds of megabytes, and nobody watching on a phone screen can tell
 * it from 720p.
 *
 * It is an interface because it is the one step of an import that depends on
 * the device's hardware encoders, and so the one step that can fail for
 * reasons nothing here controls. A failure is not an error to the importer:
 * the clip is simply kept at the size it arrived.
 */
interface VideoDownsizer {
    /** Writes a smaller copy of [input] to [output]. False means "could not; use the original". */
    suspend fun downsize(input: File, output: File, targetHeight: Int): Boolean
}

/** Transcodes with the platform's own codecs, through Media3's Transformer. */
class Media3Downsizer(private val context: Context) : VideoDownsizer {

    @OptIn(UnstableApi::class)
    override suspend fun downsize(input: File, output: File, targetHeight: Int): Boolean {
        val finished = withTimeoutOrNull(TIMEOUT_MILLIS) {
            // Transformer has to be built and driven from a thread with a looper.
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { continuation ->
                    val transformer = Transformer.Builder(context)
                        .setVideoMimeType(MimeTypes.VIDEO_H264)
                        .setAudioMimeType(MimeTypes.AUDIO_AAC)
                        .addListener(
                            object : Transformer.Listener {
                                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                    if (continuation.isActive) continuation.resume(true)
                                }

                                override fun onError(
                                    composition: Composition,
                                    exportResult: ExportResult,
                                    exportException: ExportException,
                                ) {
                                    Log.w(TAG, "could not downsize video", exportException)
                                    if (continuation.isActive) continuation.resume(false)
                                }
                            },
                        )
                        .build()

                    val item = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(input)))
                        .setEffects(Effects(emptyList(), listOf<Effect>(Presentation.createForHeight(targetHeight))))
                        .build()

                    continuation.invokeOnCancellation { transformer.cancel() }
                    try {
                        transformer.start(item, output.absolutePath)
                    } catch (e: Exception) {
                        Log.w(TAG, "could not start downsizing", e)
                        if (continuation.isActive) continuation.resume(false)
                    }
                }
            }
        }
        return finished == true && output.isFile && output.length() > 0
    }

    private companion object {
        const val TAG = "Vault"
        const val TIMEOUT_MILLIS = 10 * 60_000L
    }
}
