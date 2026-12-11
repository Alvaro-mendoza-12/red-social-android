package conectate.com.presentation.live

import java.util.concurrent.atomic.AtomicBoolean

/** Runs the viewer cleanup once, whether the exit starts from the UI or from dispose. */
internal class LiveViewerExitGate {
    private val started = AtomicBoolean(false)

    fun runOnce(cleanup: () -> Unit): Boolean {
        if (!started.compareAndSet(false, true)) return false
        cleanup()
        return true
    }
}
