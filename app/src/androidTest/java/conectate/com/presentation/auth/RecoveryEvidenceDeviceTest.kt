package conectate.com.presentation.auth

import android.content.Context
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.ktor.utils.io.core.Input
import io.ktor.utils.io.core.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.coroutines.EmptyCoroutineContext

@RunWith(AndroidJUnit4::class)
class RecoveryEvidenceDeviceTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun readsFiveFilesAtTheExactLimitThroughAndroidContentUris() = withEvidenceFiles(5) { files ->
        val prepared = files.map { file ->
            file.writeEvidence(RECOVERY_EVIDENCE_MAX_BYTES)
            val selection = select(file)
            assertEquals(file.name, selection.name)
            assertEquals(RECOVERY_EVIDENCE_MAX_BYTES.toLong(), selection.size)
            prepareRecoveryEvidence(context, selection, EmptyCoroutineContext)
        }
        prepared.forEach { evidence ->
            assertEquals("text/plain", evidence.mime)
            assertEquals(RECOVERY_EVIDENCE_MAX_BYTES, evidence.content.block().use { input -> countBytes(input) })
        }
    }

    @Test
    fun opensTheProviderLazilyAndUsesActualBytesWhenMetadataIsStale() = withEvidenceFiles(1) { files ->
        val file = files.single()
        val evidence = prepareRecoveryEvidence(context, select(file), EmptyCoroutineContext)
        file.writeEvidence(700)
        assertEquals(700, evidence.content.block().use { input -> countBytes(input) })
    }

    @Test
    fun rejectsAFileThatGrewPastTheLimitAfterSelection() = withEvidenceFiles(1) { files ->
        val file = files.single()
        file.writeEvidence(128)
        val evidence = prepareRecoveryEvidence(context, select(file), EmptyCoroutineContext)
        file.writeEvidence(RECOVERY_EVIDENCE_MAX_BYTES + 1)
        val failure = assertThrows(RecoveryEvidenceReadException::class.java) {
            evidence.content.block().use { input -> countBytes(input) }
        }
        assertEquals("${file.name} supera los 8 MB.", failure.message)
    }

    @Test
    fun reportsEmptyAndDeletedFilesWithoutClaimingANetworkError() = withEvidenceFiles(1) { files ->
        val file = files.single()
        val evidence = prepareRecoveryEvidence(context, select(file), EmptyCoroutineContext)
        val empty = assertThrows(RecoveryEvidenceReadException::class.java) {
            evidence.content.block().use { input -> countBytes(input) }
        }
        assertEquals("${file.name} está vacío.", empty.message)
        assertTrue(file.delete())
        val deleted = assertThrows(RecoveryEvidenceReadException::class.java) { evidence.content.block() }
        assertTrue(deleted.message.orEmpty().contains(file.name))
        assertTrue(deleted.message.orEmpty().contains("Vuelve a seleccionarlo"))
    }

    @Test
    fun anOwnerCanCancelAfterAChunkAndBeforeOpeningAnotherFile() = withEvidenceFiles(1) { files ->
        val file = files.single()
        file.writeEvidence(256 * 1024)
        val owner = Job()
        val evidence = prepareRecoveryEvidence(context, select(file), owner)
        val input = evidence.content.block()
        input.use {
            val first = ByteArray(16 * 1024)
            assertTrue(it.readAvailable(first) > 0)
            owner.cancel()
            assertThrows(CancellationException::class.java) { countBytes(it) }
        }
        assertFalse(owner.isActive)
        assertThrows(CancellationException::class.java) { evidence.content.block() }
    }

    private fun select(file: File): RecoveryEvidenceSelection {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
        return readRecoveryEvidenceMetadata(context, uri)
    }

    private fun countBytes(input: Input): Int {
        val chunk = ByteArray(32 * 1024)
        var total = 0
        while (true) {
            val count = input.readAvailable(chunk)
            if (count <= 0) return total
            assertTrue((0 until count).all { chunk[it] == 65.toByte() })
            total += count
        }
    }

    private fun File.writeEvidence(size: Int) {
        val chunk = ByteArray(32 * 1024) { 65 }
        outputStream().use { output ->
            var remaining = size
            while (remaining > 0) {
                val count = minOf(remaining, chunk.size)
                output.write(chunk, 0, count)
                remaining -= count
            }
        }
    }

    private fun withEvidenceFiles(count: Int, verify: (List<File>) -> Unit) {
        val directory = File(context.cacheDir, "file-provider/recovery-evidence").apply { mkdirs() }
        val files = List(count) { File.createTempFile("recovery-probe-", ".txt", directory) }
        try {
            verify(files)
        } finally {
            files.forEach { it.delete() }
        }
    }
}
