package nz.corefocus.firewall.vault

import android.media.MediaDataSource
import java.io.RandomAccessFile

/**
 * Lets the platform's media player read a video straight out of the vault.
 *
 * The player asks for byte ranges; each request decrypts only the chunks it
 * touches. Nothing is ever written out in the clear to make playback work -
 * there is no temporary file behind this.
 */
class VaultMediaDataSource(
    private val file: RandomAccessFile,
    private val reader: ChunkedMedia.Reader,
) : MediaDataSource() {

    val plainLength: Long get() = reader.plainLength

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int =
        reader.readAt(position, buffer, offset, size)

    override fun getSize(): Long = reader.plainLength

    override fun close() {
        file.close()
    }
}
