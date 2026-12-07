package conectate.com.util

import android.content.Context
import android.util.Log
import conectate.com.BuildConfig
import conectate.com.data.localfallback.UbuntuStorageUrl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.util.concurrent.atomic.AtomicLong

/**
 * Prepares the first video while the feed list is still loading.
 *
 * Measured over the public routes a phone uses, a cold TLS connection costs about 0.6 s to the
 * media edge and 1 s to the Funnel, against 0.2 s once warm. Without this, the first video paid
 * both after the feed arrived, plus the disk-cache index load on its loading thread.
 *
 * Only unauthenticated HEAD requests to non-storage paths are sent (the edge root and the public
 * readiness check), so no token, cookie or media address leaves the device and the media edge
 * never contacts the origin. The shared media client keeps the connections for later reads.
 */
internal object MediaNetworkWarmup {
    // OkHttp keeps idle connections for five minutes; warming again sooner is redundant.
    const val MIN_INTERVAL_MS = 4 * 60_000L
    private const val TIMEOUT_MS = 4_000L
    private const val TAG = "MediaNetworkWarmup"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lastStartedAtMs = AtomicLong(Long.MIN_VALUE)

    fun start(context: Context, nowMs: Long = android.os.SystemClock.elapsedRealtime()) {
        val previous = lastStartedAtMs.get()
        if (!shouldWarm(nowMs, previous) || !lastStartedAtMs.compareAndSet(previous, nowMs)) return
        val appContext = context.applicationContext
        val urls = warmupUrls(BuildConfig.MEDIA_EDGE_ORIGIN, UbuntuStorageUrl.baseUrl)
        scope.launch { runCatching { VideoCache.prepare(appContext) } }
        if (urls.isEmpty()) return
        val client = MediaPlaybackDataSources.boundedPrefetchClient(TIMEOUT_MS)
        urls.forEach { url ->
            scope.launch {
                runCatching {
                    client.newCall(Request.Builder().url(url).head().build()).execute().close()
                }.onFailure { if (BuildConfig.DEBUG) Log.d(TAG, "Warm-up skipped: ${it.javaClass.simpleName}") }
            }
        }
    }

    internal fun shouldWarm(nowMs: Long, lastStartedAtMs: Long): Boolean =
        lastStartedAtMs == Long.MIN_VALUE || nowMs - lastStartedAtMs >= MIN_INTERVAL_MS

    /** HTTPS origins only, reduced to a path that carries no media and needs no credentials. */
    internal fun warmupUrls(edgeOrigin: String, backendUrl: String): List<String> {
        val edge = edgeOrigin.trim().toHttpUrlOrNull()
            ?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() }
            ?.newBuilder()?.encodedPath("/")?.query(null)?.fragment(null)?.build()
        val backend = backendUrl.trim().toHttpUrlOrNull()
            ?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() }
            ?.newBuilder()?.encodedPath("/ready")?.query(null)?.fragment(null)?.build()
        return listOfNotNull(edge, backend).map { it.toString() }.distinct()
    }
}
