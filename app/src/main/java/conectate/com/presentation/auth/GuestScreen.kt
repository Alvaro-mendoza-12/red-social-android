package conectate.com.presentation.auth

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.navigation.NavController
import coil.compose.AsyncImage
import conectate.com.data.localfallback.GuestContent
import conectate.com.data.localfallback.GuestIdentity
import conectate.com.data.localfallback.GuestModeApi
import conectate.com.data.localfallback.GuestPendingPreview
import conectate.com.data.localfallback.GuestProfile
import conectate.com.presentation.navigation.Screen
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import javax.inject.Inject

@HiltViewModel
class GuestModeViewModel @Inject constructor(private val api: GuestModeApi) : ViewModel() {
    fun beginMediaPreview(): Long = api.beginMediaPreview()
    fun endMediaPreview(lease: Long) = api.endMediaPreview(lease)
    private val _identity = MutableStateFlow<GuestIdentity?>(api.savedIdentity())
    val identity = _identity.asStateFlow()
    private val _videos = MutableStateFlow<List<GuestContent>>(emptyList())
    val videos = _videos.asStateFlow()
    private val _posts = MutableStateFlow<List<GuestContent>>(emptyList())
    val posts = _posts.asStateFlow()
    private val _moments = MutableStateFlow<List<GuestContent>>(emptyList())
    val moments = _moments.asStateFlow()
    internal val profileSearch = GuestProfileSearch(viewModelScope) { query ->
        withContext(Dispatchers.IO) { api.searchProfiles(query) }.also {
            api.savedIdentity()?.let { identity -> _identity.value = identity }
        }
    }
    private val _selectedProfile = MutableStateFlow<GuestProfile?>(null)
    val selectedProfile = _selectedProfile.asStateFlow()
    internal val comments = GuestComments(viewModelScope) { kind, id ->
        withContext(Dispatchers.IO) { api.comments(kind, id) }.also {
            api.savedIdentity()?.let { identity -> _identity.value = identity }
        }
    }
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private var refreshJob: Job? = null
    private var profileJob: Job? = null
    private var contentJob: Job? = null
    private var enterJob: Job? = null
    private val _busy = MutableStateFlow(0)
    val busy = _busy.asStateFlow()

    private suspend fun <T> request(block: suspend () -> T): Result<T> {
        _busy.value += 1
        _error.value = null
        return try {
            val value = withContext(Dispatchers.IO) { block() }
            api.savedIdentity()?.let { _identity.value = it }
            Result.success(value)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            _error.value = if (error is IllegalStateException) error.message else
                "No pudimos conectar. Revisa tu conexión y vuelve a intentarlo."
            Result.failure(error)
        } finally { _busy.value -= 1 }
    }

    fun hasSavedSession() = api.hasActiveGuest()
    val pendingPreview = api.pendingPreview
    fun rememberPendingPreview(type: String, id: String = "") = api.rememberPendingPreview(type, id)
    fun consumePendingPreview(): GuestPendingPreview? = api.consumePendingPreview()

    private val _previewContent = MutableStateFlow<GuestContent?>(null)
    val previewContent = _previewContent.asStateFlow()

    fun openContent(kind: String, id: String) {
        clearPreviewContent()
        contentJob = viewModelScope.launch {
            request { api.content(kind, id) }
                .onSuccess { _previewContent.value = it }
        }
    }

    fun clearPreviewContent() { contentJob?.cancel(); _previewContent.value = null }

    fun enter() {
        if (enterJob?.isActive == true) return
        enterJob = viewModelScope.launch {
            request { api.ensureIdentity() }.onSuccess { _identity.value = it }
        }
    }

    fun refresh(section: String) {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            when (section) {
                "videos" -> request { api.videos() }.onSuccess { _videos.value = it }
                "social" -> loadGuestSocialSections(
                    posts = { request { api.posts() }.onSuccess { _posts.value = it } },
                    moments = { request { api.moments() }.onSuccess { _moments.value = it } },
                )
            }
        }
    }

    fun openProfile(id: String) {
        closeProfile()
        profileJob = viewModelScope.launch {
            request { api.profile(id) }
                .onSuccess { _selectedProfile.value = it }
        }
    }

    fun closeProfile() { profileJob?.cancel(); _selectedProfile.value = null }
    fun rememberProfileForSignup() { _selectedProfile.value?.id?.let(api::rememberPendingProfile) }
    fun clearPendingProfile() = api.clearPendingProfile()
    fun consumePendingProfile() = api.consumePendingProfile()
    fun leave() {
        comments.close()
        profileSearch.clear()
        listOf(refreshJob, profileJob, contentJob, enterJob).forEach { it?.cancel() }
        api.clear(); api.clearPendingProfile(); api.consumePendingPreview()
        _identity.value = null
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GuestScreen(navController: NavController, viewModel: GuestModeViewModel = hiltViewModel()) {
    DisposableEffect(viewModel) {
        val lease = viewModel.beginMediaPreview()
        onDispose { viewModel.endMediaPreview(lease) }
    }
    val identity by viewModel.identity.collectAsState()
    val videos by viewModel.videos.collectAsState()
    val posts by viewModel.posts.collectAsState()
    val moments by viewModel.moments.collectAsState()
    val profileSearch by viewModel.profileSearch.state.collectAsState()
    val selectedProfile by viewModel.selectedProfile.collectAsState()
    val comments by viewModel.comments.state.collectAsState()
    val previewContent by viewModel.previewContent.collectAsState()
    val pendingPreview by viewModel.pendingPreview.collectAsState()
    val error by viewModel.error.collectAsState()
    val busy by viewModel.busy.collectAsState()
    var section by rememberSaveable { mutableStateOf("messages") }
    var query by rememberSaveable { mutableStateOf("") }
    var restrictedAction by remember { mutableStateOf<String?>(null) }
    var playingVideo by remember { mutableStateOf<String?>(null) }
    var previewImage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { viewModel.enter() }
    LaunchedEffect(section, identity?.id) { if (identity != null) viewModel.refresh(section) }
    val canSearchProfiles = identity != null && (section == "messages" || section == "search")
    DisposableEffect(viewModel, canSearchProfiles) {
        if (canSearchProfiles) viewModel.profileSearch.submit(query)
        onDispose { if (canSearchProfiles) viewModel.profileSearch.clear() }
    }
    LaunchedEffect(identity?.id, pendingPreview) {
        if (identity == null) return@LaunchedEffect
        when (val preview = viewModel.consumePendingPreview()) {
            null -> Unit
            else -> when (preview.type) {
                "profile" -> viewModel.openProfile(preview.id)
                "video" -> { section = "videos"; viewModel.openContent("videos", preview.id) }
                "post" -> { section = "social"; viewModel.openContent("posts", preview.id) }
                "social" -> section = "social"
                "messages" -> section = "messages"
                else -> restrictedAction = preview.type
            }
        }
    }

    fun createAccount() {
        viewModel.rememberProfileForSignup()
        navController.navigate(Screen.Register.route)
    }

    restrictedAction?.let { action ->
        AlertDialog(
            onDismissRequest = { restrictedAction = null; viewModel.clearPendingProfile() },
            title = { Text("Estás explorando como invitado") },
            text = {
                Text("Crea una cuenta para $action. Podrás seguir explorando si prefieres hacerlo después.",
                    modifier = Modifier.verticalScroll(rememberScrollState()))
            },
            confirmButton = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { restrictedAction = null; createAccount() }, modifier = Modifier.fillMaxWidth()) {
                        Text("Crear una cuenta ahora")
                    }
                    TextButton(onClick = {
                        restrictedAction = null; viewModel.clearPendingProfile()
                        navController.navigate(Screen.Login.route)
                    }, modifier = Modifier.fillMaxWidth()) { Text("Ya tengo cuenta · Iniciar sesión") }
                    TextButton(onClick = {
                        restrictedAction = null; viewModel.clearPendingProfile()
                    }, modifier = Modifier.fillMaxWidth()) { Text("Seguir explorando") }
                }
            },
        )
    }

    playingVideo?.let { url ->
        AlertDialog(
            onDismissRequest = { playingVideo = null },
            title = { Text("Video público") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { GuestVideoPlayer(url) } },
            confirmButton = { TextButton(onClick = { playingVideo = null }) { Text("Cerrar") } },
        )
    }
    previewImage?.let { url ->
        AlertDialog(
            onDismissRequest = { previewImage = null },
            title = { Text("Momento público") },
            text = { GuestContentImage(url = conectate.com.util.UbuntuMedia.resolveUrl(url), contentDescription = "Momento público", modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp)) },
            confirmButton = { TextButton(onClick = { previewImage = null }) { Text("Cerrar") } },
        )
    }
    previewContent?.let { content ->
        val photos = remember(content.id, content.mediaUrl, content.mediaUrls) { guestPhotos(content) }
        val photoPager = rememberPagerState(pageCount = { photos.size })
        val photoScope = rememberCoroutineScope()
        val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
        val photoHeight = (windowHeight - 320.dp).coerceIn(140.dp, 300.dp)
        AlertDialog(
            onDismissRequest = viewModel::clearPreviewContent,
            title = { Text(content.userName) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (!content.videoUrl.isNullOrBlank()) GuestVideoPlayer(content.videoUrl)
                    else {
                        Text(content.content)
                        val media = photos.firstOrNull()
                        if (media != null) {
                            if (content.mediaType == "video" || media.substringBefore('?').endsWith(".mp4", true)) {
                                GuestVideoPlayer(media)
                            } else {
                                HorizontalPager(state = photoPager, modifier = Modifier.fillMaxWidth().height(photoHeight)) { page ->
                                    GuestContentImage(url = conectate.com.util.UbuntuMedia.resolveUrl(photos[page]),
                                        contentDescription = "Imagen ${page + 1} de ${photos.size} de la publicación",
                                        modifier = Modifier.fillMaxSize())
                                }
                                if (photos.size > 1) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween) {
                                        TextButton(onClick = {
                                            photoScope.launch { photoPager.animateScrollToPage(photoPager.currentPage - 1) }
                                        }, enabled = photoPager.currentPage > 0) { Text("Anterior") }
                                        Text("${photoPager.currentPage + 1} / ${photos.size}")
                                        TextButton(onClick = {
                                            photoScope.launch { photoPager.animateScrollToPage(photoPager.currentPage + 1) }
                                        }, enabled = photoPager.currentPage < photos.lastIndex) { Text("Siguiente") }
                                    }
                                }
                            }
                        }
                    }
                    TextButton(onClick = { viewModel.openProfile(content.userId) }) { Text("Ver perfil") }
                }
            },
            confirmButton = { TextButton(onClick = viewModel::clearPreviewContent) { Text("Cerrar") } },
        )
    }

    comments?.let { state ->
        val close = { viewModel.comments.close(state.visit) }
        AlertDialog(
            onDismissRequest = close,
            title = { Text("Comentarios") },
            text = {
                Column {
                    when (state) {
                        is GuestCommentsState.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        is GuestCommentsState.Failed -> {
                            Text(state.message, color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                            TextButton(onClick = { viewModel.comments.retry(state.visit) }) { Text("Reintentar") }
                        }
                        is GuestCommentsState.Ready -> LazyColumn(
                            modifier = Modifier.weight(1f, fill = false).heightIn(max = 340.dp),
                        ) {
                            if (state.comments.isEmpty()) item { Text("Aún no hay comentarios.") }
                            items(state.comments, key = { it.id }) { comment ->
                                Text("${comment.userName}: ${comment.content}", modifier = Modifier.padding(vertical = 6.dp))
                            }
                        }
                    }
                    TextButton(onClick = { restrictedAction = "comentar" }) { Text("Escribir comentario") }
                }
            },
            confirmButton = { TextButton(onClick = close) { Text("Cerrar") } },
        )
    }

    selectedProfile?.let { profile ->
        AlertDialog(
            onDismissRequest = viewModel::closeProfile,
            title = { Text(profile.displayName) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    GuestAvatar(profile.avatarUrl?.let(conectate.com.util.UbuntuMedia::resolveUrl), profile.displayName, 72.dp)
                    profile.username?.takeIf { it.isNotBlank() }?.let { Text("@$it") }
                    profile.bio?.let { Text(it) }
                    OutlinedButton(onClick = {
                        viewModel.rememberProfileForSignup(); viewModel.closeProfile(); restrictedAction = "seguir personas"
                    }) { Text("Seguir") }
                    OutlinedButton(onClick = {
                        viewModel.rememberProfileForSignup(); viewModel.closeProfile(); restrictedAction = "enviar mensajes"
                    }) { Text("Enviar mensaje") }
                }
            },
            confirmButton = { TextButton(onClick = viewModel::closeProfile) { Text("Cerrar") } },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Explorar Novvin", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                actions = { TextButton(onClick = ::createAccount) { Text("Crear cuenta") } },
            )
        },
        bottomBar = {
            NavigationBar {
                listOf(
                    Triple("messages", "Mensajes", Icons.Default.ChatBubbleOutline),
                    Triple("videos", "Videos", Icons.Default.VideoLibrary),
                    Triple("social", "Social", Icons.Default.Public),
                    Triple("games", "Juegos", Icons.Default.SportsEsports),
                    Triple("profile", "Perfil", Icons.Default.Person),
                ).forEach { (route, label, icon) ->
                    NavigationBarItem(
                        selected = section == route,
                        onClick = { section = route },
                        icon = { Icon(icon, contentDescription = label) },
                        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            if (identity == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (busy > 0) CircularProgressIndicator()
                        Spacer(Modifier.height(16.dp))
                        Text(error ?: "Preparando tu visita…")
                        if (error != null) TextButton(onClick = viewModel::enter) { Text("Reintentar") }
                    }
                }
            } else {
                if (busy > 0) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 8.dp))
                    if (section == "videos" || section == "social") {
                        TextButton(onClick = { viewModel.refresh(section) }) { Text("Reintentar") }
                    }
                }
                when (section) {
                    "videos" -> if (busy == 0 || videos.isNotEmpty()) GuestContentList(
                        videos, "Aún no hay videos públicos",
                        onOpen = { video ->
                            val url = video.videoUrl?.takeIf { it.isNotBlank() }
                                ?: video.mediaUrl?.takeIf { it.isNotBlank() }
                            if (url != null) playingVideo = url
                            else conectate.com.presentation.common.AppFeedbackBus.showError("Este video no está disponible. Prueba con otro.")
                        },
                        onProfile = { viewModel.openProfile(it.userId) },
                        onComments = { video -> viewModel.comments.open("videos", video.id) },
                        onRestricted = { restrictedAction = it },
                    )
                    "social" -> {
                        if (moments.isNotEmpty()) {
                            Text("Momentos públicos", style = MaterialTheme.typography.titleMedium)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(moments, key = { it.id }) { moment ->
                                    ElevatedCard(onClick = {
                                        if (moment.mediaType == "video") playingVideo = moment.mediaUrl
                                        else previewImage = moment.mediaUrl
                                    }, modifier = Modifier.width(110.dp)) {
                                        Column(Modifier.padding(8.dp)) {
                                            GuestContentImage(url = listOf(moment.thumbnailUrl, moment.mediaUrl).firstOrNull { !it.isNullOrBlank() }?.let(conectate.com.util.UbuntuMedia::resolveUrl),
                                                contentDescription = "Momento público",
                                                modifier = Modifier.fillMaxWidth().height(90.dp))
                                            Text(moment.caption.ifBlank { "Ver momento" }, maxLines = 1)
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                        }
                        if (busy == 0 || posts.isNotEmpty()) GuestContentList(
                            posts, "Aún no hay publicaciones públicas",
                            onOpen = { viewModel.openContent("posts", it.id) },
                            onProfile = { viewModel.openProfile(it.userId) },
                            onComments = { post -> viewModel.comments.open("posts", post.id) },
                            onRestricted = { restrictedAction = it },
                        )
                    }
                    "messages", "search" -> {
                        Text(
                            if (section == "messages") "Descubre personas. Para conversar, crea una cuenta." else "Busca personas por nombre o @usuario.",
                            modifier = Modifier.padding(vertical = 16.dp),
                        )
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it; viewModel.profileSearch.submit(it) },
                            label = { Text("Buscar personas") },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        val searchResults = profileSearch
                        if (searchResults is GuestProfileSearchState.Loading) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        if (searchResults is GuestProfileSearchState.Failed) {
                            Text(searchResults.message, color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                            TextButton(onClick = { viewModel.profileSearch.retry(searchResults) }) { Text("Reintentar") }
                        }
                        if (query.isBlank() && section == "messages") {
                            GuestWelcomeCard(
                                onVideos = { section = "videos" },
                                onSocial = { section = "social" },
                                onCreateAccount = ::createAccount,
                            )
                        }
                        LazyColumn {
                            if (searchResults is GuestProfileSearchState.Results) {
                                if (searchResults.profiles.isEmpty()) {
                                    item { Text("No encontramos personas. Prueba otro nombre o @usuario.", modifier = Modifier.padding(vertical = 16.dp)) }
                                }
                                items(searchResults.profiles, key = { it.id }) { profile ->
                                    ListItem(
                                        headlineContent = { Text(profile.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        supportingContent = profile.username?.takeIf { it.isNotBlank() }?.let { handle ->
                                            { Text("@$handle", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                        },
                                        leadingContent = {
                                            GuestAvatar(profile.avatarUrl?.let(conectate.com.util.UbuntuMedia::resolveUrl), profile.displayName, 44.dp)
                                        },
                                        modifier = Modifier.clickable { viewModel.openProfile(profile.id) },
                                    )
                                }
                            }
                        }
                    }
                    "games" -> Column(
                        Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Spacer(Modifier.height(12.dp))
                        Icon(Icons.Default.SportsEsports, contentDescription = null, modifier = Modifier.size(56.dp))
                        Text("Encuentra compañeros para jugar", style = MaterialTheme.typography.headlineSmall)
                        Text("Para crear tu perfil de jugador y conectar con otras personas, necesitas una cuenta.")
                        Button(onClick = { restrictedAction = "conectar con jugadores" }, modifier = Modifier.fillMaxWidth()) {
                            Text("Crear cuenta para continuar")
                        }
                        OutlinedButton(onClick = { section = "messages" }, modifier = Modifier.fillMaxWidth()) {
                            Text("Seguir explorando personas")
                        }
                    }
                    "profile" -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        Spacer(Modifier.height(24.dp))
                        Icon(Icons.Default.Person, contentDescription = "Avatar de invitado", modifier = Modifier.size(64.dp))
                        Text("Modo invitado", color = MaterialTheme.colorScheme.primary)
                        Text(identity!!.displayName, style = MaterialTheme.typography.headlineMedium)
                        Text("@${identity!!.username}", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(12.dp))
                        Text("Estás explorando como invitado. Esta identidad temporal no publica ni envía mensajes.")
                        Spacer(Modifier.height(20.dp))
                        Button(onClick = ::createAccount, modifier = Modifier.fillMaxWidth()) { Text("Crear mi cuenta") }
                        TextButton(onClick = {
                            viewModel.leave()
                            navController.navigate(Screen.Login.route) {
                                popUpTo(Screen.Guest.route) { inclusive = true }
                            }
                        }) { Text("Salir del modo invitado") }
                    }
                }
            }
        }
    }
}

/** Profile photo, or the first letter of the name on a coloured circle when there is none. */
@Composable
private fun GuestAvatar(url: String?, name: String, size: androidx.compose.ui.unit.Dp) {
    val context = LocalContext.current
    val request = remember(url) {
        url?.takeIf { it.isNotBlank() }?.let { conectate.com.core.media.MediaImageRequestFactory.avatar(context, it) }
    }
    Box(
        Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            name.trim().firstOrNull()?.uppercase() ?: "?",
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            fontWeight = FontWeight.Bold,
        )
        if (request != null) AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize())
    }
}

@Composable
private fun GuestAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, maxLines = 1)
    }
}

/**
 * Public videos and posts as feed cards: author with photo, the media across the full width (a
 * play button marks videos), the text, and the actions on one line with icons.
 */
@Composable
private fun GuestContentList(
    contents: List<GuestContent>, emptyMessage: String,
    onOpen: (GuestContent) -> Unit,
    onProfile: (GuestContent) -> Unit,
    onComments: (GuestContent) -> Unit,
    onRestricted: (String) -> Unit,
) {
    if (contents.isEmpty()) {
        Text(emptyMessage, modifier = Modifier.padding(vertical = 24.dp))
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
        items(contents, key = { it.id }) { content ->
            ElevatedCard(onClick = { onOpen(content) }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Row(
                    Modifier.fillMaxWidth().clickable { onProfile(content) }.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GuestAvatar(content.userProfileImage?.let(conectate.com.util.UbuntuMedia::resolveUrl), content.userName, 36.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(content.userName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val image = listOf(content.thumbnailUrl, content.coverUrl, content.mediaUrl)
                    .firstOrNull { !it.isNullOrBlank() }
                val mediaIsVideo = image?.substringBefore('?')?.endsWith(".mp4", true) == true
                val hasVideo = content.mediaType == "video" || !content.videoUrl.isNullOrBlank()
                if (!image.isNullOrBlank() && !mediaIsVideo) {
                    Box(Modifier.fillMaxWidth().height(320.dp).background(Color.Black)) {
                        GuestContentImage(url = conectate.com.util.UbuntuMedia.resolveUrl(image), contentDescription = "Vista previa pública",
                            modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        if (hasVideo) GuestPlayBadge(Modifier.align(Alignment.Center))
                        val photoCount = guestPhotos(content).size
                        if (photoCount > 1) Text(
                            "1/$photoCount", color = Color.White, style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.align(Alignment.TopEnd).padding(10.dp)
                                .background(Color.Black.copy(alpha = .55f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                } else if (mediaIsVideo || hasVideo) {
                    Box(Modifier.fillMaxWidth().height(200.dp).background(Color.Black), contentAlignment = Alignment.Center) {
                        GuestPlayBadge()
                    }
                }
                val description = content.content.ifBlank { content.description.ifBlank { content.title } }
                if (description.isNotBlank()) Text(description, maxLines = 4, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    GuestAction(Icons.Default.ChatBubbleOutline, "Comentarios") { onComments(content) }
                    GuestAction(Icons.Default.FavoriteBorder, "Me gusta") { onRestricted("dar Me gusta") }
                    GuestAction(Icons.Default.Share, "Compartir") { onRestricted("compartir contenido") }
                }
            }
        }
    }
}

@Composable
private fun GuestPlayBadge(modifier: Modifier = Modifier) {
    Box(modifier.size(64.dp).clip(CircleShape).background(Color.Black.copy(alpha = .5f)), contentAlignment = Alignment.Center) {
        Icon(Icons.Default.PlayArrow, contentDescription = "Reproducir video", tint = Color.White, modifier = Modifier.size(40.dp))
    }
}

/** What a visitor can do before having an account, shown instead of an empty page. */
@Composable
private fun GuestWelcomeCard(onVideos: () -> Unit, onSocial: () -> Unit, onCreateAccount: () -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth().padding(top = 16.dp), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Mira lo que pasa en Novvin", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Ve videos y publicaciones públicas o busca a alguien. Con una cuenta podrás chatear, " +
                "publicar momentos, llamar y unirte a directos.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onVideos) {
                    Icon(Icons.Default.VideoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp)); Text("Videos")
                }
                FilledTonalButton(onClick = onSocial) {
                    Icon(Icons.Default.Public, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp)); Text("Social")
                }
            }
            Button(onClick = onCreateAccount, modifier = Modifier.fillMaxWidth()) { Text("Crear mi cuenta") }
        }
    }
}

private fun guestPhotos(content: GuestContent): List<String> =
    (content.mediaUrls.mapNotNull { entry ->
        when (entry) {
            is JsonPrimitive -> entry.contentOrNull
            is JsonObject -> ((entry["url"] ?: entry["media_url"]) as? JsonPrimitive)?.contentOrNull
            else -> null
        }
    } + listOfNotNull(content.mediaUrl)).filter { it.isNotBlank() }.distinct()

@Composable
internal fun GuestVideoPlayer(url: String) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val playerHeight = (windowHeight - 220.dp).coerceIn(140.dp, 420.dp)
    var failed by remember(url) { mutableStateOf(false) }
    var buffering by remember(url) { mutableStateOf(true) }
    val player = remember(url) {
        conectate.com.util.CachedVideoPlayback.create(context).apply {
            setMediaItem(conectate.com.util.UbuntuMedia.mediaItem(url))
        }
    }
    DisposableEffect(player, lifecycleOwner) {
        var wasResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        var resumeOnForeground = true
        val requestedAt = android.os.SystemClock.elapsedRealtime()
        var firstFrameReported = false
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                if (!firstFrameReported && conectate.com.BuildConfig.DEBUG) {
                    firstFrameReported = true
                    android.util.Log.d("GuestPlaybackAudit", "first_frame_ms=${android.os.SystemClock.elapsedRealtime() - requestedAt}")
                }
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                buffering = playbackState == Player.STATE_BUFFERING
            }
            override fun onPlayerError(error: PlaybackException) {
                failed = true; buffering = false; player.pause()
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    wasResumed = true
                    if (resumeOnForeground && !failed) player.play()
                }
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    if (wasResumed) resumeOnForeground = player.playWhenReady
                    wasResumed = false
                    player.pause()
                }
                else -> Unit
            }
        }
        player.addListener(listener)
        lifecycleOwner.lifecycle.addObserver(observer)
        player.prepare()
        player.playWhenReady = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            player.removeListener(listener)
            player.release()
        }
    }
    Column {
        if (buffering && !failed) LinearProgressIndicator(Modifier.fillMaxWidth())
        AndroidView(
            factory = { PlayerView(it).apply { this.player = player } },
            update = { it.player = player },
            modifier = Modifier.fillMaxWidth().height(playerHeight),
        )
        if (failed) {
            Text("No pudimos reproducir el video. Revisa tu conexión e inténtalo nuevamente.",
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            TextButton(onClick = {
                failed = false; buffering = true
                player.prepare()
                player.playWhenReady = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            }) { Text("Reintentar video") }
        }
    }
}

@Composable
internal fun GuestContentImage(
    url: String?,
    contentDescription: String,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var attempt by remember(url) { mutableStateOf(0) }
    val original = conectate.com.data.localfallback.UbuntuStorageUrl.originalObjectUrl(url) ?: url
    val preview = conectate.com.core.media.MediaImageRequestFactory.previewUrl(url) ?: original
    val request = remember(url, attempt) {
        conectate.com.core.media.MediaImageRequestFactory.preview(context, url)?.newBuilder()
            ?.data(if (attempt == 0) preview else original)
            ?.size(1080)?.setParameter("guest_retry", attempt)?.build()
    }
    coil.compose.SubcomposeAsyncImage(model = request, contentDescription = contentDescription,
        modifier = modifier, contentScale = contentScale,
        onError = { if (attempt == 0 && preview != original) attempt = 1 },
        loading = { Box(Modifier.fillMaxWidth().height(90.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp)) } },
        error = { Box(Modifier.fillMaxWidth().height(90.dp), contentAlignment = Alignment.Center) { TextButton(onClick = { attempt++ }) { Text("Reintentar imagen") } } },
    )
}
