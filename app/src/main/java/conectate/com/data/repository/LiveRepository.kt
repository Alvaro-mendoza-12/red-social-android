package conectate.com.data.repository

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import conectate.com.core.concurrency.nextRetryDelayMs
import conectate.com.core.concurrency.DispatcherProvider
import conectate.com.core.concurrency.newSafeScope
import conectate.com.core.observability.AppMetrics
import conectate.com.data.model.ActiveLiveSession
import conectate.com.data.model.LiveComment
import conectate.com.data.model.LiveBattleState
import conectate.com.data.model.LiveBattleStatus
import conectate.com.data.model.LiveCollaborationCapabilities
import conectate.com.data.model.LiveGuestAccessState
import conectate.com.data.model.LiveGuestParticipant
import conectate.com.data.model.LiveGuestRequest
import conectate.com.data.model.LiveGuestRequestStatus
import conectate.com.data.model.LiveGuestInvitation
import conectate.com.data.model.LiveBattle
import conectate.com.data.model.LiveBattleCandidate
import conectate.com.data.model.LiveQuality
import conectate.com.data.model.LiveReaction
import conectate.com.data.model.LiveModerationState
import conectate.com.data.model.LiveRole
import conectate.com.data.model.LiveSource
import conectate.com.data.model.LiveStream
import conectate.com.data.model.LiveMusicPlaybackState
import conectate.com.data.model.LiveViewerParticipant
import conectate.com.data.model.LiveGiftEvent
import conectate.com.data.model.GiftReceipt
import conectate.com.data.model.VirtualGift
import conectate.com.data.localfallback.LocalFallbackApiClient
import conectate.com.data.localfallback.UbuntuRealtimeClient
import conectate.com.data.livekit.shouldClearPreviousCollaborationParticipant
import conectate.com.data.livekit.LiveCollaborationConnectionGate
import conectate.com.data.livekit.LiveKitRoomBridge
import conectate.com.data.local.prefs.LivePreferences
import conectate.com.data.model.LiveCreatorLayoutStyle
import conectate.com.data.signaling.SignalingConfig
import conectate.com.data.signaling.MediaSignalingTransportPlan
import conectate.com.data.signaling.MediaSignalingFallback
import conectate.com.data.signaling.isCurrentMediaSignalingSession
import conectate.com.data.signaling.attachBearerToken
import conectate.com.data.signaling.attachSignalingAffinity
import conectate.com.data.supabase.AuthService
import conectate.com.data.supabase.AuthSessionLease
import conectate.com.data.supabase.SupabaseConfig
import conectate.com.data.supabase.StorageService
import conectate.com.data.webrtc.LiveCameraFilter
import conectate.com.data.webrtc.LiveCameraAdjustments
import conectate.com.data.webrtc.LiveFilterPerformanceState
import conectate.com.data.webrtc.WebRTCManager
import conectate.com.data.webrtc.LiveMusicAudioMixer
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.realtime.*
import io.socket.client.IO
import io.socket.client.Socket
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.webrtc.VideoTrack
import org.webrtc.EglBase
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.coroutines.flow.combine
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import conectate.com.services.LiveForegroundService
import java.time.Instant
import java.net.HttpURLConnection
import java.net.URL
import conectate.com.util.VideoUtils
import conectate.com.domain.live.LiveForegroundSession
import conectate.com.domain.live.LiveForegroundSessionController

internal fun resolvedInitialHostVideoEnabled(
    source: LiveSource,
    requestedEnabled: Boolean?,
): Boolean = source != LiveSource.AUDIO && (requestedEnabled ?: true)

@Singleton
class LiveRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val supabaseConfig: SupabaseConfig,
    private val authService: AuthService,
    private val userRepository: UserRepository,
    private val localFallbackApiClient: LocalFallbackApiClient,
    private val ubuntuRealtimeClient: UbuntuRealtimeClient,
    private val liveKitRoomBridge: LiveKitRoomBridge,
    private val storageService: StorageService,
    private val livePreferences: LivePreferences,
    private val appMetrics: AppMetrics,
    private val interactiveMediaGate: conectate.com.core.media.InteractiveMediaGate,
    private val sessionPlatform: LiveSessionPlatform,
    private val dispatchers: DispatcherProvider
) : LiveForegroundSessionController {
    private companion object {
        private const val SOCKET_RECONNECT_ATTEMPTS = 10
        private const val SOCKET_RECONNECT_DELAY_MS = 1_000L
        private const val SOCKET_RECONNECT_DELAY_MAX_MS = 12_000L
        private const val SUBSCRIPTION_RETRY_INITIAL_MS = 2_000L
        private const val SUBSCRIPTION_RETRY_MAX_MS = 30_000L
        private const val SUBSCRIPTION_RESTART_GRACE_MS = 1_000L
        private const val LOCAL_LIVE_REFRESH_MS = 5_000L
        private const val LOCAL_COMMENT_REFRESH_MS = 1_500L
        private const val REACTION_BATCH_WINDOW_MS = 500L
        private const val REACTION_BATCH_MAX = 10
        private const val MAX_ACTIVE_REACTION_PARTICLES = 12
        private const val SOURCE_PERSIST_TIMEOUT_MS = 4_000L
        private const val LIVE_END_CONFIRMATION_TIMEOUT_MS = 3_000L
    }

    private val scope = newSafeScope("LiveRepository", dispatchers.io)
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val livePresenceUrl: String
        get() = "${SignalingConfig.BASE_URL}/live-active-ids"

    private val signalingUrl: String
        get() = SignalingConfig.LIVE_URL
    @Volatile
    private var socket: Socket? = null
    @Volatile private var pendingViewerSocketStartup: LiveSocketStartup? = null
    private var webRTCManager: WebRTCManager? = null
    private val mediaVisitStateLock = Any()
    @Volatile private var mediaVisit: LiveMediaVisit? = null
    private var commentsChannel: RealtimeChannel? = null
    private var commentsJob: Job? = null
    private val pendingLiveCommentIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val removedLiveCommentIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val liveCommentRevision = java.util.concurrent.atomic.AtomicLong()
    @Volatile
    private var adaptiveQualityJob: Job? = null
    private var socketEndpointRecoveryJob: Job? = null
    private var mediaConnectionTimeoutJob: Job? = null
    @Volatile
    private var mediaTransitionJob: Job? = null
    @Volatile
    private var projectionStopJob: Job? = null
    @Volatile
    private var projectionStopToken: String? = null
    private val projectionStopJobLock = Any()
    private val setupProjectionIntentLock = Any()
    private var pendingSetupProjectionIntent: Intent? = null
    private var pendingSetupProjectionOwner: LiveMediaVisit? = null
    @Volatile
    private var setupCameraPreviewActive = false
    private val _isFrontCamera = MutableStateFlow(true)
    val isFrontCamera: StateFlow<Boolean> = _isFrontCamera.asStateFlow()
    private val projectionState = LiveProjectionStateCoordinator()
    private val sourcePersistenceMutex = Mutex()
    private val sessionStartupMutex = Mutex()
    private val closeCoordinator = LiveSessionCloseCoordinator()
    private val mediaTransitionGate = LiveMediaTransitionGate()
    private val guestMediaStartCoordinator = LiveGuestMediaStartCoordinator()
    private val reactionExpiryJobs = ConcurrentHashMap<String, Job>()
    private val reactionBatchLock = Any()
    private var reactionBatchJob: Job? = null
    private var pendingReactionCount = 0
    private var pendingReactionLiveId = ""
    private var pendingReactionUserId = ""
    private val localReactionBatches = LinkedHashMap<String, Int>()
    private val liveEndConfirmationLock = Any()
    private var pendingLiveEndConfirmation: Pair<String, CompletableDeferred<Boolean>>? = null
    private val knownViewerSocketIds = ConcurrentHashMap.newKeySet<String>()
    private var lastAdaptiveQualityChangeAtMs: Long = 0L
    private var hostSessionStartedElapsedMs: Long = 0L
    @Volatile
    private var lastGhostReconciliationUserId: String? = null
    private val collaborationConnectionGate = LiveCollaborationConnectionGate()
    private data class ConfirmedCollaboration(val liveId: String, val userId: String, val accessToken: String)
    @Volatile
    private var confirmedCollaboration: ConfirmedCollaboration? = null
    private val connectedLiveKitLiveId: String? get() = confirmedCollaboration?.liveId
    @Volatile
    private var followHostCollaborationControls = false

    // Live stats (host-side)
    private val _audienceStats = MutableStateFlow(conectate.com.data.model.LiveAudienceStats())
    val audienceStats = _audienceStats.asStateFlow()
    private var sessionCommentCount: Int = 0
    private var sessionReactionCount: Int = 0
    private val liveMusicMixer = LiveMusicAudioMixer(context)

    private val _activeStreams = MutableStateFlow<List<LiveStream>>(emptyList())
    val activeStreams: StateFlow<List<LiveStream>> = _activeStreams.asStateFlow()

    private val _liveReplays = MutableStateFlow<List<LiveStream>>(emptyList())
    val liveReplays: StateFlow<List<LiveStream>> = _liveReplays.asStateFlow()

    private val _myLiveHistory = MutableStateFlow<List<LiveStream>>(emptyList())
    val myLiveHistory: StateFlow<List<LiveStream>> = _myLiveHistory.asStateFlow()

    private val _replayUploadProgress = MutableStateFlow(0f)
    val replayUploadProgress: StateFlow<Float> = _replayUploadProgress.asStateFlow()

    private val _activeSession = MutableStateFlow<ActiveLiveSession?>(null)
    val activeSession: StateFlow<ActiveLiveSession?> = _activeSession.asStateFlow()

    private val _liveMusic = MutableStateFlow(LiveMusicPlaybackState())
    val liveMusic: StateFlow<LiveMusicPlaybackState> = _liveMusic.asStateFlow()

    private val _comments = MutableStateFlow<List<LiveComment>>(emptyList())
    val comments: StateFlow<List<LiveComment>> = _comments.asStateFlow()

    private val _reactions = MutableStateFlow<List<LiveReaction>>(emptyList())
    val reactions: StateFlow<List<LiveReaction>> = _reactions.asStateFlow()

    private val _reactionCount = MutableStateFlow(0L)
    val reactionCount: StateFlow<Long> = _reactionCount.asStateFlow()

    private val giftEventStore = LiveGiftEventStore()
    val giftEvents: StateFlow<List<LiveGiftEvent>> = giftEventStore.events

    private val _viewerCount = MutableStateFlow(0)
    val viewerCount: StateFlow<Int> = _viewerCount.asStateFlow()

    private val _liveViewers = MutableStateFlow<List<LiveViewerParticipant>>(emptyList())
    val liveViewers: StateFlow<List<LiveViewerParticipant>> = _liveViewers.asStateFlow()

    private val _guestRequests = MutableStateFlow<List<LiveGuestRequest>>(emptyList())
    val guestRequests: StateFlow<List<LiveGuestRequest>> = _guestRequests.asStateFlow()

    private val _activeGuests = MutableStateFlow<List<LiveGuestParticipant>>(emptyList())
    private val viewerStartupTrace = conectate.com.core.observability.MediaStartupTrace()
    val viewerStartupPhases: StateFlow<Map<String, Long>> = viewerStartupTrace.snapshots
    val activeGuests: StateFlow<List<LiveGuestParticipant>> = _activeGuests.asStateFlow()

    private val _guestAccessState = MutableStateFlow(LiveGuestAccessState())
    val guestAccessState: StateFlow<LiveGuestAccessState> = _guestAccessState.asStateFlow()

    private val _isGuestBroadcasting = MutableStateFlow(false)
    val isGuestBroadcasting: StateFlow<Boolean> = _isGuestBroadcasting.asStateFlow()

    private val _isGuestMicEnabled = MutableStateFlow(true)
    val isGuestMicEnabled: StateFlow<Boolean> = _isGuestMicEnabled.asStateFlow()

    private val _isGuestVideoEnabled = MutableStateFlow(true)
    val isGuestVideoEnabled: StateFlow<Boolean> = _isGuestVideoEnabled.asStateFlow()

    private val _battleState = MutableStateFlow(LiveBattleState())
    val battleState: StateFlow<LiveBattleState> = _battleState.asStateFlow()

    private val _collaborationCapabilities = MutableStateFlow(LiveCollaborationCapabilities())
    val collaborationCapabilities: StateFlow<LiveCollaborationCapabilities> = _collaborationCapabilities.asStateFlow()

    private val _guestInvitations = MutableStateFlow<List<LiveGuestInvitation>>(emptyList())
    private val eligibleGuestInvitationIds = MutableStateFlow<Set<String>>(emptySet())
    val guestInvitations: StateFlow<List<LiveGuestInvitation>> = _guestInvitations.asStateFlow()

    private val _activeBattle = MutableStateFlow<LiveBattle?>(null)
    val activeBattle: StateFlow<LiveBattle?> = _activeBattle.asStateFlow()
    private val _battleCandidates = MutableStateFlow<List<LiveBattleCandidate>>(emptyList())
    val battleCandidates: StateFlow<List<LiveBattleCandidate>> = _battleCandidates.asStateFlow()
    private val _liveSupporters = MutableStateFlow<List<conectate.com.data.model.LiveSupporter>>(emptyList())
    val liveSupporters: StateFlow<List<conectate.com.data.model.LiveSupporter>> = _liveSupporters.asStateFlow()

    private val _moderationState = MutableStateFlow(LiveModerationState())
    val moderationState: StateFlow<LiveModerationState> = _moderationState.asStateFlow()

    private val _isMicEnabled = MutableStateFlow(true)
    val isMicEnabled: StateFlow<Boolean> = _isMicEnabled.asStateFlow()

    private val _isMediaReady = MutableStateFlow(false)
    val isMediaReady: StateFlow<Boolean> = _isMediaReady.asStateFlow()

    private val _isPaused = MutableStateFlow(false)
    val isPaused: StateFlow<Boolean> = _isPaused.asStateFlow()

    private val _isVideoEnabled = MutableStateFlow(true)
    val isVideoEnabled: StateFlow<Boolean> = _isVideoEnabled.asStateFlow()

    @Volatile
    private var pendingInitialHostVideoEnabled: Boolean? = null

    fun setInitialHostVideoEnabled(enabled: Boolean) {
        pendingInitialHostVideoEnabled = enabled
    }

    fun initialHostVideoEnabled(source: LiveSource): Boolean =
        resolvedInitialHostVideoEnabled(source, pendingInitialHostVideoEnabled)

    private val _currentSource = MutableStateFlow(LiveSource.CAMERA)
    val currentSource: StateFlow<LiveSource> = _currentSource.asStateFlow()

    private val _cameraFilter = MutableStateFlow(livePreferences.cameraFilter)
    val cameraFilter: StateFlow<LiveCameraFilter> = _cameraFilter.asStateFlow()

    private val _cameraAdjustments = MutableStateFlow(LiveCameraAdjustments(enabled = true))
    val cameraAdjustments: StateFlow<LiveCameraAdjustments> = _cameraAdjustments.asStateFlow()

    private val _creatorLayoutStyle = MutableStateFlow(livePreferences.creatorLayoutStyle)
    val creatorLayoutStyle: StateFlow<LiveCreatorLayoutStyle> = _creatorLayoutStyle.asStateFlow()

    private val _cameraFilterPerformance = MutableStateFlow(
        _cameraFilter.value.toDefaultPerformanceState()
    )
    val cameraFilterPerformance: StateFlow<LiveFilterPerformanceState> =
        _cameraFilterPerformance.asStateFlow()

    private val _isMediaTransitioning = MutableStateFlow(false)
    val isMediaTransitioning: StateFlow<Boolean> = _isMediaTransitioning.asStateFlow()

    private val _quality = MutableStateFlow(LiveQuality.P720)
    val quality: StateFlow<LiveQuality> = _quality.asStateFlow()

    private val _localVideoTrack = MutableStateFlow<VideoTrack?>(null)
    val localVideoTrack: StateFlow<VideoTrack?> = _localVideoTrack.asStateFlow()

    private val _remoteVideoTracks = MutableStateFlow<Map<String, VideoTrack>>(emptyMap())
    val remoteVideoTracks: StateFlow<Map<String, VideoTrack>> = _remoteVideoTracks.asStateFlow()

    private val _eglBaseContext = MutableStateFlow<EglBase.Context?>(null)
    val eglBaseContext: StateFlow<EglBase.Context?> = _eglBaseContext.asStateFlow()

    private val _runtimeErrors = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val runtimeErrors: SharedFlow<String> = _runtimeErrors.asSharedFlow()

    @Volatile
    private var screenCaptureActive = false

    init {
        scope.launch {
            authService.accountVisitChanges.collect {
                val departing = mediaVisit ?: return@collect
                if (!departing.account.isCurrent()) {
                    // This is the withContext child that owns preparation, never its caller's parent.
                    departing.startupJob?.cancel(CancellationException("La cuenta cambió durante el arranque del LIVE."))
                    sessionStartupMutex.withLock {
                        if (mediaVisit === departing && !departing.account.isCurrent()) {
                            closeMediaVisit(departing).onFailure { error ->
                                android.util.Log.w("LiveRepository", "Outgoing LIVE visit cleanup needs attention", error)
                            }
                        }
                    }
                }
            }
        }
        scope.launch {
            combine(_guestInvitations, _activeSession, eligibleGuestInvitationIds) { invitations, active, eligible -> Triple(invitations, active, eligible) }.collect { (invitations, session, eligible) ->
                val active = session ?: return@collect
                if (active.role != LiveRole.VIEWER) return@collect
                val owner = authService.getCurrentUserId()?.trim().orEmpty()
                val own = invitations.firstOrNull { it.liveId.equals(active.stream.id, true) && it.inviteeUserId.equals(owner, true) } ?: return@collect
                if (own.id !in eligible) return@collect
                val status = when (own.status.lowercase()) {
                    "accepted" -> LiveGuestRequestStatus.ACCEPTED
                    "pending" -> LiveGuestRequestStatus.PENDING
                    else -> LiveGuestRequestStatus.NONE
                }
                if (status != LiveGuestRequestStatus.ACCEPTED && _isGuestBroadcasting.value) stopGuestMedia(emitLeave = false)
                _guestAccessState.value = LiveGuestAccessState(status = status, message = when (status) {
                    LiveGuestRequestStatus.ACCEPTED -> "Solicitud aceptada. Elige tu cámara y micrófono para entrar."
                    LiveGuestRequestStatus.PENDING -> "Solicitud enviada al anfitrión."
                    else -> "La solicitud fue cerrada."
                })
            }
        }
        scope.launch {
            if (usesUbuntuPersistence()) {
                conectate.com.core.network.refreshWhileObserved(_activeStreams.subscriptionCount, LOCAL_LIVE_REFRESH_MS) {
                    refreshActiveStreams()
                }
            } else {
                refreshActiveStreams()
                subscribeToLiveStreams()
            }
        }
        scope.launch {
            liveKitRoomBridge.errors.collect { message -> _runtimeErrors.emit(message) }
        }
        scope.launch {
            liveKitRoomBridge.state.collect { state ->
                if (state == LiveKitRoomBridge.State.DISCONNECTED) {
                    val departed = confirmedCollaboration
                    val version = collaborationConnectionGate.snapshot()
                    if (departed != null) collaborationConnectionGate.ifLatest(version) {
                        if (liveKitRoomBridge.state.value == LiveKitRoomBridge.State.DISCONNECTED &&
                            confirmedCollaboration === departed
                        ) {
                            confirmedCollaboration = null
                            followHostCollaborationControls = false
                            clearCollaborationParticipant(departed.accessToken, departed.liveId)
                        }
                    }
                }
            }
        }
    }

    private fun usesUbuntuPersistence(): Boolean =
        supabaseConfig.isLocalFallbackPrimary || authService.isLocalFallbackModeEnabled()

    private fun localAccessToken(): String = authService.getAccessToken()?.trim().orEmpty()

    private fun isCurrentMediaVisit(owner: LiveMediaVisit): Boolean = mediaVisit === owner && owner.isCurrent()

    /** Account changes and local publication share an order; teardown never takes Auth while holding this monitor. */
    private fun commitMediaVisit(owner: LiveMediaVisit, action: () -> Unit): Boolean {
        var applied = false
        authService.commitForAccountLease(owner.account) {
            synchronized(mediaVisitStateLock) {
                if (mediaVisit === owner && !owner.closing) { action(); applied = true }
            }
        }
        return applied
    }

    private suspend fun requireMediaVisit(owner: LiveMediaVisit) {
        currentCoroutineContext().ensureActive()
        if (!isCurrentMediaVisit(owner)) throw CancellationException("La visita del LIVE cambió.")
    }

    internal fun createScreenEntry(): LiveScreenEntry = LiveScreenEntry(authService.captureAccountLease())

    internal fun ownsScreenEntry(entry: LiveScreenEntry): Boolean {
        if (entry.closed || !entry.account.isCurrent()) return false
        val owner = entry.media ?: return false
        return isCurrentMediaVisit(owner) && owner.screenEntry === entry
    }

    /** Synchronous controls commit under the same account/media order as attachment and teardown. */
    internal fun commitScreenEntry(entry: LiveScreenEntry, action: () -> Unit): Boolean {
        val owner = entry.media ?: return false
        var applied = false
        commitMediaVisit(owner) {
            if (!entry.closed && owner.screenEntry === entry) { action(); applied = true }
        }
        return applied
    }

    /** Host preparation may adopt its own existing setup motor before publication. */
    internal fun adoptScreenSetupPreview(entry: LiveScreenEntry): Boolean {
        // A preview still being promoted belongs to that startup. Revoking its
        // route here would cancel startup and destroy a motor we just adopted.
        if (!sessionStartupMutex.tryLock()) return false
        return try {
            val owner = mediaVisit?.takeIf { it.previewSource != null && it.liveId == null && it.belongsTo(entry.account) }
                ?: return false
            if (entry.closed) return false
            try { attachScreenEntry(owner, entry); true } catch (_: CancellationException) { false }
        } finally { sessionStartupMutex.unlock() }
    }

    internal fun stopScreenSetupPreview(entry: LiveScreenEntry) {
        val owner = entry.media ?: return
        scope.launch {
            if (ownsScreenEntry(entry)) stopSetupCameraPreview(owner)
        }
    }

    private fun attachScreenEntry(owner: LiveMediaVisit, entry: LiveScreenEntry?) {
        if (entry == null) return
        var previous: LiveScreenEntry? = null
        var attached = false
        commitMediaVisit(owner) {
            if (entry.bind(owner)) {
                previous = owner.screenEntry?.takeUnless { it === entry }
                owner.screenEntry = entry
                attached = true
            }
        }
        if (!attached) throw CancellationException("La entrada a este LIVE ya no está vigente.")
        previous?.abandon()
        entry.notifyMediaBound()
    }

    internal fun abandonScreenEntry(entry: LiveScreenEntry) = entry.abandon()

    /** The repository owns completion so disposing a route cannot cancel its requested teardown. */
    internal fun closeScreenEntry(entry: LiveScreenEntry): CompletableDeferred<Result<Unit>> {
        val request = entry.requestClose()
        if (!request.launch) return request.result
        request.startup?.cancel()
        scope.launch(dispatchers.io) {
            val result = try {
                request.startup?.join()
                sessionStartupMutex.withLock {
                    val owner = request.media ?: entry.media
                    if (owner == null || mediaVisit !== owner || owner.screenEntry !== entry) Result.success(Unit)
                    else closeMediaVisit(owner)
                }
            } catch (error: Exception) { Result.failure(error) }
            request.result.complete(result)
        }
        return request.result
    }

    /** Caller owns sessionStartupMutex through lookup, native preparation and publication. */
    private suspend fun obtainMediaVisit(account: AuthSessionLease): LiveMediaVisit {
        account.requireCurrent()
        val previous = mediaVisit
        if (previous != null && !previous.belongsTo(account)) {
            closeMediaVisit(previous)
            if (mediaVisit === previous) throw IllegalStateException("El motor del LIVE anterior todavía no confirmó su cierre.")
        }
        account.requireCurrent()
        mediaVisit?.takeIf { it.belongsTo(account) }?.let { return it }
        var created: LiveMediaVisit? = null
        authService.commitForAccountLease(account) {
            synchronized(mediaVisitStateLock) {
                created = LiveMediaVisit(account, authService.getAccessToken().orEmpty(),
                    authService::commitForAccountLease, authService::getAccessToken).also { mediaVisit = it }
            }
        }
        return created ?: throw CancellationException("La cuenta cambió antes de preparar el LIVE.")
    }

    private suspend fun loadStreamForVisit(owner: LiveMediaVisit, liveId: String): Result<LiveStream> {
        requireMediaVisit(owner)
        val result = if (usesUbuntuPersistence()) {
            val token = owner.accessToken() ?: return Result.failure(IllegalStateException("Sesión no válida"))
            localFallbackApiClient.loadLiveStream(token, liveId)
        } else getLiveStreamById(liveId)
        requireMediaVisit(owner)
        return result
    }

    private suspend fun capabilitiesForVisit(owner: LiveMediaVisit): Result<LiveCollaborationCapabilities> {
        requireMediaVisit(owner)
        if (!usesUbuntuPersistence()) return Result.success(LiveCollaborationCapabilities())
        val token = owner.accessToken() ?: return Result.failure(IllegalStateException("Sesión no válida"))
        val result = localFallbackApiClient.loadLiveCollaborationCapabilities(token)
        requireMediaVisit(owner)
        result.onSuccess { value -> commitMediaVisit(owner) { _collaborationCapabilities.value = value } }
        return result
    }


    suspend fun refreshActiveStreams(): Result<Unit> = withContext(dispatchers.io) {
        if (usesUbuntuPersistence()) {
            val owner = authService.getCurrentUserId()
            val token = localAccessToken()
            if (token.isBlank()) {
                _activeStreams.value = emptyList()
                return@withContext Result.failure(IllegalStateException("Sesión no válida"))
            }
            return@withContext localFallbackApiClient.loadLiveStreams(token, limit = 60)
                .map { streams ->
                    if (owner == authService.getCurrentUserId()) {
                        _activeStreams.value = filterToServerActiveStreams(normalizeActiveStreams(streams))
                    }
                    Unit
                }
                .onFailure { error ->
                    android.util.Log.e("LiveRepository", "Error refreshing Ubuntu live streams", error)
                }
        }
        try {
            reconcileOwnedGhostStreamsIfNeeded()
            var streams = supabaseConfig.client.postgrest["live_streams"].select {
                filter { eq("is_active", true) }
                order("created_at", io.github.jan.supabase.postgrest.query.Order.DESCENDING)
                limit(60)
            }.decodeList<LiveStream>()
            val normalized = normalizeActiveStreams(streams)
            _activeStreams.value = filterToServerActiveStreams(normalized)
            Result.success(Unit)
        } catch (e: Exception) {
            if (supabaseConfig.reportServiceRestrictionIfPresent("live-streams-refresh", e)) {
                android.util.Log.w("LiveRepository", "Live streams unavailable because the Supabase project is restricted.")
            } else {
                android.util.Log.e("LiveRepository", "Error refreshing live streams", e)
            }
            Result.failure(e)
        }
    }

    private suspend fun reconcileOwnedGhostStreamsIfNeeded() {
        var currentUserId = authService.getCurrentUserId()?.trim().orEmpty()
        if (currentUserId.isBlank()) {
            lastGhostReconciliationUserId = null
            return }
        if (lastGhostReconciliationUserId == currentUserId) return

        val ownActiveStreams = try {
            supabaseConfig.client.postgrest["live_streams"].select {
                filter { eq("host_user_id", currentUserId) }
                filter { eq("is_active", true) }
                order("created_at", io.github.jan.supabase.postgrest.query.Order.DESCENDING)
                limit(10)
            }.decodeList<LiveStream>()
        } catch (e: Exception) {
            android.util.Log.w("LiveRepository", "Unable to inspect owned live rows for ghost cleanup", e)
            return
        }

        if (ownActiveStreams.isEmpty()) {
            lastGhostReconciliationUserId = currentUserId
            return
        }

        var activeIds = fetchServerActiveLiveIds(ownActiveStreams.map { it.id }) ?: return
        val localSessionId = _activeSession.value?.stream?.id?.trim().orEmpty()
        val ghosts = ownActiveStreams.filter { stream ->
            var streamId = stream.id.trim()
            streamId.isNotBlank() &&
                streamId != localSessionId &&
                !activeIds.contains(streamId)
        }

        ghosts.forEach { stream ->
            deactivateOwnedGhostStream(streamId = stream.id, currentUserId = currentUserId)
        }

        if (ghosts.isNotEmpty()) {
            android.util.Log.i(
                "LiveRepository",
                "Reconciled ${ghosts.size} ghost live row(s) for current user."
            )
        }
        lastGhostReconciliationUserId = currentUserId
    }

    private suspend fun deactivateOwnedGhostStream(streamId: String, currentUserId: String) {
        val cleanStreamId = streamId.trim()
        if (cleanStreamId.isBlank()) return

        var endedAt = Instant.now().toString()
        runCatching {
            try {
                supabaseConfig.client.postgrest["live_streams"].update({
                    set("is_active", false)
                    set("viewer_count", 0.toInt())
                    set("ended_at", endedAt)
                }) {
                    filter { eq("id", cleanStreamId) }
                    filter { eq("host_user_id", currentUserId) }
                }
            } catch (_: Exception) {
                supabaseConfig.client.postgrest["live_streams"].update({
                    set("is_active", false)
                    set("viewer_count", 0.toInt())
                }) {
                    filter { eq("id", cleanStreamId) }
                    filter { eq("host_user_id", currentUserId) }
                }
            }
        }.onFailure { error ->
            android.util.Log.w("LiveRepository", "Unable to deactivate ghost live $cleanStreamId", error)
        }
    }

    private fun normalizeActiveStreams(streams: List<LiveStream>): List<LiveStream> {
        return streams
            .filter { it.isActive }
            .distinctBy { stream ->
                val hostKey = stream.hostUserId.trim().lowercase()
                if (hostKey.isNotBlank()) hostKey else stream.id.trim()
            }
    }

    private fun filterToServerActiveStreams(streams: List<LiveStream>): List<LiveStream> {
        if (streams.isEmpty()) return emptyList()

        var activeIds = fetchServerActiveLiveIds(streams.map { it.id })
        if (activeIds == null) {
            android.util.Log.w(
                "LiveRepository",
                "Live presence endpoint unavailable. Falling back to DB active lives."
            )
            return streams
        }

        val filtered = streams.filter { stream -> activeIds.contains(stream.id.trim()) }
        val removed = streams.size - filtered.size
        if (removed > 0) {
            android.util.Log.i(
                "LiveRepository",
                "Filtered $removed ghost live(s) using signaling server presence."
            )
        }
        return filtered
    }

    private fun fetchServerActiveLiveIds(candidateIds: List<String>): Set<String>? {
        val normalizedIds = candidateIds
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
        if (normalizedIds.isEmpty()) return emptySet()

        return try {
            val query = normalizedIds.joinToString(",")
            var connection = URL("$livePresenceUrl?ids=$query").openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            connection.setRequestProperty("Accept", "application/json")

            val responseCode = connection.responseCode
            if (responseCode !in 200..299) {
                val errorMsg = connection.errorStream?.bufferedReader()?.use { it.readText() }
                android.util.Log.w(
                    "LiveRepository",
                    "Live presence endpoint returned $responseCode: $errorMsg"
                )
                return null
            }

            val response = connection.inputStream.bufferedReader().use { it.readText() }
            val body = org.json.JSONObject(response)
            val ids = body.optJSONArray("liveIds") ?: return emptySet()
            buildSet {
                for (i in 0 until ids.length()) {
                    var value = ids.optString(i).trim()
                    if (value.isNotBlank()) add(value)
                }
            }
        } catch (e: Exception) {
            android.util.Log.w("LiveRepository", "Failed to fetch live presence from signaling", e)
            null
        }
    }



    private suspend fun subscribeToLiveStreams() {
        var retryDelayMs = SUBSCRIPTION_RETRY_INITIAL_MS
        while (currentCoroutineContext().isActive) {
            var channel: RealtimeChannel? = null
            var shouldBackoff = false
            try {
                channel = supabaseConfig.client.channel("live-streams-global")
                val changes = channel.postgresChangeFlow<PostgresAction>(schema = "public") {
                    table = "live_streams"
                }

                supabaseConfig.subscribeRealtimeChannel(
                    channel = channel,
                    reason = "live-streams-global"
                )
                retryDelayMs = SUBSCRIPTION_RETRY_INITIAL_MS
                changes.collect {
                    refreshActiveStreams()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                shouldBackoff = true
                android.util.Log.e("LiveRepository", "Live streams realtime subscription failed retrying", e)
            } finally {
                if (channel != null) {
                    try {
                        channel.unsubscribe()
                    } catch (_: Exception) { }
                }
            }
            if (!currentCoroutineContext().isActive) break

            if (shouldBackoff) {
                delay(retryDelayMs)
                retryDelayMs = nextRetryDelayMs(retryDelayMs, SUBSCRIPTION_RETRY_MAX_MS)
            } else {
                delay(SUBSCRIPTION_RESTART_GRACE_MS)
            }
        }
    }



    suspend fun getLiveStreamById(id: String): Result<LiveStream> = withContext(dispatchers.io) {
        val normalizedId = normalizeLiveSessionId(id)
            ?: return@withContext Result.failure(Exception("El identificador del live no es válido"))
        if (usesUbuntuPersistence()) {
            val token = localAccessToken()
            if (token.isBlank()) return@withContext Result.failure(Exception("Sesión no válida"))
            return@withContext localFallbackApiClient.loadLiveStream(token, normalizedId)
        }
        try {
            var stream = supabaseConfig.client.postgrest["live_streams"].select {
                filter { eq("id", normalizedId) }
            }.decodeSingle<LiveStream>()
            Result.success(stream)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Revalidates mutable room controls (guest requests, active state, source)
     * for every participant. Realtime signaling carries media/events, but it
     * is not the authority for persisted room policy.
     */
    suspend fun refreshActiveLiveStream(liveId: String): Result<LiveStream> =
        withContext(dispatchers.io) {
            val normalizedId = normalizeLiveSessionId(liveId)
                ?: return@withContext Result.failure(Exception("El identificador del live no es válido"))
            getLiveStreamById(normalizedId).onSuccess { updated ->
                _activeSession.update { current ->
                    current?.takeIf { it.stream.id.equals(normalizedId, ignoreCase = true) }
                        ?.copy(stream = updated, viewerCount = updated.viewerCount)
                        ?: current
                }
            }
        }

    suspend fun getLiveCollaborationCapabilities(): Result<LiveCollaborationCapabilities> =
        withContext(dispatchers.io) {
            if (!usesUbuntuPersistence()) {
                return@withContext Result.success(LiveCollaborationCapabilities())
            }
            val token = localAccessToken()
            if (token.isBlank()) return@withContext Result.failure(Exception("Sesión no válida"))
            localFallbackApiClient.loadLiveCollaborationCapabilities(token).onSuccess {
                _collaborationCapabilities.value = it
            }
        }
    suspend fun refreshGuestInvitations(liveId: String): Result<List<LiveGuestInvitation>> =
        withContext(dispatchers.io) {
            if (!usesUbuntuPersistence()) return@withContext Result.success(emptyList())
            val token = localAccessToken()
            if (token.isBlank()) return@withContext Result.failure(Exception("Sesión no válida"))
            val normalizedId = normalizeLiveSessionId(liveId)
                ?: return@withContext Result.failure(Exception("El identificador del live no es válido"))
            val userId = authService.getCurrentUserId()?.trim().orEmpty()
            localFallbackApiClient.loadLiveGuestInvitations(token, normalizedId).onSuccess { invitations ->
                currentCoroutineContext().ensureActive()
                if (userId.equals(authService.getCurrentUserId(), ignoreCase = true)) {
                    _guestInvitations.update { mergeLiveInvitations(it, invitations, normalizedId, userId) }
                }
            }
        }

    /** Shares the authenticated user channel with notifications. The caller's
     * polling job owns this collector; cancelling it leaves other users of the
     * channel subscribed. Periodic reads still reconcile missed events. */
    suspend fun observeLiveInvitationUpdates(liveId: String) {
        if (!usesUbuntuPersistence()) return
        val normalizedId = normalizeLiveSessionId(liveId) ?: return
        val userId = authService.getCurrentUserId()?.trim().orEmpty()
        val token = localAccessToken()
        if (userId.isBlank() || token.isBlank()) return
        ubuntuRealtimeClient.eventsOnSubscription {
            currentCoroutineContext().ensureActive()
            if (!userId.equals(authService.getCurrentUserId()?.trim(), ignoreCase = true)) {
                throw CancellationException("The active account changed before LIVE subscription")
            }
            ubuntuRealtimeClient.updateAccessToken(token)
            ubuntuRealtimeClient.subscribe("user:${userId.lowercase()}")
        }.collect { envelope ->
            if (isLiveInvitationChannelReady(envelope, userId, authService.getCurrentUserId())) {
                // Reconcile anything sent while the socket was opening or offline.
                refreshGuestInvitations(normalizedId)
                return@collect
            }
            if (!isLiveInvitationUpdate(envelope, normalizedId, userId, authService.getCurrentUserId())) return@collect
            val invitation = runCatching {
                supabaseConfig.json.decodeFromJsonElement<LiveGuestInvitation>(envelope.payload.getValue("invitation"))
            }.getOrNull() ?: return@collect
            _guestInvitations.update { current ->
                if (userId.equals(authService.getCurrentUserId(), ignoreCase = true)) {
                    mergeLiveInvitations(current, listOf(invitation), normalizedId, userId)
                } else current
            }
        }
    }

    /**
     * Room-wide collaboration changes (guests, battles, battle scores) that the server publishes
     * on `live-collaboration:<liveId>`, as Novvin Web already uses. Each event, and the moment
     * the subscription is confirmed, is signalled through [onChange]; the caller coalesces them.
     * The subscription ends with the collector.
     */
    suspend fun observeLiveCollaborationChanges(liveId: String, onChange: () -> Unit) {
        if (!usesUbuntuPersistence()) return
        val normalizedId = normalizeLiveSessionId(liveId) ?: return
        val userId = authService.getCurrentUserId()?.trim().orEmpty()
        val token = localAccessToken()
        if (userId.isBlank() || token.isBlank()) return
        val channel = liveCollaborationChannel(normalizedId)
        try {
            ubuntuRealtimeClient.eventsOnSubscription {
                currentCoroutineContext().ensureActive()
                if (!userId.equals(authService.getCurrentUserId()?.trim(), ignoreCase = true)) {
                    throw CancellationException("The active account changed before LIVE subscription")
                }
                ubuntuRealtimeClient.updateAccessToken(token)
                ubuntuRealtimeClient.subscribe(channel)
            }.collect { envelope ->
                if (envelope.channel.equals(channel, ignoreCase = true)) onChange()
            }
        } finally {
            ubuntuRealtimeClient.unsubscribe(channel)
        }
    }

    /** True while the room-wide collaboration push is confirmed for [liveId]. */
    fun isLiveCollaborationPushActive(liveId: String): Boolean =
        normalizeLiveSessionId(liveId)?.let { ubuntuRealtimeClient.isSubscriptionActive(liveCollaborationChannel(it)) } == true

    /** True while the user channel that carries private guest invitations is confirmed. */
    fun isLiveInvitationPushActive(): Boolean {
        val userId = authService.getCurrentUserId()?.trim()?.lowercase().orEmpty()
        return userId.isNotBlank() && ubuntuRealtimeClient.isSubscriptionActive("user:$userId")
    }

    suspend fun inviteLiveGuest(liveId: String, inviteeUserId: String): Result<LiveGuestInvitation> =
        withContext(dispatchers.io) {
            val token = localAccessToken()
            if (token.isBlank()) return@withContext Result.failure(Exception("Sesión no válida"))
            val normalizedId = normalizeLiveSessionId(liveId)
                ?: return@withContext Result.failure(Exception("El identificador del live no es válido"))
            localFallbackApiClient.inviteLiveGuest(token, normalizedId, inviteeUserId).onSuccess { invitation ->
                _guestInvitations.update { mergeLiveInvitations(it, listOf(invitation), normalizedId, authService.getCurrentUserId().orEmpty()) }
            }
        }

    suspend fun requestToJoinLive(liveId: String): Result<LiveGuestInvitation> =
        withContext(dispatchers.io) {
            val token = localAccessToken()
            if (token.isBlank()) return@withContext Result.failure(Exception("Sesión no válida"))
            val normalizedId = normalizeLiveSessionId(liveId)
                ?: return@withContext Result.failure(Exception("El identificador del live no es válido"))
            localFallbackApiClient.requestToJoinLive(token, normalizedId).onSuccess { invitation ->
                eligibleGuestInvitationIds.update { it + invitation.id }
                _guestInvitations.update { mergeLiveInvitations(it, listOf(invitation), normalizedId, authService.getCurrentUserId().orEmpty()) }
            }
        }

    suspend fun setGuestRequestsAllowed(liveId: String, allowed: Boolean): Result<LiveStream> =
        withContext(dispatchers.io) {
            val token = localAccessToken()
            if (token.isBlank()) return@withContext Result.failure(Exception("Sesión no válida"))
            val normalizedId = normalizeLiveSessionId(liveId)
                ?: return@withContext Result.failure(Exception("El identificador del live no es válido"))
            localFallbackApiClient.updateLiveState(
                accessToken = token,
                liveId = normalizedId,
                allowGuestRequests = allowed
            ).onSuccess { updated ->
                _activeSession.update { current ->
                    current?.takeIf { it.stream.id.equals(normalizedId, ignoreCase = true) }
                        ?.copy(stream = updated)
                        ?: current
                }
            }
        }

    suspend fun respondToGuestInvitation(
        liveId: String,
        invitationId: String,
        accept: Boolean
    ): Result<LiveGuestInvitation> = withContext(dispatchers.io) {
        val token = localAccessToken()
        if (token.isBlank()) return@withContext Result.failure(Exception("Sesión no válida"))
        val normalizedId = normalizeLiveSessionId(liveId)
            ?: return@withContext Result.failure(Exception("El identificador del live no es válido"))
        return@withContext localFallbackApiClient.respondToLiveGuestInvitation(
            token,
            normalizedId,
            invitationId,
            if (accept) "accepted" else "rejected"
        ).onSuccess { invitation ->
            if (invitation.inviteeUserId.equals(authService.getCurrentUserId(), true) && accept) eligibleGuestInvitationIds.update { it + invitation.id }
            _guestInvitations.update { mergeLiveInvitations(it, listOf(invitation), normalizedId, authService.getCurrentUserId().orEmpty()) }
        }
    }

    suspend fun startBattle(
        liveId: String,
        opponentUserId: String,
        opponentLiveId: String? = null,
    ): Result<LiveBattle> =
        withContext(dispatchers.io) {
            val token = localAccessToken()
            if (token.isBlank()) return@withContext Result.failure(Exception("Sesión no válida"))
            val normalizedId = normalizeLiveSessionId(liveId)
                ?: return@withContext Result.failure(Exception("El identificador del live no es válido"))
            localFallbackApiClient.startLiveBattle(token, normalizedId, opponentUserId, opponentLiveId).onSuccess {
                _activeBattle.value = it
                applyAuthoritativeBattle(normalizedId, it)
            }
        }

    suspend fun refreshBattleCandidates(liveId: String): Result<List<LiveBattleCandidate>> =
        withContext(dispatchers.io) {
            val token = localAccessToken()
            if (token.isBlank()) return@withContext Result.failure(Exception("Sesión no válida"))
            val normalizedId = normalizeLiveSessionId(liveId)
                ?: return@withContext Result.failure(Exception("El identificador del live no es válido"))
            localFallbackApiClient.loadLiveBattleCandidates(token, normalizedId).onSuccess {
                _battleCandidates.value = it
            }
        }

    suspend fun respondToCrossLiveBattle(
        liveId: String,
        battleId: String,
        accepted: Boolean,
    ): Result<LiveBattle> = withContext(dispatchers.io) {
        val token = localAccessToken()
        if (token.isBlank()) return@withContext Result.failure(Exception("Sesión no válida"))
        val normalizedId = normalizeLiveSessionId(liveId)
            ?: return@withContext Result.failure(Exception("El identificador del live no es válido"))
        localFallbackApiClient.respondToLiveBattle(token, normalizedId, battleId, accepted).onSuccess {
            _activeBattle.value = if (accepted) it else null
            applyAuthoritativeBattle(normalizedId, it)
        }
    }

    suspend fun refreshActiveBattle(liveId: String): Result<LiveBattle?> =
        withContext(dispatchers.io) {
            val token = localAccessToken()
            if (token.isBlank()) return@withContext Result.failure(Exception("Sesión no válida"))
            val normalizedId = normalizeLiveSessionId(liveId)
                ?: return@withContext Result.failure(Exception("El identificador del live no es válido"))
            localFallbackApiClient.loadActiveLiveBattle(token, normalizedId).onSuccess {
                _activeBattle.value = it
                if (it != null) applyAuthoritativeBattle(normalizedId, it)
                else if (_battleState.value.battleId.isNotBlank()) _battleState.value = LiveBattleState()
            }
        }

    suspend fun refreshLiveSupporters(liveId: String): Result<List<conectate.com.data.model.LiveSupporter>> =
        withContext(dispatchers.io) {
            val token = localAccessToken()
            if (token.isBlank()) return@withContext Result.failure(Exception("Sesión no válida"))
            val normalizedId = normalizeLiveSessionId(liveId)
                ?: return@withContext Result.failure(Exception("El identificador del live no es válido"))
            localFallbackApiClient.loadLiveSupporters(token, normalizedId).onSuccess {
                _liveSupporters.value = it
            }
        }

    suspend fun refreshLiveGiftEvents(liveId: String) = withContext(dispatchers.io) {
        val normalizedId = normalizeLiveSessionId(liveId) ?: return@withContext
        if (_activeSession.value?.stream?.id != normalizedId) return@withContext
        val token = localAccessToken().takeIf { it.isNotBlank() } ?: return@withContext
        localFallbackApiClient.loadLiveGiftEvents(token, normalizedId).onSuccess { events ->
            events.forEach { event ->
                giftEventStore.record(event, _activeSession.value?.stream?.id.orEmpty())
            }
        }
    }

    suspend fun endBattle(liveId: String): Result<LiveBattle> = withContext(dispatchers.io) {
        val battle = _activeBattle.value
            ?: return@withContext Result.failure(Exception("No hay una batalla activa"))
        val token = localAccessToken()
        if (token.isBlank()) return@withContext Result.failure(Exception("Sesión no válida"))
        localFallbackApiClient.endLiveBattle(token, liveId, battle.id).onSuccess {
            _activeBattle.value = null
            applyAuthoritativeBattle(liveId, it)
        }
    }

    private fun applyAuthoritativeBattle(localLiveId: String, battle: LiveBattle) {
        val localIsLeft = battle.liveId.equals(localLiveId, ignoreCase = true)
        val opponentId = if (localIsLeft) battle.rightUserId else battle.leftUserId
        val candidate = _battleCandidates.value.firstOrNull {
            it.userId.equals(opponentId, ignoreCase = true) ||
                it.liveId.equals(if (localIsLeft) battle.opponentLiveId else battle.liveId, ignoreCase = true)
        }
        val status = when (battle.status.lowercase()) {
            "invited" -> LiveBattleStatus.INVITED
            "active" -> LiveBattleStatus.ACTIVE
            "ended", "canceled", "expired" -> LiveBattleStatus.FINISHED
            "rejected" -> LiveBattleStatus.REJECTED
            else -> LiveBattleStatus.NONE
        }
        val startedAtMs = battle.startedAt?.let { raw ->
            runCatching { java.time.OffsetDateTime.parse(raw).toInstant().toEpochMilli() }.getOrNull()
        } ?: 0L
        _battleState.value = LiveBattleState(
            battleId = battle.id,
            status = status,
            opponentLiveId = if (localIsLeft) battle.opponentLiveId.orEmpty() else battle.liveId,
            opponentUserId = opponentId,
            opponentName = candidate?.name.orEmpty().ifBlank { "Creador LIVE" },
            opponentAvatarUrl = candidate?.avatarUrl,
            hostScore = (if (localIsLeft) battle.leftScore else battle.rightScore).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            opponentScore = (if (localIsLeft) battle.rightScore else battle.leftScore).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            durationSeconds = 180,
            startedAtMs = startedAtMs,
            invitationIncoming = battle.status.equals("invited", true) &&
                battle.opponentLiveId.equals(localLiveId, true),
            message = when (status) {
                LiveBattleStatus.INVITED -> if (battle.opponentLiveId.equals(localLiveId, true)) {
                    "Otro creador te invitó a una batalla LIVE."
                } else "Invitación enviada; esperando respuesta."
                LiveBattleStatus.ACTIVE -> "Batalla LIVE en curso"
                LiveBattleStatus.REJECTED -> "La invitación fue rechazada."
                LiveBattleStatus.FINISHED -> "Batalla finalizada"
                else -> null
            },
        )
    }

    suspend fun removeLiveGuest(liveId: String, guestUserId: String): Result<Unit> =
        withContext(dispatchers.io) {
            val token = localAccessToken()
            if (token.isBlank()) return@withContext Result.failure(Exception("Sesión no válida"))
            val normalizedId = normalizeLiveSessionId(liveId)
                ?: return@withContext Result.failure(Exception("El identificador del live no es válido"))
            localFallbackApiClient.removeLiveGuest(token, normalizedId, guestUserId)
        }

    suspend fun muteLiveGuest(liveId: String, guestUserId: String): Result<Unit> =
        withContext(dispatchers.io) {
            val token = localAccessToken()
            if (token.isBlank()) return@withContext Result.failure(Exception("Sesión no válida"))
            val normalizedId = normalizeLiveSessionId(liveId)
                ?: return@withContext Result.failure(Exception("El identificador del live no es válido"))
            localFallbackApiClient.muteLiveGuest(token, normalizedId, guestUserId)
        }

    val liveKitState: StateFlow<LiveKitRoomBridge.State>
        get() = liveKitRoomBridge.state

    val liveKitRemoteVideos: StateFlow<List<LiveKitRoomBridge.RemoteVideo>>
        get() = liveKitRoomBridge.remoteVideos

    val liveKitLocalPreview: StateFlow<LiveKitRoomBridge.RemoteVideo?>
        get() = liveKitRoomBridge.localPreview

    val liveKitRemoteParticipants: StateFlow<List<LiveKitRoomBridge.RemoteParticipant>>
        get() = liveKitRoomBridge.remoteParticipants

    fun attachLiveKitRenderer(
        video: LiveKitRoomBridge.RemoteVideo,
        renderer: io.livekit.android.renderer.TextureViewRenderer
    ): Boolean = liveKitRoomBridge.attachRenderer(video, renderer)

    fun detachLiveKitRenderer(
        video: LiveKitRoomBridge.RemoteVideo,
        renderer: io.livekit.android.renderer.TextureViewRenderer
    ) = liveKitRoomBridge.detachRenderer(video, renderer)

    suspend fun connectLiveKit(
        liveId: String,
        role: String,
        publishAudio: Boolean,
        publishCamera: Boolean
    ): Result<Unit> = withContext(dispatchers.io) {
        if (!usesUbuntuPersistence()) {
            return@withContext Result.failure(Exception("LiveKit requiere el backend Ubuntu configurado."))
        }
        val token = localAccessToken()
        if (token.isBlank()) return@withContext Result.failure(Exception("Sesión no válida"))
        val normalizedId = normalizeLiveSessionId(liveId)
            ?: return@withContext Result.failure(Exception("El identificador del live no es válido"))
        val userId = authService.getCurrentUserId()?.trim().orEmpty()
        if (userId.isBlank()) return@withContext Result.failure(Exception("La cuenta no tiene una sesión válida"))
        collaborationConnectionGate.runLatest {
            suspend fun ensureActorCurrent() {
                ensureCurrent()
                if (!userId.equals(authService.getCurrentUserId()?.trim(), ignoreCase = true)) {
                    throw CancellationException("The active account changed during LIVE startup")
                }
            }
            val previous = confirmedCollaboration
            var sessionIssued = false
            try {
                val issued = localFallbackApiClient.issueLiveSfuSession(token, normalizedId, role)
                sessionIssued = issued.isSuccess
                // HTTP Result wrappers may catch cancellation. Do not open media afterwards.
                ensureActorCurrent()
                val session = issued.getOrElse { return@runLatest Result.failure(it) }
                val followControls = conectate.com.data.livekit.shouldFollowLiveHostControls(role)
                val existingVideo = webRTCManager?.localVideoTrack.takeIf {
                    followControls && _activeSession.value?.role == LiveRole.HOST
                }
                if (previous != null && shouldClearPreviousCollaborationParticipant(
                        previous.liveId, previous.userId, normalizedId, userId
                    )
                ) clearCollaborationParticipant(previous.accessToken, previous.liveId)
                ensureActorCurrent()
                val connected = liveKitRoomBridge.connect(session,
                    if (role == "guest") _isGuestMicEnabled.value else publishAudio,
                    if (role == "guest") _isGuestVideoEnabled.value else publishCamera, existingVideo)
                ensureActorCurrent()
                if (connected.isFailure) {
                    closeCollaborationAttempt(token, normalizedId)
                    return@runLatest connected
                }
                val marked = localFallbackApiClient.updateLiveParticipantState(token, normalizedId, "connected")
                ensureActorCurrent()
                if (marked.isFailure) {
                    closeCollaborationAttempt(token, normalizedId)
                    return@runLatest Result.failure(
                        marked.exceptionOrNull() ?: Exception("No se pudo confirmar el participante del live.")
                    )
                }
                confirmedCollaboration = ConfirmedCollaboration(normalizedId, userId, token)
                followHostCollaborationControls = followControls
                if (followControls) emitLiveState()
                Result.success(Unit)
            } catch (cancelled: CancellationException) {
                // Issuing a token can reserve a participant even if HTTP was cancelled.
                closeCollaborationAttempt(token, normalizedId)
                throw cancelled
            } catch (error: Exception) {
                if (sessionIssued) closeCollaborationAttempt(token, normalizedId)
                Result.failure(error)
            }
        }
    }

    private suspend fun clearCollaborationParticipant(token: String, liveId: String) {
        if (token.isBlank()) return
        withTimeoutOrNull(2_000L) {
            localFallbackApiClient.updateLiveParticipantState(token, liveId, "disconnected")
        }
    }

    private suspend fun clearDepartedCollaboration(departed: ConfirmedCollaboration?) {
        departed ?: return
        val current = confirmedCollaboration
        if (shouldClearPreviousCollaborationParticipant(
                departed.liveId, departed.userId, current?.liveId, current?.userId
            )
        ) clearCollaborationParticipant(departed.accessToken, departed.liveId)
    }

    private suspend fun closeCollaborationAttempt(token: String, liveId: String) = withContext(NonCancellable) {
        val previous = confirmedCollaboration
        confirmedCollaboration = null
        followHostCollaborationControls = false
        runCatching { liveKitRoomBridge.disconnectAwait() }.onFailure {
            android.util.Log.w("LiveRepository", "Unable to release cancelled collaboration media", it)
        }
        if (previous != null && (previous.liveId != liveId || previous.accessToken != token)) {
            clearDepartedCollaboration(previous)
        }
        clearCollaborationParticipant(token, liveId)
    }

    fun disconnectLiveKit() {
        collaborationConnectionGate.invalidate()
        val departed = confirmedCollaboration
        confirmedCollaboration = null
        followHostCollaborationControls = false
        scope.launch {
            collaborationConnectionGate.serialized {
                if (confirmedCollaboration == null) liveKitRoomBridge.disconnectAwait()
                // A different room/account must be cleared even when a newer SDK
                // connection superseded this deferred close. Keep its original token.
                clearDepartedCollaboration(departed)
            }
        }
    }

    suspend fun createLiveStream(
        title: String,
        source: LiveSource,
        hashtags: List<String> = emptyList(),
        coverUrl: String? = null,
        gameName: String? = null,
        category: String? = null,
        visibility: String = "public",
        giftsEnabled: Boolean = true,
        battlesEnabled: Boolean = true
    ): Result<LiveStream> = withContext(dispatchers.io) {
        try {
            var currentUserId = authService.getCurrentUserId()?.trim().orEmpty()
            if (currentUserId.isBlank()) return@withContext Result.failure(Exception("Sesión no válida"))

            var profile = userRepository.getUserById(currentUserId).getOrNull()
            val hostName = profile?.displayName ?: profile?.username ?: "Usuario"
            val hostAvatar = profile?.avatar_url
            var streamId = UUID.randomUUID().toString()

            val normalizedHashtags = hashtags
                .map { it.trim() }
                .map { it.removePrefix("#") }
                .map { it.trim().lowercase() }
                .filter { it.isNotBlank() }
                .distinct()
                .take(10)

            if (usesUbuntuPersistence()) {
                val token = localAccessToken()
                if (token.isBlank()) return@withContext Result.failure(Exception("Sesión no válida"))
                return@withContext localFallbackApiClient.createLiveStream(
                    accessToken = token,
                    id = streamId,
                    title = title.trim().take(80),
                    source = source.name.lowercase(),
                    hashtags = normalizedHashtags,
                    coverUrl = coverUrl?.trim()?.takeIf { it.isNotBlank() },
                    gameName = gameName?.trim()?.take(80)?.takeIf { it.isNotBlank() },
                    category = category?.trim()?.take(40)?.takeIf { it.isNotBlank() },
                    visibility = visibility.trim().lowercase().takeIf {
                        it in setOf("public", "followers", "private")
                    } ?: "public",
                    giftsEnabled = giftsEnabled,
                    battlesEnabled = battlesEnabled
                )
            }

            fun buildPayload(includeHashtags: Boolean, includeMetadata: Boolean) = buildJsonObject {
                // IMPORTANT: do not send created_at=null (would override DB default and break NOT NULL).
                // A live becomes active only after the host actually joins the signaling session.
                put("id", streamId)
                put("title", title.trim().take(80))
                put("host_user_id", currentUserId)
                put("host_name", hostName)
                if (!hostAvatar.isNullOrBlank()) put("host_avatar_url", hostAvatar)
                put("source", source.name.lowercase())
                if (includeMetadata) {
                    coverUrl?.trim()?.takeIf { it.isNotBlank() }?.let { put("cover_url", it) }
                    gameName?.trim()?.take(80)?.takeIf { it.isNotBlank() }?.let { put("game_name", it) }
                    category?.trim()?.take(40)?.takeIf { it.isNotBlank() }?.let { put("category", it) }
                    put(
                        "visibility",
                        visibility.trim().lowercase().takeIf {
                            it in setOf("public", "followers", "private")
                        } ?: "public"
                    )
                    put("gifts_enabled", giftsEnabled)
                    put("battles_enabled", battlesEnabled)
                }
                put("is_active", false)
                put("viewer_count", 0)
                if (includeHashtags && normalizedHashtags.isNotEmpty()) {
                    put(
                        "hashtags",
                        buildJsonArray {
                            normalizedHashtags.forEach { tag ->
                                add(JsonPrimitive(tag))
                            }
                        }
                    )
                }
            }

            var includeHashtags = true
            var includeMetadata = true
            var inserted = false
            var insertError: Exception? = null
            var attempts = 0
            while (!inserted && attempts < 3) {
                attempts += 1
                try {
                    supabaseConfig.client.postgrest["live_streams"].insert(
                        buildPayload(
                            includeHashtags = includeHashtags,
                            includeMetadata = includeMetadata
                        )
                    )
                    inserted = true
                } catch (error: Exception) {
                    insertError = error
                    val lowered = error.message?.lowercase().orEmpty()
                    val missingColumn =
                        lowered.contains("column") ||
                            lowered.contains("does not exist") ||
                            lowered.contains("schema cache")
                    val missingMetadata = missingColumn && listOf(
                        "cover_url",
                        "game_name",
                        "category",
                        "visibility",
                        "gifts_enabled",
                        "battles_enabled"
                    ).any(lowered::contains)
                    val missingHashtags =
                        missingColumn && normalizedHashtags.isNotEmpty() && lowered.contains("hashtags")
                    when {
                        missingMetadata && includeMetadata -> includeMetadata = false
                        missingHashtags && includeHashtags -> includeHashtags = false
                        else -> throw error
                    }
                }
            }
            if (!inserted) throw insertError ?: IllegalStateException("No se pudo crear el live.")

            val created = supabaseConfig.client.postgrest["live_streams"].select {
                filter { eq("id", streamId) }
            }.decodeSingle<LiveStream>()

            Result.success(created)
        } catch (e: Exception) {
            android.util.Log.e("LiveRepository", "Error creating live stream", e)
            val msg = e.message?.lowercase().orEmpty()
            val safe = if (msg.contains("created_at") && msg.contains("not-null")) {
                "Error de base de datos al iniciar el live. Ejecuta el SQL de live_streams y vuelve a intentar."
            } else {
                "No se pudo iniciar el live."
            }
            Result.failure(Exception(safe))
        }
    }



    suspend fun hostLive(streamId: String): Result<Unit> =
        hostLive(streamId, authService.captureAccountLease())

    internal suspend fun hostLive(streamId: String, entry: LiveScreenEntry): Result<Unit> {
        val id = normalizeLiveSessionId(streamId) ?: return Result.failure(IllegalArgumentException("Identificador de LIVE no válido"))
        entry.account.requireCurrent()
        if (!entry.accepts(id, LiveRole.HOST)) throw CancellationException("La pantalla del LIVE cambió.")
        return hostLive(id, entry.account, entry)
    }

    private suspend fun hostLive(streamId: String, account: AuthSessionLease, entry: LiveScreenEntry? = null): Result<Unit> = withContext(dispatchers.io) {
        sessionStartupMutex.withLock {
        var preparing: LiveMediaVisit? = null
        try {
            val owner = obtainMediaVisit(account)
            preparing = owner
            owner.startupJob = currentCoroutineContext()[Job]
            val normalizedStreamId = normalizeLiveSessionId(streamId)
                ?: return@withContext Result.failure(Exception("El identificador del live no es válido"))
            val currentUserId = owner.userId
            if (currentUserId.isBlank()) return@withContext Result.failure(Exception("Sesión no válida"))
            val existingSession = _activeSession.value
            if (existingSession != null) {
                return@withContext if (
                    existingSession.role == LiveRole.HOST &&
                    existingSession.stream.id.equals(normalizedStreamId, ignoreCase = true)
                ) {
                    attachScreenEntry(owner, entry)
                    Result.success(Unit)
                } else {
                    Result.failure(Exception("Ya hay un live activo"))
                }
            }

            attachScreenEntry(owner, entry)
            if (!closeCoordinator.resetForNewSession()) {
                return@withContext Result.failure(Exception("El live anterior todavía se está cerrando"))
            }

            var stream = loadStreamForVisit(owner, normalizedStreamId).getOrNull()
                ?: return@withContext Result.failure(Exception("Live no encontrado"))
            if (!stream.hostUserId.equals(currentUserId, ignoreCase = true)) {
                return@withContext Result.failure(Exception("No eres el anfitrión de este live"))
            }

            _currentSource.value = stream.source.toLiveSource()
            _isPaused.value = false
            _isVideoEnabled.value = initialHostVideoEnabled(_currentSource.value)
            screenCaptureActive = false
            validateHostCapturePermissions()?.let { message ->
                return@withContext Result.failure(SecurityException(message))
            }
            if (!interactiveMediaGate.acquire(conectate.com.core.media.InteractiveMediaKind.LIVE)) {
                return@withContext Result.failure(Exception(interactiveMediaGate.conflictMessage()))
            }

            _viewerCount.value = stream.viewerCount
            _reactionCount.value = stream.totalReactions.coerceAtLeast(0)
            _audienceStats.value = conectate.com.data.model.LiveAudienceStats().withViewerCount(stream.viewerCount)
            sessionCommentCount = 0
            sessionReactionCount = stream.totalReactions.coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
            _isMediaReady.value = false

            if (!initializeWebRTC(owner)) {
                disconnectAndClear(preparing)
                return@withContext Result.failure(Exception("No se pudo preparar la transmisión en este dispositivo."))
            }

            requireMediaVisit(owner)
            webRTCManager?.ensureLocalTracks()
            webRTCManager?.let { applyHostOutgoingAudio(it, _isMicEnabled.value) }
            if (!commitMediaVisit(owner) {
                owner.liveId = stream.id; owner.role = LiveRole.HOST
                _activeSession.value = ActiveLiveSession(stream = stream, role = LiveRole.HOST, viewerCount = stream.viewerCount, sessionId = owner.id)
            }) throw CancellationException("La cuenta cambió antes de publicar el LIVE.")
            setupCameraPreviewActive = false
            pendingInitialHostVideoEnabled = null
            hostSessionStartedElapsedMs = SystemClock.elapsedRealtime()
            startAdaptiveQualityMonitor()
            startService(stream = stream, role = LiveRole.HOST)

            connectSocket(
                liveId = stream.id,
                role = LiveRole.HOST,
                userId = currentUserId,
                name = stream.hostName,
                avatarUrl = stream.hostAvatarUrl, owner = owner
            )
            subscribeToComments(stream.id, owner)
            requireMediaVisit(owner)
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            disconnectAndClear(preparing)
            throw cancelled
        } catch (e: Exception) {
            android.util.Log.e("LiveRepository", "Host live failed", e)
            disconnectAndClear(preparing)
            Result.failure(Exception(resolveLiveStartupError(e, fallback = "No se pudo iniciar el live.")))
        } finally {
            preparing?.let { owner -> if (owner.startupJob === currentCoroutineContext()[Job]) owner.startupJob = null }
        }
        }
    }



    suspend fun joinLiveAsViewer(streamId: String): Result<Unit> =
        joinLiveAsViewer(streamId, authService.captureAccountLease())

    internal suspend fun joinLiveAsViewer(streamId: String, entry: LiveScreenEntry): Result<Unit> {
        val id = normalizeLiveSessionId(streamId) ?: return Result.failure(IllegalArgumentException("Identificador de LIVE no válido"))
        entry.account.requireCurrent()
        if (!entry.accepts(id, LiveRole.VIEWER)) throw CancellationException("La pantalla del LIVE cambió.")
        return joinLiveAsViewer(id, entry.account, entry)
    }

    private suspend fun joinLiveAsViewer(streamId: String, account: AuthSessionLease, entry: LiveScreenEntry? = null): Result<Unit> = withContext(dispatchers.io) {
        sessionStartupMutex.withLock {
        val startupReady = CompletableDeferred<Unit>()
        var viewerSocketStartup: LiveSocketStartup? = null
        var preparing: LiveMediaVisit? = null
        try {
            val owner = obtainMediaVisit(account)
            preparing = owner
            owner.startupJob = currentCoroutineContext()[Job]
            val normalizedStreamId = normalizeLiveSessionId(streamId)
                ?: return@withContext Result.failure(Exception("El identificador del live no es válido"))
            val currentUserId = owner.userId
            if (currentUserId.isBlank()) return@withContext Result.failure(Exception("Sesión no válida"))
            val existingSession = _activeSession.value
            if (existingSession != null) {
                return@withContext if (
                    existingSession.role == LiveRole.VIEWER &&
                    existingSession.stream.id.equals(normalizedStreamId, ignoreCase = true)
                ) {
                    attachScreenEntry(owner, entry)
                    Result.success(Unit)
                } else {
                    Result.failure(Exception("Ya hay un live activo"))
                }
            }

            attachScreenEntry(owner, entry)
            if (!closeCoordinator.resetForNewSession()) {
                return@withContext Result.failure(Exception("El live anterior todavía se está cerrando"))
            }

            viewerStartupTrace.start()
            if (!interactiveMediaGate.acquire(conectate.com.core.media.InteractiveMediaKind.LIVE)) {
                return@withContext Result.failure(Exception(interactiveMediaGate.conflictMessage()))
            }
            val socketStartup = LiveSocketStartup(normalizedStreamId)
            viewerSocketStartup = socketStartup
            pendingViewerSocketStartup = socketStartup
            eligibleGuestInvitationIds.value = emptySet()
            // Prepare the native engine while the authoritative access read runs.
            // No signaling, publication or session is started before both complete.
            val (loadedStream, preparedMedia) = coroutineScope {
                val media = async {
                    val useSfu = usesUbuntuPersistence() && liveViewerUsesSfu(capabilitiesForVisit(owner))
                    val ready = (if (useSfu) true else initializeWebRTC(owner)).also { ready ->
                        if (ready) {
                            webRTCManager?.setAudioEnabled(false)
                            webRTCManager?.setVideoSendEnabled(false, renegotiate = false)
                            viewerStartupTrace.mark("mediaEngineReady")
                        }
                    }
                    useSfu to ready
                }
                val streamRead = async {
                    loadStreamForVisit(owner, normalizedStreamId).getOrNull().also {
                        viewerStartupTrace.mark("authoritativeStreamLoaded")
                    }
                }
                val profile = try {
                    userRepository.getCachedUserById(currentUserId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) { null }
                val viewerName = profile?.displayName ?: "Usuario"
                val viewerAvatar = profile?.avatar_url
                viewerStartupTrace.mark("localProfileLoaded")
                currentCoroutineContext().ensureActive()
                if (!isCurrentMediaVisit(owner)) {
                    throw CancellationException("The active account changed during LIVE preparation")
                }
                // Only establish authenticated signaling here. Room entry waits
                // for authoritative access and native media preparation below.
                connectSocket(normalizedStreamId, LiveRole.VIEWER, currentUserId,
                    viewerName, viewerAvatar, startupReady = startupReady, viewerStartup = socketStartup, owner = owner)
                streamRead.await() to media.await()
            }
            val (viewerUsesSfu, mediaReady) = preparedMedia
            val stream = loadedStream ?: run {
                disconnectAndClear(preparing)
                return@withContext Result.failure(Exception("Live no encontrado"))
            }
            currentCoroutineContext().ensureActive()
            if (!isCurrentMediaVisit(owner)) {
                throw CancellationException("The active account changed during LIVE preparation")
            }

            _viewerCount.value = stream.viewerCount
            _reactionCount.value = stream.totalReactions.coerceAtLeast(0)
            _audienceStats.value = conectate.com.data.model.LiveAudienceStats().withViewerCount(stream.viewerCount)
            sessionCommentCount = 0
            sessionReactionCount = stream.totalReactions.coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
            _isMediaReady.value = false

            if (!mediaReady) {
                disconnectAndClear(preparing)
                return@withContext Result.failure(Exception("No se pudo abrir el motor del live en este dispositivo."))
            }
            _isMicEnabled.value = false
            _isPaused.value = false
            _currentSource.value = stream.source.toLiveSource()
            _isVideoEnabled.value = _currentSource.value != LiveSource.AUDIO
            screenCaptureActive = false
            stopAdaptiveQualityMonitor()
            currentCoroutineContext().ensureActive()
            if (!isCurrentMediaVisit(owner)) {
                throw CancellationException("The active account changed during LIVE startup")
            }
            // Keep the authorized session visible before the server can send
            // host-info/offer. Native track callbacks consult its role and must
            // not lose a first frame that races with the admission acknowledgement.
            if (!commitMediaVisit(owner) {
                owner.liveId = stream.id; owner.role = LiveRole.VIEWER
                _activeSession.value = ActiveLiveSession(stream = stream, role = LiveRole.VIEWER, viewerCount = stream.viewerCount, sessionId = owner.id)
            }) throw CancellationException("La cuenta cambió antes de publicar el LIVE.")
            startupReady.complete(Unit)
            // Legacy P2P cannot receive media until signaling authorizes the room.
            // SFU admission is owned by connectLiveKit in the screen's existing
            // connection owner; do not add a second join or wait for P2P there.
            if (!viewerUsesSfu) {
                awaitLiveConnection { socketStartup.await(); Result.success(Unit) }.getOrThrow()
                currentCoroutineContext().ensureActive()
                if (!isCurrentMediaVisit(owner)) {
                    throw CancellationException("The active account changed during LIVE admission")
                }
            }
            subscribeToComments(stream.id, owner)
            requireMediaVisit(owner)
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            disconnectAndClear(preparing)
            throw cancelled
        } catch (e: Exception) {
            android.util.Log.e("LiveRepository", "Join live as viewer failed", e)
            disconnectAndClear(preparing)
            Result.failure(Exception(resolveLiveStartupError(e, fallback = "No se pudo abrir el live.")))
        } finally {
            preparing?.let { owner -> if (owner.startupJob === currentCoroutineContext()[Job]) owner.startupJob = null }
            // An unsuccessful read/account change must never release room entry.
            if (!startupReady.isCompleted) startupReady.cancel()
            viewerSocketStartup?.let { startup ->
                if (pendingViewerSocketStartup === startup) pendingViewerSocketStartup = null
                startup.cancel()
            }
        }
        }
    }

    fun toggleMic(enabled: Boolean) {
        val session = _activeSession.value
        val effectiveEnabled = when {
            session?.role == LiveRole.VIEWER -> false
            session?.role == LiveRole.HOST && enabled && !hasPermission(android.Manifest.permission.RECORD_AUDIO) -> {
                _runtimeErrors.tryEmit("Concede permiso al micrófono para activarlo en el live.")
                false
            }
            else -> enabled
        }
        _isMicEnabled.value = effectiveEnabled
        liveMusicMixer.setMicrophoneEnabled(effectiveEnabled)
        webRTCManager?.setAudioEnabled(effectiveEnabled || liveMusicMixer.isEnabled)
        if (session?.role == LiveRole.HOST) {
            refreshForegroundServiceType()
        }
        emitLiveState()
    }

    suspend fun prepareLiveMusic(
        uri: Uri,
        displayName: String,
        startMs: Long = 0L,
        endMs: Long? = null,
    ): Result<LiveMusicPlaybackState> {
        _liveMusic.value = _liveMusic.value.copy(preparing = true, error = null)
        return liveMusicMixer.prepare(uri, startMs, endMs).mapCatching { prepared ->
            liveMusicMixer.setMicrophoneEnabled(_isMicEnabled.value)
            val state = LiveMusicPlaybackState(
                displayName = displayName.trim().ifBlank { "Audio seleccionado" },
                uri = uri.toString(),
                durationMs = prepared.durationMs,
                enabled = true,
                volume = _liveMusic.value.volume.coerceIn(0f, 1f),
                preparing = false,
            )
            liveMusicMixer.setVolume(state.volume)
            liveMusicMixer.setEnabled(true)
            webRTCManager?.setOutgoingAudioBufferCallback(liveMusicMixer)
            webRTCManager?.setAudioEnabled(true)
            _liveMusic.value = state
            state
        }.onFailure { error ->
            _liveMusic.value = _liveMusic.value.copy(
                preparing = false,
                error = error.message ?: "No se pudo preparar esta canción.",
            )
        }
    }

    fun setLiveMusicEnabled(enabled: Boolean) {
        val effective = enabled && _liveMusic.value.isPrepared
        liveMusicMixer.setEnabled(effective)
        _liveMusic.value = _liveMusic.value.copy(enabled = effective, error = null)
        webRTCManager?.setAudioEnabled(_isMicEnabled.value || effective)
        refreshForegroundServiceType()
    }

    fun setLiveMusicVolume(volume: Float) {
        val normalized = volume.coerceIn(0f, 1f)
        liveMusicMixer.setVolume(normalized)
        _liveMusic.value = _liveMusic.value.copy(volume = normalized, error = null)
    }

    fun clearLiveMusic() {
        liveMusicMixer.clear()
        _liveMusic.value = LiveMusicPlaybackState()
        webRTCManager?.setAudioEnabled(_isMicEnabled.value)
        refreshForegroundServiceType()
    }

    fun setQuality(value: LiveQuality) {
        _quality.value = value
    }

    fun setCameraFilter(filter: LiveCameraFilter) {
        _cameraFilter.value = filter
        livePreferences.setCameraFilter(filter)
        updateCameraFilterPerformanceForSource()
        webRTCManager?.setCameraFilter(filter)
    }

    fun setCameraAdjustments(adjustments: LiveCameraAdjustments) {
        _cameraAdjustments.value = adjustments.normalized()
        updateCameraFilterPerformanceForSource()
        webRTCManager?.setCameraAdjustments(_cameraAdjustments.value)
    }

    fun setCreatorLayoutStyle(style: LiveCreatorLayoutStyle) {
        _creatorLayoutStyle.value = style
        livePreferences.setCreatorLayoutStyle(style)
    }

    /** Opens the real camera pipeline before a live row/session is created. */
    suspend fun startSetupCameraPreview(): Result<Unit> = startSetupCameraPreview(authService.captureAccountLease())

    private suspend fun startSetupCameraPreview(account: AuthSessionLease): Result<Unit> = withContext(dispatchers.io) {
      sessionStartupMutex.withLock {
        var preparing: LiveMediaVisit? = null
        try {
        val owner = obtainMediaVisit(account)
        preparing = owner
        owner.startupJob = currentCoroutineContext()[Job]
        if (_activeSession.value != null) {
            return@withContext Result.failure(Exception("Ya existe un live activo"))
        }
        if (!hasPermission(android.Manifest.permission.CAMERA)) {
            return@withContext Result.failure(Exception("Concede permiso a la cámara para probarla"))
        }
        val userId = owner.userId
        if (userId.isBlank()) return@withContext Result.failure(Exception("Sesión no válida"))
        if (!initializeWebRTC(owner)) {
            return@withContext Result.failure(Exception("No se pudo preparar la cámara"))
        }
        val manager = webRTCManager
            ?: return@withContext Result.failure(Exception("No se pudo preparar la cámara"))
        manager.setCameraFilter(_cameraFilter.value)
        manager.setCameraAdjustments(_cameraAdjustments.value)
        val started = manager.startVideoAwait(
            isScreen = false,
            intent = null,
            isFront = _isFrontCamera.value,
            targetWidth = 640,
            targetHeight = 480,
            targetFps = 60
        )
        requireMediaVisit(owner)
        commitMediaVisit(owner) { setupCameraPreviewActive = started; owner.previewSource = LiveSource.CAMERA }
        if (started) Result.success(Unit)
        else Result.failure(Exception("La cámara no pudo iniciar en este dispositivo"))
        } catch (cancelled: CancellationException) { disconnectAndClear(preparing); throw cancelled }
        catch (error: Exception) { disconnectAndClear(preparing); Result.failure(error) }
        finally { preparing?.let { if (it.startupJob === currentCoroutineContext()[Job]) it.startupJob = null } }
      }
    }

    /**
     * Starts a private MediaProjection preview without creating or publishing a LIVE row.
     * This makes practice mode exercise the same capture pipeline used by a real broadcast.
     */
    suspend fun startSetupScreenPreview(intent: Intent): Result<Unit> = startSetupScreenPreview(intent, authService.captureAccountLease())

    private suspend fun startSetupScreenPreview(intent: Intent, account: AuthSessionLease): Result<Unit> = withContext(dispatchers.io) {
      sessionStartupMutex.withLock {
        var preparing: LiveMediaVisit? = null
        try {
        val owner = obtainMediaVisit(account)
        preparing = owner
        owner.startupJob = currentCoroutineContext()[Job]
        if (_activeSession.value != null) {
            return@withContext Result.failure(Exception("Ya existe un live activo"))
        }
        val userId = owner.userId
        if (userId.isBlank()) return@withContext Result.failure(Exception("Sesión no válida"))
        if (!initializeWebRTC(owner)) {
            return@withContext Result.failure(Exception("No se pudo preparar la pantalla"))
        }
        val manager = webRTCManager
            ?: return@withContext Result.failure(Exception("No se pudo preparar la pantalla"))
        val projectionIntent = Intent(intent)
        val started = manager.startVideoAwait(
            isScreen = true,
            intent = projectionIntent,
            targetWidth = 960,
            targetHeight = 540,
            targetFps = 15,
            onProjectionStopped = { commitMediaVisit(owner) { setupCameraPreviewActive = false } },
        )
        requireMediaVisit(owner)
        commitMediaVisit(owner) { setupCameraPreviewActive = started; owner.previewSource = LiveSource.SCREEN }
        if (started) {
            storeSetupScreenProjectionIntent(projectionIntent)
            Result.success(Unit)
        } else {
            Result.failure(Exception("No se pudo iniciar la vista previa de pantalla"))
        }
        } catch (cancelled: CancellationException) { disconnectAndClear(preparing); throw cancelled }
        catch (error: Exception) { disconnectAndClear(preparing); Result.failure(error) }
        finally { preparing?.let { if (it.startupJob === currentCoroutineContext()[Job]) it.startupJob = null } }
      }
    }

    fun switchSetupCameraPreview(): Boolean {
        val owner = mediaVisit?.takeIf(::isCurrentMediaVisit) ?: return false
        if (!setupCameraPreviewActive || _activeSession.value != null) return false
        var requested = false
        commitMediaVisit(owner) {
            requested = runCatching {
                owner.manager?.switchCamera { succeeded ->
                    commitMediaVisit(owner) { if (succeeded) _isFrontCamera.value = !_isFrontCamera.value }
                } ?: false
            }.getOrDefault(false)
        }
        return requested
    }

    suspend fun stopSetupCameraPreview() = stopSetupCameraPreview(mediaVisit)

    private suspend fun stopSetupCameraPreview(owner: LiveMediaVisit?) = withContext(dispatchers.io) {
        sessionStartupMutex.withLock {
            if (owner == null || !isCurrentMediaVisit(owner) || !setupCameraPreviewActive || _activeSession.value != null) return@withLock
            owner.startupJob = currentCoroutineContext()[Job]
            try {
                setupCameraPreviewActive = false
                owner.manager?.stopVideoAwait()
                requireMediaVisit(owner)
            } catch (cancelled: CancellationException) { disconnectAndClear(owner); throw cancelled }
            finally { if (owner.startupJob === currentCoroutineContext()[Job]) owner.startupJob = null }
        }
    }

    fun stopSetupCameraPreviewAsync() {
        val owner = mediaVisit
        scope.launch { stopSetupCameraPreview(owner) }
    }

    fun storeSetupScreenProjectionIntent(intent: Intent) {
        val owner = mediaVisit ?: return
        commitMediaVisit(owner) {
            synchronized(setupProjectionIntentLock) {
                pendingSetupProjectionIntent = Intent(intent)
                pendingSetupProjectionOwner = owner
            }
        }
    }

    fun consumeSetupScreenProjectionIntent(): Intent? {
        val owner = mediaVisit ?: return null
        var captured: Intent? = null
        commitMediaVisit(owner) {
            synchronized(setupProjectionIntentLock) {
                if (pendingSetupProjectionOwner === owner) captured = pendingSetupProjectionIntent?.let(::Intent)
                pendingSetupProjectionIntent = null; pendingSetupProjectionOwner = null
            }
        }
        return captured
    }

    fun hasSetupScreenProjectionIntent(): Boolean {
        val owner = mediaVisit ?: return false
        var present = false
        commitMediaVisit(owner) {
            synchronized(setupProjectionIntentLock) { present = pendingSetupProjectionOwner === owner && pendingSetupProjectionIntent != null }
        }
        return present
    }

    fun switchCamera(): Boolean {
        val session = _activeSession.value ?: return false
        val hostCamera = session.role == LiveRole.HOST &&
            _currentSource.value == LiveSource.CAMERA && _isVideoEnabled.value && !_isMediaTransitioning.value
        val guestCamera = session.role == LiveRole.VIEWER &&
            _guestAccessState.value.status == LiveGuestRequestStatus.ACCEPTED &&
            _isGuestBroadcasting.value && _isGuestVideoEnabled.value &&
            !guestMediaStartCoordinator.isStarting(session.stream.id)
        if (!hostCamera && !guestCamera) return false
        if (guestCamera && _collaborationCapabilities.value.sfuAvailable) return liveKitRoomBridge.switchCamera()
        val manager = webRTCManager ?: return false
        val wasFront = _isFrontCamera.value
        return runCatching {
            manager.switchCamera cameraSwitched@ { succeeded ->
                if (_activeSession.value?.stream?.id != session.stream.id || webRTCManager !== manager) return@cameraSwitched
                if (succeeded) {
                    _isFrontCamera.value = !wasFront
                } else {
                    _runtimeErrors.tryEmit("No se pudo cambiar de cámara. Inténtalo nuevamente.")
                }
            }
        }.getOrElse { error ->
            android.util.Log.e("LiveRepository", "Unable to switch live camera", error)
            _runtimeErrors.tryEmit("No se pudo cambiar de cámara. Inténtalo nuevamente.")
            false
        }
    }

    fun startCamera(micEnabledOverride: Boolean? = null): Boolean {
        val session = _activeSession.value ?: return false
        if (session.role != LiveRole.HOST) return false
        if (!hasPermission(android.Manifest.permission.CAMERA)) {
            _runtimeErrors.tryEmit("Concede permiso a la cámara para transmitir video.")
            return false
        }

        val manager = webRTCManager ?: return false
        if (!mediaTransitionGate.tryStart()) {
            _runtimeErrors.tryEmit("Espera a que termine el cambio de fuente actual.")
            return false
        }

        _isMediaTransitioning.value = true
        val sessionId = session.stream.id
        val quality = _quality.value
        val previousSource = _currentSource.value
        val previousVideoEnabled = _isVideoEnabled.value
        val previousProjectionToken = projectionState.activeToken()
        projectionState.suppress(previousProjectionToken)
        refreshForegroundServiceType(
            sourceOverride = LiveSource.CAMERA,
            updateSession = false,
            videoEnabledOverride = true,
            additionalSourceOverride = previousSource.takeIf { previousVideoEnabled }
        )
        mediaTransitionJob = scope.launch {
            var sourceCommitted = false
            try {
                manager.ensureLocalTracks()
                manager.setVideoSendEnabled(!_isPaused.value, renegotiate = false)
                val started = manager.startVideoAwait(
                    isScreen = false,
                    intent = null,
                    isFront = _isFrontCamera.value,
                    targetWidth = quality.width,
                    targetHeight = quality.height,
                    targetFps = 60
                )
                val requestStillCurrent =
                    _activeSession.value?.role == LiveRole.HOST &&
                        _activeSession.value?.stream?.id.equals(sessionId, ignoreCase = true)
                if (started && requestStillCurrent) {
                    sourceCommitted = true
                    projectionState.clearActive()
                    screenCaptureActive = false
                    _currentSource.value = LiveSource.CAMERA
                    updateCameraFilterPerformanceForSource()
                    _isVideoEnabled.value = true
                    micEnabledOverride?.let { enabled ->
                        _isMicEnabled.value = enabled
                        applyHostOutgoingAudio(manager, enabled)
                    }
                    updateSessionSource(LiveSource.CAMERA)
                    refreshForegroundServiceType()
                    manager.setVideoSendEnabled(!_isPaused.value, renegotiate = false)
                    emitLiveState()
                    persistLiveSourceAsync(sessionId, LiveSource.CAMERA)
                } else if (requestStillCurrent) {
                    refreshForegroundServiceType()
                    _runtimeErrors.emit("No se pudo iniciar la cámara del live. Se mantuvo la fuente anterior.")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.e("LiveRepository", "Unable to start live camera", error)
                refreshForegroundServiceType()
                _runtimeErrors.emit(
                    if (sourceCommitted) {
                        "La cámara inició, pero parte del estado remoto no pudo sincronizarse."
                    } else {
                        "No se pudo iniciar la cámara del live. Se mantuvo la fuente anterior."
                    }
                )
            } finally {
                _isMediaTransitioning.value = false
                mediaTransitionGate.finish()
                projectionState.clearSuppressed(previousProjectionToken)
                if (mediaTransitionJob === currentCoroutineContext()[Job]) {
                    mediaTransitionJob = null
                }
            }
        }
        return true
    }

    fun startScreenShare(intent: Intent, micEnabledOverride: Boolean? = null): Boolean {
        val session = _activeSession.value ?: return false
        if (session.role != LiveRole.HOST) return false

        val q = _quality.value
        val manager = webRTCManager ?: return false
        val metrics = context.resources.displayMetrics
        val isPortrait = metrics.heightPixels >= metrics.widthPixels
        val boundW = if (isPortrait) q.height else q.width
        val boundH = if (isPortrait) q.width else q.height
        if (!mediaTransitionGate.tryStart()) {
            _runtimeErrors.tryEmit("Espera a que termine el cambio de fuente actual.")
            return false
        }

        val previousSource = _currentSource.value
        val previousVideoEnabled = _isVideoEnabled.value
        val previousProjectionToken = projectionState.activeToken()
        val projectionToken = UUID.randomUUID().toString()
        val sessionId = session.stream.id
        val oneShotProjectionIntent = Intent(intent)
        _isMediaTransitioning.value = true
        // Android 14+ requires the mediaProjection foreground type before
        // ScreenCapturerAndroid creates its virtual display. This is provisional:
        // the public source is committed only after WebRTC confirms capture.
        screenCaptureActive = true
        projectionState.beginPending(projectionToken, previousProjectionToken)
        refreshForegroundServiceType(
            sourceOverride = LiveSource.SCREEN,
            updateSession = false,
            videoEnabledOverride = true,
            additionalSourceOverride = previousSource.takeIf { previousVideoEnabled }
        )

        mediaTransitionJob = scope.launch {
            var sourceCommitted = false
            try {
                val started = startScreenCaptureWhenForegroundReady(
                    sessionId = sessionId,
                    mediaSessionId = session.sessionId,
                    manager = manager,
                    projectionIntent = oneShotProjectionIntent,
                    width = boundW,
                    height = boundH,
                    projectionToken = projectionToken
                )
                val requestStillCurrent =
                    _activeSession.value?.role == LiveRole.HOST &&
                        _activeSession.value?.stream?.id.equals(sessionId, ignoreCase = true)
                val pendingCommit = if (started && requestStillCurrent) {
                    projectionState.commitPending(projectionToken)
                } else {
                    PendingProjectionCommit.INVALIDATED
                }
                if (
                    started &&
                    requestStillCurrent &&
                    pendingCommit == PendingProjectionCommit.ACTIVATED
                ) {
                    sourceCommitted = true
                    screenCaptureActive = true
                    _currentSource.value = LiveSource.SCREEN
                    updateCameraFilterPerformanceForSource()
                    _isVideoEnabled.value = true
                    micEnabledOverride?.let { enabled ->
                        _isMicEnabled.value = enabled
                        applyHostOutgoingAudio(manager, enabled)
                    }
                    updateSessionSource(LiveSource.SCREEN)
                    refreshForegroundServiceType()
                    manager.setVideoSendEnabled(!_isPaused.value, renegotiate = false)
                    emitLiveState()
                    persistLiveSourceAsync(sessionId, LiveSource.SCREEN)
                } else if (
                    started &&
                    requestStillCurrent &&
                    pendingCommit != PendingProjectionCommit.ACTIVATED
                ) {
                    projectionState.clearActive()
                    screenCaptureActive = false
                    _currentSource.value = LiveSource.SCREEN
                    updateCameraFilterPerformanceForSource()
                    _isVideoEnabled.value = false
                    updateSessionSource(LiveSource.SCREEN)
                    manager.setVideoSendEnabled(false, renegotiate = false)
                    manager.stopVideoAwait()
                    refreshForegroundServiceType()
                    emitLiveState()
                    persistLiveSourceAsync(sessionId, LiveSource.SCREEN)
                    _runtimeErrors.emit("La compartición de pantalla fue detenida antes de comenzar.")
                } else if (requestStillCurrent) {
                    screenCaptureActive = previousSource == LiveSource.SCREEN && previousVideoEnabled
                    _currentSource.value = previousSource
                    updateCameraFilterPerformanceForSource()
                    _isVideoEnabled.value = previousVideoEnabled
                    refreshForegroundServiceType()
                    emitLiveState()
                    _runtimeErrors.emit("No se pudo compartir la pantalla. Se mantuvo la fuente anterior.")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (sourceCommitted) {
                    screenCaptureActive = true
                    _currentSource.value = LiveSource.SCREEN
                    updateCameraFilterPerformanceForSource()
                    _isVideoEnabled.value = true
                    updateSessionSource(LiveSource.SCREEN)
                } else {
                    screenCaptureActive = previousSource == LiveSource.SCREEN && previousVideoEnabled
                    _currentSource.value = previousSource
                    updateCameraFilterPerformanceForSource()
                    _isVideoEnabled.value = previousVideoEnabled
                }
                refreshForegroundServiceType()
                emitLiveState()
                android.util.Log.e("LiveRepository", "Unable to start screen capture", error)
                _runtimeErrors.emit(
                    if (sourceCommitted) {
                        "La pantalla inició, pero parte del estado remoto no pudo sincronizarse."
                    } else {
                        "No se pudo compartir la pantalla. Se mantuvo la fuente anterior."
                    }
                )
            } finally {
                _isMediaTransitioning.value = false
                mediaTransitionGate.finish()
                projectionState.clearPending(projectionToken)
                projectionState.clearSuppressed(previousProjectionToken)
                if (mediaTransitionJob === currentCoroutineContext()[Job]) {
                    mediaTransitionJob = null
                }
            }
        }
        return true
    }

    fun stopVideo() {
        if (_activeSession.value?.role != LiveRole.HOST) return
        beginVideoStop(_currentSource.value)
    }

    private fun beginVideoStop(
        source: LiveSource,
        micEnabledOverride: Boolean? = null
    ): Boolean {
        val session = _activeSession.value ?: return false
        if (session.role != LiveRole.HOST) return false
        val manager = webRTCManager ?: return false
        if (!mediaTransitionGate.tryStart()) {
            _runtimeErrors.tryEmit("Espera a que termine el cambio de fuente actual.")
            return false
        }

        _isMediaTransitioning.value = true
        projectionState.clearActive()
        screenCaptureActive = false
        _currentSource.value = source
        _isVideoEnabled.value = false
        micEnabledOverride?.let { enabled ->
            _isMicEnabled.value = enabled
            applyHostOutgoingAudio(manager, enabled)
        }
        updateSessionSource(source)
        manager.setVideoSendEnabled(false, renegotiate = false)
        mediaTransitionJob = scope.launch {
            try {
                manager.stopVideoAwait()
                refreshForegroundServiceType()
                emitLiveState()
                persistLiveSourceAsync(session.stream.id, source)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.e("LiveRepository", "Unable to stop live video cleanly", error)
                refreshForegroundServiceType()
                emitLiveState()
                _runtimeErrors.emit("El video se desactivó, pero la cámara tardó en liberarse.")
            } finally {
                _isMediaTransitioning.value = false
                mediaTransitionGate.finish()
                if (mediaTransitionJob === currentCoroutineContext()[Job]) {
                    mediaTransitionJob = null
                }
            }
        }
        return true
    }

    fun canReuseScreenShareIntent(): Boolean =
        screenCaptureActive &&
            _currentSource.value == LiveSource.SCREEN &&
            webRTCManager?.hasLocalVideoTrack() == true

    fun pauseLive() {
        var session = _activeSession.value ?: return
        if (session.role != LiveRole.HOST || _isPaused.value) return
        _isPaused.value = true
        webRTCManager?.setVideoSendEnabled(false)
        emitLiveState()
    }

    fun resumeLive(screenIntent: Intent? = null): Boolean {
        var session = _activeSession.value ?: return false
        if (session.role != LiveRole.HOST) return false
        _isPaused.value = false
        if (!_isVideoEnabled.value) {
            webRTCManager?.setVideoSendEnabled(false)
            emitLiveState()
            return true
        }

        if (webRTCManager?.hasLocalVideoTrack() == true) {
            webRTCManager?.setVideoSendEnabled(true)
            emitLiveState()
            return true
        }

        var started = startConfiguredVideo(screenIntent)
        if (started) {
            webRTCManager?.setVideoSendEnabled(true, renegotiate = false)
            emitLiveState()
        } else {
            _isPaused.value = true
        }
        return started
    }

    fun updateHostConfiguration(
        source: LiveSource,
        micEnabled: Boolean,
        videoEnabled: Boolean,
        projectionIntent: Intent? = null
    ): Boolean {
        val session = _activeSession.value ?: return false
        if (session.role != LiveRole.HOST) return false
        if (mediaTransitionGate.isTransitioning()) {
            _runtimeErrors.tryEmit("Espera a que termine el cambio de fuente actual.")
            return false
        }
        val previousSource = _currentSource.value
        val manager = webRTCManager ?: return false
        val effectiveVideoEnabled = videoEnabled && source != LiveSource.AUDIO

        if (micEnabled && !hasPermission(android.Manifest.permission.RECORD_AUDIO)) {
            _runtimeErrors.tryEmit("Concede permiso al micrófono para activarlo en el live.")
            return false
        }
        if (effectiveVideoEnabled && source == LiveSource.CAMERA && !hasPermission(android.Manifest.permission.CAMERA)) {
            _runtimeErrors.tryEmit("Concede permiso a la cámara para transmitir video.")
            return false
        }

        val canReuseCurrentTrack =
            previousSource == source &&
                manager.hasLocalVideoTrack() &&
                (source != LiveSource.SCREEN || screenCaptureActive)
        if (
            effectiveVideoEnabled &&
            source == LiveSource.SCREEN &&
            !canReuseCurrentTrack &&
            projectionIntent == null
        ) {
            _runtimeErrors.tryEmit("Autoriza de nuevo la captura para compartir la pantalla.")
            return false
        }

        if (!effectiveVideoEnabled) {
            return beginVideoStop(source, micEnabledOverride = micEnabled)
        }

        if (canReuseCurrentTrack) {
            if (!mediaTransitionGate.tryStart()) {
                _runtimeErrors.tryEmit("Espera a que termine el cambio de fuente actual.")
                return false
            }
            _isMediaTransitioning.value = true
            try {
                _currentSource.value = source
                _isVideoEnabled.value = true
                _isMicEnabled.value = micEnabled
                applyHostOutgoingAudio(manager, micEnabled)
                if (source != LiveSource.SCREEN) {
                    projectionState.clearActive()
                    screenCaptureActive = false
                }
                updateSessionSource(source)
                refreshForegroundServiceType()
                manager.setVideoSendEnabled(!_isPaused.value, renegotiate = false)
                emitLiveState()
                persistLiveSourceAsync(session.stream.id, source)
                return true
            } finally {
                _isMediaTransitioning.value = false
                mediaTransitionGate.finish()
            }
        }

        return when (source) {
            LiveSource.CAMERA -> startCamera(micEnabledOverride = micEnabled)
            LiveSource.SCREEN -> startScreenShare(
                intent = checkNotNull(projectionIntent),
                micEnabledOverride = micEnabled
            )
            LiveSource.AUDIO -> beginVideoStop(LiveSource.AUDIO, micEnabledOverride = micEnabled)
        }
    }



    /**
     * Persists the request before advertising it over the low-latency socket.
     * This prevents the UI from showing an accepted seat that the authoritative
     * collaboration API later rejects because of policy or capacity.
     */
    fun requestGuestAccess() {
        val session = _activeSession.value ?: return
        if (session.role != LiveRole.VIEWER) return
        if (_guestAccessState.value.status == LiveGuestRequestStatus.ACCEPTED ||
            _guestAccessState.value.status == LiveGuestRequestStatus.PENDING
        ) {
            return
        }
        if (!session.stream.allowGuestRequests) {
            _guestAccessState.value = LiveGuestAccessState(
                status = LiveGuestRequestStatus.NONE,
                message = "El creador ha cerrado las solicitudes para unirse.",
            )
            return
        }
        if (socket?.connected() != true) {
            _guestAccessState.value = LiveGuestAccessState(
                status = LiveGuestRequestStatus.NONE,
                message = "Reconectando al directo…"
            )
            _runtimeErrors.tryEmit("Espera un momento mientras se reconecta el directo.")
            return
        }
        _guestAccessState.value = LiveGuestAccessState(
            status = LiveGuestRequestStatus.PENDING,
            message = "Enviando solicitud…"
        )
        scope.launch(dispatchers.io) {
            requestToJoinLive(session.stream.id)
                .onSuccess {
                    val active = _activeSession.value
                    if (active?.role != LiveRole.VIEWER || active.stream.id != session.stream.id) {
                        return@onSuccess
                    }
                    val activeSocket = socket
                    if (activeSocket?.connected() == true) {
                        activeSocket.emit(
                            "live-guest-request",
                            org.json.JSONObject().put("liveId", session.stream.id)
                        )
                        _guestAccessState.value = LiveGuestAccessState(
                            status = LiveGuestRequestStatus.PENDING,
                            message = "Solicitud enviada al anfitrión."
                        )
                    } else {
                        _guestAccessState.value = LiveGuestAccessState(
                            status = LiveGuestRequestStatus.NONE,
                            message = "La solicitud quedó guardada; reconecta para avisar al anfitrión."
                        )
                        _runtimeErrors.tryEmit("Se perdió la conexión mientras se enviaba la solicitud.")
                    }
                }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    if (_activeSession.value?.stream?.id != session.stream.id) return@onFailure
                    android.util.Log.w("LiveRepository", "Unable to persist guest request", error)
                    val message = liveGuestRequestErrorMessage(error)
                    _guestAccessState.value = LiveGuestAccessState(
                        status = LiveGuestRequestStatus.NONE,
                        message = message
                    )
                    _runtimeErrors.tryEmit(message)
                }
        }
    }

    fun cancelGuestAccessRequest() {
        val session = _activeSession.value ?: return
        if (session.role != LiveRole.VIEWER) return
        leaveGuestGrant(session.stream.id)
        socket?.emit(
            "live-guest-cancel",
            org.json.JSONObject().put("liveId", session.stream.id)
        )
        _guestAccessState.value = LiveGuestAccessState(
            status = LiveGuestRequestStatus.NONE,
            message = "Solicitud cancelada."
        )
    }

    fun respondToGuestRequest(socketId: String, accepted: Boolean) {
        val session = _activeSession.value ?: return
        if (session.role != LiveRole.HOST || socketId.isBlank()) return
        val request = _guestRequests.value.firstOrNull { it.socketId == socketId }
        if (request == null) {
            _runtimeErrors.tryEmit("La solicitud ya no está disponible.")
            return
        }
        scope.launch(dispatchers.io) {
            val invitation = _guestInvitations.value.firstOrNull {
                it.inviteeUserId == request.userId && it.status.equals("pending", ignoreCase = true)
            } ?: refreshGuestInvitations(session.stream.id).getOrNull()?.firstOrNull {
                it.inviteeUserId == request.userId && it.status.equals("pending", ignoreCase = true)
            }
            if (invitation == null) {
                _runtimeErrors.tryEmit("La solicitud venció o ya fue respondida.")
                refreshGuestInvitations(session.stream.id)
                return@launch
            }

            respondToGuestInvitation(session.stream.id, invitation.id, accepted)
                .onSuccess {
                    _guestRequests.update { current -> current.filterNot { it.socketId == socketId } }
                    socket?.emit(
                        "live-guest-response",
                        org.json.JSONObject().apply {
                            put("liveId", session.stream.id)
                            put("targetSocketId", socketId)
                            put("accepted", accepted)
                        }
                    )
                }
                .onFailure { error ->
                    android.util.Log.w("LiveRepository", "Unable to persist guest response", error)
                    _runtimeErrors.tryEmit("No se pudo responder la solicitud.")
                }
        }
    }

    fun startGuestBroadcast(videoEnabled: Boolean, micEnabled: Boolean): Boolean =
        guestMediaStartCoordinator.withLock {
            val session = _activeSession.value ?: return@withLock false
            if (session.role != LiveRole.VIEWER ||
                _guestAccessState.value.status != LiveGuestRequestStatus.ACCEPTED
            ) {
                return@withLock false
            }
            if (micEnabled && !hasPermission(android.Manifest.permission.RECORD_AUDIO)) {
                _runtimeErrors.tryEmit("Concede permiso al micrófono para participar en el directo.")
                return@withLock false
            }
            if (videoEnabled && !hasPermission(android.Manifest.permission.CAMERA)) {
                _runtimeErrors.tryEmit("Concede permiso a la cámara para participar en el directo.")
                return@withLock false
            }

            if (_collaborationCapabilities.value.sfuAvailable) {
                _isGuestMicEnabled.value = micEnabled
                _isGuestVideoEnabled.value = videoEnabled
                _isGuestBroadcasting.value = true
                return@withLock true
            }
            val manager = webRTCManager ?: return@withLock false
            val attempt = guestMediaStartCoordinator.begin(session.stream.id)
            _isGuestMicEnabled.value = micEnabled
            _isGuestVideoEnabled.value = videoEnabled
            _isGuestBroadcasting.value = true
            publishGuestVideoState(false)
            manager.ensureLocalTracks()
            manager.setAudioEnabled(micEnabled)
            // Publish only after capture opens and the latest camera choice is checked.
            manager.setVideoSendEnabled(false, renegotiate = false)
            if (!videoEnabled) {
                manager.stopVideo()
                guestMediaStartCoordinator.completeIfCurrent(attempt) { }
                return@withLock true
            }

            val capture = nativeLiveGuestCaptureProfile(
                conectate.com.util.AppPerformanceProfiles.detect(context).tier, _quality.value,
                (context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered
            )
            manager.startVideo(
                isScreen = false,
                isFront = _isFrontCamera.value,
                targetWidth = capture.width,
                targetHeight = capture.height,
                targetFps = capture.fps,
                onComplete = { started ->
                    guestMediaStartCoordinator.completeIfCurrent(
                        attempt = attempt,
                        eligible = {
                            webRTCManager === manager &&
                                _activeSession.value?.let {
                                    it.role == LiveRole.VIEWER && it.stream.id == session.stream.id
                                } == true &&
                                _guestAccessState.value.status == LiveGuestRequestStatus.ACCEPTED &&
                                _isGuestBroadcasting.value
                        }
                    ) {
                        if (!started) {
                            _isGuestBroadcasting.value = false
                            _isGuestVideoEnabled.value = false
                            _isGuestMicEnabled.value = false
                            publishGuestVideoState(false)
                            manager.setAudioEnabled(false)
                            manager.setVideoSendEnabled(false, renegotiate = false)
                            _runtimeErrors.tryEmit("No se pudo iniciar la cámara del invitado.")
                        } else {
                            // The viewer's initial answer had no camera sender.
                            // Announce this first publication without restarting ICE.
                            manager.setVideoEnabled(_isGuestVideoEnabled.value)
                            publishGuestVideoState(_isGuestVideoEnabled.value)
                            manager.refreshMediaNegotiation()
                        }
                    }
                }
            )
            true
        }

    fun setGuestMicEnabled(enabled: Boolean) = guestMediaStartCoordinator.withLock {
        val session = _activeSession.value ?: return@withLock
        if (!_isGuestBroadcasting.value || session.role != LiveRole.VIEWER ||
            _guestAccessState.value.status != LiveGuestRequestStatus.ACCEPTED
        ) return@withLock
        if (enabled && !hasPermission(android.Manifest.permission.RECORD_AUDIO)) {
            _runtimeErrors.tryEmit("Concede permiso al micrófono para activarlo.")
            return@withLock
        }
        _isGuestMicEnabled.value = enabled
        if (_collaborationCapabilities.value.sfuAvailable) {
            liveKitRoomBridge.updateMediaEnabled(enabled, _isGuestVideoEnabled.value)
        } else webRTCManager?.setAudioEnabled(enabled)
        Unit
    }

    fun setGuestVideoEnabled(enabled: Boolean): Boolean = guestMediaStartCoordinator.withLock {
        if (!_isGuestBroadcasting.value) return@withLock false
        if (enabled && !hasPermission(android.Manifest.permission.CAMERA)) {
            _runtimeErrors.tryEmit("Concede permiso a la cámara para activarla.")
            return@withLock false
        }
        val session = _activeSession.value ?: return@withLock false
        if (session.role != LiveRole.VIEWER ||
            _guestAccessState.value.status != LiveGuestRequestStatus.ACCEPTED
        ) {
            return@withLock false
        }
        if (_collaborationCapabilities.value.sfuAvailable) {
            _isGuestVideoEnabled.value = enabled
            liveKitRoomBridge.updateMediaEnabled(_isGuestMicEnabled.value, enabled)
            return@withLock true
        }
        val manager = webRTCManager ?: return@withLock false
        _isGuestVideoEnabled.value = enabled
        if (!enabled) {
            guestMediaStartCoordinator.invalidate()
            publishGuestVideoState(false)
            manager.setVideoSendEnabled(false, renegotiate = false)
            manager.stopVideo()
            return@withLock true
        }
        if (!manager.hasLocalVideoTrack()) {
            // A pending start will apply this latest choice; do not open the
            // same camera again while its first capture is still starting.
            if (guestMediaStartCoordinator.isStarting(session.stream.id)) return@withLock true
            val attempt = guestMediaStartCoordinator.begin(session.stream.id)
            val capture = nativeLiveGuestCaptureProfile(
                conectate.com.util.AppPerformanceProfiles.detect(context).tier, _quality.value,
                (context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered
            )
            manager.setVideoSendEnabled(false, renegotiate = false)
            manager.startVideo(
                isScreen = false,
                isFront = _isFrontCamera.value,
                targetWidth = capture.width,
                targetHeight = capture.height,
                targetFps = capture.fps,
                onComplete = { started ->
                    guestMediaStartCoordinator.completeIfCurrent(
                        attempt = attempt,
                        eligible = {
                            webRTCManager === manager &&
                                _activeSession.value?.let {
                                    it.role == LiveRole.VIEWER && it.stream.id == session.stream.id
                                } == true &&
                                _guestAccessState.value.status == LiveGuestRequestStatus.ACCEPTED &&
                                _isGuestBroadcasting.value
                        }
                    ) {
                        if (!started) {
                            _isGuestVideoEnabled.value = false
                            publishGuestVideoState(false)
                            manager.setVideoSendEnabled(false, renegotiate = false)
                            _runtimeErrors.tryEmit("No se pudo activar la cámara.")
                        } else {
                            manager.setVideoEnabled(_isGuestVideoEnabled.value)
                            publishGuestVideoState(_isGuestVideoEnabled.value)
                        }
                    }
                }
            )
        } else {
            manager.setVideoEnabled(enabled)
            publishGuestVideoState(enabled)
        }
        true
    }

    private fun publishGuestVideoState(enabled: Boolean) {
        val session = _activeSession.value ?: return
        if (session.role != LiveRole.VIEWER || _guestAccessState.value.status != LiveGuestRequestStatus.ACCEPTED) return
        val ownSocketId = socket?.id()
        _activeGuests.update { guests -> guests.map { guest ->
            if (guest.socketId == ownSocketId) guest.copy(videoEnabled = enabled) else guest
        } }
        socket?.emit("update-live-guest-media-state", org.json.JSONObject()
            .put("liveId", session.stream.id).put("videoEnabled", enabled))
    }

    fun leaveGuestSeat() {
        _activeSession.value?.takeIf { it.role == LiveRole.VIEWER }?.let { leaveGuestGrant(it.stream.id) }
        stopGuestMedia(emitLeave = true)
        _guestAccessState.value = LiveGuestAccessState(
            status = LiveGuestRequestStatus.NONE,
            message = "Saliste de la sala multi-host."
        )
    }

    private fun leaveGuestGrant(liveId: String) {
        eligibleGuestInvitationIds.value = emptySet()
        _guestInvitations.update { current -> current.map { if (it.liveId.equals(liveId, true) && it.inviteeUserId.equals(authService.getCurrentUserId(), true)) it.copy(status = "canceled") else it } }
        if (usesUbuntuPersistence()) scope.launch {
            val actor = authService.getCurrentUserId()
            val token = localAccessToken()
            if (token.isNotBlank() && actor == authService.getCurrentUserId()) localFallbackApiClient.leaveLiveGuest(token, liveId)
        }
    }

    private fun stopGuestMedia(emitLeave: Boolean) = guestMediaStartCoordinator.withLock {
        guestMediaStartCoordinator.invalidate()
        val session = _activeSession.value
        if (_isGuestBroadcasting.value || _localVideoTrack.value != null) {
            webRTCManager?.setAudioEnabled(false)
            webRTCManager?.setVideoSendEnabled(false, renegotiate = false)
            webRTCManager?.stopVideo()
        }
        if (_isGuestBroadcasting.value && _collaborationCapabilities.value.sfuAvailable) {
            liveKitRoomBridge.updateMediaEnabled(false, false)
        }
        _isGuestBroadcasting.value = false
        _isGuestMicEnabled.value = true
        _isGuestVideoEnabled.value = true
        if (emitLeave && session?.role == LiveRole.VIEWER) {
            socket?.emit(
                "live-guest-leave",
                org.json.JSONObject().put("liveId", session.stream.id)
            )
        }
    }

    fun startBattle(opponentSocketId: String, durationSeconds: Int) {
        val session = _activeSession.value ?: return
        if (session.role != LiveRole.HOST || !session.stream.battlesEnabled) return
        socket?.emit(
            "live-battle-start",
            org.json.JSONObject().apply {
                put("liveId", session.stream.id)
                put("targetSocketId", opponentSocketId)
                put("durationSeconds", durationSeconds.coerceIn(30, 600))
            }
        )
    }

    fun respondToBattle(accepted: Boolean) {
        val session = _activeSession.value ?: return
        if (session.role != LiveRole.VIEWER) return
        socket?.emit(
            "live-battle-response",
            org.json.JSONObject().apply {
                put("liveId", session.stream.id)
                put("accepted", accepted)
            }
        )
    }

    suspend fun sendComment(content: String): Result<Unit> = withContext(dispatchers.io) {
        var session = _activeSession.value ?: return@withContext Result.failure(Exception("No hay live activo"))
        var currentUserId = authService.getCurrentUserId()?.trim().orEmpty()
        if (currentUserId.isBlank()) return@withContext Result.failure(Exception("Sesión no válida"))
        var text = content.trim()
        if (text.isBlank()) return@withContext Result.success(Unit)
        if (_moderationState.value.chatPaused && !_moderationState.value.canModerate) {
            return@withContext Result.failure(
                Exception("El chat está pausado temporalmente por el equipo de moderación.")
            )
        }

        if (usesUbuntuPersistence()) {
            val token = localAccessToken()
            if (token.isBlank()) return@withContext Result.failure(Exception("Sesión no válida"))
            val id = UUID.randomUUID().toString()
            val profile = userRepository.getCachedUserById(currentUserId)
            pendingLiveCommentIds.add(id); liveCommentRevision.incrementAndGet()
            _comments.update { current -> (current + LiveComment(id, session.stream.id, currentUserId,
                profile?.displayName ?: profile?.username ?: "Tú", profile?.avatar_url, text.take(300), java.time.Instant.now().toString())).takeLast(200) }
            val result = localFallbackApiClient.createLiveComment(
                accessToken = token,
                liveId = session.stream.id,
                content = text.take(300), clientCommentId = id
            ).map { comment ->
                if (_activeSession.value?.stream?.id == session.stream.id && authService.getCurrentUserId() == currentUserId) {
                    liveCommentRevision.incrementAndGet()
                    _comments.update { current -> (current.filterNot { it.id == id || it.id == comment.id } + comment).takeLast(200) }
                    sessionCommentCount += 1
                }
            }.onFailure {
                if (_activeSession.value?.stream?.id == session.stream.id) _comments.update { current -> current.filterNot { it.id == id } }
            }
            pendingLiveCommentIds.remove(id)
            return@withContext result
        }

        var profile = userRepository.getUserById(currentUserId).getOrNull()
        val userName = profile?.displayName ?: profile?.username ?: "Usuario"
        val avatar = profile?.avatar_url

        // IMPORTANT: do not send created_at=null (would override DB default and break NOT NULL).
        var payload = buildJsonObject {
            put("id", UUID.randomUUID().toString())
            put("live_id", session.stream.id)
            put("user_id", currentUserId)
            put("user_name", userName)
            if (!avatar.isNullOrBlank()) put("avatar_url", avatar)
            put("content", text.take(300))
        }

        return@withContext try {
            supabaseConfig.client.postgrest["live_comments"].insert(payload)
            Result.success(Unit)
        } catch (e: Exception) {
            android.util.Log.e("LiveRepository", "Error sending live comment", e)
            Result.failure(Exception("No se pudo enviar el comentario."))
        }
    }

    fun sendReaction() {
        val session = _activeSession.value ?: return
        val currentUserId = authService.getCurrentUserId()?.trim().orEmpty()
        if (currentUserId.isBlank()) return

        // Respuesta local inmediata: el contador nunca espera el viaje de red.
        _reactionCount.update { current -> current.coerceAtLeast(0L) + 1L }
        val localReaction = LiveReaction(kind = "heart", userId = currentUserId)
        _reactions.update { current -> (current + localReaction).takeLast(MAX_ACTIVE_REACTION_PARTICLES) }
        scheduleReactionExpiry(localReaction)
        val flushNow = synchronized(reactionBatchLock) {
            if (pendingReactionLiveId.isNotBlank() && pendingReactionLiveId != session.stream.id) {
                pendingReactionCount = 0
            }
            pendingReactionLiveId = session.stream.id
            pendingReactionUserId = currentUserId
            pendingReactionCount += 1
            pendingReactionCount >= REACTION_BATCH_MAX
        }
        if (flushNow) {
            reactionBatchJob?.cancel()
            reactionBatchJob = scope.launch { flushPendingReactions() }
        } else if (reactionBatchJob?.isActive != true) {
            reactionBatchJob = scope.launch {
                delay(REACTION_BATCH_WINDOW_MS)
                flushPendingReactions()
            }
        }
    }

    private fun flushPendingReactions() {
        val activeSocket = socket?.takeIf { it.connected() }
        if (activeSocket == null) {
            synchronized(reactionBatchLock) {
                reactionBatchJob = null
                if (pendingReactionCount > 0) {
                    reactionBatchJob = scope.launch {
                        delay(REACTION_BATCH_WINDOW_MS)
                        flushPendingReactions()
                    }
                }
            }
            return
        }
        val batch = synchronized(reactionBatchLock) {
            val count = pendingReactionCount.coerceIn(0, REACTION_BATCH_MAX)
            if (count <= 0 || pendingReactionLiveId.isBlank() || pendingReactionUserId.isBlank()) return
            val value = Triple(pendingReactionLiveId, pendingReactionUserId, count)
            pendingReactionCount -= count
            if (pendingReactionCount == 0) {
                pendingReactionLiveId = ""
                pendingReactionUserId = ""
            }
            value
        }
        val clientBatchId = UUID.randomUUID().toString()
        synchronized(reactionBatchLock) {
            localReactionBatches[clientBatchId] = batch.third
            while (localReactionBatches.size > 100) {
                localReactionBatches.remove(localReactionBatches.keys.first())
            }
        }
        val payload = org.json.JSONObject().apply {
            put("liveId", batch.first)
            put("userId", batch.second)
            put("kind", "heart")
            put("count", batch.third)
            put("clientBatchId", clientBatchId)
        }
        val emitted = runCatching { activeSocket.emit("send-reaction-batch", payload) }.isSuccess
        synchronized(reactionBatchLock) {
            if (!emitted) {
                localReactionBatches.remove(clientBatchId)
                if (pendingReactionLiveId.isBlank() || pendingReactionLiveId == batch.first) {
                    pendingReactionLiveId = batch.first
                    pendingReactionUserId = batch.second
                    pendingReactionCount += batch.third
                }
            }
            reactionBatchJob = null
            if (pendingReactionCount > 0) {
                reactionBatchJob = scope.launch {
                    delay(REACTION_BATCH_WINDOW_MS)
                    flushPendingReactions()
                }
            }
        }
    }

    fun announceCommittedGift(receipt: GiftReceipt) {
        val liveId = receipt.liveStreamId?.trim().orEmpty()
        if (liveId.isBlank() || receipt.transactionId.isBlank()) return
        val activeLiveId = _activeSession.value?.stream?.id?.trim().orEmpty()
        if (!activeLiveId.equals(liveId, ignoreCase = true)) return
        val event = LiveGiftEvent(
            transactionId = receipt.transactionId,
            liveStreamId = liveId,
            senderId = receipt.senderId,
            senderName = receipt.senderName,
            receiverId = receipt.receiverId,
            gift = receipt.gift
        )
        giftEventStore.record(event, activeLiveId)
        if (!receipt.isPublic) {
            return
        }
        val payload = org.json.JSONObject().apply {
            put("liveId", liveId)
            put("transactionId", receipt.transactionId)
        }
        runCatching { socket?.emit("gift-committed", payload) }
    }

    suspend fun refreshLiveReplays() = withContext(dispatchers.io) {
        if (!usesUbuntuPersistence()) {
            _liveReplays.value = emptyList()
            _myLiveHistory.value = emptyList()
            return@withContext
        }
        val token = localAccessToken()
        if (token.isBlank()) {
            _liveReplays.value = emptyList()
            _myLiveHistory.value = emptyList()
            return@withContext
        }
        localFallbackApiClient.loadLiveReplays(token, mine = false)
            .onSuccess { _liveReplays.value = it }
            .onFailure { android.util.Log.w("LiveRepository", "Unable to load public replays", it) }
        localFallbackApiClient.loadLiveReplays(token, mine = true)
            .onSuccess { _myLiveHistory.value = it }
            .onFailure { android.util.Log.w("LiveRepository", "Unable to load owned live history", it) }
    }

    suspend fun loadLiveReplay(liveId: String): Result<LiveStream> = withContext(dispatchers.io) {
        val token = localAccessToken()
        if (token.isBlank()) return@withContext Result.failure(Exception("Tu sesión ya no es válida."))
        localFallbackApiClient.loadLiveReplay(token, liveId)
    }

    suspend fun addLiveChapter(title: String): Result<Unit> = withContext(dispatchers.io) {
        val session = _activeSession.value
            ?: return@withContext Result.failure(Exception("No hay un directo activo."))
        if (!_moderationState.value.canModerate) {
            return@withContext Result.failure(Exception("No tienes permisos para marcar momentos."))
        }
        val cleanTitle = title.trim().take(80)
        if (cleanTitle.isBlank()) return@withContext Result.failure(Exception("Escribe un nombre para el momento."))
        val token = localAccessToken()
        if (token.isBlank()) return@withContext Result.failure(Exception("Tu sesión ya no es válida."))
        val elapsedMs = (SystemClock.elapsedRealtime() - hostSessionStartedElapsedMs)
            .coerceAtLeast(0L)
        localFallbackApiClient.createLiveChapter(
            accessToken = token,
            liveId = session.stream.id,
            title = cleanTitle,
            offsetMs = elapsedMs
        ).map { chapter ->
            _activeSession.update { current ->
                current?.copy(
                    stream = current.stream.copy(
                        chapters = (current.stream.chapters + chapter).sortedBy { it.offsetMs }
                    )
                )
            }
        }
    }

    suspend fun publishLiveReplay(
        liveId: String,
        sourceUri: android.net.Uri
    ): Result<Unit> = withContext(dispatchers.io) {
        if (!usesUbuntuPersistence()) {
            return@withContext Result.failure(Exception("Las repeticiones requieren el servidor Novvin actualizado."))
        }
        val token = localAccessToken()
        val userId = authService.getCurrentUserId()?.trim().orEmpty()
        if (token.isBlank() || userId.isBlank()) {
            return@withContext Result.failure(Exception("Tu sesión ya no es válida."))
        }
        val replay = _myLiveHistory.value.firstOrNull { it.id.equals(liveId, ignoreCase = true) }
            ?: localFallbackApiClient.loadLiveReplay(token, liveId).getOrElse {
                return@withContext Result.failure(it)
            }
        if (replay.isActive || !replay.hostUserId.equals(userId, ignoreCase = true)) {
            return@withContext Result.failure(Exception("Solo puedes publicar la repetición de un directo finalizado propio."))
        }

        val resolver = context.contentResolver
        val contentType = resolver.getType(sourceUri)?.lowercase().orEmpty()
        if (contentType != "video/mp4") {
            return@withContext Result.failure(Exception("Selecciona un video MP4 para la repetición."))
        }
        val sizeBytes = resolver.query(
            sourceUri,
            arrayOf(OpenableColumns.SIZE),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else 0L
        } ?: 0L
        if (sizeBytes <= 0L || sizeBytes > 512L * 1024 * 1024) {
            return@withContext Result.failure(Exception("La repetición debe pesar menos de 512 MB."))
        }
        val durationMs = runCatching {
            android.media.MediaMetadataRetriever().use { retriever ->
                retriever.setDataSource(context, sourceUri)
                retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()
                    ?: 0L
            }
        }.getOrDefault(0L)
        if (durationMs < 1_000L || durationMs > 43_200_000L) {
            return@withContext Result.failure(Exception("La duración de la repetición no es válida."))
        }

        _replayUploadProgress.value = 0.01f
        val replayPath = "$userId/replays/$liveId/${UUID.randomUUID()}.mp4"
        val upload = storageService.uploadFileFromUri(
            bucketName = "live-replays",
            fileName = replayPath,
            sourceUri = sourceUri,
            sizeBytes = sizeBytes,
            contentType = "video/mp4",
            allowOverwrite = false,
            onProgress = { _replayUploadProgress.value = it.coerceIn(0f, 0.9f) }
        )
        if (upload.isFailure) {
            _replayUploadProgress.value = 0f
            return@withContext Result.failure(upload.exceptionOrNull() ?: Exception("No se pudo subir la repetición."))
        }
        val storedReplayPath = upload.getOrThrow().Key ?: replayPath
        val replayUrl = storageService.getPublicUrl("live-replays", storedReplayPath)
        var thumbnailUrl: String? = null
        var thumbnailPath: String? = null
        runCatching {
            VideoUtils.generateVideoThumbnail(context, sourceUri)
        }.getOrNull()?.let { bytes ->
            thumbnailPath = "$userId/replays/$liveId/${UUID.randomUUID()}.jpg"
            storageService.uploadFile(
                bucketName = "thumbnails",
                fileName = thumbnailPath!!,
                bytes = bytes,
                contentType = "image/jpeg",
                allowOverwrite = false
            ).onSuccess { stored ->
                val actualPath = stored.Key ?: thumbnailPath!!
                thumbnailPath = actualPath
                thumbnailUrl = storageService.getPublicUrl("thumbnails", actualPath)
            }
        }

        val published = localFallbackApiClient.publishLiveReplay(
            accessToken = token,
            liveId = liveId,
            replayUrl = replayUrl,
            thumbnailUrl = thumbnailUrl,
            durationMs = durationMs
        )
        if (published.isFailure) {
            storageService.deleteFileByPublicUrl(replayUrl)
            thumbnailUrl?.let { storageService.deleteFileByPublicUrl(it) }
            _replayUploadProgress.value = 0f
            return@withContext Result.failure(
                published.exceptionOrNull() ?: Exception("No se pudo publicar la repetición.")
            )
        }
        _replayUploadProgress.value = 1f
        refreshLiveReplays()
        _replayUploadProgress.value = 0f
        Result.success(Unit)
    }

    fun updateLiveModerationSettings(
        chatPaused: Boolean? = null,
        blockedWords: List<String>? = null
    ) {
        val session = _activeSession.value ?: return
        val payload = org.json.JSONObject().apply {
            put("liveId", session.stream.id)
            put("command", "settings")
            chatPaused?.let { put("chatPaused", it) }
            blockedWords?.let { words ->
                put("blockedWords", org.json.JSONArray(words.map { it.trim() }.filter { it.isNotBlank() }))
            }
        }
        runCatching { socket?.emit("live-moderation-command", payload) }
            .onFailure { _runtimeErrors.tryEmit("No se pudo actualizar la moderación del directo.") }
    }

    fun setLiveModerator(userId: String, enabled: Boolean) {
        val session = _activeSession.value ?: return
        val targetUserId = userId.trim()
        if (targetUserId.isBlank()) return
        val payload = org.json.JSONObject().apply {
            put("liveId", session.stream.id)
            put("command", if (enabled) "assign-moderator" else "remove-moderator")
            put("targetUserId", targetUserId)
        }
        runCatching { socket?.emit("live-moderation-command", payload) }
            .onFailure { _runtimeErrors.tryEmit("No se pudo cambiar el rol de moderación.") }
    }

    fun moderateLiveViewer(userId: String, ban: Boolean, reason: String = "") {
        val session = _activeSession.value ?: return
        val targetUserId = userId.trim()
        if (targetUserId.isBlank()) return
        val payload = org.json.JSONObject().apply {
            put("liveId", session.stream.id)
            put("command", if (ban) "ban" else "kick")
            put("targetUserId", targetUserId)
            put("reason", reason.trim().take(300))
        }
        runCatching { socket?.emit("live-moderation-command", payload) }
            .onFailure { _runtimeErrors.tryEmit("No se pudo moderar a esta persona.") }
    }



    override fun currentForegroundSession(): LiveForegroundSession? {
        val owner = mediaVisit?.takeIf(::isCurrentMediaVisit) ?: return null
        return _activeSession.value?.takeIf { it.sessionId == owner.id }?.let {
            LiveForegroundSession(it.sessionId, it.stream.id, it.role == LiveRole.HOST)
        }
    }

    fun endLiveAsync(expectedSessionId: String? = _activeSession.value?.sessionId) {
        val sessionId = expectedSessionId?.takeIf(String::isNotBlank) ?: return
        scope.launch {
            endLive(sessionId).onFailure { error ->
                android.util.Log.w("LiveRepository", "Unable to finish live cleanly", error)
            }
        }
    }

    suspend fun endLive(): Result<Unit> {
        val sessionId = _activeSession.value?.sessionId ?: return Result.success(Unit)
        return endLive(sessionId)
    }

    override suspend fun endLive(expectedSessionId: String): Result<Unit> {
        val owner = mediaVisit?.takeIf { expectedSessionId.isNotBlank() && it.id == expectedSessionId }
            ?: return Result.success(Unit)
        return withContext(dispatchers.io) {
            sessionStartupMutex.withLock {
                if (mediaVisit !== owner) owner.closeResult ?: Result.success(Unit)
                else closeMediaVisit(owner)
            }
        }
    }

    /** Caller owns the lifecycle mutex; waiting for a close never acquires it in the opposite order. */
    private suspend fun closeMediaVisit(owner: LiveMediaVisit, serverAlreadyEnded: Boolean = false): Result<Unit> {
        if (mediaVisit !== owner) return owner.closeResult ?: Result.success(Unit)
        if (owner.closing) {
            // A timeout did not confirm native release. A later attempt may observe its actual callback.
            return runCatching { disconnectAndClear(owner) }.fold(
                onSuccess = { owner.closeResult ?: Result.success(Unit) }, onFailure = { Result.failure(it) })
        }
        return closeCoordinator.closeOnce(owner.id) {
            val result = runCatching {
                val session = _activeSession.value?.takeIf { it.sessionId == owner.id }
                val token = owner.outgoingAccessToken()
                val peak = maxOf(_audienceStats.value.peakConcurrent, _viewerCount.value).coerceAtLeast(0)
                val comments = sessionCommentCount.coerceAtLeast(0)
                val reactions = sessionReactionCount.coerceAtLeast(0)
                val isHost = session?.role == LiveRole.HOST
                // Stop publication immediately, while its authenticated departure may still await an ACK.
                synchronized(mediaVisitStateLock) {
                    owner.rendererDetachRequired = owner.rendererDetachRequired ||
                        _localVideoTrack.value != null || _remoteVideoTracks.value.isNotEmpty()
                    owner.closing = true
                    _activeSession.value = null; _localVideoTrack.value = null
                    _remoteVideoTracks.value = emptyMap(); _eglBaseContext.value = null
                    _comments.value = emptyList(); _reactions.value = emptyList(); giftEventStore.clear()
                    _liveViewers.value = emptyList(); _guestInvitations.value = emptyList(); eligibleGuestInvitationIds.value = emptySet()
                    _guestRequests.value = emptyList(); _activeGuests.value = emptyList(); _activeBattle.value = null
                }
                owner.manager?.setAudioEnabled(false)
                owner.manager?.setVideoSendEnabled(false, renegotiate = false)
                val confirmed = serverAlreadyEnded || !isHost ||
                    requestLiveEndConfirmation(requireNotNull(session).stream.id, owner.userId, owner.socket)
                disconnectAndClear(owner)
                if (session?.role == LiveRole.VIEWER && usesUbuntuPersistence() && token.isNotBlank()) {
                    withTimeoutOrNull(3_000L) { localFallbackApiClient.leaveLiveGuest(token, session.stream.id) }
                }
                val persisted = !isHost || serverAlreadyEnded || (confirmed && withTimeoutOrNull(8_000L) {
                    persistEndedLiveSnapshot(requireNotNull(session), owner.userId, token, owner.account,
                        peak, comments, reactions)
                } == true)
                // Discovery is a separate account-owned read; do not refresh it as an invalidated caller.
                if (owner.account.isCurrent()) runCatching { refreshActiveStreams() }
                if (!persisted) throw IllegalStateException("El live se cerró localmente, pero el servidor no confirmó el cierre.")
            }.fold(onSuccess = { Result.success(Unit) }, onFailure = { Result.failure(it) })
            owner.closeResult = result
            result
        }
    }

    private suspend fun closeMediaVisitFromSocket(owner: LiveMediaVisit): Boolean = sessionStartupMutex.withLock {
        if (!isCurrentMediaVisit(owner)) return@withLock false
        closeMediaVisit(owner, serverAlreadyEnded = true)
        true
    }

    private suspend fun requestLiveEndConfirmation(liveId: String, userId: String, ownedSocket: Socket?): Boolean {
        val activeSocket = ownedSocket?.takeIf { it.connected() } ?: return false
        val confirmation = CompletableDeferred<Boolean>()
        val normalizedLiveId = liveId.trim()
        synchronized(liveEndConfirmationLock) {
            pendingLiveEndConfirmation?.second?.complete(false)
            pendingLiveEndConfirmation = normalizedLiveId to confirmation
        }
        val emitted = runCatching {
            activeSocket.emit(
                "end-live",
                org.json.JSONObject().apply {
                    put("liveId", normalizedLiveId)
                    put("userId", userId)
                }
            )
        }.isSuccess
        if (!emitted) confirmation.complete(false)

        val confirmed = withTimeoutOrNull(LIVE_END_CONFIRMATION_TIMEOUT_MS) {
            confirmation.await()
        } == true
        synchronized(liveEndConfirmationLock) {
            if (pendingLiveEndConfirmation?.second === confirmation) {
                pendingLiveEndConfirmation = null
            }
        }
        return confirmed
    }

    private fun completeLiveEndConfirmation(liveId: String, confirmed: Boolean) {
        val normalizedLiveId = liveId.trim()
        val deferred = synchronized(liveEndConfirmationLock) {
            pendingLiveEndConfirmation
                ?.takeIf { (pendingId, _) -> pendingId.equals(normalizedLiveId, ignoreCase = true) }
                ?.second
        }
        deferred?.complete(confirmed)
    }

    private suspend fun persistEndedLiveSnapshot(
        session: ActiveLiveSession,
        currentUserId: String,
        accessToken: String,
        account: AuthSessionLease,
        peak: Int,
        totalComments: Int,
        totalReactions: Int
    ): Boolean {
        if (usesUbuntuPersistence()) {
            val token = accessToken
            if (token.isBlank()) return false
            return localFallbackApiClient.updateLiveState(
                accessToken = token,
                liveId = session.stream.id,
                isActive = false,
                viewerCount = 0,
                peakViewerCount = peak,
                totalComments = totalComments,
                totalReactions = totalReactions
            ).onFailure { error ->
                android.util.Log.w("LiveRepository", "Unable to persist Ubuntu live end state", error)
            }.isSuccess
        }

        // Keep the legacy import consumer, but never dispatch it through another account's SDK session.
        if (!account.isCurrent()) return false
        val endedAt = Instant.now().toString()
        return runCatching {
            try {
                supabaseConfig.client.postgrest["live_streams"].update({
                    set("is_active", false)
                    set("ended_at", endedAt)
                    set("peak_viewer_count", peak)
                    set("total_comments", totalComments)
                    set("total_reactions", totalReactions)
                }) {
                    filter { eq("id", session.stream.id) }
                    filter { eq("host_user_id", currentUserId) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Backwards compatibility for databases without stats columns.
                supabaseConfig.client.postgrest["live_streams"].update({
                    set("is_active", false)
                }) {
                    filter { eq("id", session.stream.id) }
                    filter { eq("host_user_id", currentUserId) }
                }
            }
        }.isSuccess
    }

    private fun connectSocket(
        liveId: String, role: LiveRole, userId: String, name: String, avatarUrl: String?,
        pollingFallback: Boolean = false,
        startupReady: CompletableDeferred<Unit>? = null,
        viewerStartup: LiveSocketStartup? = null,
        owner: LiveMediaVisit,
    ) {
        commitMediaVisit(owner) {
            connectSocketForVisit(liveId, role, userId, name, avatarUrl, pollingFallback, startupReady, viewerStartup, owner)
        }
    }

    private fun connectSocketForVisit(
        liveId: String, role: LiveRole, userId: String, name: String, avatarUrl: String?,
        pollingFallback: Boolean, startupReady: CompletableDeferred<Unit>?, viewerStartup: LiveSocketStartup?,
        owner: LiveMediaVisit,
    ) {
        fun isCurrentSession(): Boolean {
            if (!isCurrentMediaVisit(owner)) return false
            val active = _activeSession.value
            return if (active != null) {
                active.sessionId == owner.id && active.role == role && isCurrentMediaSignalingSession(
                    liveId, active.stream.id, userId, authService.getCurrentUserId())
            } else {
                role == LiveRole.VIEWER && startupReady != null && !startupReady.isCancelled &&
                    (!startupReady.isCompleted || viewerStartup?.isPending == true) &&
                    userId.isNotBlank() && userId.equals(authService.getCurrentUserId(), ignoreCase = true)
            }
        }
        if (!isCurrentSession()) return
        try {
            owner.socket?.off()
            owner.socket?.disconnect()
            owner.socket = null
            socket = null
            if (userId.isBlank()) return

            if (webRTCManager == null && startupReady == null) {
                _runtimeErrors.tryEmit("El motor del live no está preparado.")
                return
            }
            // The host must hear an accepted multi-host guest as soon as that
            // participant publishes audio. Viewers still keep local capture off.
            webRTCManager?.setRemoteAudioPlaybackEnabled(true)
            liveMusicMixer.setMicrophoneEnabled(_isMicEnabled.value)
            webRTCManager?.setOutgoingAudioBufferCallback(
                liveMusicMixer.takeIf { role == LiveRole.HOST && it.hasPreparedMusic }
            )
            webRTCManager?.setAudioEnabled(
                role == LiveRole.HOST && (_isMicEnabled.value || liveMusicMixer.isEnabled)
            )
            webRTCManager?.setVideoSendEnabled(
                enabled = role == LiveRole.HOST && !_isPaused.value && _isVideoEnabled.value,
                renegotiate = false
            )

            val transportPlan = MediaSignalingTransportPlan(pollingFallback)
            val fallback = MediaSignalingFallback(transportPlan)
            val options = IO.Options().apply {
                forceNew = true
                reconnection = true
                reconnectionAttempts = SOCKET_RECONNECT_ATTEMPTS
                reconnectionDelay = SOCKET_RECONNECT_DELAY_MS
                reconnectionDelayMax = SOCKET_RECONNECT_DELAY_MAX_MS
                timeout = transportPlan.timeoutMs
                transports = transportPlan.transports
                attachSignalingAffinity("live", liveId)
                attachBearerToken(owner.accessToken())
            }
            val endpointBaseUrl = conectate.com.data.localfallback.RuntimeBackendEndpoint.baseUrl
            val signalingEndpoint = signalingUrl
            val createdSocket = sessionPlatform.socket(signalingEndpoint, options)
            socket = createdSocket
            owner.socket = createdSocket
            fun listenOwned(event: String, action: (Array<out Any>) -> Unit) {
                createdSocket.on(event) { args ->
                    if (event == "end-live-confirmed" || event == "end-live-denied") {
                        // Departure ACKs still belong to this socket after account invalidation.
                        synchronized(mediaVisitStateLock) {
                            if (mediaVisit === owner && owner.socket === createdSocket) action(args)
                        }
                    } else commitMediaVisit(owner) {
                        if (socket === createdSocket && owner.socket === createdSocket) action(args)
                    }
                }
            }
            fun isCurrentAttempt() = socket === createdSocket && isCurrentSession()

            listenOwned(Socket.EVENT_CONNECT_ERROR) {
                if (!isCurrentAttempt()) return@listenOwned
                if (!transportPlan.usesPollingFallback) {
                    if (fallback.claim(isCurrentAttempt())) {
                        scope.launch {
                            if (isCurrentAttempt()) {
                                android.util.Log.i("LiveRepository", "Direct live socket failed; trying polling fallback")
                                try {
                                    connectSocket(liveId, role, userId, name, avatarUrl, pollingFallback = true,
                                        startupReady = startupReady, viewerStartup = viewerStartup, owner = owner)
                                } catch (error: Exception) { viewerStartup?.reject(error) }
                            }
                        }
                    }
                    return@listenOwned
                }
                recoverSocketAfterEndpointFailure(
                    failedSocket = createdSocket,
                    failedBaseUrl = endpointBaseUrl,
                    failedSignalingEndpoint = signalingEndpoint,
                    liveId = liveId,
                    role = role,
                    userId = userId,
                    name = name,
                    avatarUrl = avatarUrl,
                    startupReady = startupReady,
                    viewerStartup = viewerStartup, owner = owner
                )
            }

            listenOwned(Socket.EVENT_CONNECT) {
                if (!isCurrentAttempt()) return@listenOwned
                if (role == LiveRole.VIEWER) viewerStartupTrace.mark("signalingConnected")
                scope.launch {
                    startupReady?.await()
                    if (!isCurrentAttempt()) return@launch
                    val active = _activeSession.value
                    val pendingViewer = role == LiveRole.VIEWER && active == null && viewerStartup?.isPending == true
                    if (!pendingViewer && (active?.role != role ||
                            !active.stream.id.equals(liveId, ignoreCase = true))) return@launch
                    val sid = createdSocket.id()
                    webRTCManager?.setCurrentUser(userId, sid)
                    webRTCManager?.setRemoteAudioPlaybackEnabled(true)
                    // Initialization and the SDK's network callback already refresh TURN.
                    // A normal socket connect can reuse credentials that are still valid.
                    webRTCManager?.refreshManagedIceServers()

                    createdSocket.emit(
                        "join-live",
                        org.json.JSONObject().apply {
                            put("liveId", liveId.trim())
                            put("userId", userId)
                            put("name", name)
                            put("avatarUrl", avatarUrl ?: "")
                            put("role", if (role == LiveRole.HOST) "host" else "viewer")
                            put("source", _currentSource.value.name.lowercase())
                            put("isPaused", _isPaused.value)
                            put("videoEnabled", _isVideoEnabled.value)
                            put("micEnabled", _isMicEnabled.value)
                        }
                    )
                    if (role == LiveRole.VIEWER) {
                        scheduleLiveMediaTimeout()
                    }
                }
            }

            // Host gets viewer list + updates
            listenOwned("current-viewers") { args ->
                if (socket !== createdSocket) return@listenOwned
                if (role != LiveRole.HOST) return@listenOwned
                runCatching {
                    val arr = args.firstOrNull() as? org.json.JSONArray ?: return@runCatching
                    val currentSocketIds = mutableSetOf<String>()
                    val currentViewers = mutableListOf<LiveViewerParticipant>()
                    for (i in 0 until arr.length()) {
                        val viewer = arr.optJSONObject(i) ?: continue
                        val sid = viewer.optString("socketId").trim()
                        val uid = viewer.optString("userId").trim()
                        if (sid.isNotBlank()) {
                            currentSocketIds += sid
                            currentViewers += LiveViewerParticipant(
                                socketId = sid,
                                userId = uid,
                                name = viewer.optString("name", "Usuario").ifBlank { "Usuario" },
                                avatarUrl = viewer.optString("avatarUrl").takeIf { it.isNotBlank() },
                                isModerator = _moderationState.value.moderatorUserIds.contains(uid)
                            )
                            webRTCManager?.onUserJoined(sid, uid)
                        }
                    }
                    val staleSocketIds = knownViewerSocketIds - currentSocketIds
                    staleSocketIds.forEach { webRTCManager?.onUserLeft(it) }
                    knownViewerSocketIds.clear()
                    knownViewerSocketIds.addAll(currentSocketIds)
                    _liveViewers.value = currentViewers
                    _audienceStats.update { it.withViewers(currentViewers) }
                    if (currentSocketIds.isNotEmpty()) {
                        scheduleLiveMediaTimeout()
                    }
                }.onFailure { logMalformedSignal("current-viewers", it) }
            }

            listenOwned("viewer-joined") { args ->
                if (socket !== createdSocket) return@listenOwned
                runCatching {
                    val data = args.firstOrNull() as? org.json.JSONObject ?: return@runCatching
                    val sid = data.optString("socketId").trim()
                    val uid = data.optString("userId").trim()
                    if (sid.isNotBlank() && sid != createdSocket.id()) {
                        if (role == LiveRole.HOST) knownViewerSocketIds += sid
                        _liveViewers.update { current ->
                            val participant = LiveViewerParticipant(
                                socketId = sid,
                                userId = uid,
                                name = data.optString("name", "Usuario").ifBlank { "Usuario" },
                                avatarUrl = data.optString("avatarUrl").takeIf { it.isNotBlank() },
                                isModerator = _moderationState.value.moderatorUserIds.contains(uid)
                            )
                            (current.filterNot { it.socketId == sid } + participant)
                        }
                        if (role == LiveRole.HOST) {
                            _audienceStats.update { it.withViewers(_liveViewers.value) }
                            webRTCManager?.onUserJoined(sid, uid)
                            scheduleLiveMediaTimeout()
                        }
                    }
                }.onFailure { logMalformedSignal("viewer-joined", it) }
            }

            listenOwned("viewer-left") { args ->
                if (socket !== createdSocket) return@listenOwned
                runCatching {
                    val sid = (args.firstOrNull() as? String)?.trim().orEmpty()
                    if (sid.isNotBlank()) {
                        if (role == LiveRole.HOST) knownViewerSocketIds -= sid
                        _liveViewers.update { viewers -> viewers.filterNot { it.socketId == sid } }
                        if (role == LiveRole.HOST) webRTCManager?.onUserLeft(sid)
                    }
                }.onFailure { logMalformedSignal("viewer-left", it) }
            }

            // Viewers get host info
            listenOwned("host-info") { args ->
                if (socket !== createdSocket) return@listenOwned
                if (role != LiveRole.VIEWER) return@listenOwned
                viewerStartupTrace.mark("hostAnnounced")
                runCatching {
                    val data = args.firstOrNull() as? org.json.JSONObject ?: return@runCatching
                    val sid = data.optString("socketId").trim()
                    val uid = data.optString("userId").trim()
                    if (sid.isNotBlank()) {
                        webRTCManager?.onUserJoined(sid, uid)
                        scheduleLiveMediaTimeout()
                    }
                }.onFailure { logMalformedSignal("host-info", it) }
            }

            listenOwned("host-disconnected") { args ->
                if (socket !== createdSocket) return@listenOwned
                if (role != LiveRole.VIEWER) return@listenOwned
                runCatching {
                    val data = args.firstOrNull() as? org.json.JSONObject ?: return@runCatching
                    val sid = data.optString("socketId").trim()
                    if (sid.isNotBlank()) {
                        webRTCManager?.onUserLeft(sid)
                        scheduleLiveMediaTimeout()
                    }
                }.onFailure { logMalformedSignal("host-disconnected", it) }
            }

            listenOwned("viewer-count") { args ->
                if (socket !== createdSocket) return@listenOwned
                runCatching {
                    val data = args.firstOrNull() as? org.json.JSONObject ?: return@runCatching
                    if (!liveId.equals(data.optString("liveId").trim(), ignoreCase = true)) return@runCatching
                    if (!userId.equals(authService.getCurrentUserId(), ignoreCase = true)) return@runCatching
                    viewerStartup?.acceptRoom(data.optString("liveId"))
                    val count = data.optInt("viewerCount", 0).coerceAtLeast(0)
                    _viewerCount.value = count
                    _activeSession.update { current -> current?.copy(viewerCount = count) }
                    _audienceStats.update { it.withViewerCount(count) }
                }.onFailure { logMalformedSignal("viewer-count", it) }
            }

            listenOwned("live-guest-requests") { args ->
                if (socket !== createdSocket || role != LiveRole.HOST) return@listenOwned
                runCatching {
                    val array = args.firstOrNull() as? org.json.JSONArray ?: return@runCatching
                    _guestRequests.value = buildList {
                        for (index in 0 until array.length()) {
                            val item = array.optJSONObject(index) ?: continue
                            val socketId = item.optString("socketId").trim()
                            val guestUserId = item.optString("userId").trim()
                            if (socketId.isBlank() || guestUserId.isBlank()) continue
                            add(
                                LiveGuestRequest(
                                    socketId = socketId,
                                    userId = guestUserId,
                                    name = item.optString("name", "Usuario").ifBlank { "Usuario" },
                                    avatarUrl = item.optString("avatarUrl").takeIf { it.isNotBlank() },
                                    requestedAtMs = item.optLong("requestedAtMs", System.currentTimeMillis())
                                )
                            )
                        }
                    }
                }.onFailure { logMalformedSignal("live-guest-requests", it) }
            }

            listenOwned("live-guest-request") { args ->
                if (socket !== createdSocket || role != LiveRole.HOST) return@listenOwned
                runCatching {
                    val item = args.firstOrNull() as? org.json.JSONObject ?: return@runCatching
                    val socketId = item.optString("socketId").trim()
                    val guestUserId = item.optString("userId").trim()
                    if (socketId.isBlank() || guestUserId.isBlank()) return@runCatching
                    val request = LiveGuestRequest(
                        socketId = socketId,
                        userId = guestUserId,
                        name = item.optString("name", "Usuario").ifBlank { "Usuario" },
                        avatarUrl = item.optString("avatarUrl").takeIf { it.isNotBlank() },
                        requestedAtMs = item.optLong("requestedAtMs", System.currentTimeMillis())
                    )
                    _guestRequests.update { current ->
                        (current.filterNot { it.socketId == request.socketId } + request)
                            .sortedBy { it.requestedAtMs }
                    }
                }.onFailure { logMalformedSignal("live-guest-request", it) }
            }

            // A new local socket must recover its peers even if their IDs did not change.
            var previousGuestSnapshotLocalSocketId: String? = null
            listenOwned("live-guests") { args ->
                if (socket !== createdSocket) return@listenOwned
                runCatching {
                    val array = args.firstOrNull() as? org.json.JSONArray ?: return@runCatching
                    val previousSocketIds = _activeGuests.value.mapTo(mutableSetOf()) { it.socketId }
                    val localSocketId = createdSocket.id()
                    val localSocketChanged = previousGuestSnapshotLocalSocketId != localSocketId
                    previousGuestSnapshotLocalSocketId = localSocketId
                    val currentSocketIds = mutableSetOf<String>()
                    val guests = buildList {
                        for (index in 0 until array.length()) {
                            val item = array.optJSONObject(index) ?: continue
                            val guestSocketId = item.optString("socketId").trim()
                            val guestUserId = item.optString("userId").trim()
                            if (guestSocketId.isBlank() || guestUserId.isBlank()) continue
                            currentSocketIds += guestSocketId
                            add(
                                LiveGuestParticipant(
                                    socketId = guestSocketId,
                                    userId = guestUserId,
                                    name = item.optString("name", "Invitado").ifBlank { "Invitado" },
                                    avatarUrl = item.optString("avatarUrl").takeIf { it.isNotBlank() },
                                    videoEnabled = item.optBoolean("videoEnabled", true)
                                )
                            )
                            if (shouldConnectLiveGuestPeer(
                                    guestSocketId, localSocketId, previousSocketIds, localSocketChanged
                                )
                            ) {
                                webRTCManager?.onUserJoined(
                                    guestSocketId, guestUserId,
                                    // A seat promotion reuses the viewer's healthy media.
                                    // A replaced local socket still requests recovery.
                                    restartExistingPeer = localSocketChanged && previousSocketIds.isNotEmpty()
                                )
                            }
                        }
                    }
                    (previousSocketIds - currentSocketIds)
                        .filterNot { it == createdSocket.id() }
                        .forEach { webRTCManager?.onUserLeft(it) }
                    _activeGuests.value = guests
                    if (role == LiveRole.HOST) {
                        _guestRequests.update { requests ->
                            requests.filterNot { request -> currentSocketIds.contains(request.socketId) }
                        }
                    }
                }.onFailure { logMalformedSignal("live-guests", it) }
            }

            listenOwned("live-guest-status") { args ->
                if (socket !== createdSocket || role != LiveRole.VIEWER) return@listenOwned
                runCatching {
                    val data = args.firstOrNull() as? org.json.JSONObject ?: return@runCatching
                    val status = when (data.optString("status").trim().lowercase()) {
                        "pending" -> LiveGuestRequestStatus.PENDING
                        "accepted" -> LiveGuestRequestStatus.ACCEPTED
                        "rejected" -> LiveGuestRequestStatus.REJECTED
                        else -> LiveGuestRequestStatus.NONE
                    }
                    _guestAccessState.value = LiveGuestAccessState(
                        status = status,
                        message = data.optString("message").trim().takeIf { it.isNotBlank() }
                    )
                    if (status != LiveGuestRequestStatus.ACCEPTED) {
                        stopGuestMedia(emitLeave = false)
                    } else {
                        publishGuestVideoState(_isGuestBroadcasting.value && _isGuestVideoEnabled.value &&
                            webRTCManager?.hasLocalVideoTrack() == true)
                    }
                }.onFailure { logMalformedSignal("live-guest-status", it) }
            }

            listenOwned("live-battle-state") { args ->
                if (socket !== createdSocket) return@listenOwned
                runCatching {
                    val data = args.firstOrNull() as? org.json.JSONObject ?: return@runCatching
                    _battleState.value = data.toLiveBattleState()
                }.onFailure { logMalformedSignal("live-battle-state", it) }
            }

            listenOwned("live-battle-invitation") { args ->
                if (socket !== createdSocket || role != LiveRole.VIEWER) return@listenOwned
                runCatching {
                    val data = args.firstOrNull() as? org.json.JSONObject ?: return@runCatching
                    _battleState.value = data.toLiveBattleState().copy(status = LiveBattleStatus.INVITED)
                }.onFailure { logMalformedSignal("live-battle-invitation", it) }
            }

            listenOwned("live-state") { args ->
                if (socket !== createdSocket) return@listenOwned
                if (role != LiveRole.VIEWER) return@listenOwned
                runCatching {
                    val data = args.firstOrNull() as? org.json.JSONObject ?: return@runCatching
                    val source = data.optString("source", _currentSource.value.name.lowercase()).toLiveSource()
                    _currentSource.value = source
                    _isPaused.value = data.optBoolean("isPaused", false)
                    _isVideoEnabled.value = data.optBoolean("videoEnabled", true)
                    _isMicEnabled.value = data.optBoolean("micEnabled", _isMicEnabled.value)
                }.onFailure { logMalformedSignal("live-state", it) }
            }

            listenOwned("end-live-confirmed") { args ->
                if (socket !== createdSocket || role != LiveRole.HOST) return@listenOwned
                runCatching {
                    val data = args.firstOrNull() as? org.json.JSONObject ?: return@runCatching
                    completeLiveEndConfirmation(data.optString("liveId"), confirmed = true)
                }.onFailure { logMalformedSignal("end-live-confirmed", it) }
            }

            listenOwned("end-live-denied") { args ->
                if (socket !== createdSocket || role != LiveRole.HOST) return@listenOwned
                runCatching {
                    val data = args.firstOrNull() as? org.json.JSONObject ?: return@runCatching
                    completeLiveEndConfirmation(data.optString("liveId"), confirmed = false)
                }.onFailure { logMalformedSignal("end-live-denied", it) }
            }

            listenOwned("live-ended") {
                if (socket !== createdSocket) return@listenOwned
                viewerStartup?.reject(IllegalStateException("El directo ya finalizó o no está disponible."))
                scope.launch {
                    if (!closeMediaVisitFromSocket(owner)) return@launch
                }
            }

            listenOwned("live-session-replaced") { args ->
                if (socket !== createdSocket || role != LiveRole.HOST) return@listenOwned
                completeLiveEndConfirmation(liveId, confirmed = false)
                val message = runCatching {
                    val data = args.firstOrNull() as? org.json.JSONObject
                    data?.optString("message")?.trim().orEmpty()
                }.getOrDefault("").ifBlank {
                    "Este directo continúa desde otro dispositivo."
                }
                scope.launch {
                    if (!closeMediaVisitFromSocket(owner)) return@launch
                    _runtimeErrors.emit(message)
                }
            }

            // The signaling server rejected this host join before adding the
            // socket to the room because another process still owns the Redis
            // lease. Treat it exactly as a device replacement so the host UI
            // never remains stuck in a falsely active Live session.
            listenOwned("live-host-conflict") { args ->
                if (socket !== createdSocket || role != LiveRole.HOST) return@listenOwned
                completeLiveEndConfirmation(liveId, confirmed = false)
                val message = runCatching {
                    val data = args.firstOrNull() as? org.json.JSONObject
                    data?.optString("message")?.trim().orEmpty()
                }.getOrDefault("").ifBlank {
                    "Este directo ya tiene un anfitrión activo. Inténtalo de nuevo en unos segundos."
                }
                scope.launch {
                    if (!closeMediaVisitFromSocket(owner)) return@launch
                    _runtimeErrors.emit(message)
                }
            }

            listenOwned("reaction-count") { args ->
                if (socket !== createdSocket) return@listenOwned
                runCatching {
                    val data = args.firstOrNull() as? org.json.JSONObject ?: return@runCatching
                    val count = data.optLong("reactionCount", 0L).coerceAtLeast(0L)
                    // El agregado del directo es monótono. Si todavía hay taps
                    // optimistas en tránsito, no hacemos saltar el número atrás.
                    _reactionCount.update { local -> maxOf(local, count) }
                    sessionReactionCount = count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                }.onFailure { logMalformedSignal("reaction-count", it) }
            }

            listenOwned("reaction-batch-rejected") { args ->
                if (socket !== createdSocket) return@listenOwned
                runCatching {
                    val data = args.firstOrNull() as? org.json.JSONObject ?: return@runCatching
                    val batchId = data.optString("clientBatchId").trim()
                    if (batchId.isBlank()) return@runCatching
                    val rejectedCount = synchronized(reactionBatchLock) {
                        localReactionBatches.remove(batchId)
                    } ?: return@runCatching
                    val authoritativeCount = data.optLong("reactionCount", 0L).coerceAtLeast(0L)
                    _reactionCount.update { optimistic ->
                        maxOf(authoritativeCount, (optimistic - rejectedCount).coerceAtLeast(0L))
                    }
                    sessionReactionCount = authoritativeCount.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                }.onFailure { logMalformedSignal("reaction-batch-rejected", it) }
            }

            listenOwned("live-moderation-state") { args ->
                if (socket !== createdSocket) return@listenOwned
                runCatching {
                    val data = args.firstOrNull() as? org.json.JSONObject ?: return@runCatching
                    val moderatorIds = buildSet {
                        val moderators = data.optJSONArray("moderators")
                        if (moderators != null) {
                            for (index in 0 until moderators.length()) {
                                val entry = moderators.opt(index)
                                val userId = when (entry) {
                                    is org.json.JSONObject -> entry.optString("user_id")
                                    is String -> entry
                                    else -> ""
                                }.trim()
                                if (userId.isNotBlank()) add(userId)
                            }
                        } else {
                            addAll(_moderationState.value.moderatorUserIds)
                        }
                    }
                    _moderationState.value = LiveModerationState(
                        chatPaused = data.optBoolean("chatPaused", false),
                        blockedWords = buildList {
                            val words = data.optJSONArray("blockedWords")
                            if (words != null) {
                                for (index in 0 until words.length()) {
                                    words.optString(index).trim().takeIf { it.isNotBlank() }?.let(::add)
                                }
                            } else {
                                addAll(_moderationState.value.blockedWords)
                            }
                        },
                        canModerate = data.optBoolean("canModerate", false),
                        isModerator = data.optBoolean("isModerator", false),
                        isHost = data.optBoolean("isHost", role == LiveRole.HOST),
                        moderatorUserIds = moderatorIds
                    )
                    _liveViewers.update { viewers ->
                        viewers.map { viewer ->
                            viewer.copy(isModerator = moderatorIds.contains(viewer.userId))
                        }
                    }
                }.onFailure { logMalformedSignal("live-moderation-state", it) }
            }

            listenOwned("live-moderation-viewers") { args ->
                if (socket !== createdSocket) return@listenOwned
                runCatching {
                    val viewers = args.firstOrNull() as? org.json.JSONArray ?: return@runCatching
                    _liveViewers.value = buildList {
                        for (index in 0 until viewers.length()) {
                            val viewer = viewers.optJSONObject(index) ?: continue
                            val socketId = viewer.optString("socketId").trim()
                            val viewerUserId = viewer.optString("userId").trim()
                            if (socketId.isBlank() || viewerUserId.isBlank()) continue
                            add(
                                LiveViewerParticipant(
                                    socketId = socketId,
                                    userId = viewerUserId,
                                    name = viewer.optString("name", "Usuario").ifBlank { "Usuario" },
                                    avatarUrl = viewer.optString("avatarUrl").takeIf { it.isNotBlank() },
                                    isModerator = viewer.optBoolean("isModerator", false)
                                )
                            )
                        }
                    }
                }.onFailure { logMalformedSignal("live-moderation-viewers", it) }
            }

            listenOwned("live-moderated") { args ->
                if (socket !== createdSocket) return@listenOwned
                val message = runCatching {
                    val data = args.firstOrNull() as? org.json.JSONObject
                    data?.optString("message")?.trim().orEmpty()
                }.getOrDefault("").ifBlank {
                    "El equipo de moderación te retiró de este directo."
                }
                viewerStartup?.reject(IllegalStateException(message))
                scope.launch {
                    if (!closeMediaVisitFromSocket(owner)) return@launch
                    _runtimeErrors.emit(message)
                }
            }

            listenOwned("live-moderation-error") { args ->
                if (socket !== createdSocket) return@listenOwned
                val message = runCatching {
                    val data = args.firstOrNull() as? org.json.JSONObject
                    data?.optString("error")?.trim().orEmpty()
                }.getOrDefault("").ifBlank {
                    "No se pudo completar la acción de moderación."
                }
                viewerStartup?.reject(IllegalStateException(message))
                _runtimeErrors.tryEmit(message)
            }

            listenOwned("reaction") { args ->
                if (socket !== createdSocket) return@listenOwned
                runCatching {
                    val data = args.firstOrNull() as? org.json.JSONObject ?: return@runCatching
                    val fromUserId = data.optString("userId", "").trim()
                    val batchId = data.optString("clientBatchId", "").trim()
                    val isOwnOptimisticBatch = batchId.isNotBlank() && synchronized(reactionBatchLock) {
                        localReactionBatches.remove(batchId) != null
                    }
                    if (isOwnOptimisticBatch) return@runCatching
                    val count = data.optInt("count", 1).coerceIn(1, REACTION_BATCH_MAX)
                    val effect = data.optString("emoji").takeIf { it in setOf("👏", "🔥", "😮") } ?: "heart"
                    val incoming = List(count) { LiveReaction(kind = effect, userId = fromUserId) }
                    _reactions.update { (it + incoming).takeLast(MAX_ACTIVE_REACTION_PARTICLES) }
                    incoming.forEach(::scheduleReactionExpiry)
                }.onFailure { logMalformedSignal("reaction", it) }
            }

            listenOwned("gift") { args ->
                if (socket !== createdSocket) return@listenOwned
                runCatching {
                    val data = args.firstOrNull() as? org.json.JSONObject ?: return@runCatching
                    val giftData = data.optJSONObject("gift") ?: return@runCatching
                    val transactionId = data.optString("transactionId").trim()
                    val eventLiveId = data.optString("liveId").trim()
                    if (transactionId.isBlank() || eventLiveId != liveId) return@runCatching
                    val event = LiveGiftEvent(
                        transactionId = transactionId,
                        liveStreamId = eventLiveId,
                        senderId = data.optString("senderId").trim(),
                        senderName = data.optString("senderName", "Usuario").ifBlank { "Usuario" },
                        receiverId = data.optString("receiverId").trim(),
                        gift = VirtualGift(
                            id = giftData.optString("id").trim(),
                            name = giftData.optString("name", "Regalo Novvin").ifBlank { "Regalo Novvin" },
                            imageUrl = giftData.optString("imageUrl").takeIf { it.isNotBlank() },
                            animationUrl = giftData.optString("animationUrl").takeIf { it.isNotBlank() },
                            priceDiamonds = giftData.optInt("priceDiamonds", 0).coerceAtLeast(0)
                        )
                    )
                    giftEventStore.record(event, _activeSession.value?.stream?.id.orEmpty())
                }.onFailure { logMalformedSignal("gift", it) }
            }

            listenOwned("gift-error") { args ->
                if (socket !== createdSocket) return@listenOwned
                val message = runCatching {
                    (args.firstOrNull() as? org.json.JSONObject)?.optString("message")?.trim().orEmpty()
                }.getOrDefault("").ifBlank { "No se pudo mostrar el regalo en el directo." }
                _runtimeErrors.tryEmit(message)
            }

            // WebRTC signaling
            listenOwned("offer") { args ->
                if (role == LiveRole.VIEWER && socket === createdSocket) viewerStartupTrace.mark("offerReceived")
                if (socket !== createdSocket) return@listenOwned
                runCatching {
                    val data = args.firstOrNull() as? org.json.JSONObject ?: return@runCatching
                    val senderSocketId = data.optString("sender").trim()
                    val senderUserId = data.optString("userId").trim()
                    val offerSdp = data.optJSONObject("offer")?.optString("sdp").orEmpty()
                    if (senderSocketId.isNotBlank() && offerSdp.isNotBlank()) {
                        webRTCManager?.onOfferReceived(senderSocketId, senderUserId, offerSdp)
                    }
                }.onFailure { logMalformedSignal("offer", it) }
            }

            listenOwned("answer") { args ->
                if (socket !== createdSocket) return@listenOwned
                runCatching {
                    val data = args.firstOrNull() as? org.json.JSONObject ?: return@runCatching
                    val sender = data.optString("sender").trim()
                    val senderUserId = data.optString("userId").trim()
                    val answerSdp = data.optJSONObject("answer")?.optString("sdp").orEmpty()
                    if (sender.isNotBlank() && answerSdp.isNotBlank()) {
                        webRTCManager?.onAnswerReceived(sender, answerSdp, senderUserId)
                    }
                }.onFailure { logMalformedSignal("answer", it) }
            }

            listenOwned("ice-candidate") { args ->
                if (socket !== createdSocket) return@listenOwned
                runCatching {
                    val data = args.firstOrNull() as? org.json.JSONObject ?: return@runCatching
                    val sender = data.optString("sender").trim()
                    val senderUserId = data.optString("userId").trim()
                    val candidate = data.optJSONObject("candidate") ?: return@runCatching
                    if (sender.isNotBlank()) {
                        webRTCManager?.onIceCandidateReceived(sender, candidate, senderUserId)
                    }
                }.onFailure { logMalformedSignal("ice-candidate", it) }
            }

            socket?.connect()
        } catch (e: Exception) {
            android.util.Log.e("LiveRepository", "Failed to setup live socket", e)
            if (role == LiveRole.VIEWER && viewerStartup != null) {
                viewerStartup.reject(e)
                throw e
            }
        }
    }

    private fun recoverSocketAfterEndpointFailure(
        failedSocket: Socket,
        failedBaseUrl: String,
        failedSignalingEndpoint: String,
        liveId: String,
        role: LiveRole,
        userId: String,
        name: String,
        avatarUrl: String?,
        startupReady: CompletableDeferred<Unit>? = null,
        viewerStartup: LiveSocketStartup? = null,
        owner: LiveMediaVisit,
    ) {
        if (!isCurrentMediaVisit(owner)) return
        if (socketEndpointRecoveryJob?.isActive == true) return
        socketEndpointRecoveryJob = scope.launch {
            try {
                val refreshed = conectate.com.data.localfallback.RuntimeBackendEndpoint
                    .refreshAfterEndpointFailure(failedBaseUrl)
                val active = _activeSession.value
                if (
                    !refreshed || !isCurrentMediaVisit(owner) ||
                    socket !== failedSocket ||
                    (active == null && viewerStartup?.isPending != true) ||
                    !isCurrentMediaSignalingSession(liveId, active?.stream?.id ?: liveId, userId, authService.getCurrentUserId()) ||
                    (active != null && active.role != role)
                ) {
                    return@launch
                }
                val refreshedEndpoint = signalingUrl
                if (refreshedEndpoint == failedSignalingEndpoint) return@launch
                android.util.Log.w("LiveRepository", "Rebuilding live socket after backend endpoint changed.")
                try {
                    connectSocket(liveId, role, userId, name, avatarUrl,
                        startupReady = startupReady, viewerStartup = viewerStartup, owner = owner)
                } catch (error: Exception) {
                    viewerStartup?.reject(error)
                }
            } finally {
                socketEndpointRecoveryJob = null
            }
        }
    }

    private suspend fun initializeWebRTC(owner: LiveMediaVisit): Boolean {
        requireMediaVisit(owner)
        if (!interactiveMediaGate.canEnter(conectate.com.core.media.InteractiveMediaKind.LIVE)) {
            _runtimeErrors.tryEmit(interactiveMediaGate.conflictMessage())
            return false
        }
        val events = object : conectate.com.data.webrtc.SignalingEvents {
            private fun send(kind: String, key: String, target: String, payload: org.json.JSONObject) {
                commitMediaVisit(owner) {
                    owner.socket?.emit(kind, org.json.JSONObject().apply {
                        put("target", target); put(key, payload); put("userId", owner.userId)
                    })
                }
            }
            override fun onSendOffer(targetSocketId: String, offer: org.json.JSONObject) = send("offer", "offer", targetSocketId, offer)
            override fun onSendAnswer(targetSocketId: String, answer: org.json.JSONObject) = send("answer", "answer", targetSocketId, answer)
            override fun onSendIceCandidate(targetSocketId: String, candidate: org.json.JSONObject) = send("ice-candidate", "candidate", targetSocketId, candidate)
        }
        return try {
            val existing = owner.manager
            val created = existing ?: sessionPlatform.media(context, events, owner::accessToken) { metric, throwable ->
                appMetrics.recordFailure(metric, throwable.takeIf { metric == "webrtc_init" },
                    mapOf("errorType" to throwable::class.java.simpleName))
            }.also { owner.manager = it } // Register even if account cancellation arrived during native construction.
            requireMediaVisit(owner)
            if (existing != null) {
                val reusePreview = setupCameraPreviewActive && owner.previewSource == _currentSource.value && created.hasLocalVideoTrack()
                if (!reusePreview) created.hardResetAwait()
                requireMediaVisit(owner)
                created.setSignalingEvents(events)
            }
            if (!commitMediaVisit(owner) {
                webRTCManager = created
                created.setOutgoingAudioBufferCallback(liveMusicMixer.takeIf { it.hasPreparedMusic })
                created.setCurrentUser(owner.userId, "")
                created.setCameraFilterPerformanceListener { state -> commitMediaVisit(owner) { onCameraFilterPerformanceChanged(state) } }
                created.setCameraFilter(_cameraFilter.value)
                created.setCameraAdjustments(_cameraAdjustments.value)
                created.refreshManagedIceServers()
                _isMediaReady.value = true
                _eglBaseContext.value = created.getEglBaseContext()
            }) throw CancellationException("La cuenta cambió al crear el motor del LIVE.")
            if (existing == null) {
                owner.collectors += scope.launch {
                    created.remoteVideoTracks.collect { tracks -> commitMediaVisit(owner) {
                        if (tracks.isNotEmpty()) owner.rendererDetachRequired = true
                        if (tracks.isNotEmpty() && _activeSession.value?.role == LiveRole.VIEWER) viewerStartupTrace.mark("remoteVideoTrackAvailable")
                        _remoteVideoTracks.value = tracks
                    } }
                }
                owner.collectors += scope.launch {
                    created.localVideoTrack.collect { track -> commitMediaVisit(owner) {
                        if (track != null) owner.rendererDetachRequired = true
                        _localVideoTrack.value = track
                    } }
                }
                owner.collectors += scope.launch {
                    created.peerConnectionStates.collect { states -> commitMediaVisit(owner) {
                        if (_activeSession.value?.role == LiveRole.VIEWER && states.values.any {
                            it == org.webrtc.PeerConnection.IceConnectionState.CONNECTED || it == org.webrtc.PeerConnection.IceConnectionState.COMPLETED
                        }) viewerStartupTrace.mark("mediaTransportConnected")
                        updateLiveMediaConnectionState(states)
                    } }
                }
            }
            true
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) {
            android.util.Log.e("LiveRepository", "initializeWebRTC failed", error)
            commitMediaVisit(owner) {
                _isMediaReady.value = false; _eglBaseContext.value = null
                _localVideoTrack.value = null; _remoteVideoTracks.value = emptyMap()
            }
            false
        }
    }

    private fun applyHostOutgoingAudio(manager: WebRTCManager, micEnabled: Boolean) {
        liveMusicMixer.setMicrophoneEnabled(micEnabled)
        manager.setOutgoingAudioBufferCallback(
            liveMusicMixer.takeIf { it.hasPreparedMusic }
        )
        manager.setAudioEnabled(micEnabled || liveMusicMixer.isEnabled)
    }

    private fun onCameraFilterPerformanceChanged(state: LiveFilterPerformanceState) {
        _cameraFilterPerformance.value = if (
            screenCaptureActive || _currentSource.value == LiveSource.SCREEN
        ) {
            LiveFilterPerformanceState.NOT_APPLIED_TO_SCREEN
        } else {
            state
        }
    }

    private fun updateCameraFilterPerformanceForSource() {
        _cameraFilterPerformance.value = if (
            screenCaptureActive || _currentSource.value == LiveSource.SCREEN
        ) {
            LiveFilterPerformanceState.NOT_APPLIED_TO_SCREEN
        } else {
            if (_cameraFilter.value == LiveCameraFilter.NONE && !_cameraAdjustments.value.hasVisibleEffect) {
                LiveFilterPerformanceState.NATURAL
            } else {
                LiveFilterPerformanceState.FULL
            }
        }
    }

    private fun updateLiveMediaConnectionState(
        states: Map<String, org.webrtc.PeerConnection.IceConnectionState>
    ) {
        val connected = states.values.any { state ->
            state == org.webrtc.PeerConnection.IceConnectionState.CONNECTED ||
                state == org.webrtc.PeerConnection.IceConnectionState.COMPLETED
        }
        if (connected) {
            mediaConnectionTimeoutJob?.cancel()
            mediaConnectionTimeoutJob = null
        } else if (states.isNotEmpty()) {
            scheduleLiveMediaTimeout()
        }
    }

    private fun scheduleLiveMediaTimeout() {
        if (mediaConnectionTimeoutJob?.isActive == true) return
        mediaConnectionTimeoutJob = scope.launch {
            try {
                // When this server advertises the SFU, regular LIVE media uses
                // LiveKit. The legacy peer connection can remain disconnected
                // even while the real stream is playing, so it must not report
                // a false failure or trigger ICE recovery in that case.
                if (_activeSession.value?.role == LiveRole.VIEWER &&
                    _collaborationCapabilities.value.sfuAvailable
                ) return@launch
                delay(25_000L)
                if (_activeSession.value?.role == LiveRole.VIEWER &&
                    _collaborationCapabilities.value.sfuAvailable
                ) return@launch
                val manager = webRTCManager ?: return@launch
                val states = manager.peerConnectionStates.value
                val connected = states.values.any { state ->
                    state == org.webrtc.PeerConnection.IceConnectionState.CONNECTED ||
                        state == org.webrtc.PeerConnection.IceConnectionState.COMPLETED
                }
                if (!connected && _activeSession.value != null) {
                    // Updating the TURN list alone does not make an existing
                    // PeerConnection gather new relay candidates. Perform a
                    // real ICE restart while preserving camera/audio tracks.
                    manager.recoverAfterNetworkChange(reason = "live-media-timeout")
                    delay(15_000L)
                    if (_activeSession.value?.role == LiveRole.VIEWER &&
                        _collaborationCapabilities.value.sfuAvailable
                    ) return@launch
                    val recovered = manager.peerConnectionStates.value.values.any { state ->
                        state == org.webrtc.PeerConnection.IceConnectionState.CONNECTED ||
                            state == org.webrtc.PeerConnection.IceConnectionState.COMPLETED
                    }
                    if (!recovered && _activeSession.value != null) {
                        _runtimeErrors.tryEmit(
                            "El directo sigue activo, pero todavía no se completó la conexión de audio y video. " +
                                "Vuelve a conectar para intentarlo de nuevo."
                        )
                    }
                }
            } finally {
                mediaConnectionTimeoutJob = null
            }
        }
    }

    private fun resolveLiveStartupError(error: Throwable, fallback: String): String {
        val message = error.message?.trim().orEmpty()
        var lowered = message.lowercase()
        return when {
            lowered.contains("camera") || lowered.contains("capture") -> {
                "No se pudo iniciar la cámara del live. Revisa permisos y vuelve a intentar."
            }
            lowered.contains("egl") || lowered.contains("opengl") || lowered.contains("webrtc") -> {
                "No se pudo preparar el motor de video del live en este dispositivo."
            }
            lowered.contains("foreground") || lowered.contains("service") -> {
                "No se pudo arrancar el servicio del live."
            }
            lowered.contains("projection") || lowered.contains("screen") -> {
                "No se pudo iniciar la compartición de pantalla."
            }
            message.isNotBlank() -> message
            else -> fallback
        }
    }

    private suspend fun subscribeToComments(liveId: String, visit: LiveMediaVisit) {
        requireMediaVisit(visit)
        commentsJob?.cancelAndJoin()
        commentsJob = null
        requireMediaVisit(visit)

        try {
            commentsChannel?.unsubscribe()
        } catch (_: Exception) { }
        commentsChannel = null
        requireMediaVisit(visit)
        _comments.value = emptyList()
        pendingLiveCommentIds.clear(); removedLiveCommentIds.clear()

        if (usesUbuntuPersistence()) {
            val channel = "live-comments:$liveId"
            commentsJob = scope.launch {
                val refresh = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
                val notifications = launch {
                    ubuntuRealtimeClient.eventsOnSubscription {
                        val token = visit.accessToken().orEmpty()
                        if (token.isNotBlank() && isCurrentMediaVisit(visit)) {
                            commitMediaVisit(visit) {
                                ubuntuRealtimeClient.updateAccessToken(token)
                                ubuntuRealtimeClient.subscribe(channel)
                            }
                        }
                    }.collect { event ->
                        if (event.channel != channel || !isCurrentMediaVisit(visit) || _activeSession.value?.stream?.id != liveId) return@collect
                        when (event.event) {
                            "subscription_ready" -> refresh.trySend(Unit)
                            "live_comment_created" -> {
                                val comment = event.payload["comment"]?.let { runCatching {
                                    supabaseConfig.json.decodeFromJsonElement<LiveComment>(it)
                                }.getOrNull() }
                                if (comment == null) { refresh.trySend(Unit); return@collect }
                                if (comment.liveId != liveId || comment.id in removedLiveCommentIds) return@collect
                                commitMediaVisit(visit) {
                                    liveCommentRevision.incrementAndGet()
                                    _comments.update { current -> (current.filterNot { it.id == comment.id } + comment).takeLast(200) }
                                }
                            }
                            "live_comment_deleted" -> {
                                val id = event.payload["commentId"]?.jsonPrimitive?.contentOrNull ?: return@collect
                                commitMediaVisit(visit) {
                                    removedLiveCommentIds.add(id); liveCommentRevision.incrementAndGet()
                                    _comments.update { current -> current.filterNot { it.id == id } }
                                }
                            }
                        }
                    }
                }
                try {
                    while (currentCoroutineContext().isActive && _activeSession.value?.stream?.id == liveId && isCurrentMediaVisit(visit)) {
                        val token = visit.accessToken().orEmpty()
                        val revision = liveCommentRevision.get()
                        if (token.isNotBlank()) localFallbackApiClient.loadLiveComments(token, liveId, limit = 200)
                            .onSuccess { history ->
                                commitMediaVisit(visit) {
                                    _comments.update { current ->
                                        val retained = if (revision == liveCommentRevision.get()) current.filter { it.id in pendingLiveCommentIds } else current
                                        (history + retained).filterNot { it.id in removedLiveCommentIds }.distinctBy { it.id }.sortedBy { it.createdAt.orEmpty() }.takeLast(200)
                                    }
                                }
                            }
                        withTimeoutOrNull(8_000L) { refresh.receive() }
                    }
                } finally {
                    notifications.cancel()
                    refresh.close()
                    if (_activeSession.value?.stream?.id != liveId) ubuntuRealtimeClient.unsubscribe(channel)
                }
            }
            return
        }

        // Initial fetch
        runCatching {
            val history = supabaseConfig.client.postgrest["live_comments"].select {
                filter { eq("live_id", liveId) }
                order("created_at", io.github.jan.supabase.postgrest.query.Order.DESCENDING)
                limit(80)
            }.decodeList<LiveComment>()
            val ordered = history.reversed()
            commitMediaVisit(visit) { _comments.value = ordered }
        }

        var channel = supabaseConfig.client.channel("live_comments_$liveId")
        commentsChannel = channel

        commentsJob = scope.launch {
            try {
                val flow = channel.postgresChangeFlow<PostgresAction>(schema = "public") {
                    this.table = "live_comments"
                    this.filter = "live_id=eq.$liveId"
                }
                supabaseConfig.subscribeRealtimeChannel(
                    channel = channel,
                    reason = "live-comments-$liveId"
                )

                flow.collect { change ->
                    if (!isCurrentMediaVisit(visit)) return@collect
                    when (change) {
                        is PostgresAction.Insert -> {
                            runCatching {
                                val comment = change.decodeRecord<LiveComment>()
                                commitMediaVisit(visit) {
                                    _comments.update { (it + listOf(comment)).takeLast(200) }
                                    sessionCommentCount += 1
                                }
                            }
                        }
                        is PostgresAction.Delete -> {
                            var id = change.oldRecord["id"]?.jsonPrimitive?.contentOrNull
                            if (!id.isNullOrBlank()) {
                                commitMediaVisit(visit) { _comments.update { list -> list.filterNot { it.id == id } } }
                            }
                        }
                        else -> {}
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("LiveRepository", "Live comments subscription failed", e)
            }
        }
    }

    private suspend fun disconnectAndClear(owner: LiveMediaVisit?) = withContext(NonCancellable) {
        if (owner == null || mediaVisit !== owner) return@withContext
        val departingSessionId = owner.id
        val hadRenderedVideo = owner.rendererDetachRequired ||
            _localVideoTrack.value != null || _remoteVideoTracks.value.isNotEmpty()
        synchronized(mediaVisitStateLock) {
            owner.closing = true
            _activeSession.value = null
            _eglBaseContext.value = null
            _localVideoTrack.value = null
            _remoteVideoTracks.value = emptyMap()
        }
        _comments.value = emptyList(); _reactions.value = emptyList(); giftEventStore.clear()
        _liveViewers.value = emptyList(); _guestInvitations.value = emptyList(); eligibleGuestInvitationIds.value = emptySet()
        _guestRequests.value = emptyList(); _activeGuests.value = emptyList(); _activeBattle.value = null
        _battleCandidates.value = emptyList(); _liveSupporters.value = emptyList()
        val departingManager = owner.manager
        if (webRTCManager === departingManager) webRTCManager = null
        owner.collectors.toList().forEach { it.cancelAndJoin() }
        owner.collectors.clear()
        setupCameraPreviewActive = false
        owner.previewSource = null
        synchronized(setupProjectionIntentLock) { pendingSetupProjectionIntent = null; pendingSetupProjectionOwner = null }
        liveMusicMixer.clear()
        _liveMusic.value = LiveMusicPlaybackState()
        pendingViewerSocketStartup?.cancel()
        pendingViewerSocketStartup = null
        guestMediaStartCoordinator.withLock { guestMediaStartCoordinator.invalidate() }
        collaborationConnectionGate.invalidate()
        val departedCollaboration = confirmedCollaboration
        confirmedCollaboration = null
        followHostCollaborationControls = false
        synchronized(liveEndConfirmationLock) {
            pendingLiveEndConfirmation?.second?.complete(false)
            pendingLiveEndConfirmation = null
        }
        _activeSession.value = null
        _eglBaseContext.value = null
        _localVideoTrack.value = null
        _remoteVideoTracks.value = emptyMap()

        stopService(departingSessionId)
        socketEndpointRecoveryJob?.cancel()
        socketEndpointRecoveryJob = null
        mediaConnectionTimeoutJob?.cancel()
        mediaConnectionTimeoutJob = null
        knownViewerSocketIds.clear()
        val socketToClose = owner.socket
        owner.socket = null
        if (socket === socketToClose) socket = null
        try {
            socketToClose?.off()
            socketToClose?.disconnect()
        } catch (_: Exception) { }

        val closingJob = currentCoroutineContext()[Job]
        val adaptiveJob = adaptiveQualityJob
        adaptiveQualityJob = null
        adaptiveJob
            ?.takeIf { producerJob -> producerJob !== closingJob }
            ?.cancelAndJoin()
        projectionState.reset()
        val projectionJob = synchronized(projectionStopJobLock) {
            projectionStopJob.also {
                projectionStopJob = null
                projectionStopToken = null
            }
        }
        projectionJob
            ?.takeIf { stopJob -> stopJob !== closingJob }
            ?.cancelAndJoin()
        mediaTransitionJob
            ?.takeIf { transitionJob -> transitionJob !== closingJob }
            ?.cancelAndJoin()
        mediaTransitionJob = null
        _isMediaTransitioning.value = false
        mediaTransitionGate.finish()

        commentsJob?.cancelAndJoin()
        commentsJob = null
        lastAdaptiveQualityChangeAtMs = 0L
        reactionExpiryJobs.values.toList().forEach { it.cancel() }
        reactionExpiryJobs.clear()
        reactionBatchJob?.cancel()
        reactionBatchJob = null
        synchronized(reactionBatchLock) {
            pendingReactionCount = 0
            pendingReactionLiveId = ""
            pendingReactionUserId = ""
            localReactionBatches.clear()
        }

        val channelToClose = commentsChannel
        commentsChannel = null
        if (channelToClose != null) {
            scope.launch {
                try {
                    channelToClose.unsubscribe()
                } catch (_: Exception) { }
            }
        }

        // Give Compose one frame to detach SurfaceViewRenderer sinks before the
        // single WebRTC executor disposes their native tracks.
        if (hadRenderedVideo) delay(96L)
        if (departingManager != null) {
            val released = owner.nativeRelease ?: CompletableDeferred<Unit>().also { completion ->
                owner.nativeRelease = completion
                try { departingManager.destroy { completion.complete(Unit); Unit } }
                catch (error: Exception) { completion.completeExceptionally(error) }
            }
            val confirmed = withTimeoutOrNull(10_000L) { released.await(); true } == true
            check(confirmed) { "El motor del LIVE no confirmó su liberación; no se abrirá otro motor." }
            owner.manager = null
        }
        collaborationConnectionGate.serialized {
            if (confirmedCollaboration == null) {
                runCatching { liveKitRoomBridge.disconnectAwait() }
                    .onFailure { error ->
                        android.util.Log.w("LiveRepository", "Unable to close collaboration audio cleanly", error)
                    }
            }
            clearDepartedCollaboration(departedCollaboration)
        }

        _comments.value = emptyList()
        _reactions.value = emptyList()
        _reactionCount.value = 0L
        giftEventStore.clear()
        _viewerCount.value = 0
        _liveViewers.value = emptyList()
        _guestRequests.value = emptyList()
        _activeGuests.value = emptyList()
        _guestAccessState.value = LiveGuestAccessState()
        _isGuestBroadcasting.value = false
        _isGuestMicEnabled.value = true
        _isGuestVideoEnabled.value = true
        _battleState.value = LiveBattleState()
        _guestInvitations.value = emptyList()
        eligibleGuestInvitationIds.value = emptySet()
        _activeBattle.value = null
        _battleCandidates.value = emptyList()
        _collaborationCapabilities.value = LiveCollaborationCapabilities()
        _moderationState.value = LiveModerationState()
        _isMicEnabled.value = true
        _isMediaReady.value = false
        _isPaused.value = false
        _isVideoEnabled.value = true
        _currentSource.value = LiveSource.CAMERA
        screenCaptureActive = false
        updateCameraFilterPerformanceForSource()
        hostSessionStartedElapsedMs = 0L
        interactiveMediaGate.release(conectate.com.core.media.InteractiveMediaKind.LIVE)
        synchronized(mediaVisitStateLock) { if (mediaVisit === owner) mediaVisit = null }
    }

    private fun scheduleReactionExpiry(reaction: LiveReaction) {
        var id = reaction.id.trim()
        if (id.isBlank()) return
        if (reactionExpiryJobs.containsKey(id)) return

        // Short TTL to keep the overlay lightweight
        val ttlMs = 2_800L
        reactionExpiryJobs[id] = scope.launch {
            delay(ttlMs)
            _reactions.update { it.filterNot { r -> r.id == id } }
            reactionExpiryJobs.remove(id)?.cancel()
        }
    }

    private fun startAdaptiveQualityMonitor() {
        adaptiveQualityJob?.cancel()
        lastAdaptiveQualityChangeAtMs = 0L
        adaptiveQualityJob = scope.launch {
            applyAdaptiveQuality(force = true)
            while (_activeSession.value?.role == LiveRole.HOST) {
                delay(15_000L)
                applyAdaptiveQuality(force = false)
            }
        }
    }

    private fun stopAdaptiveQualityMonitor() {
        adaptiveQualityJob?.cancel()
        adaptiveQualityJob = null
        lastAdaptiveQualityChangeAtMs = 0L
    }

    private fun applyAdaptiveQuality(force: Boolean) {
        var session = _activeSession.value ?: return
        if (session.role != LiveRole.HOST || _isPaused.value || !_isVideoEnabled.value) return

        if (_currentSource.value == LiveSource.SCREEN) {
            // Screen capture tokens from MediaProjection are single-use for virtual display creation.
            // Rebuilding the capturer here would try to reuse a consumed token and break screen share.
            return
        }

        var recommended = getAdaptiveQualityRecommendation() ?: return
        val current = _quality.value
        if (recommended == current) return

        val now = System.currentTimeMillis()
        val minIntervalMs = if (recommended.width < current.width) 15_000L else 45_000L
        if (!force && now - lastAdaptiveQualityChangeAtMs < minIntervalMs) return

        _quality.value = recommended
        lastAdaptiveQualityChangeAtMs = now
        android.util.Log.i(
            "LiveRepository",
            "Adaptive live quality changed to ${recommended.label} for live ${session.stream.id}"
        )

        startCamera()
    }

    private fun getAdaptiveQualityRecommendation(): LiveQuality? {
        val activeNetwork = connectivityManager.activeNetwork ?: return null
        val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork) ?: return null
        if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return null

        // Android's link bandwidth describes the phone-to-router link, not the
        // Internet uplink. A P2P live encodes/uploads once for each viewer, so
        // promoting a 720p broadcast to 1080p merely because Wi-Fi reports a
        // high link rate causes stalls and hot devices. Keep a stable 720p for
        // small rooms and step down as the outgoing peer count grows.
        val viewers = _viewerCount.value.coerceAtLeast(0)
        val linkUpstreamKbps = capabilities.linkUpstreamBandwidthKbps
        return if (viewers >= 3 || (viewers > 0 && linkUpstreamKbps in 1 until 2_500)) {
            LiveQuality.P480
        } else {
            LiveQuality.P720
        }
    }

    private fun startService(
        stream: LiveStream,
        role: LiveRole,
        videoEnabledOverride: Boolean? = null,
        additionalSourceOverride: LiveSource? = null
    ) {
        if (role != LiveRole.HOST) return
        val liveId = normalizeLiveSessionId(stream.id) ?: return
        val owner = _activeSession.value?.takeIf { it.role == role && it.stream.id.equals(liveId, ignoreCase = true) } ?: return
        val type = computeForegroundType(
            role = role,
            source = stream.source,
            videoEnabledOverride = videoEnabledOverride,
            additionalSource = additionalSourceOverride?.name?.lowercase()
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && type == 0) {
            stopService()
            return
        }

        try {
            val intent = Intent(context, LiveForegroundService::class.java).apply {
                action = LiveForegroundService.ACTION_START
                putExtra(LiveForegroundService.EXTRA_LIVE_ID, liveId)
                putExtra(LiveForegroundService.EXTRA_LIVE_TITLE, stream.title.ifBlank { stream.hostName.ifBlank { "Live" } })
                putExtra(LiveForegroundService.EXTRA_LIVE_ROLE, role.name.lowercase())
                putExtra(LiveForegroundService.EXTRA_SESSION_ID, owner.sessionId)
                putExtra(LiveForegroundService.EXTRA_TYPE, type)
            }
            ContextCompat.startForegroundService(context, intent)
        } catch (e: Exception) {
            android.util.Log.e("LiveRepository", "Failed to start LiveForegroundService", e)
            _runtimeErrors.tryEmit("No se pudo mantener el live activo en segundo plano.")
        }
    }

    private fun refreshForegroundServiceType(
        sourceOverride: LiveSource? = null,
        updateSession: Boolean = true,
        videoEnabledOverride: Boolean? = null,
        additionalSourceOverride: LiveSource? = null
    ) {
        var session = _activeSession.value ?: return
        if (session.role != LiveRole.HOST) return

        val serviceSource = sourceOverride ?: _currentSource.value
        val updatedStream = session.stream.copy(source = serviceSource.name.lowercase())
        if (updateSession) {
            _activeSession.value = session.copy(stream = updatedStream)
        }
        startService(
            stream = updatedStream,
            role = session.role,
            videoEnabledOverride = videoEnabledOverride,
            additionalSourceOverride = additionalSourceOverride
        )
    }

    private fun stopService(expectedSessionId: String? = _activeSession.value?.sessionId) {
        val sessionId = expectedSessionId?.takeIf(String::isNotBlank) ?: return
        if (LiveForegroundService.foregroundState.value.sessionId != sessionId) return
        try {
            context.startService(Intent(context, LiveForegroundService::class.java).apply {
                action = LiveForegroundService.ACTION_STOP
                putExtra(LiveForegroundService.EXTRA_SESSION_ID, sessionId)
            })
        } catch (_: Exception) { }
    }

    private fun computeForegroundType(
        role: LiveRole,
        source: String,
        videoEnabledOverride: Boolean? = null,
        additionalSource: String? = null
    ): Int {
        if (role != LiveRole.HOST) return 0

        var type = 0
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            (_isMicEnabled.value || liveMusicMixer.isEnabled) &&
            hasPermission(android.Manifest.permission.RECORD_AUDIO)
        ) {
            type = type or android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        if (videoEnabledOverride ?: _isVideoEnabled.value) {
            val activeSources = setOfNotNull(
                source.trim().lowercase().takeIf { it == "camera" || it == "screen" },
                additionalSource?.trim()?.lowercase()?.takeIf { it == "camera" || it == "screen" }
            )
            if ("screen" in activeSources) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && screenCaptureActive) {
                    type = type or android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                }
            }
            if (
                "camera" in activeSources &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                hasPermission(android.Manifest.permission.CAMERA)
            ) {
                type = type or android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            }
        }
        return type
    }

    private fun startConfiguredVideo(projectionIntent: Intent? = null): Boolean {
        return when (_currentSource.value) {
            LiveSource.CAMERA -> startCamera()
            LiveSource.SCREEN -> {
                when {
                    canReuseScreenShareIntent() -> true
                    projectionIntent != null -> startScreenShare(projectionIntent)
                    else -> false
                }
            }
            LiveSource.AUDIO -> true
        }
    }

    private suspend fun startScreenCaptureWhenForegroundReady(
        sessionId: String,
        mediaSessionId: String,
        manager: WebRTCManager,
        projectionIntent: Intent,
        width: Int,
        height: Int,
        projectionToken: String
    ): Boolean {
        val foregroundReady = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            true
        } else {
            withTimeoutOrNull(5_000L) {
                LiveForegroundService.foregroundState.first { state ->
                    state.liveId.equals(sessionId, ignoreCase = true) &&
                        state.sessionId == mediaSessionId &&
                        state.types and android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION != 0
                }
            } != null
        }

        val currentSession = _activeSession.value
        val requestStillCurrent =
            currentSession?.role == LiveRole.HOST &&
                currentSession.sessionId == mediaSessionId &&
                currentSession.stream.id.equals(sessionId, ignoreCase = true) &&
                screenCaptureActive &&
                mediaTransitionGate.isTransitioning()
        if (!requestStillCurrent || !foregroundReady) return false

        manager.ensureLocalTracks()
        manager.setVideoSendEnabled(!_isPaused.value, renegotiate = false)
        return manager.startVideoAwait(
            isScreen = true,
            intent = projectionIntent,
            isFront = true,
            targetWidth = width,
            targetHeight = height,
            targetFps = 15,
            onProjectionStopped = { onScreenProjectionStopped(sessionId, projectionToken) }
        )
    }

    private fun onScreenProjectionStopped(sessionId: String, projectionToken: String) {
        when (projectionState.markStopped(projectionToken)) {
            ProjectionStopDisposition.PENDING,
            ProjectionStopDisposition.IGNORED -> return
            ProjectionStopDisposition.ACTIVE -> Unit
        }

        val newStopJob = scope.launch(start = CoroutineStart.LAZY) {
            try {
                var ownsTransition = false
                while (projectionState.isActive(projectionToken)) {
                    if (
                        !projectionState.isSuppressed(projectionToken) &&
                        mediaTransitionGate.tryStart()
                    ) {
                        ownsTransition = true
                        break
                    }
                    delay(16L)
                }
                if (!ownsTransition) return@launch

                _isMediaTransitioning.value = true
                try {
                    val session = _activeSession.value
                    if (
                        session?.role != LiveRole.HOST ||
                        !session.stream.id.equals(sessionId, ignoreCase = true) ||
                        _currentSource.value != LiveSource.SCREEN ||
                        !projectionState.isActive(projectionToken) ||
                        projectionState.isSuppressed(projectionToken)
                    ) {
                        return@launch
                    }

                    projectionState.clearActive(projectionToken)
                    screenCaptureActive = false
                    _currentSource.value = LiveSource.SCREEN
                    _isVideoEnabled.value = false
                    updateSessionSource(LiveSource.SCREEN)
                    webRTCManager?.setVideoSendEnabled(false, renegotiate = false)
                    webRTCManager?.stopVideoAwait()
                    refreshForegroundServiceType()
                    emitLiveState()
                    persistLiveSourceAsync(sessionId, LiveSource.SCREEN)
                    _runtimeErrors.emit("La compartición de pantalla fue detenida.")
                } finally {
                    _isMediaTransitioning.value = false
                    mediaTransitionGate.finish()
                }
            } finally {
                val completedJob = currentCoroutineContext()[Job]
                synchronized(projectionStopJobLock) {
                    if (projectionStopJob === completedJob) {
                        projectionStopJob = null
                        projectionStopToken = null
                    }
                }
            }
        }
        var installJob = false
        var previousJob: Job? = null
        synchronized(projectionStopJobLock) {
            val runningJob = projectionStopJob
            if (
                runningJob == null ||
                runningJob.isCompleted ||
                projectionStopToken != projectionToken
            ) {
                previousJob = runningJob?.takeIf { !it.isCompleted }
                projectionStopToken = projectionToken
                projectionStopJob = newStopJob
                installJob = true
            }
        }
        if (!installJob) {
            newStopJob.cancel()
            return
        }
        previousJob?.cancel()
        newStopJob.start()
    }

    private fun updateSessionSource(source: LiveSource) {
        _activeSession.update { session ->
            session?.copy(stream = session.stream.copy(source = source.name.lowercase()))
        }
    }

    private fun persistLiveSourceAsync(liveId: String, source: LiveSource) {
        scope.launch {
            sourcePersistenceMutex.withLock {
                val currentSession = _activeSession.value
                if (
                    currentSession?.role != LiveRole.HOST ||
                    !currentSession.stream.id.equals(liveId, ignoreCase = true) ||
                    _currentSource.value != source
                ) {
                    return@withLock
                }

                val completed = withTimeoutOrNull(SOURCE_PERSIST_TIMEOUT_MS) {
                    persistLiveSource(liveId, source)
                    true
                } ?: false
                if (!completed) {
                    android.util.Log.w(
                        "LiveRepository",
                        "Timed out persisting source ${source.name.lowercase()} for live $liveId"
                    )
                }
            }
        }
    }

    private suspend fun persistLiveSource(liveId: String, source: LiveSource) {
        try {
            val currentUserId = authService.getCurrentUserId()?.trim().orEmpty()
            if (currentUserId.isBlank()) return
            val wireSource = source.name.lowercase()

            if (usesUbuntuPersistence()) {
                val token = localAccessToken()
                if (token.isBlank()) return
                localFallbackApiClient.updateLiveState(
                    accessToken = token,
                    liveId = liveId,
                    source = wireSource
                ).onFailure { error ->
                    android.util.Log.w("LiveRepository", "Unable to persist live source", error)
                }
            } else {
                runCatching {
                    supabaseConfig.client.postgrest["live_streams"].update({
                        set("source", wireSource)
                    }) {
                        filter { eq("id", liveId) }
                        filter { eq("host_user_id", currentUserId) }
                    }
                }.onFailure { error ->
                    android.util.Log.w("LiveRepository", "Unable to persist live source", error)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.w("LiveRepository", "Unable to persist live source", error)
        }
    }

    private fun validateHostCapturePermissions(): String? {
        if ((_isMicEnabled.value || liveMusicMixer.isEnabled) &&
            !hasPermission(android.Manifest.permission.RECORD_AUDIO)
        ) {
            return "Falta el permiso del micrófono para iniciar el live."
        }
        if (
            _isVideoEnabled.value &&
            _currentSource.value == LiveSource.CAMERA &&
            !hasPermission(android.Manifest.permission.CAMERA)
        ) {
            return "Falta el permiso de la cámara para iniciar el live."
        }
        return null
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun logMalformedSignal(event: String, error: Throwable) {
        android.util.Log.w("LiveRepository", "Ignoring malformed live signal: $event", error)
    }

    private fun emitLiveState() {
        var session = _activeSession.value ?: return
        if (session.role != LiveRole.HOST) return

        if (followHostCollaborationControls && connectedLiveKitLiveId == session.stream.id) {
            liveKitRoomBridge.updateMediaEnabled(
                audio = _isMicEnabled.value,
                video = _isVideoEnabled.value && !_isPaused.value
            )
        }

        var payload = org.json.JSONObject().apply {
            put("liveId", session.stream.id)
            put("source", _currentSource.value.name.lowercase())
            put("isPaused", _isPaused.value)
            put("videoEnabled", _isVideoEnabled.value)
            put("micEnabled", _isMicEnabled.value)
        }
        runCatching { socket?.emit("update-live-state", payload) }
    }

    private fun String.toLiveSource(): LiveSource {
        return when {
            trim().equals("screen", ignoreCase = true) -> LiveSource.SCREEN
            trim().equals("audio", ignoreCase = true) -> LiveSource.AUDIO
            else -> LiveSource.CAMERA
        }
    }

    private fun org.json.JSONObject.toLiveBattleState(): LiveBattleState {
        val status = when (optString("status").trim().lowercase()) {
            "invited" -> LiveBattleStatus.INVITED
            "active" -> LiveBattleStatus.ACTIVE
            "finished" -> LiveBattleStatus.FINISHED
            "rejected" -> LiveBattleStatus.REJECTED
            else -> LiveBattleStatus.NONE
        }
        return LiveBattleState(
            status = status,
            opponentSocketId = optString("opponentSocketId").trim(),
            opponentUserId = optString("opponentUserId").trim(),
            opponentName = optString("opponentName").trim(),
            opponentAvatarUrl = optString("opponentAvatarUrl").trim().takeIf { it.isNotBlank() },
            hostScore = optInt("hostScore", 0).coerceAtLeast(0),
            opponentScore = optInt("opponentScore", 0).coerceAtLeast(0),
            durationSeconds = optInt("durationSeconds", 180).coerceIn(30, 600),
            startedAtMs = optLong("startedAtMs", 0L).coerceAtLeast(0L),
            message = optString("message").trim().takeIf { it.isNotBlank() }
        )
    }
}

private fun LiveCameraFilter.toDefaultPerformanceState(): LiveFilterPerformanceState =
    if (this == LiveCameraFilter.NONE) {
        LiveFilterPerformanceState.NATURAL
    } else {
        LiveFilterPerformanceState.FULL
    }

internal fun normalizeLiveSessionId(rawValue: String?): String? {
    val value = rawValue?.trim().orEmpty()
    if (value.isBlank() || value.length > 128) return null
    val isSafe = value.all { character ->
        character in 'a'..'z' ||
            character in 'A'..'Z' ||
            character in '0'..'9' ||
            character == '-' ||
            character == '_' ||
            character == '.'
    }
    return value.takeIf { isSafe }
}
