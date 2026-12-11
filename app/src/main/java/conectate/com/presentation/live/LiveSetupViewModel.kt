package conectate.com.presentation.live

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import conectate.com.data.model.LiveQuality
import conectate.com.data.model.LiveSource
import conectate.com.data.model.LiveCollaborationCapabilities
import conectate.com.data.model.LiveCreatorLayoutStyle
import conectate.com.data.repository.LiveRepository
import conectate.com.data.repository.UserRepository
import conectate.com.data.supabase.AuthService
import conectate.com.data.webrtc.LiveCameraFilter
import conectate.com.data.webrtc.LiveCameraAdjustments
import conectate.com.presentation.common.AppFeedbackBus
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@HiltViewModel
class LiveSetupViewModel @Inject constructor(
    private val liveRepository: LiveRepository,
    private val authService: AuthService,
    private val userRepository: UserRepository,
    @param:ApplicationContext private val context: Context
) : ViewModel() {
    private val _title = MutableStateFlow("")
    val title: StateFlow<String> = _title.asStateFlow()

    private val _hashtags = MutableStateFlow("")
    val hashtags: StateFlow<String> = _hashtags.asStateFlow()

    private val _category = MutableStateFlow(LIVE_CATEGORIES.first())
    val category: StateFlow<String> = _category.asStateFlow()

    private val _source = MutableStateFlow(LiveSource.CAMERA)
    val source: StateFlow<LiveSource> = _source.asStateFlow()

    private val _micEnabled = MutableStateFlow(true)
    val micEnabled: StateFlow<Boolean> = _micEnabled.asStateFlow()

    private val _allowGuestRequests = MutableStateFlow(false)
    val allowGuestRequests: StateFlow<Boolean> = _allowGuestRequests.asStateFlow()

    private val _giftsEnabled = MutableStateFlow(true)
    val giftsEnabled: StateFlow<Boolean> = _giftsEnabled.asStateFlow()

    private val _quality = MutableStateFlow(LiveQuality.P720)
    val quality: StateFlow<LiveQuality> = _quality.asStateFlow()

    private val _cameraFilter = MutableStateFlow(liveRepository.cameraFilter.value)
    val cameraFilter: StateFlow<LiveCameraFilter> = _cameraFilter.asStateFlow()

    private val _cameraAdjustments = MutableStateFlow(liveRepository.cameraAdjustments.value)
    val cameraAdjustments: StateFlow<LiveCameraAdjustments> = _cameraAdjustments.asStateFlow()

    private val _creatorLayoutStyle = MutableStateFlow(liveRepository.creatorLayoutStyle.value)
    val creatorLayoutStyle: StateFlow<LiveCreatorLayoutStyle> = _creatorLayoutStyle.asStateFlow()

    private val _avatarUrl = MutableStateFlow<String?>(null)
    val avatarUrl: StateFlow<String?> = _avatarUrl.asStateFlow()

    private val _displayName = MutableStateFlow("Tu perfil")
    val displayName: StateFlow<String> = _displayName.asStateFlow()

    private val _networkAvailable = MutableStateFlow(hasUsableNetwork(context))
    val networkAvailable: StateFlow<Boolean> = _networkAvailable.asStateFlow()

    private val _collaborationCapabilities = MutableStateFlow(LiveCollaborationCapabilities())
    val collaborationCapabilities: StateFlow<LiveCollaborationCapabilities> =
        _collaborationCapabilities.asStateFlow()

    private val _isStarting = MutableStateFlow(false)
    val isStarting: StateFlow<Boolean> = _isStarting.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _previewBusy = MutableStateFlow(false)
    val previewBusy: StateFlow<Boolean> = _previewBusy.asStateFlow()

    private val _screenPermissionReady = MutableStateFlow(liveRepository.hasSetupScreenProjectionIntent())
    val screenPermissionReady: StateFlow<Boolean> = _screenPermissionReady.asStateFlow()

    val localVideoTrack = liveRepository.localVideoTrack
    val isFrontCamera = liveRepository.isFrontCamera
    val eglBaseContext = liveRepository.eglBaseContext
    val liveMusic = liveRepository.liveMusic
    private var openingLiveHost = false

    init {
        viewModelScope.launch {
            runCatching {
                val currentUserId = authService.getCurrentUserId()?.trim().orEmpty()
                if (currentUserId.isBlank()) return@runCatching
                val profile = userRepository.getUserById(currentUserId).getOrNull()
                _avatarUrl.value = profile?.avatar_url
                _displayName.value = profile?.displayName
                    ?: profile?.username
                    ?: "Tu perfil"
                liveRepository.getLiveCollaborationCapabilities()
                    .onSuccess { capabilities -> _collaborationCapabilities.value = capabilities }
            }
        }
    }

    fun setTitle(value: String) {
        _title.value = value.take(LIVE_TITLE_MAX_LENGTH)
        _error.value = null
    }

    fun setHashtags(value: String) {
        _hashtags.value = value.take(180)
    }

    fun setCategory(value: String) {
        if (value in LIVE_CATEGORIES) _category.value = value
    }

    fun setSource(value: LiveSource) {
        _source.value = value
        if (value != LiveSource.CAMERA) liveRepository.stopSetupCameraPreviewAsync()
    }

    fun setMicEnabled(value: Boolean) {
        _micEnabled.value = value
    }

    fun setAllowGuestRequests(value: Boolean) {
        if (_collaborationCapabilities.value.guestsBattlesEnabled &&
            _collaborationCapabilities.value.sfuAvailable
        ) {
            _allowGuestRequests.value = value
        }
    }

    fun setGiftsEnabled(value: Boolean) {
        _giftsEnabled.value = value
    }

    fun setQuality(value: LiveQuality) {
        _quality.value = value
    }

    fun setCameraFilter(value: LiveCameraFilter) {
        _cameraFilter.value = value
        liveRepository.setCameraFilter(value)
    }

    fun setCameraAdjustments(value: LiveCameraAdjustments) {
        _cameraAdjustments.value = value.normalized()
        liveRepository.setCameraAdjustments(_cameraAdjustments.value)
    }

    fun setCreatorLayoutStyle(value: LiveCreatorLayoutStyle) {
        _creatorLayoutStyle.value = value
        liveRepository.setCreatorLayoutStyle(value)
    }

    fun refreshNetworkState() {
        _networkAvailable.value = hasUsableNetwork(context)
    }

    fun clearError() {
        _error.value = null
    }

    fun reportPermissionError(message: String) {
        _error.value = message
    }

    fun startCameraPreview() {
        _source.value = LiveSource.CAMERA
        if (_previewBusy.value) return
        viewModelScope.launch {
            _previewBusy.value = true
            liveRepository.startSetupCameraPreview()
                .onFailure { _error.value = sanitizeUiError(it.message) }
            _previewBusy.value = false
        }
    }

    fun toggleCameraPreview() {
        if (_previewBusy.value) return
        if (localVideoTrack.value == null) {
            startCameraPreview()
            return
        }
        viewModelScope.launch {
            _previewBusy.value = true
            liveRepository.stopSetupCameraPreview()
            _previewBusy.value = false
        }
    }

    fun startScreenPreview(intent: Intent) {
        if (_previewBusy.value) return
        viewModelScope.launch {
            _previewBusy.value = true
            _source.value = LiveSource.SCREEN
            liveRepository.startSetupScreenPreview(intent)
                .onSuccess { _screenPermissionReady.value = true }
                .onFailure { _error.value = sanitizeUiError(it.message) }
            _previewBusy.value = false
        }
    }

    fun switchPreviewCamera() {
        if (!liveRepository.switchSetupCameraPreview()) {
            _error.value = "Primero activa la vista previa de cámara."
        }
    }

    fun confirmScreenPermission(intent: Intent) {
        liveRepository.storeSetupScreenProjectionIntent(intent)
        _screenPermissionReady.value = true
        _error.value = null
    }

    fun prepareLiveMusic(
        uri: android.net.Uri,
        displayName: String,
        startMs: Long = 0L,
        endMs: Long? = null,
    ) {
        viewModelScope.launch {
            liveRepository.prepareLiveMusic(uri, displayName, startMs, endMs)
                .onSuccess { AppFeedbackBus.showSuccess("La canción se mezclará en el LIVE") }
                .onFailure { error ->
                    _error.value = sanitizeUiError(error.message)
                    AppFeedbackBus.showError(error.message ?: "No se pudo preparar la canción")
                }
        }
    }

    fun setLiveMusicEnabled(enabled: Boolean) = liveRepository.setLiveMusicEnabled(enabled)

    fun setLiveMusicVolume(volume: Float) = liveRepository.setLiveMusicVolume(volume)

    fun clearLiveMusic() = liveRepository.clearLiveMusic()

    fun startLive(onStarted: (liveId: String) -> Unit) {
        if (_isStarting.value) return
        refreshNetworkState()
        val readiness = evaluateLiveSetup(
            title = _title.value,
            category = _category.value,
            source = _source.value,
            micEnabled = _micEnabled.value,
            quality = _quality.value,
            networkAvailable = _networkAvailable.value
        )
        if (!readiness.canStart) {
            _error.value = readiness.titleMessage
                ?: readiness.checks.firstOrNull { !it.ready }?.detail
                ?: "Completa la comprobación antes de iniciar."
            return
        }

        viewModelScope.launch {
            _isStarting.value = true
            try {
                liveRepository.setInitialHostVideoEnabled(
                    _source.value != LiveSource.AUDIO && localVideoTrack.value != null,
                )
                val tags = parseLiveHashtags(_hashtags.value, _category.value)
                val result = liveRepository.createLiveStream(
                    title = _title.value.trim(),
                    source = _source.value,
                    hashtags = tags,
                    category = _category.value,
                    giftsEnabled = _giftsEnabled.value,
                )
                result.onSuccess { stream ->
                    liveRepository.setQuality(_quality.value)
                    liveRepository.setCameraFilter(_cameraFilter.value)
                    liveRepository.toggleMic(_micEnabled.value)
                    if (_allowGuestRequests.value) {
                        liveRepository.setGuestRequestsAllowed(stream.id, true)
                    }
                    openingLiveHost = true
                    onStarted(stream.id)
                }.onFailure { throwable ->
                    _error.value = sanitizeUiError(throwable.message)
                }
            } catch (error: Exception) {
                openingLiveHost = false
                _error.value = sanitizeUiError(error.message)
            } finally {
                _isStarting.value = false
            }
        }
    }

    fun releaseUnusedPreview() {
        if (!openingLiveHost) liveRepository.stopSetupCameraPreviewAsync()
    }

    override fun onCleared() {
        releaseUnusedPreview()
        super.onCleared()
    }

    private fun sanitizeUiError(message: String?): String {
        val raw = message?.trim().orEmpty()
        if (raw.isBlank()) return "No se pudo iniciar el live."
        val lowered = raw.lowercase()
        val leaksAuth = lowered.contains("authorization") ||
            lowered.contains("bearer ") ||
            lowered.contains("apikey") ||
            lowered.contains("headers:") ||
            lowered.contains("supabase.co/rest/v1")
        return if (leaksAuth) "No se pudo iniciar el live." else raw
    }
}

private fun hasUsableNetwork(context: Context): Boolean {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
    val network = manager.activeNetwork ?: return false
    val capabilities = manager.getNetworkCapabilities(network) ?: return false
    return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}
