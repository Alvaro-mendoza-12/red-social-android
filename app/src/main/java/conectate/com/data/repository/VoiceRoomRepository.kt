package conectate.com.data.repository

import conectate.com.data.model.VoiceParticipant
import conectate.com.data.model.VoiceRoom
import conectate.com.data.model.VoiceRoomModes
import conectate.com.data.model.VoiceStageRoles
import conectate.com.data.model.isStageMode
import conectate.com.core.concurrency.nextRetryDelayMs
import conectate.com.core.concurrency.newSafeScope
import conectate.com.core.crash.CrashReporter
import conectate.com.core.observability.AppMetrics
import conectate.com.data.localfallback.LocalFallbackApiClient
import conectate.com.data.localfallback.UbuntuRealtimeClient
import conectate.com.data.supabase.AuthService
import conectate.com.data.supabase.SupabaseConfig
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.realtime.*
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import conectate.com.data.webrtc.WebRTCManager
import conectate.com.data.voice.VoiceCaptionRecognizer
import conectate.com.services.VoiceForegroundService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import io.github.jan.supabase.postgrest.rpc
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDateTime
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import io.socket.client.IO
import io.socket.client.Manager
import io.socket.client.Socket
import io.socket.client.Ack
import kotlin.coroutines.resume
import org.json.JSONObject
import org.json.JSONArray
import org.webrtc.VideoTrack
import conectate.com.data.signaling.SignalingConfig
import conectate.com.data.signaling.MediaSignalingTransportPlan
import conectate.com.data.signaling.MediaSignalingFallback
import conectate.com.data.signaling.isCurrentMediaSignalingSession
import conectate.com.data.signaling.attachBearerToken
import conectate.com.data.signaling.attachSignalingAffinity
import conectate.com.util.AppPerformanceProfiles
import conectate.com.presentation.voicerooms.CinemaSourcePolicy

enum class VoiceConnectionState(val label: String) {
    IDLE("Sin sala"),
    CONNECTING("Conectando"),
    CONNECTED("Conectado"),
    RECOVERING_AUDIO("Recuperando audio"),
    RECONNECTING("Reconectando"),
    ERROR("Error")
}

@Singleton
class VoiceRoomRepository @Inject constructor(
    @param:ApplicationContext val context: Context,
    private val supabaseConfig: SupabaseConfig,
    private val authService: AuthService,
    private val localFallbackApiClient: LocalFallbackApiClient,
    private val ubuntuRealtimeClient: UbuntuRealtimeClient,
    private val appMetrics: AppMetrics,
    private val crashReporter: CrashReporter,
    private val interactiveMediaGate: conectate.com.core.media.InteractiveMediaGate
) {
    private fun extractJsonPayload(args: Array<Any>): JSONObject? {
        var first = args.firstOrNull() ?: return null
        return first as? JSONObject
    }

    private fun extractSocketIdPayload(args: Array<Any>): String {
        var first = args.firstOrNull()
        return when (first) {
            is String -> first.trim()
            is JSONObject -> first.optString("socketId").trim()
            else -> ""
        }
    }

    private companion object {
        private const val DEFAULT_ROOM_CAPACITY = 50
        private const val SOCKET_RECONNECT_ATTEMPTS = 10
        private const val SOCKET_RECONNECT_DELAY_MS = 1_000L
        private const val SOCKET_RECONNECT_DELAY_MAX_MS = 12_000L
        private const val SUBSCRIPTION_RETRY_INITIAL_MS = 2_000L
        private const val SUBSCRIPTION_RETRY_MAX_MS = 30_000L
        private const val SUBSCRIPTION_RESTART_GRACE_MS = 1_000L
        private const val AUDIO_RECOVERY_ATTEMPTS = 4
        private const val AUDIO_RECOVERY_DELAY_MS = 275L
        private const val MAX_PENDING_CINEMA_RESOLUTIONS = 8
        private const val CINEMA_RESOLUTION_TIMEOUT_MS = 15_000L
    }

    private data class PendingSocketRoomEvent(
        val roomId: String,
        val event: String,
        val payload: String
    )

    private val scope = newSafeScope("VoiceRoomRepository", Dispatchers.IO)
    private val roomCues = conectate.com.data.voice.VoiceRoomCues(context, scope)
    val cueSettings = roomCues.settings
    fun updateCueSettings(value: conectate.com.data.voice.VoiceCueSettings) = roomCues.updateSettings(value)

    private var json = Json { ignoreUnknownKeys = true }
    private val performanceProfile by lazy(LazyThreadSafetyMode.NONE) {
        AppPerformanceProfiles.detect(context)
    }

    // WebRTC & Realtime
    private var webRTCManager: WebRTCManager? = null
    private var roomChannel: RealtimeChannel? = null
    @Volatile
    private var socket: Socket? = null
    @Volatile
    private var admittedMediaSocketId: String? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    @Volatile
    private var desiredSpeakerOn: Boolean = true
    private var audioRecoveryJob: Job? = null
    private var mediaConnectionTimeoutJob: Job? = null
    private var socketEndpointRecoveryJob: Job? = null
    private val pendingSocketRoomEvents = mutableListOf<PendingSocketRoomEvent>()
    private var pendingConnectMetricName: String? = null
    private var pendingConnectStartedAtMs: Long? = null
    private var reconnectFailureCount = 0
    
    // VPS signaling server (Socket.IO over HTTPS)
    private val SIGNALING_URL: String get() = SignalingConfig.VOICE_URL
    
    // Exposed for notification navigation
    fun getCurrentRoomId(): String? = activeRoomId
    fun getCurrentUserId(): String? = authService.getCurrentUserId()
    private val _currentRoomId = MutableStateFlow<String?>(null)
    private var activeRoomPassword: String? = null
    private var activeRoomId: String?
        get() = _currentRoomId.value
        set(value) {
            _currentRoomId.value = value
        }
    
    private val _activeRooms = MutableStateFlow<List<VoiceRoom>>(emptyList())
    val activeRooms = _activeRooms.asStateFlow()

    private val _currentRoom = MutableStateFlow<VoiceRoom?>(null)
    val currentRoom = _currentRoom.asStateFlow()

    private val _currentParticipants = MutableStateFlow<List<VoiceParticipant>>(emptyList())
    @Volatile private var desiredSelfMuted = false
    @Volatile private var lastLocalMuteChangeAtMs = 0L
    val currentParticipants = _currentParticipants.asStateFlow()

    private val _remoteVideoTracks = MutableStateFlow<Map<String, VideoTrack>>(emptyMap())
    val remoteVideoTracks = _remoteVideoTracks.asStateFlow()
    
    private val _localVideoTrack = MutableStateFlow<VideoTrack?>(null)
    val localVideoTrack = _localVideoTrack.asStateFlow()

    private val _peerConnectionStates = MutableStateFlow<Map<String, org.webrtc.PeerConnection.IceConnectionState>>(emptyMap())
    val peerConnectionStates = _peerConnectionStates.asStateFlow()

    private val _signalingStates = MutableStateFlow<Map<String, org.webrtc.PeerConnection.SignalingState>>(emptyMap())
    val signalingStates = _signalingStates.asStateFlow()

    private val _debugInfo = MutableStateFlow<Map<String, String>>(emptyMap())
    val debugInfo = _debugInfo.asStateFlow()

    // NEW: Track who is sharing camera or screen
    // Map<SocketId, Pair<isCameraSharing, isScreenSharing>>
    private val _sharingStates = MutableStateFlow<Map<String, Pair<Boolean, Boolean>>>(emptyMap())
    var sharingStates = _sharingStates.asStateFlow()

    private val _videoError = MutableStateFlow<String?>(null)
    val videoError = _videoError.asStateFlow()

    fun clearVideoError() {
        _videoError.value = null
    }

    fun clearCaptionError() {
        _captionError.value = null
    }

    fun clearVoiceSummary() {
        _voiceSummary.value = null
        _voiceSummaryError.value = null
    }

    fun clearVoiceSummaryError() {
        _voiceSummaryError.value = null
    }

    fun requestVoiceSummary(accepted: Boolean): Result<Unit> {
        val roomId = activeRoomId?.trim().orEmpty()
        val activeSocket = socket
        if (roomId.isBlank() || activeSocket?.connected() != true) {
            return Result.failure(IllegalStateException("Espera a que la sala termine de conectar."))
        }
        if (!accepted) {
            return Result.failure(
                IllegalStateException("Debes aceptar el uso del texto temporal para solicitar el resumen.")
            )
        }

        _voiceSummary.value = null
        _voiceSummaryError.value = null
        _isVoiceSummaryLoading.value = true
        activeSocket.emit("voice-summary-request", JSONObject().apply {
            put("roomId", roomId)
            put("requestId", UUID.randomUUID().toString())
            put("accepted", true)
        })
        return Result.success(Unit)
    }

    fun enableCaptions(languageTag: String? = null): Result<Unit> {
        val roomId = activeRoomId?.trim().orEmpty()
        val userId = authService.getCurrentUserId()?.trim().orEmpty()
        if (roomId.isBlank() || userId.isBlank() || socket?.connected() != true) {
            return Result.failure(IllegalStateException("Espera a que la sala termine de conectar."))
        }
        if (!canCurrentUserPublishMedia()) {
            return Result.failure(
                IllegalStateException("Solicita la palabra antes de activar tus subtítulos.")
            )
        }
        if (!captionRecognizer.isAvailable()) {
            return Result.failure(
                IllegalStateException("Este dispositivo no tiene reconocimiento de voz disponible.")
            )
        }
        if (_captionsEnabled.value) return Result.success(Unit)

        _captionError.value = null
        _captionsEnabled.value = true
        _captionConsentUserIds.update { it + userId.lowercase() }
        emitCaptionConsent(roomId, userId, enabled = true)
        captionRecognizer.start(languageTag, object : VoiceCaptionRecognizer.Listener {
            override fun onPartial(text: String) {
                emitLocalCaption(text = text, isFinal = false)
            }

            override fun onFinal(text: String) {
                emitLocalCaption(text = text, isFinal = true)
            }

            override fun onUnavailable(message: String) {
                scope.launch {
                    disableCaptionsInternal(announce = true)
                    _captionError.value = message
                }
            }
        })
        return Result.success(Unit)
    }

    fun disableCaptions() {
        disableCaptionsInternal(announce = true)
    }

    private fun disableCaptionsInternal(announce: Boolean) {
        val wasEnabled = _captionsEnabled.value
        _captionsEnabled.value = false
        currentLocalCaptionId = null
        captionRecognizer.stop()

        val userId = authService.getCurrentUserId()?.trim().orEmpty()
        if (userId.isNotBlank()) {
            _captionConsentUserIds.update { it - userId.lowercase() }
        }
        val roomId = activeRoomId?.trim().orEmpty()
        if (announce && wasEnabled && roomId.isNotBlank() && userId.isNotBlank()) {
            emitCaptionConsent(roomId, userId, enabled = false)
        }
    }

    private fun emitCaptionConsent(roomId: String, userId: String, enabled: Boolean) {
        socket?.takeIf { it.connected() }?.emit("caption-consent", JSONObject().apply {
            put("roomId", roomId)
            put("userId", userId)
            put("enabled", enabled)
        })
    }

    private fun emitLocalCaption(text: String, isFinal: Boolean) {
        if (!_captionsEnabled.value) return
        val normalizedText = text.replace(Regex("\\s+"), " ").trim().take(500)
        if (normalizedText.isBlank()) return
        val roomId = activeRoomId?.trim().orEmpty()
        val userId = authService.getCurrentUserId()?.trim().orEmpty()
        if (roomId.isBlank() || userId.isBlank() || socket?.connected() != true) return

        val captionId = currentLocalCaptionId ?: UUID.randomUUID().toString().also {
            currentLocalCaptionId = it
        }
        socket?.emit("live-caption", JSONObject().apply {
            put("roomId", roomId)
            put("userId", userId)
            put("captionId", captionId)
            put("text", normalizedText)
            put("isFinal", isFinal)
        })
        if (isFinal) currentLocalCaptionId = null
    }

    private fun applyIncomingCaption(caption: VoiceCaption) {
        _liveCaptions.update { current ->
            val withoutSameDraft = current.filterNot {
                !it.isFinal && (
                    it.id == caption.id ||
                        it.userId.equals(caption.userId, ignoreCase = true)
                    )
            }
            (withoutSameDraft + caption)
                .distinctBy { it.id to it.isFinal }
                .takeLast(24)
        }
    }

    private val _incomingMessages = MutableSharedFlow<conectate.com.presentation.voicerooms.ChatMessage>()
    val incomingMessages = _incomingMessages.asSharedFlow()
    private val _deletedRoomMessages = MutableSharedFlow<Triple<String,String,String>>(extraBufferCapacity = 64)
    val deletedRoomMessages = _deletedRoomMessages.asSharedFlow()

    private val _incomingReactions = MutableSharedFlow<conectate.com.presentation.voicerooms.ReactionEvent>(
        extraBufferCapacity = 64,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST
    )
    val incomingReactions = _incomingReactions.asSharedFlow()

    private val captionRecognizer = VoiceCaptionRecognizer(context)
    private val _captionsEnabled = MutableStateFlow(false)
    val captionsEnabled = _captionsEnabled.asStateFlow()
    private val _captionConsentUserIds = MutableStateFlow<Set<String>>(emptySet())
    val captionConsentUserIds = _captionConsentUserIds.asStateFlow()
    private val _liveCaptions = MutableStateFlow<List<VoiceCaption>>(emptyList())
    val liveCaptions = _liveCaptions.asStateFlow()
    private val _captionError = MutableStateFlow<String?>(null)
    val captionError = _captionError.asStateFlow()
    private var currentLocalCaptionId: String? = null
    private val _voiceSummary = MutableStateFlow<VoiceRoomSummary?>(null)
    val voiceSummary = _voiceSummary.asStateFlow()
    private val _voiceSummaryError = MutableStateFlow<String?>(null)
    val voiceSummaryError = _voiceSummaryError.asStateFlow()
    private val _isVoiceSummaryLoading = MutableStateFlow(false)
    val isVoiceSummaryLoading = _isVoiceSummaryLoading.asStateFlow()

    private val _connectionState = MutableStateFlow(VoiceConnectionState.IDLE)
    var connectionState = _connectionState.asStateFlow()

    private val _lastConnectionError = MutableStateFlow<String?>(null)
    val lastConnectionError = _lastConnectionError.asStateFlow()
    
    // CRITICAL: Single source of truth for video mode
    enum class VideoMode { NONE, CAMERA, SCREEN }
    private val _currentVideoMode = MutableStateFlow(VideoMode.NONE) 

    private val baseSessionState: Flow<VoiceSessionState> = combine(
        _currentRoomId,
        _currentRoom,
        _currentParticipants,
        _currentVideoMode,
        _connectionState
    ) { roomId, room, participants, videoMode, connectionState ->
        var resolvedRoomId = roomId ?: room?.id?.takeIf { it.isNotBlank() }
        var participantCount = maxOf(room?.participantCount ?: 0, participants.size)
        val normalizedRoom = room?.let(::normalizeRoomForUi)?.copy(participantCount = participantCount)
        VoiceSessionState(
            roomId = resolvedRoomId,
            room = normalizedRoom,
            roomName = normalizedRoom?.name?.takeIf { it.isNotBlank() } ?: "Sala de Voz",
            readableId = normalizedRoom?.readableId,
            participantCount = participantCount,
            isMuted = isSelfMuted(participants),
            isConnected = connectionState == VoiceConnectionState.CONNECTED ||
                connectionState == VoiceConnectionState.RECOVERING_AUDIO,
            videoMode = videoMode,
            connectionState = connectionState
        )
    }

    val sessionState: StateFlow<VoiceSessionState> = combine(
        baseSessionState,
        _lastConnectionError
    ) { session, lastConnectionError ->
        session.copy(connectionError = lastConnectionError)
    }.stateIn(scope, SharingStarted.Eagerly, VoiceSessionState())

    private fun isSelfMuted(participants: List<VoiceParticipant> = _currentParticipants.value): Boolean {
        var currentUserId = authService.getCurrentUserId()?.trim()?.lowercase().orEmpty()
        if (currentUserId.isBlank()) return desiredSelfMuted
        val self = participants.firstOrNull { it.id.trim().lowercase() == currentUserId }
        // A delayed server snapshot must never turn a locally muted mic back on.
        return desiredSelfMuted || self?.isMuted == true
    }

    private fun canCurrentUserPublishMedia(
        room: VoiceRoom? = _currentRoom.value,
        participants: List<VoiceParticipant> = _currentParticipants.value
    ): Boolean {
        if (room?.isStageMode() != true) return true
        val currentUserId = authService.getCurrentUserId()?.trim()?.lowercase().orEmpty()
        if (currentUserId.isBlank()) return false
        if (room.creatorId.trim().lowercase() == currentUserId) return true
        val role = participants.firstOrNull {
            it.id.trim().lowercase() == currentUserId
        }?.role?.trim()?.lowercase()
        return role == VoiceStageRoles.MODERATOR || role == VoiceStageRoles.SPEAKER
    }

    private fun applyVoiceRoomState(room: VoiceRoom, participants: List<VoiceParticipant>) {
        val currentUserId = authService.getCurrentUserId()?.trim()?.lowercase().orEmpty()
        val previousById = _currentParticipants.value.associateBy { it.id.trim().lowercase() }
        val mergedInitial = participants.map { participant ->
            val previous = previousById[participant.id.trim().lowercase()]
            if (participant.socketId.isBlank() && previous?.socketId?.isNotBlank() == true) {
                participant.copy(socketId = previous.socketId)
            } else {
                participant
            }
        }
        val enrichedRoom = normalizeRoomForUi(room).copy(
            participantCount = mergedInitial.size,
            participantIds = mergedInitial.map { it.id },
            speakerIds = mergedInitial
                .filter { it.role == VoiceStageRoles.MODERATOR || it.role == VoiceStageRoles.SPEAKER }
                .map { it.id },
            participantNames = mergedInitial.associate { it.id to it.name },
            raisedHandCount = mergedInitial.count { it.handRaised }
        )
        val canPublish = canCurrentUserPublishMedia(enrichedRoom, mergedInitial)
        val msSinceToggle = if (lastLocalMuteChangeAtMs > 0L) {
            System.currentTimeMillis() - lastLocalMuteChangeAtMs
        } else {
            Long.MAX_VALUE
        }
        val mergedParticipants = mergedInitial.map { participant ->
            if (currentUserId.isNotBlank() && participant.id.trim().lowercase() == currentUserId) {
                val effectiveMuted = reconcileSelfVoiceMuteState(
                    serverMuted = participant.isMuted,
                    locallyMuted = desiredSelfMuted,
                    canPublish = canPublish,
                    msSinceLastLocalToggle = msSinceToggle,
                )
                desiredSelfMuted = effectiveMuted
                participant.copy(isMuted = effectiveMuted)
            } else {
                participant
            }
        }
        _currentRoom.value = enrichedRoom
        _currentParticipants.value = mergedParticipants
        refreshParticipantAliases()
        if (!canPublish) {
            toggleMute(true)
            if (_currentVideoMode.value != VideoMode.NONE) {
                stopVideo()
            }
        } else {
            val effectiveMuted = isSelfMuted(mergedParticipants)
            webRTCManager?.setAudioEnabled(!effectiveMuted)
            updateVoiceForegroundService()
        }
    }

    private fun startVoiceForegroundService(room: VoiceRoom?, fallbackRoomId: String) {
        val session = sessionState.value
        val roomId = room?.id?.takeIf { it.isNotBlank() }
            ?: session.roomId
            ?: fallbackRoomId
        if (roomId.isBlank()) return

        val intent = Intent(context, VoiceForegroundService::class.java).apply {
            action = VoiceForegroundService.ACTION_START
            putExtra(VoiceForegroundService.EXTRA_ROOM_ID, roomId)
            putExtra(
                VoiceForegroundService.EXTRA_ROOM_NAME,
                room?.name?.takeIf { it.isNotBlank() } ?: session.roomName
            )
            putExtra(VoiceForegroundService.EXTRA_READABLE_ID, room?.readableId ?: session.readableId)
            putExtra(
                VoiceForegroundService.EXTRA_PARTICIPANT_COUNT,
                maxOf(room?.participantCount ?: 0, session.participantCount, _currentParticipants.value.size)
            )
            putExtra(VoiceForegroundService.EXTRA_IS_MUTED, isSelfMuted())
        }
        runCatching {
            ContextCompat.startForegroundService(context, intent)
        }.onFailure { error ->
            android.util.Log.w("VoiceRoomRepository", "No se pudo iniciar VoiceForegroundService", error)
        }
    }

    private fun updateVoiceForegroundService(videoMode: String? = null) {
        val session = sessionState.value
        val roomId = session.roomId ?: activeRoomId ?: return
        val intent = Intent(context, VoiceForegroundService::class.java).apply {
            action = VoiceForegroundService.ACTION_UPDATE
            putExtra(VoiceForegroundService.EXTRA_ROOM_ID, roomId)
            putExtra(VoiceForegroundService.EXTRA_ROOM_NAME, session.roomName)
            putExtra(VoiceForegroundService.EXTRA_READABLE_ID, session.readableId)
            putExtra(VoiceForegroundService.EXTRA_PARTICIPANT_COUNT, session.participantCount)
            putExtra(VoiceForegroundService.EXTRA_IS_MUTED, session.isMuted)
            if (videoMode != null) {
                putExtra(VoiceForegroundService.EXTRA_VIDEO_MODE, videoMode)
            }
        }
        runCatching {
            ContextCompat.startForegroundService(context, intent)
        }.onFailure { error ->
            android.util.Log.w("VoiceRoomRepository", "No se pudo actualizar VoiceForegroundService", error)
        }
    }

    private fun stopVoiceForegroundService() {
        try {
            // Starting an absent service with ACTION_STOP creates a foreground
            // promotion deadline. stopService is also safe when already stopped.
            context.stopService(Intent(context, VoiceForegroundService::class.java))
        } catch (error: Exception) {
            android.util.Log.w("VoiceRoomRepository", "No se pudo detener VoiceForegroundService", error)
        }
    }

    private fun updateConnectionState(
        state: VoiceConnectionState,
        errorMessage: String? = null
    ) {
        if (state == VoiceConnectionState.RECONNECTING || state == VoiceConnectionState.ERROR) roomCues.reconnecting()
        _connectionState.value = state
        _lastConnectionError.value = if (state == VoiceConnectionState.ERROR) {
            errorMessage
        } else {
            null
        }
    }

    private fun currentMetricAttributes(
        reason: String? = null,
        roomId: String? = activeRoomId
    ): Map<String, String> {
        var resolvedRoomId = roomId
            ?: sessionState.value.roomId
            ?: _currentRoom.value?.id
            ?: ""
        var videoMode = _currentVideoMode.value.name.lowercase()
        var isSocketConnected = (socket?.connected() == true).toString()
        val hasActiveSession = sessionState.value.hasActiveSession.toString()
        return buildMap {
            put("roomId", resolvedRoomId.ifBlank { "none" })
            put("videoMode", videoMode)
            put("hasActiveSession", hasActiveSession)
            put("socketConnected", isSocketConnected)
            reason?.takeIf { it.isNotBlank() }?.let { put("audioRecoveryReason", it) }
        }
    }

    private fun matchesActiveRoom(roomId: String): Boolean {
        val normalized = roomId.trim().lowercase()
        if (normalized.isBlank()) return false
        val session = sessionState.value
        return listOfNotNull(
            activeRoomId,
            session.roomId,
            session.room?.id,
            session.room?.readableId,
            _currentRoom.value?.id,
            _currentRoom.value?.readableId
        ).any { candidate ->
            candidate.trim().lowercase() == normalized
        }
    }

    fun hasActiveSessionFor(roomId: String): Boolean {
        return sessionState.value.hasActiveSession && matchesActiveRoom(roomId)
    }

    suspend fun attachToActiveSession(
        roomId: String,
        reason: String = "screen_attach"
    ): Result<VoiceRoom?> = withContext(Dispatchers.IO) {
        if (!hasActiveSessionFor(roomId)) {
            return@withContext Result.failure(IllegalStateException("No hay una sala activa compatible para adjuntar."))
        }
        if (!interactiveMediaGate.acquire(conectate.com.core.media.InteractiveMediaKind.VOICE_ROOM)) {
            return@withContext Result.failure(IllegalStateException(interactiveMediaGate.conflictMessage()))
        }

        appMetrics.incrementCounter(
            metric = "voice_room_attach",
            attributes = currentMetricAttributes(reason = reason, roomId = roomId)
        )
        pendingConnectMetricName = "voice_room_attach"
        pendingConnectStartedAtMs = android.os.SystemClock.elapsedRealtime()

        val attachedRoom = _currentRoom.value ?: getRoomById(roomId).getOrNull()?.let(::normalizeRoomForUi)
        if (attachedRoom != null) {
            _currentRoom.value = attachedRoom
            activeRoomId = attachedRoom.id
        }
        restoreActiveSession(reason)
        Result.success(_currentRoom.value)
    }

    private var isAudioSessionPrepared = false

    private fun prepareVoiceAudioSession(forceMicUnmute: Boolean = true) {
        var audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        try {
            if (isAudioSessionPrepared) {
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                if (forceMicUnmute) {
                    audioManager.isMicrophoneMute = false
                }
                routeVoiceOutput(audioManager, desiredSpeakerOn)
                webRTCManager?.setSpeakerphoneOn(desiredSpeakerOn)
                return
            }

            val audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                var request = audioFocusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(audioAttributes)
                    .setAcceptsDelayedFocusGain(true)
                    .setOnAudioFocusChangeListener { focusChange ->
                        android.util.Log.d("VoiceRoomRepository", "Audio focus changed: $focusChange")
                    }
                    .build()
                audioFocusRequest = request
                audioManager.requestAudioFocus(request)
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(
                    null,
                    AudioManager.STREAM_VOICE_CALL,
                    AudioManager.AUDIOFOCUS_GAIN
                )
            }

            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            if (forceMicUnmute) {
                audioManager.isMicrophoneMute = false
            }
            routeVoiceOutput(audioManager, desiredSpeakerOn)
            webRTCManager?.setSpeakerphoneOn(desiredSpeakerOn)
            isAudioSessionPrepared = true
        } catch (e: Exception) {
            android.util.Log.w("VoiceRoomRepository", "Failed to prepare voice audio session", e)
        }
    }

    private fun reinforceAudioAfterVideoTransition(
        reason: String,
        attempts: Int = AUDIO_RECOVERY_ATTEMPTS,
        delayMs: Long = AUDIO_RECOVERY_DELAY_MS
    ) {
        audioRecoveryJob?.cancel()
        audioRecoveryJob = scope.launch {
            updateConnectionState(VoiceConnectionState.RECOVERING_AUDIO)
            appMetrics.incrementCounter(
                metric = "voice_audio_recovery",
                attributes = currentMetricAttributes(reason = reason)
            )

            var recovered = false
            var lastFailure: Throwable? = null
            for (index in 0 until attempts.coerceAtLeast(1)) {
                runCatching {
                    prepareVoiceAudioSession(forceMicUnmute = !isSelfMuted() && canCurrentUserPublishMedia())
                    webRTCManager?.ensureLocalTracks()
                    webRTCManager?.setRemoteAudioPlaybackEnabled(true)
                    webRTCManager?.setAudioEnabled(!isSelfMuted() && canCurrentUserPublishMedia())
                    if (socket?.connected() == true) {
                        emitCurrentMediaState()
                        flushPendingRoomSocketEvents()
                    }
                    recovered = webRTCManager?.isHealthy() != false
                }.onFailure { error ->
                    lastFailure = error
                    crashReporter.recordException(
                        throwable = error,
                        extra = currentMetricAttributes(reason = reason)
                    )
                }

                if (recovered || index >= attempts - 1) {
                    break
                }
                delay(delayMs)
            }

            if (recovered) {
                updateConnectionState(
                    if (socket?.connected() == true) {
                        VoiceConnectionState.CONNECTED
                    } else {
                        VoiceConnectionState.RECONNECTING
                    }
                )
            } else {
                var message = lastFailure?.message?.takeIf { it.isNotBlank() }
                    ?: "No pudimos recuperar el audio de la sala."
                appMetrics.recordFailure(
                    metric = "voice_audio_recovery",
                    throwable = lastFailure,
                    attributes = currentMetricAttributes(reason = reason)
                )
                updateConnectionState(VoiceConnectionState.ERROR, message)
            }
            android.util.Log.d("VoiceRoomRepository", "Audio reinforcement complete after $reason")
        }
    }

    fun restoreActiveSession(reason: String) {
        if (!sessionState.value.hasActiveSession && activeRoomId.isNullOrBlank()) return
        reinforceAudioAfterVideoTransition(reason = reason)
    }

    private fun releaseVoiceAudioSession() {
        var audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        try {
            android.util.Log.d("VoiceRoomRepository", "Releasing voice audio session (Mode: ${audioManager.mode})")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { 
                    val result = audioManager.abandonAudioFocusRequest(it)
                    android.util.Log.d("VoiceRoomRepository", "Abandon audio focus result: $result")
                }
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(null)
            }
            audioManager.isMicrophoneMute = false
            // v25.0: Delayed mode reset to ensure WebRTC has fully detached from hardware
            scope.launch {
                delay(300)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    audioManager.clearCommunicationDevice()
                } else {
                    @Suppress("DEPRECATION")
                    run { audioManager.isSpeakerphoneOn = false }
                }
                audioManager.mode = AudioManager.MODE_NORMAL
                android.util.Log.d("VoiceRoomRepository", "Audio mode reset to NORMAL")
            }
        } catch (e: Exception) {
            android.util.Log.w("VoiceRoomRepository", "Failed to release voice audio session", e)
        }
    }

    private fun routeVoiceOutput(audioManager: AudioManager, speakerOn: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val preferredDeviceTypes = if (speakerOn) {
                listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
            } else {
                listOf(
                    AudioDeviceInfo.TYPE_BLE_HEADSET,
                    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                    AudioDeviceInfo.TYPE_WIRED_HEADSET,
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                    AudioDeviceInfo.TYPE_USB_HEADSET,
                    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                )
            }
            val targetDevice = preferredDeviceTypes.firstNotNullOfOrNull { type ->
                audioManager.availableCommunicationDevices.firstOrNull { it.type == type }
            }
            if (targetDevice != null) {
                audioManager.setCommunicationDevice(targetDevice)
            } else if (!speakerOn) {
                audioManager.clearCommunicationDevice()
            }
            return
        }
        @Suppress("DEPRECATION")
        run {
            audioManager.isSpeakerphoneOn = speakerOn
        }
    }
    val currentVideoMode = _currentVideoMode.asStateFlow()

    private val _cinemaState = MutableStateFlow<CinemaState?>(null)
    val cinemaState = _cinemaState.asStateFlow()

    private val _cinemaSync = MutableSharedFlow<CinemaSyncEvent>()
    val cinemaSync = _cinemaSync.asSharedFlow()

    private fun currentSocketId(): String = socket?.id()?.trim().orEmpty()

    private fun <T> rekeyWithCurrentParticipants(source: Map<String, T>): Map<String, T> {
        if (source.isEmpty()) return emptyMap()

        var participants = _currentParticipants.value
        val participantsBySocket = participants
            .mapNotNull { participant ->
                var socketId = participant.socketId.trim()
                if (socketId.isBlank()) null else socketId to participant
            }
            .toMap()
        val participantsByUserId = participants
            .mapNotNull { participant ->
                var userId = participant.id.trim().lowercase()
                if (userId.isBlank()) null else userId to participant
            }
            .toMap()

        val rebound = LinkedHashMap<String, T>(source.size * 2)
        source.forEach { (rawKey, value) ->
            val cleanKey = rawKey.trim()
            if (cleanKey.isBlank()) return@forEach

            rebound[cleanKey] = value

            var participant = participantsBySocket[cleanKey]
                ?: participantsByUserId[cleanKey.lowercase()]

            participant?.let {
                val socketAlias = it.socketId.trim()
                val userAlias = it.id.trim().lowercase()
                if (socketAlias.isNotBlank()) rebound[socketAlias] = value
                if (userAlias.isNotBlank()) rebound[userAlias] = value
            }
        }

        return rebound
    }

    private fun refreshParticipantAliases() {
        _remoteVideoTracks.value = rekeyWithCurrentParticipants(_remoteVideoTracks.value)
        _peerConnectionStates.value = rekeyWithCurrentParticipants(_peerConnectionStates.value)
        _signalingStates.value = rekeyWithCurrentParticipants(_signalingStates.value)
        _debugInfo.value = rekeyWithCurrentParticipants(_debugInfo.value)
        _sharingStates.value = rekeyWithCurrentParticipants(_sharingStates.value)
    }

    private fun updateSharingState(
        socketId: String?,
        userId: String?,
        isCameraSharing: Boolean,
        isScreenSharing: Boolean
    ) {
        var state = isCameraSharing to isScreenSharing
        val updated = _sharingStates.value.toMutableMap()

        val normalizedSocketId = socketId?.trim().orEmpty()
        if (normalizedSocketId.isNotBlank()) {
            updated[normalizedSocketId] = state
        }

        var normalizedUserId = userId?.trim()?.lowercase().orEmpty()
        if (normalizedUserId.isNotBlank()) {
            updated[normalizedUserId] = state
        }

        _sharingStates.value = updated
        refreshParticipantAliases()
    }

    private fun emitCurrentMediaState() {
        socket?.emit("media-status", org.json.JSONObject().apply {
            put("roomId", activeRoomId)
            put("socketId", currentSocketId())
            put("userId", authService.getCurrentUserId())
            put("isCameraSharing", _currentVideoMode.value == VideoMode.CAMERA)
            put("isScreenSharing", _currentVideoMode.value == VideoMode.SCREEN)
        })
    }

    private fun broadcastCurrentMediaState(repeatCount: Int = 1, intervalMs: Long = 0L) {
        scope.launch {
            repeat(repeatCount.coerceAtLeast(1)) { attempt ->
                emitCurrentMediaState()
                if (attempt < repeatCount - 1 && intervalMs > 0L) {
                    delay(intervalMs)
                }
            }
        }
    }

    private fun emitOrQueueRoomSocketEvent(
        roomId: String?,
        event: String,
        payloadBuilder: JSONObject.() -> Unit
    ) {
        var normalizedRoomId = roomId?.trim().orEmpty()
        if (normalizedRoomId.isBlank()) return

        var payload = JSONObject().apply(payloadBuilder)
        var socketRef = socket
        if (socketRef?.connected() == true) {
            socketRef.emit(event, payload)
            return
        }

        synchronized(pendingSocketRoomEvents) {
            pendingSocketRoomEvents += PendingSocketRoomEvent(
                roomId = normalizedRoomId,
                event = event,
                payload = payload.toString()
            )
        }
    }

    private fun flushPendingRoomSocketEvents(roomId: String? = activeRoomId) {
        var normalizedRoomId = roomId?.trim().orEmpty()
        if (normalizedRoomId.isBlank()) return

        var socketRef = socket
        if (socketRef?.connected() != true) return

        val readyEvents = synchronized(pendingSocketRoomEvents) {
            val matches = pendingSocketRoomEvents.filter { pending ->
                pending.roomId.equals(normalizedRoomId, ignoreCase = true)
            }
            pendingSocketRoomEvents.removeAll(matches.toSet())
            matches
        }

        readyEvents.forEach { pending ->
            runCatching {
                socketRef.emit(pending.event, JSONObject(pending.payload))
            }.onFailure { error ->
                android.util.Log.w(
                    "VoiceRoomRepository",
                    "Failed to flush queued room event ${pending.event} for ${pending.roomId}",
                    error
                )
            }
        }
    }

    private fun reinforceVideoPublishing() {
        scope.launch {
            delay(450)
            if (_currentVideoMode.value != VideoMode.NONE) {
                webRTCManager?.setVideoSendEnabled(true, renegotiate = false)
                emitCurrentMediaState()
            }

            delay(900)
            if (_currentVideoMode.value != VideoMode.NONE) {
                // A second offer after the initial capture transition repairs
                // peers that joined while the first offer was in flight.
                webRTCManager?.setVideoSendEnabled(true, renegotiate = true)
                emitCurrentMediaState()
            }
        }
    }

    // v16.0: Universal Link Resolver
    data class CinemaResolvedItem(val url: String, val title: String, val error: String? = null)
    private val pendingResolutions = java.util.concurrent.ConcurrentHashMap<String, CompletableDeferred<CinemaResolvedItem>>()



    suspend fun resolveUniversalLink(url: String): CinemaResolvedItem = withContext(Dispatchers.IO) {
        val validation = CinemaSourcePolicy.validateManualUrl(url)
        if (!validation.isValid) {
            return@withContext CinemaResolvedItem("", "", validation.error ?: "Enlace no válido.")
        }
        val activeRoomId = getCurrentRoomId()?.trim().orEmpty()
        if (activeRoomId.isBlank()) {
            return@withContext CinemaResolvedItem("", "", "Debes estar dentro de la sala para resolver un enlace.")
        }
        val activeSocket = socket
        if (activeSocket?.connected() != true) {
            return@withContext CinemaResolvedItem("", "", "La sala no está conectada al servidor.")
        }
        if (pendingResolutions.size >= MAX_PENDING_CINEMA_RESOLUTIONS) {
            return@withContext CinemaResolvedItem("", "", "Hay demasiados enlaces pendientes. Inténtalo nuevamente.")
        }
        val requestId = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<CinemaResolvedItem>()
        pendingResolutions[requestId] = deferred
        
        try {
            activeSocket.emit("resolve-link", org.json.JSONObject().apply {
                put("url", validation.normalizedUrl)
                put("requestId", requestId)
                put("roomId", activeRoomId)
            })
            withTimeoutOrNull(CINEMA_RESOLUTION_TIMEOUT_MS) {
                deferred.await()
            } ?: CinemaResolvedItem("", "", "Timeout: El servidor no respondió a tiempo.")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            CinemaResolvedItem("", "", "Error de conexión: ${e.message}")
        } finally {
            pendingResolutions.remove(requestId)
        }
    }

    // v7.2-MVP: Relaxed Sync Pulse (5 seconds for stability/efficiency)
    private val SYNC_PULSE_INTERVAL = 5000L

    init {
        scope.launch {
            authService.observeSession()
                .map { session -> session?.user?.id?.trim()?.lowercase().orEmpty() }
                .distinctUntilChanged()
                .collectLatest { userId ->
                    if (userId.isBlank()) {
                        _activeRooms.value = emptyList()
                        return@collectLatest
                    }
                    refreshRooms()
                    subscribeToVoiceRooms()
                }
        }
    }

    fun getActiveRooms(): Flow<List<VoiceRoom>> = activeRooms

    private fun normalizeRoomForUi(room: VoiceRoom): VoiceRoom {
        return room.copy(
            maxParticipants = room.maxParticipants.coerceAtLeast(DEFAULT_ROOM_CAPACITY)
        )
    }

    private fun isHiddenEphemeralRoom(
        room: VoiceRoom,
        currentUserId: String?
    ): Boolean {
        var normalizedUserId = currentUserId?.trim()?.lowercase().orEmpty()
        if (normalizedUserId.isBlank()) return false
        var normalizedRoomId = room.id.trim().lowercase()
        val normalizedCurrentRoomId = activeRoomId?.trim()?.lowercase()
        var normalizedName = room.name.trim().lowercase()
        return !room.isPublic &&
            room.participantCount == 0 &&
            room.creatorId.trim().lowercase() == normalizedUserId &&
            normalizedRoomId != normalizedCurrentRoomId &&
            (normalizedName == "llamada privada" || normalizedName == "sala privada")
    }

    private fun shouldShowRoomInLobby(
        room: VoiceRoom,
        currentUserId: String?
    ): Boolean {
        if (!room.isActive) return false
        if (isHiddenEphemeralRoom(room, currentUserId)) return false
        if (room.isPublic) return true
        var normalizedUserId = currentUserId?.trim()?.lowercase().orEmpty()
        if (normalizedUserId.isBlank()) return false
        return room.creatorId.trim().lowercase() == normalizedUserId
    }

    suspend fun refreshRooms(): Result<List<VoiceRoom>> {
        try {
            var currentUserId = authService.getCurrentUserId()?.trim()?.lowercase()
            if (authService.isLocalFallbackSession() && localFallbackApiClient.isConfigured) {
                val token = authService.getAccessTokenAwait()
                    ?: return Result.failure(Exception("Sesion Ubuntu no disponible"))
                val rooms = localFallbackApiClient.loadVoiceRooms(token)
                    .getOrThrow()
                    .map(::normalizeRoomForUi)
                val visibleRooms = rooms.filter { shouldShowRoomInLobby(it, currentUserId) }
                _activeRooms.value = visibleRooms
                val normalizedActiveRoomId = activeRoomId?.trim()?.lowercase()
                if (!normalizedActiveRoomId.isNullOrBlank()) {
                    _currentRoom.value = rooms.firstOrNull { it.id.trim().lowercase() == normalizedActiveRoomId }
                        ?: _currentRoom.value
                }
                return Result.success(visibleRooms)
            }
            var rooms = supabaseConfig.client.postgrest["voice_rooms"].select {
                filter {
                    eq("is_active", true)
                    if (!currentUserId.isNullOrBlank()) {
                        or {
                            eq("is_public", true)
                            eq("creator_id", currentUserId)
                        }
                    } else {
                        eq("is_public", true)
                    }
                }
            }.decodeList<VoiceRoom>().map(::normalizeRoomForUi)
            val visibleRooms = rooms.filter { shouldShowRoomInLobby(it, currentUserId) }
            _activeRooms.value = visibleRooms

            val normalizedActiveRoomId = activeRoomId?.trim()?.lowercase()
            if (!normalizedActiveRoomId.isNullOrBlank()) {
                _currentRoom.value = rooms.firstOrNull { it.id.trim().lowercase() == normalizedActiveRoomId }
                    ?: getRoomById(normalizedActiveRoomId).getOrNull()?.let(::normalizeRoomForUi)
                    ?: _currentRoom.value
            }
            return Result.success(visibleRooms)
        } catch (e: Exception) {
            if (supabaseConfig.reportServiceRestrictionIfPresent("voice-rooms-refresh", e)) {
                android.util.Log.w("VoiceRoomRepository", "Voice rooms unavailable because the Supabase project is restricted.")
            } else {
                android.util.Log.e("VoiceRoomRepository", "Error refreshing rooms", e)
            }
            return Result.failure(e)
        }
    }



    suspend fun getRoomById(id: String): Result<VoiceRoom> = withContext(Dispatchers.IO) {
        try {
            if (authService.isLocalFallbackSession() && localFallbackApiClient.isConfigured) {
                val token = authService.getAccessTokenAwait()
                    ?: return@withContext Result.failure(Exception("Sesion Ubuntu no disponible"))
                return@withContext localFallbackApiClient.loadVoiceRoom(token, id).map { it.room }
            }
            var room = supabaseConfig.client.postgrest["voice_rooms"].select {
                filter { eq("readable_id", id) } // Try to find by readable_id first
            }.decodeSingleOrNull<VoiceRoom>() 
                ?: supabaseConfig.client.postgrest["voice_rooms"].select {
                    filter { eq("id", id) } // Fallback to UUID
                }.decodeSingleOrNull<VoiceRoom>()
            
            if (room != null) {
                Result.success(room)
            } else {
                Result.failure(Exception("Room not found"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun refreshVoiceRoomState(roomId: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!authService.isLocalFallbackSession() || !localFallbackApiClient.isConfigured) {
            return@withContext Result.success(Unit)
        }
        val token = authService.getAccessTokenAwait()
            ?: return@withContext Result.failure(Exception("Tu sesión venció. Inicia sesión otra vez."))
        localFallbackApiClient.loadVoiceRoom(token, roomId).map { state ->
            applyVoiceRoomState(state.room, state.participants)
        }
    }

    suspend fun setStageHandRaised(roomId: String, handRaised: Boolean): Result<Unit> =
        withContext(Dispatchers.IO) {
            val token = authService.getAccessTokenAwait()
                ?: return@withContext Result.failure(Exception("Tu sesión venció. Inicia sesión otra vez."))
            localFallbackApiClient.setVoiceStageHandRaised(token, roomId, handRaised).map { participants ->
                val current = _currentRoom.value ?: getRoomById(roomId).getOrThrow()
                applyVoiceRoomState(current, participants)
            }
        }

    suspend fun moderateStageParticipant(
        roomId: String,
        userId: String,
        role: String? = null,
        isMuted: Boolean? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val token = authService.getAccessTokenAwait()
            ?: return@withContext Result.failure(Exception("Tu sesión venció. Inicia sesión otra vez."))
        localFallbackApiClient.moderateVoiceStageParticipant(
            accessToken = token,
            roomId = roomId,
            userId = userId,
            role = role,
            isMuted = isMuted
        ).map { participants ->
            val current = _currentRoom.value ?: getRoomById(roomId).getOrThrow()
            applyVoiceRoomState(current, participants)
        }
    }



    suspend fun createRoom(
        name: String,
        description: String?,
        isPublic: Boolean,
        password: String?,
        roomMode: String = VoiceRoomModes.CASUAL
    ): Result<VoiceRoom> = withContext(Dispatchers.IO) {
        try {
            var userId = authService.getCurrentUserId() ?: return@withContext Result.failure(Exception("Not authenticated"))
            // We can rely on DB to generate ID, or generate here. Let's let DB handle readable_id via trigger.
            // But we need UUID for the object.
            var roomId = UUID.randomUUID().toString()
            
            var room = VoiceRoom(
                id = roomId,
                name = name,
                description = description ?: "",
                creatorId = userId,
                isPublic = isPublic,
                password = password,
                roomMode = roomMode,
                agoraChannelName = "room_$roomId"
            )

            if (authService.isLocalFallbackSession() && localFallbackApiClient.isConfigured) {
                val token = authService.getAccessTokenAwait()
                    ?: return@withContext Result.failure(Exception("Sesion Ubuntu no disponible"))
                val createdRoom = localFallbackApiClient.createVoiceRoom(
                    accessToken = token,
                    id = roomId,
                    name = name,
                    description = description,
                    isPublic = isPublic,
                    maxParticipants = DEFAULT_ROOM_CAPACITY,
                    agoraChannelName = "room_$roomId",
                    roomMode = roomMode,
                    password = password
                ).getOrThrow().let(::normalizeRoomForUi)
                if (shouldShowRoomInLobby(createdRoom, userId.trim().lowercase())) {
                    _activeRooms.update { current ->
                        listOf(createdRoom) + current.filterNot { existing ->
                            existing.id.trim().lowercase() == createdRoom.id.trim().lowercase()
                        }
                    }
                }
                return@withContext Result.success(createdRoom)
            }

            if (roomMode == VoiceRoomModes.STAGE) {
                return@withContext Result.failure(
                    Exception("El modo escenario requiere la sesión del servidor Novvin.")
                )
            }
            // Keep the legacy Supabase contract free of the new Ubuntu-only
            // stage fields so older installations continue creating casual rooms.
            val legacyRoomPayload = buildJsonObject {
                put("id", room.id)
                put("name", room.name)
                put("description", room.description)
                put("creator_id", room.creatorId)
                put("max_participants", room.maxParticipants)
                put("is_public", room.isPublic)
                put("is_active", room.isActive)
                put("agora_channel_name", room.agoraChannelName)
                room.password?.let { put("password", it) }
            }
            supabaseConfig.client.postgrest["voice_rooms"].insert(legacyRoomPayload)
            
            // Re-fetch to get the generated readableID
            val createdRoom = getRoomById(roomId).getOrNull() ?: room
            var normalizedUserId = userId.trim().lowercase()
            val visibleRoom = createdRoom.copy(
                creatorId = createdRoom.creatorId.ifBlank { normalizedUserId }
            ).let(::normalizeRoomForUi)
            if (shouldShowRoomInLobby(visibleRoom, normalizedUserId)) {
                _activeRooms.update { current ->
                    listOf(visibleRoom) + current.filterNot { existing ->
                        existing.id.trim().lowercase() == visibleRoom.id.trim().lowercase()
                    }
                }
            }
            scope.launch { refreshRooms() }
            
            Result.success(createdRoom)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // v19.0: Audio Levels
    fun getLocalAudioLevel(): Double {
        return webRTCManager?.getLocalAudioLevel() ?: 0.0
    }
    
    fun getRemoteAudioLevels(callback: (Map<String, Double>) -> Unit) {
        webRTCManager?.getRemoteAudioLevels(callback) ?: callback(emptyMap())
    }



    suspend fun joinRoom(
        roomId: String,
        userId: String,
        displayName: String,
        avatarUrl: String? = null,
        signalingRoomId: String? = null,
        startMuted: Boolean = false,
        roomPassword: String? = null,
        resolvedRoom: VoiceRoom? = null
    ) = withContext(Dispatchers.IO) {
        if (!interactiveMediaGate.canEnter(conectate.com.core.media.InteractiveMediaKind.VOICE_ROOM)) {
            throw IllegalStateException(interactiveMediaGate.conflictMessage())
        }
        android.util.Log.w("VoiceRoomRepository", "📍 joinRoom START: roomId=$roomId, userId=$userId")
        pendingConnectMetricName = "voice_room_join"
        pendingConnectStartedAtMs = android.os.SystemClock.elapsedRealtime()
        reconnectFailureCount = 0
        updateConnectionState(VoiceConnectionState.CONNECTING)
        appMetrics.incrementCounter(
            metric = "voice_room_join_attempt",
            attributes = currentMetricAttributes(roomId = roomId)
        )

        val signalRoom = roomId
        val roomLookupId = signalingRoomId?.takeIf { it.isNotBlank() } ?: roomId
        var isSocketConnected = socket?.connected() == true
        val isWebResHealthy = webRTCManager?.isHealthy() == true
        val isReentry = (activeRoomId == signalRoom && isSocketConnected && isWebResHealthy)
        var joinMuted = startMuted || (activeRoomId == signalRoom && isSelfMuted())
        if (!activeRoomId.equals(signalRoom, ignoreCase = true)) {
            disableCaptionsInternal(announce = true)
            _captionConsentUserIds.value = emptySet()
            _liveCaptions.value = emptyList()
            _captionError.value = null
            _voiceSummary.value = null
            _voiceSummaryError.value = null
            _isVoiceSummaryLoading.value = false
        }
        
        if (isReentry) {
            roomCues.start(userId, signalRoom)
            android.util.Log.w("VoiceRoomRepository", "♻️ RE-ENTRY DETECTED: Already in room $signalRoom. Skipping reset.")
            
            // Ensure self exists in participants (UI sync)
            var self = conectate.com.data.model.VoiceParticipant(
                id = userId,
                name = displayName,
                avatarUrl = avatarUrl,
                isMuted = isSelfMuted(),
                socketId = socket?.id() ?: userId
            )
            if (_currentParticipants.value.none { it.id == userId }) {
                _currentParticipants.value = _currentParticipants.value + self
            }
            // The existing authenticated socket already owns this membership.
            // Reattaching the screen must not perform another admission POST.
            
            prepareVoiceAudioSession(forceMicUnmute = !isSelfMuted() && canCurrentUserPublishMedia())
            webRTCManager?.ensureLocalTracks()
            webRTCManager?.setRemoteAudioPlaybackEnabled(true)
            webRTCManager?.setAudioEnabled(!isSelfMuted() && canCurrentUserPublishMedia())
            emitCurrentMediaState()
            flushPendingRoomSocketEvents(signalRoom)
            updateConnectionState(VoiceConnectionState.CONNECTED)
            appMetrics.incrementCounter(
                metric = "voice_room_rejoin_preserved",
                attributes = currentMetricAttributes(roomId = roomId)
            )
            startVoiceForegroundService(_currentRoom.value, signalRoom)
            reinforceAudioAfterVideoTransition("voice-room-reentry")
            android.util.Log.w("VoiceRoomRepository", "📍 RE-ENTRY completed: Session preserved")
            return@withContext
        }
        
        if (roomChannel != null) {
            android.util.Log.d("VoiceRoomRepository", "Cleaning up previous room channel...")
            try {
                leaveRoom()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                android.util.Log.e("VoiceRoomRepository", "Warning during cleanup: ${e.message}")
                crashReporter.recordException(
                    throwable = e,
                    extra = currentMetricAttributes(roomId = roomId)
                )
            }
        }

        if (!interactiveMediaGate.acquire(conectate.com.core.media.InteractiveMediaKind.VOICE_ROOM)) {
            val message = interactiveMediaGate.conflictMessage()
            pendingConnectMetricName = null
            pendingConnectStartedAtMs = null
            updateConnectionState(VoiceConnectionState.ERROR, message)
            throw IllegalStateException(message)
        }
        try {
            roomCues.start(userId, signalRoom)
            activeRoomId = signalRoom
            activeRoomPassword = roomPassword?.takeIf { it.isNotBlank() }
            desiredSelfMuted = joinMuted
            val room = resolvedRoom?.takeIf { it.id.equals(roomId, ignoreCase = true) }
                ?: getRoomById(roomLookupId).getOrThrow()
            joinMuted = joinMuted || !room.groupId.isNullOrBlank()
            desiredSelfMuted = joinMuted
            lastLocalMuteChangeAtMs = 0L
            _currentRoom.value = normalizeRoomForUi(room)

            // Seed self with initial role BEFORE evaluating canCurrentUserPublishMedia()
            // so stage speakers/moderators and audience members configure audio accurately.
            val self = conectate.com.data.model.VoiceParticipant(
                id = userId,
                name = displayName,
                avatarUrl = avatarUrl,
                isMuted = joinMuted,
                role = initialVoiceParticipantRole(room, userId),
                socketId = userId
            )
            _currentParticipants.value = listOf(self)

            // v21.0: Reverting seamless re-entry due to "Zombie Session" issues (Audio/Chat loss).
            // We will fallback to a clean reconnection cycle to safeguard functionality.
            // If we are already connected to this room, we MUST leave first to ensure a fresh, valid socket ID.
            
            // Singularity Strike: Hard Reset connection ONLY if valid re-entry not detected
            try {
                if (webRTCManager == null) {
                    android.util.Log.i("VoiceRoomRepository", "Creating NEW WebRTCManager instance")
                    initializeWebRTC(userId)
                } else {
                    android.util.Log.w("VoiceRoomRepository", "♻️ DIFFERENT SESSION OR STALE: Forcing media engine REBIRTH")
                    webRTCManager?.hardResetAwait()
                }
                
                webRTCManager?.ensureLocalTracks() // v7.2.5: Recreate tracks if disposed
                webRTCManager?.setRemoteAudioPlaybackEnabled(true)
                // Removed setCurrentUser with empty socketId to avoid race condition with isPolite

                val canPublishOnJoin = canCurrentUserPublishMedia(_currentRoom.value, _currentParticipants.value)
                prepareVoiceAudioSession(forceMicUnmute = !joinMuted && canPublishOnJoin)
                webRTCManager?.setAudioEnabled(!joinMuted && canPublishOnJoin)
                android.util.Log.d("VoiceRoomRepository", "✅ Audio mode set to COMM + Focus Requested")
            } catch (e: Exception) {
                android.util.Log.e("VoiceRoomRepository", "❌ WebRTC Re-init failed: ${e.message}")
                crashReporter.recordException(
                    throwable = e,
                    extra = currentMetricAttributes(roomId = roomId)
                )
                appMetrics.recordFailure(
                    metric = "voice_room_join_reinit",
                    throwable = e,
                    attributes = currentMetricAttributes(roomId = roomId)
                )
            }

            // Signaling persists admission with the authenticated user, password
            // and actual socket ID before emitting room-joined. Do not register a
            // provisional REST socket and repeat the same admission on connect.
            // CONNECTED remains gated by room-joined; denied access remains ERROR.
            if (!authService.isLocalFallbackSession() || !localFallbackApiClient.isConfigured) {
                try {
                    android.util.Log.i("VoiceRoomRepository", "⚡ Subscribing to Supabase Realtime: room:$roomId")
                    roomChannel = supabaseConfig.client.channel("room:$roomId")
                    roomChannel?.let {
                        supabaseConfig.subscribeRealtimeChannel(
                            channel = it,
                            reason = "voice-room-$roomId"
                        )
                    }
                } catch (e: Exception) {
                    android.util.Log.e("VoiceRoomRepository", "⚠️ Supabase Realtime Subscription Error (Proceeding anyway): ${e.message}")
                }
            }
            
            setupSocketSignaling(signalRoom, userId, displayName, avatarUrl)

            // Reuse the room already resolved for admission instead of a third HTTP read.
            _currentRoom.value?.let { r ->
                if (r.isCinemaMode) {
                    _cinemaState.value = CinemaState(
                        isCinemaMode = true,
                        videoUrl = r.currentVideoUrl,
                        videoTitle = r.currentVideoTitle,
                        isPlaying = r.isPlaying,
                        currentPosition = r.currentPosition
                    )
                }
            }
            startVoiceForegroundService(_currentRoom.value, signalRoom)
            android.util.Log.w("VoiceRoomRepository", "📍 joinRoom END: Setup complete")
        } catch (e: Exception) {
            android.util.Log.e("VoiceRoomRepository", "❌ CRITICAL error joining room", e)
            leaveRoom()
            if (e is CancellationException) throw e
            updateConnectionState(
                VoiceConnectionState.ERROR,
                e.message?.takeIf { it.isNotBlank() } ?: "No pudimos abrir esta sala de voz."
            )
            crashReporter.recordException(
                throwable = e,
                extra = currentMetricAttributes(roomId = roomId)
            )
            appMetrics.recordFailure(
                metric = "voice_room_join",
                throwable = e,
                attributes = currentMetricAttributes(roomId = roomId)
            )
        }
    }

    @Synchronized
    private fun setupSocketSignaling(
        roomId: String, userId: String, name: String, avatarUrl: String?,
        pollingFallback: Boolean = false,
    ) {
        fun isCurrentSession() = isCurrentMediaSignalingSession(
            roomId, activeRoomId, userId, authService.getCurrentUserId(),
        )
        if (!isCurrentSession()) return
        try {
            // v7.2.4: Strict Socket Purge - Ensure old socket is completely dead before creating new one
            socket?.let {
                android.util.Log.d("VoiceRoomRepository", "🔌 Purging old socket listeners and disconnecting...")
                it.off()
                it.disconnect()
            }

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
                attachSignalingAffinity("voice", roomId)
                attachBearerToken(authService.getAccessToken())
            }
            val endpointBaseUrl = conectate.com.data.localfallback.RuntimeBackendEndpoint.baseUrl
            val signalingEndpoint = SIGNALING_URL
            android.util.Log.i("VoiceRoomRepository", "🔌 Initializing Socket.io for: $signalingEndpoint")
            val createdSocket = IO.socket(signalingEndpoint, options)
            admittedMediaSocketId = null
            socket = createdSocket
            fun isCurrentAttempt() = socket === createdSocket && isCurrentSession()
            fun canExchangeMedia() = isCurrentAttempt() && isAdmittedMediaSocket(createdSocket)

            createdSocket.on(Socket.EVENT_CONNECT) {
                if (!isCurrentAttempt()) return@on
                val sid = createdSocket.id()?.takeIf(String::isNotBlank) ?: return@on
                admittedMediaSocketId = null
                android.util.Log.w("VoiceRoomRepository", "✅ SIGNALING CONNECTED: $sid. Joining room: $roomId")
                reconnectFailureCount = 0
                updateConnectionState(VoiceConnectionState.CONNECTING)

                // IDENTITY DIAGNOSTIC: Verify userId matches current authenticated user
                val authCurrentId = authService.getCurrentUserId().orEmpty()
                android.util.Log.w("IDENTITY", "=== VOICE JOIN-ROOM IDENTITY CHECK ===")
                android.util.Log.w("IDENTITY", "  socketId       = $sid")
                android.util.Log.w("IDENTITY", "  roomId         = $roomId")
                android.util.Log.w("IDENTITY", "  claimedUserId  = ${userId.trim()} (param passed to connectSocket)")
                android.util.Log.w("IDENTITY", "  authCurrentId  = $authCurrentId (from authService.getCurrentUserId)")
                if (userId.trim() != authCurrentId && authCurrentId.isNotBlank()) {
                    android.util.Log.e("IDENTITY", "⚠️ VOICE MISMATCH! claimedUserId != authCurrentId. Possible stale session. Clear app data and re-login!")
                }

                val manager = webRTCManager
                val joinRoom: () -> Unit = join@{
                    if (!isCurrentAttempt() || !createdSocket.connected() || createdSocket.id() != sid) return@join
                    // The server sends the participant snapshot after this request.
                    createdSocket.emit("join-room", org.json.JSONObject().apply {
                        put("roomId", roomId.trim())
                        put("userId", userId.trim())
                        put("name", name)
                        put("avatarUrl", avatarUrl ?: "")
                        put("isMuted", isSelfMuted())
                        activeRoomPassword?.let { put("password", it) }
                    })
                    android.util.Log.i("VoiceRoomRepository", "📤 join-room EMITTED for room=$roomId sid=$sid")
                }
                if (manager == null) joinRoom() else manager.bindVoiceSignalingSocket(userId, sid, joinRoom)

                try {
                    manager?.refreshManagedIceServers(force = true)
                    manager?.ensureLocalTracks()
                    manager?.setRemoteAudioPlaybackEnabled(true)
                    val muted = isSelfMuted()
                    prepareVoiceAudioSession(forceMicUnmute = !muted && canCurrentUserPublishMedia())
                    manager?.setAudioEnabled(!muted && canCurrentUserPublishMedia())
                } catch (e: Exception) {
                    android.util.Log.e("VoiceRoomRepository", "❌ WebRTC/audio setup failed during room connection", e)
                    crashReporter.recordException(
                        throwable = e,
                        extra = currentMetricAttributes(roomId = roomId)
                    )
                }
                
                // Merge self with updated Socket ID
                _currentParticipants.update { current ->
                    var self = current.find { it.id.equals(userId, ignoreCase = true) }
                        ?: conectate.com.data.model.VoiceParticipant(
                            id = userId,
                            name = name,
                            isMuted = desiredSelfMuted,
                            socketId = sid
                        )
                    (current.filterNot { it.id.equals(userId, ignoreCase = true) } + self.copy(socketId = sid)).distinctBy { it.socketId }
                }
                refreshParticipantAliases()
            }

            createdSocket.on("voice-stage-state") { args ->
                if (!isCurrentAttempt()) return@on
                val data = extractJsonPayload(args) ?: return@on
                if (!data.optString("roomId").trim().equals(roomId, ignoreCase = true)) return@on
                _currentParticipants.update { current ->
                    applyVoiceAdmissionState(
                        participants = current,
                        selfId = userId,
                        role = data.optString("role"),
                        serverMuted = data.optBoolean("isMuted", true),
                        handRaised = data.optBoolean("handRaised", false),
                        locallyMuted = desiredSelfMuted,
                    )
                }
                if (!canCurrentUserPublishMedia()) {
                    desiredSelfMuted = true
                    webRTCManager?.setAudioEnabled(false)
                    if (_currentVideoMode.value != VideoMode.NONE) stopVideo()
                } else {
                    val effectiveMuted = isSelfMuted()
                    desiredSelfMuted = effectiveMuted
                    webRTCManager?.setAudioEnabled(!effectiveMuted)
                }
                updateVoiceForegroundService()
            }

            createdSocket.on("room-joined") { args ->
                if (!isCurrentAttempt()) return@on
                val data = extractJsonPayload(args) ?: return@on
                if (!data.optString("roomId").trim().equals(roomId, ignoreCase = true)) return@on
                val admittedId = createdSocket.id()?.takeIf(String::isNotBlank) ?: return@on
                if (!createdSocket.connected() || data.optString("socketId") != admittedId) return@on
                admittedMediaSocketId = admittedId
                pendingConnectStartedAtMs?.let { startedAt ->
                    appMetrics.recordLatency(
                        metric = pendingConnectMetricName ?: "voice_room_connect",
                        durationMs = (android.os.SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0),
                        attributes = currentMetricAttributes(roomId = roomId)
                    )
                }
                pendingConnectMetricName = null
                pendingConnectStartedAtMs = null
                updateConnectionState(VoiceConnectionState.CONNECTED)
                roomCues.connected(isSelfMuted())
                flushPendingRoomSocketEvents(roomId)
                if (_captionsEnabled.value) {
                    emitCaptionConsent(roomId, userId, enabled = true)
                }
                restoreActiveSession("room_joined")
            }

            createdSocket.on("room-join-error") { args ->
                if (!isCurrentAttempt()) return@on
                val data = extractJsonPayload(args)
                val message = data?.optString("error")?.trim().orEmpty()
                    .ifBlank { "El servidor rechazó el acceso a esta sala de voz." }
                updateConnectionState(VoiceConnectionState.ERROR, message)
                createdSocket.disconnect()
            }

            createdSocket.on(Socket.EVENT_CONNECT_ERROR) { args ->
                if (!isCurrentAttempt()) return@on
                if (!transportPlan.usesPollingFallback) {
                    if (fallback.claim(isCurrentAttempt())) {
                        scope.launch {
                            synchronized(this@VoiceRoomRepository) {
                                if (isCurrentAttempt()) {
                                    android.util.Log.i("VoiceRoomRepository", "Direct voice socket failed; trying polling fallback")
                                    // Membership and the media engine stay intact during transport replacement.
                                    setupSocketSignaling(roomId, userId, name, avatarUrl, pollingFallback = true)
                                }
                            }
                        }
                    }
                    return@on
                }
                val errorMessage = args.firstOrNull()?.toString().orEmpty().ifBlank { "Socket connect error" }
                android.util.Log.e("VoiceRoomRepository", "❌ Socket connect error: $errorMessage")
                recoverSocketAfterEndpointFailure(
                    failedSocket = createdSocket,
                    failedBaseUrl = endpointBaseUrl,
                    failedSignalingEndpoint = signalingEndpoint,
                    roomId = roomId,
                    userId = userId,
                    name = name,
                    avatarUrl = avatarUrl
                )
                reconnectFailureCount += 1
                updateConnectionState(VoiceConnectionState.RECONNECTING)
                var error = IllegalStateException(errorMessage)
                appMetrics.recordFailure(
                    metric = "voice_socket_connect_error",
                    throwable = error,
                    attributes = currentMetricAttributes(roomId = roomId)
                )
            }

            createdSocket.on(Socket.EVENT_DISCONNECT) {
                if (!isCurrentAttempt()) return@on
                admittedMediaSocketId = null
                android.util.Log.e("VoiceRoomRepository", "🔌 SIGNALING DISCONNECTED")
                if (!activeRoomId.isNullOrBlank()) {
                    updateConnectionState(VoiceConnectionState.RECONNECTING)
                    appMetrics.incrementCounter(
                        metric = "voice_socket_disconnect",
                        attributes = currentMetricAttributes(roomId = roomId)
                    )
                }
            }

            socket?.on("user-joined") { args ->
                if (!canExchangeMedia()) return@on
                var data = extractJsonPayload(args) ?: return@on
                var sid = data.optString("socketId").trim()
                var uid = data.optString("userId").trim()
                if (sid.isBlank() || uid.isBlank()) return@on
                val selfId = authService.getCurrentUserId()?.trim().orEmpty()
                if (uid.equals(selfId, ignoreCase = true) || sid == createdSocket.id()) {
                    android.util.Log.w("VoiceRoomRepository", "Ignoring self user-joined event for $uid via $sid")
                    return@on
                }
                val displayName = data.optString("name", "Invitado")
                roomCues.joined(conectate.com.data.voice.CueParticipant(uid, sid, if (data.has("isMuted")) data.optBoolean("isMuted") else null))
                android.util.Log.i("VoiceRoomRepository", "👤 Remote User Joined: $displayName ($uid) via $sid")
                
                _currentParticipants.update { current ->
                    var p = conectate.com.data.model.VoiceParticipant(
                        id = uid, 
                        name = displayName, 
                        avatarUrl = data.optString("avatarUrl"), 
                        role = normalizedVoiceParticipantRole(data.optString("role")),
                        handRaised = data.optBoolean("handRaised", false),
                        socketId = sid,
                        isMuted = data.optBoolean("isMuted", true)
                    )
                    (current.filterNot { it.socketId == sid || it.id.equals(uid, ignoreCase = true) } + p).distinctBy { it.socketId }
                }
                refreshParticipantAliases()
                
                webRTCManager?.onUserJoined(sid, uid)

                // v5.0 SINGULARITY: 3-Pulse Resonance
                // Ensures newcomer sees our media even if connection is settling
                if (_currentVideoMode.value != VideoMode.NONE) {
                    android.util.Log.d("VoiceRoomRepository", "Resonance Pulse scheduled for newcomer: $sid")
                    broadcastCurrentMediaState(repeatCount = 3, intervalMs = 1000)
                    reinforceVideoPublishing()
                }
            }
            
            socket?.on("user-left") { args ->
                if (!canExchangeMedia()) return@on
                var socketId = extractSocketIdPayload(args)
                if (socketId.isBlank()) return@on
                android.util.Log.d("VoiceRoomRepository", "Socket user-left: $socketId")
                
                roomCues.left(socketId)
                // v7.2-MVP: Host Disconnect Safety
                val leavingParticipant = _currentParticipants.value.find { it.socketId == socketId }
                leavingParticipant?.id?.trim()?.lowercase()?.takeIf(String::isNotBlank)?.let { leavingUserId ->
                    _captionConsentUserIds.update { it - leavingUserId }
                }
                scope.launch {
                    var room = activeRoomId?.let { getRoomById(it).getOrNull() }
                    if (room != null && leavingParticipant?.id == room.creatorId) {
                        android.util.Log.i("VoiceRoomRepo", "Host left. Closing cinema.")
                        emitCinemaState(room.id, CinemaState(isCinemaMode = false))
                    }
                }

                val currentList = _currentParticipants.value.toMutableList()
                currentList.removeIf { it.socketId == socketId }
                _currentParticipants.value = currentList
                refreshParticipantAliases()
                
                // CRITICAL: Clean up
                webRTCManager?.onUserLeft(socketId)
            }

            socket?.on("current-participants") { args ->
                if (!canExchangeMedia()) return@on
                val participantsJson = args.firstOrNull() as? org.json.JSONArray ?: return@on
                android.util.Log.i("VoiceRoomRepository", "📋 Received Participant List: ${participantsJson.length()} users in room $roomId")
                
                val selfId = authService.getCurrentUserId()
                val current = _currentParticipants.value
                val selfParticipant = current.firstOrNull { it.id.equals(selfId, ignoreCase = true) }
                val remoteParticipants = mutableListOf<conectate.com.data.model.VoiceParticipant>()
                val remoteSocketIds = mutableSetOf<String>()
                val rebuiltSharingStates = mutableMapOf<String, Pair<Boolean, Boolean>>()
                val rebuiltCaptionConsentUserIds = mutableSetOf<String>()
                val authoritativeRemoteSockets = mutableListOf<Pair<String, String>>()

                for (i in 0 until participantsJson.length()) {
                    var p = participantsJson.optJSONObject(i) ?: continue
                    var sid = p.optString("socketId").trim()
                    var uid = p.optString("userId").trim()
                    if (sid.isBlank() || uid.isBlank()) continue
                    val participantName = p.optString("name", "Invitado")

                    if (!uid.equals(selfId, ignoreCase = true)) {
                        remoteSocketIds += sid
                        remoteParticipants += conectate.com.data.model.VoiceParticipant(
                            id = uid,
                            name = participantName,
                            avatarUrl = p.optString("avatarUrl"),
                            role = normalizedVoiceParticipantRole(p.optString("role")),
                            isMuted = p.optBoolean("isMuted", true),
                            handRaised = p.optBoolean("handRaised", false),
                            socketId = sid
                        )

                        val sharingState = p.optBoolean("isCameraSharing", false) to
                            p.optBoolean("isScreenSharing", false)
                        rebuiltSharingStates[sid.trim()] = sharingState
                        rebuiltSharingStates[uid.trim().lowercase()] = sharingState
                        if (p.optBoolean("captionsEnabled", false)) {
                            rebuiltCaptionConsentUserIds += uid.lowercase()
                        }

                        authoritativeRemoteSockets += sid to uid
                    }
                }

                _sharingStates.value = rebuiltSharingStates
                if (_captionsEnabled.value) {
                    selfId?.trim()?.lowercase()?.takeIf(String::isNotBlank)?.let {
                        rebuiltCaptionConsentUserIds += it
                    }
                }
                _captionConsentUserIds.value = rebuiltCaptionConsentUserIds
                _currentParticipants.value = buildList {
                    selfParticipant?.let(::add)
                    addAll(
                        remoteParticipants.distinctBy { participant ->
                            participant.id.trim().lowercase().ifBlank { participant.socketId.trim() }
                        }
                    )
                }
                roomCues.baseline(remoteParticipants.map { conectate.com.data.voice.CueParticipant(it.id, it.socketId, it.isMuted) })
                refreshParticipantAliases()
                current
                    .asSequence()
                    .filter { participant -> participant.id != selfId }
                    .map { participant -> participant.socketId.trim() }
                    .filter { socketId -> socketId.isNotBlank() && socketId !in remoteSocketIds }
                    .forEach { staleSocketId -> webRTCManager?.onUserLeft(staleSocketId) }
                // Visibility in the REST participant list does not mean a
                // PeerConnection already exists. The REST join can win the
                // race against Socket.IO's current-participants event, which
                // previously skipped negotiation entirely and left two users
                // visible but with no audio, camera or screen stream. This is
                // safe to call for every authoritative remote participant:
                // WebRTCManager reuses an existing peer connection.
                authoritativeRemoteSockets.forEach { (sid, uid) ->
                    webRTCManager?.onUserJoined(sid, uid)
                }
                flushPendingRoomSocketEvents(roomId)
            }

            socket?.on("media-status") { args ->
                var data = extractJsonPayload(args) ?: return@on
                var sid = when {
                    args.size > 1 && args[1] is String -> args[1] as String
                    data.has("socketId") -> data.optString("socketId", "")
                    data.has("sender") -> data.optString("sender", "")
                    data.has("userId") -> {
                        var senderUserId = data.optString("userId", "")
                        _currentParticipants.value.firstOrNull { it.id == senderUserId }?.socketId.orEmpty()
                    }
                    else -> ""
                }
                val senderUserId = data.optString("userId", "").trim()
                if (sid.isNotBlank() || senderUserId.isNotBlank()) {
                    val isCamera = data.optBoolean("isCameraSharing", false)
                    var isScreen = data.optBoolean("isScreenSharing", false)
                    val resolvedSocketId = sid.ifBlank {
                        _currentParticipants.value.firstOrNull { it.id == senderUserId }?.socketId.orEmpty()
                    }

                    updateSharingState(
                        socketId = resolvedSocketId,
                        userId = senderUserId,
                        isCameraSharing = isCamera,
                        isScreenSharing = isScreen
                    )
                    android.util.Log.d("VoiceRoomRepository", "🎥 Media status update for ${resolvedSocketId.ifBlank { senderUserId }}: cam=$isCamera, screen=$isScreen")
                }
            }

            socket?.on("mute-state") { args ->
                if (!isCurrentAttempt()) return@on
                var data = extractJsonPayload(args) ?: return@on
                var uid = data.optString("userId").trim()
                if (uid.isBlank()) return@on
                var isMuted = data.optBoolean("isMuted", false)
                android.util.Log.d("VoiceRoomRepository", "🔇 Remote Mute State ($uid): $isMuted")
                if (data.optString("roomId").isNotBlank() && !data.optString("roomId").equals(roomId, ignoreCase = true)) return@on
                val selfId = authService.getCurrentUserId()?.trim().orEmpty()
                val isSelf = selfId.isNotBlank() && uid.equals(selfId, ignoreCase = true)
                val effectiveMuted = if (isSelf && !canCurrentUserPublishMedia()) true else isMuted
                roomCues.muted(uid, effectiveMuted)
                
                _currentParticipants.update { current ->
                    current.map { if (it.id.equals(uid, ignoreCase = true)) it.copy(isMuted = effectiveMuted) else it }
                }
                if (isSelf) {
                    desiredSelfMuted = effectiveMuted
                    webRTCManager?.setAudioEnabled(!effectiveMuted && canCurrentUserPublishMedia())
                    updateVoiceForegroundService()
                }
            }

            socket?.on("offer") { args ->
                if (!canExchangeMedia()) return@on
                var data = extractJsonPayload(args) ?: return@on
                val senderSocketId = data.optString("sender").trim()
                if (senderSocketId.isBlank()) return@on
                // CRITICAL FIX: Read userId directly from payload to avoid race condition with participant list
                var senderUserId = if (data.has("userId")) data.optString("userId") else {
                    _currentParticipants.value.find { it.socketId == senderSocketId }?.id ?: ""
                }
                val offerSdp = data.optJSONObject("offer")?.optString("sdp").orEmpty()
                if (offerSdp.isBlank()) return@on
                webRTCManager?.onOfferReceived(senderSocketId, senderUserId, offerSdp)
            }

            socket?.on("answer") { args ->
                if (!canExchangeMedia()) return@on
                var data = extractJsonPayload(args) ?: return@on
                var sender = data.optString("sender").trim()
                if (sender.isBlank()) return@on
                var senderUserId = if (data.has("userId")) data.optString("userId") else {
                    _currentParticipants.value.find { it.socketId == sender }?.id ?: ""
                }
                val answerSdp = data.optJSONObject("answer")?.optString("sdp").orEmpty()
                if (answerSdp.isBlank()) return@on
                webRTCManager?.onAnswerReceived(sender, answerSdp, senderUserId)
            }

            socket?.on("ice-candidate") { args ->
                if (!canExchangeMedia()) return@on
                var data = extractJsonPayload(args) ?: return@on
                var sender = data.optString("sender").trim()
                if (sender.isBlank()) return@on
                var senderUserId = if (data.has("userId")) data.optString("userId") else {
                    _currentParticipants.value.find { it.socketId == sender }?.id ?: ""
                }
                val candidate = data.optJSONObject("candidate") ?: return@on
                webRTCManager?.onIceCandidateReceived(sender, candidate, senderUserId)
            }

            socket?.on("chat-message") { args ->
                 if(!isCurrentAttempt())return@on
                 var data = extractJsonPayload(args) ?: return@on
                 if (!data.optString("roomId").equals(roomId, true)) return@on
                 var userIdPayload = data.optString("userId").trim()
                 val userNamePayload = data.optString("userName").trim()
                 val textPayload = data.optString("text").trim()
                 if (userIdPayload.isBlank() || textPayload.isBlank()) return@on
                 val msg = conectate.com.presentation.voicerooms.ChatMessage(
                    id = data.optString("id").ifBlank { System.currentTimeMillis().toString() },
                    userId = userIdPayload,
                    userName = userNamePayload.ifBlank { "Usuario" },
                    text = textPayload,
                    timestamp = data.optLong("timestamp", System.currentTimeMillis()),
                    imageData = data.optString("imageData").takeIf { conectate.com.presentation.voicerooms.RoomChatPhoto.bytes(it) != null },
                    expiresAt = data.optLong("expiresAt",System.currentTimeMillis()+conectate.com.presentation.voicerooms.ROOM_CHAT_TTL_MS).coerceAtMost(System.currentTimeMillis()+conectate.com.presentation.voicerooms.ROOM_CHAT_TTL_MS),
                    roomId=roomId
                )
                scope.launch { _incomingMessages.emit(msg) }
            }
            socket?.on("chat-message-deleted") { args ->
                if(!isCurrentAttempt())return@on
                val data=extractJsonPayload(args)?:return@on
                if(!data.optString("roomId").equals(roomId,true))return@on
                val id=data.optString("id");val author=data.optString("userId")
                if(id.isNotBlank()&&author.isNotBlank())scope.launch { _deletedRoomMessages.emit(Triple(roomId,author,id)) }
            }

            socket?.on("reaction") { args ->
                var data = extractJsonPayload(args) ?: return@on
                var userIdPayload = data.optString("userId").trim()
                val emojiPayload = data.optString("emoji").trim()
                if (userIdPayload.isBlank() || emojiPayload.isBlank()) return@on
                val reaction = conectate.com.presentation.voicerooms.ReactionEvent(
                    id = data.optString("reactionId", data.optString("id", "")),
                    userId = userIdPayload,
                    emoji = emojiPayload,
                    timestamp = data.optLong("timestamp", System.currentTimeMillis())
                )
                scope.launch { _incomingReactions.emit(reaction) }
            }

            socket?.on("caption-consent") { args ->
                val data = extractJsonPayload(args) ?: return@on
                val captionUserId = data.optString("userId").trim().lowercase()
                if (captionUserId.isBlank()) return@on
                if (data.optBoolean("enabled", false)) {
                    _captionConsentUserIds.update { it + captionUserId }
                } else {
                    _captionConsentUserIds.update { it - captionUserId }
                }
            }

            socket?.on("live-caption") { args ->
                val data = extractJsonPayload(args) ?: return@on
                val captionId = data.optString("id").trim()
                val captionUserId = data.optString("userId").trim()
                val captionText = data.optString("text").replace(Regex("\\s+"), " ").trim().take(500)
                if (captionId.isBlank() || captionUserId.isBlank() || captionText.isBlank()) return@on
                applyIncomingCaption(
                    VoiceCaption(
                        id = captionId,
                        userId = captionUserId,
                        userName = data.optString("userName", "Usuario").trim().ifBlank { "Usuario" },
                        text = captionText,
                        isFinal = data.optBoolean("isFinal", false),
                        timestamp = data.optLong("timestamp", System.currentTimeMillis())
                    )
                )
            }

            socket?.on("caption-error") { args ->
                val data = extractJsonPayload(args) ?: return@on
                val message = when (data.optString("error")) {
                    "VOICE_CAPTION_CONSENT_REQUIRED" ->
                        "Activa y acepta los subtítulos antes de compartir texto."
                    "VOICE_CAPTION_PUBLISH_DENIED" ->
                        "Necesitas permiso para hablar antes de usar subtítulos."
                    else -> "No se pudieron continuar los subtítulos."
                }
                disableCaptionsInternal(announce = false)
                _captionError.value = message
            }

            socket?.on("voice-summary-result") { args ->
                val data = extractJsonPayload(args) ?: return@on
                val resultRoomId = data.optString("roomId").trim()
                if (!resultRoomId.equals(activeRoomId, ignoreCase = true)) return@on
                val bulletsJson = data.optJSONArray("bullets") ?: JSONArray()
                val bullets = buildList {
                    for (index in 0 until bulletsJson.length()) {
                        bulletsJson.optString(index)
                            .replace(Regex("\\s+"), " ")
                            .trim()
                            .take(560)
                            .takeIf(String::isNotBlank)
                            ?.let(::add)
                    }
                }
                _isVoiceSummaryLoading.value = false
                _voiceSummaryError.value = null
                _voiceSummary.value = VoiceRoomSummary(
                    roomId = resultRoomId,
                    bullets = bullets,
                    segmentCount = data.optInt("segmentCount", bullets.size),
                    participantCount = data.optInt("participantCount", 0),
                    generatedAt = data.optLong("generatedAt", System.currentTimeMillis()),
                    isExtractive = data.optString("kind") == "extractive"
                )
            }

            socket?.on("voice-summary-error") { args ->
                val data = extractJsonPayload(args) ?: return@on
                _isVoiceSummaryLoading.value = false
                _voiceSummary.value = null
                _voiceSummaryError.value = when (data.optString("error")) {
                    "VOICE_SUMMARY_ACCEPTANCE_REQUIRED" ->
                        "Debes aceptar el uso del texto temporal antes de solicitar el resumen."
                    "VOICE_SUMMARY_NOT_AVAILABLE" ->
                        "Aún no hay suficientes subtítulos finales para crear un resumen."
                    "VOICE_SUMMARY_RATE_LIMITED" ->
                        "Espera unos segundos antes de solicitar otro resumen."
                    else -> "No se pudo preparar el resumen de esta sala."
                }
            }

            socket?.on("speaking-status") { args ->
                var data = extractJsonPayload(args) ?: return@on
                val speakerId = data.optString("userId").trim()
                if (speakerId.isBlank()) return@on
                var isSpeaking = data.optBoolean("isSpeaking", false)
                _currentParticipants.value = _currentParticipants.value.map {
                    if (it.id == speakerId) it.copy(isSpeaking = isSpeaking) else it
                }
            }

            socket?.on("cinema-state") { args ->
                var data = extractJsonPayload(args) ?: return@on
                var state = CinemaState(
                    isCinemaMode = data.optBoolean("isCinemaMode", false),
                    videoUrl = if (data.has("videoUrl")) data.getString("videoUrl") else null,
                    videoTitle = if (data.has("videoTitle")) data.getString("videoTitle") else null,
                    isPlaying = if (data.has("isPlaying")) data.optBoolean("isPlaying", false) else false,
                    currentPosition = if (data.has("currentPosition")) data.optLong("currentPosition", 0L) else 0L
                )
                scope.launch { _cinemaState.value = state }
            }

            socket?.on("cinema-sync") { args ->
                var data = extractJsonPayload(args) ?: return@on
                var sync = CinemaSyncEvent(
                    isPlaying = data.optBoolean("isPlaying", false),
                    currentPosition = data.optLong("currentPosition", 0L)
                )
                scope.launch { _cinemaSync.emit(sync) }
            }



            socket?.on("link-resolved") { args ->
                var data = extractJsonPayload(args) ?: return@on
                val reqId = data.optString("requestId").trim()
                if (reqId.isBlank()) return@on
                val deferred = pendingResolutions.remove(reqId)
                if (deferred != null) {
                    if (data.has("error")) {
                         deferred.complete(CinemaResolvedItem("", "", data.getString("error")))
                    } else {
                         val resolvedUrl = data.optString("stream_url").trim()
                         if (CinemaSourcePolicy.isResolvedPlaybackUrl(resolvedUrl)) {
                             deferred.complete(CinemaResolvedItem(
                                 url = resolvedUrl,
                                 title = data.optString("title", "Video")
                             ))
                         } else {
                             deferred.complete(CinemaResolvedItem("", "", "El servidor devolvió un enlace no permitido."))
                         }
                    }
                }
            }

            socket?.on("cinema-control") { args ->
                var data = extractJsonPayload(args) ?: return@on
                var sync = CinemaSyncEvent(
                    isPlaying = if (data.has("isPlaying")) data.optBoolean("isPlaying", true) else true,
                    currentPosition = data.optLong("position", 0L),
                    action = data.optString("action").ifBlank { null }
                )
                scope.launch { _cinemaSync.emit(sync) }
            }

            socket?.io()?.on(Manager.EVENT_RECONNECT_ATTEMPT) {
                if (!activeRoomId.isNullOrBlank()) {
                    reconnectFailureCount += 1
                    updateConnectionState(VoiceConnectionState.RECONNECTING)
                    appMetrics.incrementCounter(
                        metric = "voice_socket_reconnect_attempt",
                        attributes = currentMetricAttributes(roomId = roomId)
                    )
                }
            }

            socket?.io()?.on(Manager.EVENT_RECONNECT) {
                reconnectFailureCount = 0
                updateConnectionState(VoiceConnectionState.RECONNECTING)
                appMetrics.incrementCounter(
                    metric = "voice_socket_reconnect_success",
                    attributes = currentMetricAttributes(roomId = roomId)
                )
            }

            socket?.io()?.on(Manager.EVENT_RECONNECT_ERROR) { args ->
                var error = IllegalStateException(args.firstOrNull()?.toString().orEmpty().ifBlank { "Reconnect error" })
                appMetrics.recordFailure(
                    metric = "voice_socket_reconnect_error",
                    throwable = error,
                    attributes = currentMetricAttributes(roomId = roomId)
                )
                updateConnectionState(VoiceConnectionState.RECONNECTING)
            }

            socket?.io()?.on(Manager.EVENT_RECONNECT_FAILED) {
                var message = "No pudimos reconectar la sala de voz."
                updateConnectionState(VoiceConnectionState.ERROR, message)
                appMetrics.recordFailure(
                    metric = "voice_socket_reconnect_failed",
                    throwable = IllegalStateException(message),
                    attributes = currentMetricAttributes(roomId = roomId)
                )
            }

            socket?.connect()
        } catch (e: Exception) {
            android.util.Log.e("VoiceRoomRepository", "Failed to setup Socket.io", e)
            updateConnectionState(
                VoiceConnectionState.ERROR,
                e.message?.takeIf { it.isNotBlank() } ?: "No pudimos iniciar la señalización de voz."
            )
            crashReporter.recordException(
                throwable = e,
                extra = currentMetricAttributes(roomId = roomId)
            )
        }
    }

    private fun recoverSocketAfterEndpointFailure(
        failedSocket: Socket,
        failedBaseUrl: String,
        failedSignalingEndpoint: String,
        roomId: String,
        userId: String,
        name: String,
        avatarUrl: String?
    ) {
        if (socketEndpointRecoveryJob?.isActive == true) return
        socketEndpointRecoveryJob = scope.launch {
            try {
                val refreshed = conectate.com.data.localfallback.RuntimeBackendEndpoint
                    .refreshAfterEndpointFailure(failedBaseUrl)
                if (!refreshed || socket !== failedSocket || !isCurrentMediaSignalingSession(
                        roomId, activeRoomId, userId, authService.getCurrentUserId(),
                    )) return@launch
                val refreshedEndpoint = SIGNALING_URL
                if (refreshedEndpoint == failedSignalingEndpoint) return@launch
                android.util.Log.w(
                    "VoiceRoomRepository",
                    "Rebuilding voice socket after backend endpoint changed."
                )
                setupSocketSignaling(roomId, userId, name, avatarUrl)
            } finally {
                socketEndpointRecoveryJob = null
            }
        }
    }

    private fun updateMediaConnectionState(
        states: Map<String, org.webrtc.PeerConnection.IceConnectionState>
    ) {
        if (socket?.connected() != true) return
        val selfId = authService.getCurrentUserId()?.trim()?.lowercase().orEmpty()
        val hasRemoteParticipant = _currentParticipants.value.any { participant ->
            participant.id.trim().lowercase() != selfId
        }
        if (!hasRemoteParticipant) {
            mediaConnectionTimeoutJob?.cancel()
            return
        }

        val mediaConnected = states.values.any { state ->
            state == org.webrtc.PeerConnection.IceConnectionState.CONNECTED ||
                state == org.webrtc.PeerConnection.IceConnectionState.COMPLETED
        }
        if (mediaConnected) {
            mediaConnectionTimeoutJob?.cancel()
            mediaConnectionTimeoutJob = null
            updateConnectionState(VoiceConnectionState.CONNECTED)
            return
        }

        if (states.isNotEmpty()) {
            val failed = states.values.any { it == org.webrtc.PeerConnection.IceConnectionState.FAILED }
            updateConnectionState(
                if (failed) VoiceConnectionState.RECOVERING_AUDIO else VoiceConnectionState.CONNECTING
            )
        }
        if (mediaConnectionTimeoutJob?.isActive == true) return
        mediaConnectionTimeoutJob = scope.launch {
            delay(20_000)
            val latestStates = _peerConnectionStates.value.values
            val connected = latestStates.any { state ->
                state == org.webrtc.PeerConnection.IceConnectionState.CONNECTED ||
                    state == org.webrtc.PeerConnection.IceConnectionState.COMPLETED
            }
            if (!connected && socket?.connected() == true && activeRoomId != null) {
                updateConnectionState(
                    VoiceConnectionState.ERROR,
                    "La sala conectó, pero el audio no pudo atravesar la red. Intenta reconectar."
                )
            }
        }
    }

    private fun isAdmittedMediaSocket(current: Socket): Boolean {
        val admittedId = admittedMediaSocketId
        return admittedId != null && current.connected() && current.id() == admittedId
    }

    // Signaling Hooks called by Repository
    private fun initializeWebRTC(userId: String) {
        var events = object : conectate.com.data.webrtc.SignalingEvents {
            override fun onSendOffer(targetSocketId: String, offer: org.json.JSONObject) {
                var data = org.json.JSONObject().apply {
                    put("target", targetSocketId)
                    put("offer", offer)
                    put("userId", userId) // CRITICAL: Send ID for polite check
                }
                socket?.takeIf(::isAdmittedMediaSocket)?.emit("offer", data)
            }

            override fun onSendAnswer(targetSocketId: String, answer: org.json.JSONObject) {
                var data = org.json.JSONObject().apply {
                    put("target", targetSocketId)
                    put("answer", answer)
                    put("userId", userId)
                }
                socket?.takeIf(::isAdmittedMediaSocket)?.emit("answer", data)
            }

            override fun onSendIceCandidate(targetSocketId: String, candidate: org.json.JSONObject) {
                var data = org.json.JSONObject().apply {
                    put("target", targetSocketId)
                    put("candidate", candidate)
                    put("userId", userId)
                }
                socket?.takeIf(::isAdmittedMediaSocket)?.emit("ice-candidate", data)
            }
        }
        
        webRTCManager = WebRTCManager(
            context = context,
            signalingEvents = events,
            accessTokenProvider = { authService.getAccessToken() },
            initialAudioEnabled = !desiredSelfMuted,
            failureReporter = { metric, throwable ->
                appMetrics.recordFailure(
                    metric = metric,
                    throwable = throwable.takeIf { metric == "webrtc_init" },
                    attributes = currentMetricAttributes() +
                        ("errorType" to throwable::class.java.simpleName)
                )
            }
        )
        // INITIAL IDENTITY SET
        webRTCManager?.setCurrentUser(userId, "")
        webRTCManager?.refreshManagedIceServers()
        webRTCManager?.setSpeakerphoneOn(desiredSpeakerOn)
        
        // Collect video tracks
        scope.launch {
            webRTCManager?.remoteVideoTracks?.collect { tracks ->
                android.util.Log.d("VoiceRoomRepository", "Remote video tracks updated: Count=${tracks.size}, Keys=${tracks.keys}")
                _remoteVideoTracks.value = rekeyWithCurrentParticipants(tracks)
            }
        }
        
        scope.launch {
            webRTCManager?.localVideoTrack?.collect { track ->
                android.util.Log.d("VoiceRoomRepository", "Local video track updated: ${if(track != null) "ACTIVE" else "NULL"}")
                _localVideoTrack.value = track
            }
        }
        
        scope.launch {
            webRTCManager?.peerConnectionStates?.collect { states ->
                val mappedStates = rekeyWithCurrentParticipants(states)
                _peerConnectionStates.value = mappedStates
                updateMediaConnectionState(mappedStates)
            }
        }
        
        scope.launch {
            webRTCManager?.signalingStates?.collect { states ->
                _signalingStates.value = rekeyWithCurrentParticipants(states)
            }
        }

        scope.launch {
            webRTCManager?.debugInfo?.collect { info ->
                _debugInfo.value = rekeyWithCurrentParticipants(info)
            }
        }
    }

    fun toggleCameraSharing(isSharing: Boolean) {
        _currentVideoMode.value = if (isSharing) VideoMode.CAMERA else VideoMode.NONE
        emitCurrentMediaState()
    }

    fun toggleScreenSharing(isSharing: Boolean) {
        _currentVideoMode.value = if (isSharing) VideoMode.SCREEN else VideoMode.NONE
        emitCurrentMediaState()
    }

    fun startScreenCapture(intent: android.content.Intent) {
        if (!hasActiveSessionFor(activeRoomId ?: "")) return
        if (!canCurrentUserPublishMedia()) {
            _videoError.value = "El moderador debe darte la palabra antes de compartir pantalla."
            return
        }
        updateSharingState(socketId = currentSocketId(), userId = authService.getCurrentUserId(), isCameraSharing = false, isScreenSharing = true)
        appMetrics.incrementCounter(
            metric = "voice_video_transition",
            attributes = currentMetricAttributes(reason = "screen_share_start") + ("targetMode" to "screen")
        )
        prepareVoiceAudioSession(forceMicUnmute = !isSelfMuted() && canCurrentUserPublishMedia())
        updateVoiceForegroundService("screen")
        webRTCManager?.ensureLocalTracks()
        webRTCManager?.setAudioEnabled(!isSelfMuted() && canCurrentUserPublishMedia())
        val portrait = context.resources.displayMetrics.let { it.heightPixels > it.widthPixels }
        webRTCManager?.startVideo(
            isScreen = true,
            intent = intent,
            targetWidth = if (portrait) performanceProfile.voiceScreenHeight else performanceProfile.voiceScreenWidth,
            targetHeight = if (portrait) performanceProfile.voiceScreenWidth else performanceProfile.voiceScreenHeight,
            targetFps = performanceProfile.voiceScreenFps,
            onProjectionStopped = {
                if (_currentVideoMode.value == VideoMode.SCREEN) {
                    _currentVideoMode.value = VideoMode.NONE
                    webRTCManager?.stopVideo()
                    updateSharingState(
                        socketId = currentSocketId(),
                        userId = authService.getCurrentUserId(),
                        isCameraSharing = false,
                        isScreenSharing = false
                    )
                    _videoError.value = "La captura de pantalla se detuvo."
                    broadcastCurrentMediaState(repeatCount = 2, intervalMs = 250)
                }
            },
            onComplete = { started ->
                if (started) {
                    _currentVideoMode.value = VideoMode.SCREEN
                    webRTCManager?.setVideoSendEnabled(true, renegotiate = false)
                    broadcastCurrentMediaState(
                        repeatCount = if (performanceProfile.reduceMotion) 2 else 3,
                        intervalMs = 700
                    )
                    reinforceVideoPublishing()
                    reinforceAudioAfterVideoTransition("screen-share-start")
                } else {
                    _currentVideoMode.value = VideoMode.NONE
                    updateSharingState(
                        socketId = currentSocketId(),
                        userId = authService.getCurrentUserId(),
                        isCameraSharing = false,
                        isScreenSharing = false
                    )
                    _videoError.value = "No se pudo iniciar la captura de pantalla."
                    broadcastCurrentMediaState(repeatCount = 2, intervalMs = 250)
                }
            }
        )
    }

    fun startCameraCapture(isFront: Boolean = true) {
        if (!canCurrentUserPublishMedia()) {
            _videoError.value = "El moderador debe darte la palabra antes de activar la cámara."
            return
        }
        appMetrics.incrementCounter(
            metric = "voice_video_transition",
            attributes = currentMetricAttributes(reason = "camera_start") + ("targetMode" to "camera")
        )
        prepareVoiceAudioSession(forceMicUnmute = !isSelfMuted() && canCurrentUserPublishMedia())
        updateVoiceForegroundService("camera")
        webRTCManager?.ensureLocalTracks()
        webRTCManager?.setAudioEnabled(!isSelfMuted() && canCurrentUserPublishMedia())
        webRTCManager?.startVideo(
            isScreen = false,
            isFront = isFront,
            targetWidth = performanceProfile.voiceCameraWidth,
            targetHeight = performanceProfile.voiceCameraHeight,
            targetFps = performanceProfile.voiceCameraFps,
            onComplete = { started ->
                if (started) {
                    _currentVideoMode.value = VideoMode.CAMERA
                    updateSharingState(
                        socketId = currentSocketId(),
                        userId = authService.getCurrentUserId(),
                        isCameraSharing = true,
                        isScreenSharing = false
                    )
                    webRTCManager?.setVideoSendEnabled(true, renegotiate = false)
                    broadcastCurrentMediaState(
                        repeatCount = if (performanceProfile.reduceMotion) 2 else 3,
                        intervalMs = 700
                    )
                    reinforceVideoPublishing()
                    reinforceAudioAfterVideoTransition("camera-share-start")
                } else {
                    _currentVideoMode.value = VideoMode.NONE
                    updateSharingState(
                        socketId = currentSocketId(),
                        userId = authService.getCurrentUserId(),
                        isCameraSharing = false,
                        isScreenSharing = false
                    )
                    _videoError.value = "No se pudo iniciar la cámara."
                    broadcastCurrentMediaState(repeatCount = 2, intervalMs = 250)
                }
            }
        )
    }

    fun stopVideo() {
        android.util.Log.d("VoiceRoomRepo", "Stopping local video/screen share")
        appMetrics.incrementCounter(
            metric = "voice_video_transition",
            attributes = currentMetricAttributes(reason = "video_stop") + ("targetMode" to "none")
        )
        _currentVideoMode.value = VideoMode.NONE
        webRTCManager?.stopVideo()
        updateSharingState(
            socketId = currentSocketId(),
            userId = authService.getCurrentUserId(),
            isCameraSharing = false,
            isScreenSharing = false
        )
        broadcastCurrentMediaState(repeatCount = 2, intervalMs = 250)
        reinforceAudioAfterVideoTransition("video-stop")
    }

    @OptIn(ExperimentalCoroutinesApi::class)


    suspend fun leaveRoom(roomId: String? = null) = withContext(Dispatchers.IO + NonCancellable) {
        try {
            val actualRoomId = roomId ?: activeRoomId
            roomCues.stop(audible = true)
            android.util.Log.w("VoiceRoomRepository", "📍 leaveRoom START: $actualRoomId")
            audioRecoveryJob?.cancel()
            mediaConnectionTimeoutJob?.cancel()
            mediaConnectionTimeoutJob = null
            socketEndpointRecoveryJob?.cancel()
            socketEndpointRecoveryJob = null
            pendingConnectMetricName = null
            pendingConnectStartedAtMs = null
            reconnectFailureCount = 0
            isAudioSessionPrepared = false
            disableCaptionsInternal(announce = true)

            // Invalidate locally before waiting for HTTP: a late error must not rejoin
            // the room while the user is leaving it.
            synchronized(this@VoiceRoomRepository) {
                activeRoomId = null
                val closingSocket = socket
                socket = null
                admittedMediaSocketId = null
                closingSocket?.off()
                closingSocket?.disconnect()
            }

            if (!actualRoomId.isNullOrBlank() && authService.isLocalFallbackSession() && localFallbackApiClient.isConfigured) {
                authService.getAccessTokenAwait()?.let { token ->
                    localFallbackApiClient.leaveVoiceRoom(token, actualRoomId)
                }
            }

            roomChannel?.unsubscribe()
            roomChannel = null

            // 2. Clear WebRTC State Safely
            try {
                webRTCManager?.hardResetAwait()
            } catch (e: Exception) {
                android.util.Log.e("VoiceRoomRepository", "Error resetting WebRTC: ${e.message}")
            }

            // 3. Reset UI State
            _currentParticipants.value = emptyList()
            desiredSelfMuted = false
            lastLocalMuteChangeAtMs = 0L
            _remoteVideoTracks.value = emptyMap()
            _peerConnectionStates.value = emptyMap()
            _signalingStates.value = emptyMap()
            _sharingStates.value = emptyMap()
            _captionConsentUserIds.value = emptySet()
            _liveCaptions.value = emptyList()
            _captionError.value = null
            _voiceSummary.value = null
            _voiceSummaryError.value = null
            _isVoiceSummaryLoading.value = false
            _debugInfo.value = emptyMap()
            _currentVideoMode.value = VideoMode.NONE
            _localVideoTrack.value = null
            _cinemaState.value = null
            _cinemaSync.resetReplayCache()
            _currentRoom.value = null
            
            synchronized(pendingSocketRoomEvents) {
                pendingSocketRoomEvents.clear()
            }

            activeRoomId = null
            activeRoomPassword = null
            
            runCatching { refreshRooms() }.onFailure {
                android.util.Log.w("VoiceRoomRepository", "Could not refresh lobby after leaving room", it)
            }
            
            android.util.Log.w("VoiceRoomRepository", "📍 leaveRoom END: Cleanup complete")
        } catch (e: Exception) {
            android.util.Log.e("VoiceRoomRepository", "❌ CRITICAL error leaving room: ${e.message}")
            crashReporter.recordException(
                throwable = e,
                extra = currentMetricAttributes(roomId = roomId)
            )
        } finally {
            updateConnectionState(VoiceConnectionState.IDLE)
            stopVoiceForegroundService()
            interactiveMediaGate.release(conectate.com.core.media.InteractiveMediaKind.VOICE_ROOM, ::releaseVoiceAudioSession)
        }
    }

    fun toggleMute(isMuted: Boolean) {
        val currentUserId = authService.getCurrentUserId()?.trim().orEmpty()
        if (!isMuted && !canCurrentUserPublishMedia()) {
            desiredSelfMuted = true
            lastLocalMuteChangeAtMs = System.currentTimeMillis()
            _currentParticipants.value = _currentParticipants.value.map {
                if (it.id.equals(currentUserId, ignoreCase = true)) it.copy(isMuted = true) else it
            }
            webRTCManager?.setAudioEnabled(false)
            _lastConnectionError.value = "Solicita la palabra para activar el micrófono en este escenario."
            updateVoiceForegroundService()
            return
        }
        android.util.Log.d("VoiceRoomRepository", "🎤 NUCLEAR MUTE: $isMuted")
        roomCues.muted(currentUserId, isMuted)
        desiredSelfMuted = isMuted
        lastLocalMuteChangeAtMs = System.currentTimeMillis()
        
        // 1. Update Participants UI
        _currentParticipants.value = _currentParticipants.value.map { 
            if (it.id.equals(currentUserId, ignoreCase = true)) it.copy(isMuted = isMuted) else it
        }
        
        if (!isMuted) {
            prepareVoiceAudioSession(forceMicUnmute = true)
            webRTCManager?.ensureLocalTracks()
        }

        // 2. WebRTC Track Disable (without muting the whole device mic)
        webRTCManager?.setAudioEnabled(!isMuted)
        updateVoiceForegroundService()
        
        // 3. Broadcast mute state
        scope.launch {
             socket?.emit("mute-state", org.json.JSONObject().apply {
                put("roomId", activeRoomId ?: "")
                put("userId", authService.getCurrentUserId() ?: "")
                put("isMuted", isMuted)
             })
        }
    }
    


    fun getEglBaseContext(): org.webrtc.EglBase.Context? {
        return webRTCManager?.getEglBaseContext()
    }

    fun toggleSpeaker(on: Boolean) {
        desiredSpeakerOn = on
        interactiveMediaGate.withOwner(conectate.com.core.media.InteractiveMediaKind.VOICE_ROOM) {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (audioManager != null) {
                routeVoiceOutput(audioManager, on)
            }
            webRTCManager?.setSpeakerphoneOn(on)
        }
    }

    fun setParticipantVolume(socketId: String, volume: Double) {
        webRTCManager?.setAudioVolume(socketId, volume)
    }

    fun setSpeakingStatus(roomId: String, userId: String, isSpeaking: Boolean) {
        scope.launch {
            try {
                socket?.emit("speaking-status", org.json.JSONObject().apply {
                    put("roomId", roomId)
                    put("userId", userId)
                    put("isSpeaking", isSpeaking)
                })
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                android.util.Log.w("VoiceRoomRepository", "Could not publish speaking status", e)
            }
        }
    }



    private val roomDeletesInFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    suspend fun deleteRoom(roomId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val owner = authService.getCurrentUserId()?.trim()?.lowercase()
            ?: return@withContext Result.failure(Exception("Inicia sesión para continuar."))
        val id = roomId.trim().lowercase()
        val key = "$owner:$id"
        if (id.isBlank() || !roomDeletesInFlight.add(key)) return@withContext Result.failure(Exception("La eliminación ya está en curso."))
        val removed = _activeRooms.value.firstOrNull { it.id.equals(id, true) }
        fun sameAccount() = owner == authService.getCurrentUserId()?.trim()?.lowercase()
        var confirmed = false
        try {
            _activeRooms.update { current -> if (sameAccount()) current.filterNot { it.id.equals(id, true) } else current }
            if (authService.isLocalFallbackSession() && localFallbackApiClient.isConfigured) {
                val token = authService.getAccessTokenAwait()
                    ?: return@withContext Result.failure(Exception("Sesión Ubuntu no disponible."))
                currentCoroutineContext().ensureActive()
                if (!sameAccount()) throw CancellationException("Account changed before deleting the room")
                localFallbackApiClient.deleteVoiceRoom(token, id).getOrThrow()
            } else {
                supabaseConfig.client.postgrest["voice_rooms"].delete { filter { eq("id", id) } }
            }
            confirmed = true
            currentCoroutineContext().ensureActive()
            if (!sameAccount()) throw CancellationException("Account changed after deleting the room")
            if (activeRoomId?.equals(id, true) == true) {
                try { leaveRoom(roomId) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) { android.util.Log.w("VoiceRoomRepository", "Room deleted; local disconnection failed", error) }
            } else scope.launch { refreshRooms() }
            Result.success(Unit)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { Result.failure(error) }
        finally {
            if (!confirmed) _activeRooms.update { restoreFailedVoiceRoomDeletion(it, removed, owner, authService.getCurrentUserId()) }
            roomDeletesInFlight.remove(key)
        }
    }

    private suspend fun subscribeToVoiceRooms() {
        if (authService.isLocalFallbackModeEnabled()) {
            android.util.Log.d("VoiceRoomRepository", "Ubuntu mode: subscribing to voice-rooms:live with polling fallback.")
            val token = authService.getAccessTokenAwait()?.trim().orEmpty()
            if (token.isNotBlank()) {
                ubuntuRealtimeClient.updateAccessToken(token)
                ubuntuRealtimeClient.subscribe("voice-rooms:live")
            }
            coroutineScope {
                launch {
                    ubuntuRealtimeClient.events.collect { envelope ->
                        if (envelope.channel == "voice-rooms:live") {
                            refreshRooms()
                        }
                    }
                }
                launch {
                    while (isActive) {
                        delay(SYNC_PULSE_INTERVAL)
                        refreshRooms()
                    }
                }
            }
            return
        }
        var retryDelayMs = SUBSCRIPTION_RETRY_INITIAL_MS
        while (currentCoroutineContext().isActive) {
            var channel: RealtimeChannel? = null
            var shouldBackoff = false
            try {
                channel = supabaseConfig.client.channel("voice-rooms-global")
                val changes = channel.postgresChangeFlow<PostgresAction>(schema = "public") {
                    table = "voice_rooms"
                }

                supabaseConfig.subscribeRealtimeChannel(
                    channel = channel,
                    reason = "voice-rooms-global"
                )
                retryDelayMs = SUBSCRIPTION_RETRY_INITIAL_MS
                changes.collect {
                    refreshRooms()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                shouldBackoff = true
                android.util.Log.e("VoiceRoomRepository", "Voice rooms realtime subscription failed retrying", e)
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
    
    // Invitations
    private val _incomingInvitation = MutableStateFlow<Invitation?>(null)
    val incomingInvitation = _incomingInvitation.asStateFlow()

    suspend fun subscribeToInvitations(userId: String) {
        if (authService.isLocalFallbackModeEnabled()) {
            android.util.Log.d(
                "VoiceRoomRepo",
                "Skipping legacy Supabase invitations while Ubuntu backend is primary"
            )
            return
        }
        var channelName = "user:$userId"
        android.util.Log.d("VoiceRoomRepo", "=== SUBSCRIBING TO INVITATIONS ===")
        android.util.Log.d("VoiceRoomRepo", "User ID: $userId")
        android.util.Log.d("VoiceRoomRepo", "Channel: $channelName")
        
        val userChannel = supabaseConfig.client.channel(channelName)
        
        scope.launch {
            android.util.Log.d("VoiceRoomRepo", "Starting to listen for invitation broadcasts...")
            userChannel.broadcastFlow<Map<String, Any>>("invitation").collect { payload ->
                try {
                    android.util.Log.d("VoiceRoomRepo", "=== INVITATION RECEIVED ===")
                    android.util.Log.d("VoiceRoomRepo", "Raw payload: $payload")
                    
                    val inviterName = payload["inviterName"].toString().replace("\"", "")
                    val roomName = payload["roomName"].toString().replace("\"", "")
                    var roomId = payload["roomId"].toString().replace("\"", "")
                    
                    android.util.Log.d("VoiceRoomRepo", "Parsed - Inviter: $inviterName, Room: $roomName, ID: $roomId")
                    
                    _incomingInvitation.value = Invitation(roomId, roomName, inviterName)
                    android.util.Log.d("VoiceRoomRepo", "Invitation state updated, showing overlay")
                    
                    // Auto-dismiss after 10 seconds
                    scope.launch {
                        delay(10000)
                        if (_incomingInvitation.value?.roomId == roomId) {
                            android.util.Log.d("VoiceRoomRepo", "Auto-dismissing invitation for room $roomId")
                            _incomingInvitation.value = null
                        }
                    }
                } catch (e: Exception) {
                    android.util.Log.e("VoiceRoomRepo", "Error parsing invitation", e)
                    android.util.Log.e("VoiceRoomRepo", "Payload was: $payload")
                }
            }
        }
        
        android.util.Log.d("VoiceRoomRepo", "Subscribing to channel...")
        supabaseConfig.subscribeRealtimeChannel(
            channel = userChannel,
            reason = "voice-user-$userId"
        )
        android.util.Log.d("VoiceRoomRepo", "=== SUBSCRIPTION ACTIVE ===")
    }

    suspend fun sendInvitation(targetUserId: String, roomId: String, roomName: String, inviterName: String) {
         try {
             android.util.Log.d("VoiceRoomRepo", "=== SENDING INVITATION ===")
             android.util.Log.d("VoiceRoomRepo", "Target User: $targetUserId")
             android.util.Log.d("VoiceRoomRepo", "Room: $roomName ($roomId)")
             android.util.Log.d("VoiceRoomRepo", "Inviter: $inviterName")
             
             var channelName = "user:$targetUserId"
             android.util.Log.d("VoiceRoomRepo", "Creating channel: $channelName")
             val targetChannel = supabaseConfig.client.channel(channelName)
             
             // Ensure we are subscribed before broadcasting
             android.util.Log.d("VoiceRoomRepo", "Subscribing to channel...")
             supabaseConfig.subscribeRealtimeChannel(
                 channel = targetChannel,
                 reason = "voice-invite-$targetUserId",
                 blockUntilSubscribed = true
             )
             android.util.Log.d("VoiceRoomRepo", "Channel subscribed successfully")
             
             // Use JsonObject for proper serialization
             val invitationData = buildJsonObject {
                 put("inviterName", inviterName)
                 put("roomName", roomName)
                 put("roomId", roomId)
             }
             android.util.Log.d("VoiceRoomRepo", "Broadcasting invitation data: $invitationData")
             
             targetChannel.broadcast(
                 event = "invitation",
                 message = invitationData
             )
             
             // Small delay to reduce risk of the channel closing before the broadcast is flushed
             delay(200)
             
             android.util.Log.d("VoiceRoomRepo", "Unsubscribing from channel")
             targetChannel.unsubscribe()
             android.util.Log.d("VoiceRoomRepo", "=== INVITATION SENT SUCCESSFULLY ===")
         } catch (e: Exception) {
             android.util.Log.e("VoiceRoomRepo", "=== INVITATION FAILED ===", e)
             android.util.Log.e("VoiceRoomRepo", "Error details: ${e.message}")
             android.util.Log.e("VoiceRoomRepo", "Stack trace: ${e.stackTraceToString()}")
         }
    }
    
    fun dismissInvitation() {
        _incomingInvitation.value = null
    }



    private suspend fun roomChatAcknowledgement(event: String, payload: JSONObject): Result<JSONObject> = withContext(Dispatchers.IO) {
        val currentSocket=socket;val owner=authService.getCurrentUserId();val roomId=activeRoomId
        if(currentSocket?.connected()!=true || _connectionState.value !in setOf(VoiceConnectionState.CONNECTED,VoiceConnectionState.RECOVERING_AUDIO))
            return@withContext Result.failure(IllegalStateException("Espera a que conecte la sala."))
        val result=try { withTimeoutOrNull(8000L) {
            suspendCancellableCoroutine<Result<JSONObject>> { continuation ->
                val finished=java.util.concurrent.atomic.AtomicBoolean(false)
                currentSocket.emit(event,payload,Ack { args ->
                    if(!finished.compareAndSet(false,true)||!continuation.isActive)return@Ack
                    val reply=runCatching { args.firstOrNull() as? JSONObject ?: JSONObject(args.firstOrNull()?.toString().orEmpty()) }.getOrNull()
                    val valid=socket===currentSocket && activeRoomId==roomId && authService.getCurrentUserId()==owner
                    continuation.resume(if(valid&&reply?.optBoolean("ok")==true)Result.success(reply) else Result.failure(IllegalStateException("No se pudo confirmar la operación. Vuelve a intentarlo.")))
                })
            }
        }
        } catch(error: CancellationException) { throw error }
        catch(error: Exception) { return@withContext Result.failure(IllegalStateException("No se pudo confirmar la operación. Vuelve a intentarlo.",error)) }
        result?:Result.failure(IllegalStateException("No se pudo confirmar la operación. Vuelve a intentarlo."))
    }

    suspend fun sendMessage(message: conectate.com.presentation.voicerooms.ChatMessage): Result<conectate.com.presentation.voicerooms.ChatMessage> = withContext(Dispatchers.IO) {
        val roomId = getCurrentRoomId()
        if(message.userId!=authService.getCurrentUserId() || roomId.isNullOrBlank())return@withContext Result.failure(IllegalStateException("La cuenta o la sala cambió."))
        val payload=JSONObject().apply {
            put("roomId", (roomId ?: "") as String)
            put("userId", message.userId as String)
            put("userName", message.userName.ifBlank { _currentParticipants.value.firstOrNull { it.id == message.userId }?.name ?: "Participante" })
            put("text", message.text.take(2000))
            put("id", message.id)
            put("timestamp", message.timestamp)
            message.imageData?.let { put("imageData", it) }
        }
        roomChatAcknowledgement("chat-message",payload).map { reply -> message.copy(timestamp=reply.optLong("timestamp",message.timestamp),expiresAt=reply.optLong("expiresAt",message.expiresAt),delivery=conectate.com.presentation.voicerooms.RoomChatDelivery.SENT) }
    }

    suspend fun deleteRoomMessage(message: conectate.com.presentation.voicerooms.ChatMessage): Result<Unit> {
        val roomId=getCurrentRoomId();val user=authService.getCurrentUserId()
        if(roomId.isNullOrBlank() || message.userId!=user)return Result.failure(IllegalStateException("No puedes eliminar este mensaje."))
        return roomChatAcknowledgement("chat-message-delete",JSONObject().put("roomId",roomId).put("userId",user).put("id",message.id)).map { Unit }
    }



    suspend fun sendReaction(reaction: conectate.com.presentation.voicerooms.ReactionEvent) = withContext(Dispatchers.IO) {
        val roomId = getCurrentRoomId()
        val reactionId = reaction.id.ifBlank { java.util.UUID.randomUUID().toString() }
        emitOrQueueRoomSocketEvent(roomId, "reaction") {
            put("roomId", (roomId ?: "") as String)
            put("userId", reaction.userId as String)
            put("emoji", reaction.emoji as String)
            put("reactionId", reactionId as String)
            put("timestamp", reaction.timestamp)
        }
    }


    suspend fun updateRoom(roomId: String, name: String, isPublic: Boolean, password: String?): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            if (authService.isLocalFallbackSession() && localFallbackApiClient.isConfigured) {
                val token = authService.getAccessTokenAwait()
                    ?: return@withContext Result.failure(Exception("Sesion Ubuntu no disponible"))
                return@withContext localFallbackApiClient.updateVoiceRoom(token, roomId, name, isPublic, password)
            }
            val updateData = mutableMapOf<String, Any>(
                "name" to name,
                "is_public" to isPublic
            )
            if (password != null) {
                updateData["password"] = password
            }

            supabaseConfig.client.postgrest["voice_rooms"].update(updateData) {
                filter { eq("id", roomId) }
            }
            Result.success(Unit)
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun emitCinemaState(roomId: String, state: CinemaState) {
        // v7.2.4: Update local state IMMEDIATELY so Creator sees the change without waiting for broadcast
        _cinemaState.value = state
        
        // v7.2.3: Offload everything to IO and minimize blocking logic
        scope.launch {
            // we trust the ViewModel to have checked hostId for the UI part, 
            // but we'll do a quick check here against current roomId if we have it
            if (getCurrentRoomId() != roomId) return@launch

            // 1. Alert others via Socket (Instant)
            try {
                socket?.emit("cinema-state", org.json.JSONObject().apply {
                    put("roomId", roomId)
                    put("isCinemaMode", state.isCinemaMode)
                    put("videoUrl", state.videoUrl ?: "")
                    put("videoTitle", state.videoTitle ?: "")
                    put("isPlaying", state.isPlaying)
                    put("currentPosition", state.currentPosition)
                })
            } catch (e: Exception) {
                android.util.Log.e("VoiceRoomRepo", "Socket emit error", e)
            }

            // 2. Persist to Supabase (Non-blocking Persistence)
            try {
                supabaseConfig.client.postgrest["voice_rooms"].update(mapOf(
                    "is_cinema_mode" to state.isCinemaMode,
                    "current_video_url" to state.videoUrl,
                    "current_video_title" to state.videoTitle,
                    "is_playing" to state.isPlaying,
                    "current_position" to state.currentPosition
                )) {
                    filter { eq("id", roomId) }
                }
            } catch (e: Exception) {
                android.util.Log.e("VoiceRoomRepo", "Failed to persist cinema state", e)
            }
        }
    }

    fun emitCinemaSync(roomId: String, isPlaying: Boolean, position: Long) {
        scope.launch {
            // v7.2.3: Defensive check to avoid signaling storms
            if (getCurrentRoomId() != roomId || socket?.connected() != true) return@launch
            
            try {
                socket?.emit("cinema-sync", org.json.JSONObject().apply {
                    put("roomId", roomId)
                    put("isPlaying", isPlaying)
                    put("currentPosition", position)
                })
            } catch (e: Exception) {
                android.util.Log.e("VoiceRoomRepo", "Cinema sync error", e)
            }
        }
    }

    fun sendMessage(roomId: String, message: String) {
        var userId = authService.getCurrentUserId() ?: return
        // v23.0: Restoring chat functionality with fresh socket reference
        scope.launch {
            try {
                android.util.Log.d("VoiceRoomRepo", "Sending room message to $roomId with length=${message.length}")
                emitOrQueueRoomSocketEvent(roomId, "chat-message") {
                    put("roomId", roomId)
                    put("userId", userId)
                    put("userName", _currentParticipants.value.find { it.id == userId }?.name ?: "User")
                    put("text", message)
                }
            } catch (e: Exception) {
                android.util.Log.e("VoiceRoomRepo", "Failed to send message", e)
            }
        }
    }

    fun sendReaction(
        roomId: String,
        emoji: String,
        reactionId: String = UUID.randomUUID().toString(),
        timestamp: Long = System.currentTimeMillis()
    ) {
        var userId = authService.getCurrentUserId() ?: return
        scope.launch {
            try {
                emitOrQueueRoomSocketEvent(roomId, "reaction") {
                    put("roomId", roomId)
                    put("userId", userId)
                    put("emoji", emoji)
                    put("reactionId", reactionId)
                    put("timestamp", timestamp)
                }
            } catch (e: Exception) {
                android.util.Log.e("VoiceRoomRepo", "Failed to send reaction", e)
            }
        }
    }

    fun emitCinemaControl(roomId: String, action: String, position: Long) {
        scope.launch {
            // v7.2.3: Force IO and defensive checks
            if (roomId.isEmpty()) return@launch
            try {
                socket?.emit("cinema-control", org.json.JSONObject().apply {
                    put("roomId", roomId)
                    put("action", action)
                    put("position", position)
                })
            } catch (e: Exception) {
                android.util.Log.e("VoiceRoomRepo", "Cinema control error", e)
            }
        }
    }
}

data class Invitation(
    val roomId: String,
    val roomName: String,
    val inviterName: String
)

data class CinemaState(
    val isCinemaMode: Boolean,
    val videoUrl: String? = null,
    val videoTitle: String? = null,
    val isPlaying: Boolean = false,
    val currentPosition: Long = 0L
)

data class CinemaSyncEvent(
    val isPlaying: Boolean,
    val currentPosition: Long,
    val action: String? = null
)

data class VoiceSessionState(
    val roomId: String? = null,
    val room: VoiceRoom? = null,
    val roomName: String = "Sala de Voz",
    val readableId: String? = null,
    val participantCount: Int = 0,
    val isMuted: Boolean = false,
    val isConnected: Boolean = false,
    val videoMode: VoiceRoomRepository.VideoMode = VoiceRoomRepository.VideoMode.NONE,
    val connectionState: VoiceConnectionState = VoiceConnectionState.IDLE,
    val connectionError: String? = null
) {
    val hasActiveSession: Boolean
        get() = !roomId.isNullOrBlank() && connectionState != VoiceConnectionState.IDLE
}

data class VoiceCaption(
    val id: String,
    val userId: String,
    val userName: String,
    val text: String,
    val isFinal: Boolean,
    val timestamp: Long
)

data class VoiceRoomSummary(
    val roomId: String,
    val bullets: List<String>,
    val segmentCount: Int,
    val participantCount: Int,
    val generatedAt: Long,
    val isExtractive: Boolean
)








/** A failed command cannot replace a refreshed directory or restore another account's rooms. */
internal fun restoreFailedVoiceRoomDeletion(current: List<VoiceRoom>, removed: VoiceRoom?, owner: String?, currentOwner: String?): List<VoiceRoom> {
    if (owner.isNullOrBlank() || !owner.equals(currentOwner?.trim(), true) || removed == null || current.any { it.id.equals(removed.id, true) }) return current
    return (current + removed).sortedByDescending { it.updated_at.ifBlank { it.created_at } }
}
