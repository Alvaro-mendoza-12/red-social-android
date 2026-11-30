package conectate.com.presentation.auth

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import conectate.com.data.localfallback.RecoveryUploadEvidence
import io.ktor.client.request.forms.InputProvider
import io.ktor.utils.io.streams.asInput
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.io.InputStream
import kotlin.coroutines.CoroutineContext

const val RECOVERY_EVIDENCE_MAX_BYTES = 8 * 1024 * 1024
data class RecoveryEvidenceSelection(val uri: Uri, val name: String, val mime: String, val size: Long)
fun readRecoveryEvidenceMetadata(context: Context, uri: Uri): RecoveryEvidenceSelection {
    var name = "evidencia"
    var size = -1L
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (nameIndex >= 0) name = cursor.getString(nameIndex).orEmpty().ifBlank { name }
            if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
        }
    }
    require(size <= RECOVERY_EVIDENCE_MAX_BYTES) { "$name supera los 8 MB." }
    return RecoveryEvidenceSelection(uri, name.take(160), context.contentResolver.getType(uri) ?: "application/octet-stream", size)
}

internal fun prepareRecoveryEvidence(
    context: Context,
    selection: RecoveryEvidenceSelection,
    owner: CoroutineContext,
): RecoveryUploadEvidence {
    val name = selection.name
    return RecoveryUploadEvidence(name, selection.mime, InputProvider {
        owner.ensureActive()
        val stream = readFromProvider(name) { context.contentResolver.openInputStream(selection.uri) }
            ?: throw RecoveryEvidenceReadException("No se pudo abrir $name. Vuelve a seleccionarlo.")
        BoundedRecoveryEvidenceStream(stream, name, owner).asInput()
    })
}

internal class RecoveryEvidenceReadException(message: String, cause: Throwable? = null) : IOException(message, cause)

private inline fun <T> readFromProvider(name: String, read: () -> T): T = try {
    read()
} catch (error: IOException) {
    throw RecoveryEvidenceReadException("No se pudo leer $name. Vuelve a seleccionarlo.", error)
} catch (error: SecurityException) {
    throw RecoveryEvidenceReadException("Vuelve a dar acceso a $name seleccionándolo otra vez.", error)
}

internal class BoundedRecoveryEvidenceStream(
    private val source: InputStream,
    private val name: String,
    private val owner: CoroutineContext,
) : InputStream() {
    private var bytesRead = 0

    override fun read(): Int {
        owner.ensureActive()
        val byte = readFromProvider(name) { source.read() }
        track(if (byte == -1) -1 else 1)
        return byte
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (offset < 0 || length < 0 || offset > buffer.size - length) throw IndexOutOfBoundsException()
        if (length == 0) return 0
        owner.ensureActive()
        val remainingWithCheck = RECOVERY_EVIDENCE_MAX_BYTES - bytesRead + 1
        val count = readFromProvider(name) { source.read(buffer, offset, minOf(length, remainingWithCheck)) }
        if (count == 0) throw RecoveryEvidenceReadException("No se pudo leer $name. Vuelve a seleccionarlo.")
        track(count)
        return count
    }

    private fun track(count: Int) {
        if (count == -1) {
            if (bytesRead == 0) throw RecoveryEvidenceReadException("$name está vacío.")
        } else {
            if (count > RECOVERY_EVIDENCE_MAX_BYTES - bytesRead) {
                throw RecoveryEvidenceReadException("$name supera los 8 MB.")
            }
            bytesRead += count
        }
    }

    override fun close() = source.close()
}
