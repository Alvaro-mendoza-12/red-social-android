package conectate.com.data.supabase

/**
 * When a request may use the stored Ubuntu access token without waiting for the refresh lock.
 *
 * Ubuntu's refresh keeps the same device session and only issues a new access JWT, so the
 * previous token stays valid until it expires. A still-valid token therefore need not wait
 * for the startup validation: without this, the first feed request and the first video or
 * image waited for a whole refresh round trip after every cold start.
 *
 * A token that expires within [REFRESH_MARGIN_SECONDS] still waits, and so does a session
 * that has never been validated in this process while no validation is running.
 */
internal object LocalSessionRefreshPolicy {
    const val REFRESH_MARGIN_SECONDS = 10 * 60L
    const val VALIDATION_INTERVAL_MS = 12 * 60 * 60_000L
    const val ATTEMPT_INTERVAL_MS = 60_000L

    fun mayUseStoredToken(
        force: Boolean,
        accessNeedsRefresh: Boolean,
        nowMs: Long,
        lastSuccessAtMs: Long,
        lastAttemptAtMs: Long,
        refreshInProgress: Boolean,
    ): Boolean {
        if (force || accessNeedsRefresh) return false
        val recentlyValidated = nowMs - lastSuccessAtMs < VALIDATION_INTERVAL_MS
        val recentlyAttempted = nowMs - lastAttemptAtMs < ATTEMPT_INTERVAL_MS
        return recentlyValidated || recentlyAttempted || refreshInProgress
    }
}
