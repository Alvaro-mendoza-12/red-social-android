package conectate.com.util

import org.junit.Assert.assertEquals
import org.junit.Test

class CallMessageUiTest {
    private fun subtitle(content: String) = buildCallMessageUiModel("call", content)!!.subtitle

    @Test fun durationIsReadWhateverTheCaseOrAccent() {
        assertEquals("1 min 5 s", subtitle("Duración: 01:05"))
        assertEquals("1 min 5 s", subtitle("duracion • 01:05"))
        assertEquals("1 h 2 min 3 s", subtitle("Llamada de voz · DURACIÓN 1:02:03"))
    }

    @Test fun completedCallsWrittenByTheAppKeepTheirDuration() {
        assertEquals("2 min", subtitle("Llamada completada • 02:00"))
        assertEquals("Completada", subtitle("Llamada completada"))
    }

    @Test fun outcomesAreRecognised() {
        assertEquals(CallMessageTone.MISSED, buildCallMessageUiModel("call", "Llamada no contestada")!!.tone)
        assertEquals("Rechazada", subtitle("Llamada rechazada"))
    }
}
