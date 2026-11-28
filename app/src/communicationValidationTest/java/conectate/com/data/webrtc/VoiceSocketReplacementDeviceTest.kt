package conectate.com.data.webrtc

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VoiceSocketReplacementDeviceTest {
    @Test fun onlyNewLocalSocketReplacesNativePeersBeforeJoiningAgain(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = WebRTCManager(context, object : SignalingEvents {
            override fun onSendOffer(targetSocketId: String, offer: JSONObject) = Unit
            override fun onSendAnswer(targetSocketId: String, answer: JSONObject) = Unit
            override fun onSendIceCandidate(targetSocketId: String, candidate: JSONObject) = Unit
        }, initialAudioEnabled = false)

        suspend fun bind(socketId: String) {
            val ready = CompletableDeferred<Unit>()
            manager.bindVoiceSignalingSocket("a-local", socketId) { ready.complete(Unit) }
            withTimeout(8_000) { ready.await() }
        }

        try {
            bind("local-first")
            manager.onUserJoined("remote-one", "z-remote")
            val original = withTimeout(12_000) {
                manager.peerConnectionStates.first { it.containsKey("remote-one") }
            }

            bind("local-first")
            assertEquals(original, manager.peerConnectionStates.value)

            bind("local-replacement")
            assertTrue("The old native peer must be retired before rejoining", manager.peerConnectionStates.value.isEmpty())

            manager.onUserJoined("remote-one", "z-remote")
            withTimeout(12_000) {
                manager.peerConnectionStates.first { it.containsKey("remote-one") }
            }
        } finally {
            val closed = CompletableDeferred<Unit>()
            manager.destroy { closed.complete(Unit) }
            withTimeout(8_000) { closed.await() }
        }
    }
}
