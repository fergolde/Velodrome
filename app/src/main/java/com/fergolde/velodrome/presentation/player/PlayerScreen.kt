package com.fergolde.velodrome.presentation.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.MarqueeSpacing
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberSliderState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.toMutableStateList
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.fergolde.velodrome.R
import android.content.res.Configuration
import com.fergolde.velodrome.domain.model.Track
import com.fergolde.velodrome.presentation.components.SharedBottomNavigationBar
import com.fergolde.velodrome.presentation.components.VeloSheetShape
import com.fergolde.velodrome.presentation.components.touchTargetSize
import com.fergolde.velodrome.presentation.screen.home.AlbumCover
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.StateFlow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    viewModel: PlayerViewModel = hiltViewModel(),
    onMinimizeClick: () -> Unit = {},
    onHomeClick: () -> Unit = {},
    onExploreClick: () -> Unit = {},
    onSettingsClick: () -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    var showQueue by remember { mutableStateOf(false) }
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    // Auto-cerrar el modal de queue al girar a landscape (ya está inline)
    LaunchedEffect(isLandscape) {
        if (isLandscape) showQueue = false
    }

    // La navegación del reproductor es la misma bottom bar que en el resto de
    // la app, también en tablet: el sheet ocupa toda la ventana.
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            if (isLandscape) {
                // ── Landscape: Row partido ──────────────────────────────────
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(start = 16.dp, end = 12.dp),
                ) {
                    // Left: TopBar + Album Art centrado + SongInfo + SeekBar + Controls
                    Column(
                        modifier = Modifier
                            .fillMaxHeight()
                            .weight(0.35f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        PlayerTopBar(
                            onMinimizeClick = onMinimizeClick,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                        // Album art centrado verticalmente
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            AlbumArt(
                                coverArtId = uiState.currentTrack?.coverArtId,
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        // Controls debajo del album art
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            SongInfoSection(
                                title = uiState.currentTrack?.title ?: stringResource(R.string.player_unknown_track),
                                artist = uiState.currentTrack?.artistName ?: stringResource(R.string.artists_unknown),
                                album = uiState.currentTrack?.albumName ?: stringResource(R.string.albums_unknown_title)
                            )
                            Spacer(Modifier.height(10.dp))
                            PlayerProgress(
                                positionFlow = viewModel.currentPositionSeconds,
                                duration = uiState.currentTrack?.durationSec ?: 0,
                                onSeek = viewModel::onSeek
                            )
                            Spacer(Modifier.height(10.dp))
                            PlaybackControls(
                                isPlaying = uiState.isPlaying,
                                onPlayPauseClick = { viewModel.onPlayPauseClick() },
                                onPreviousClick = { viewModel.onPreviousClick() },
                                onNextClick = { viewModel.onNextClick() },
                                isShuffleEnabled = uiState.isShuffleEnabled,
                                isRepeatEnabled = uiState.isRepeatEnabled,
                                onShuffleClick = { viewModel.toggleShuffle() },
                                onRepeatClick = { viewModel.toggleRepeat() }
                            )
                        }
                        Spacer(Modifier.height(24.dp))
                    }
                    // Right: solo inline Queue
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .weight(0.60f)
                            .padding(start = 20.dp, end = 4.dp)
                    ) {
                        QueueContent(
                            playlist = uiState.playlist,
                            currentIndex = uiState.currentIndex,
                            isPlaying = uiState.isPlaying,
                            onTrackClick = { index ->
                                viewModel.onTrackSelected(index)
                            },
                            onRemoveTrack = viewModel::onRemoveTrack,
                            onQueueReorder = viewModel::onQueueReorder
                        )
                    }
                }
            } else {
                // ── Portrait: layout actual (sin cambios) ──────────────────
                // Gradient overlay
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.06f),
                                    Color.Transparent
                                )
                            )
                        )
                )

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Spacer(modifier = Modifier.height(20.dp))
                    PlayerTopBar(onMinimizeClick = onMinimizeClick)
                    Spacer(modifier = Modifier.height(20.dp))
                    AlbumArt(
                        coverArtId = uiState.currentTrack?.coverArtId,
                    )
                    Spacer(modifier = Modifier.height(32.dp))
                    SongInfoSection(
                        title = uiState.currentTrack?.title ?: stringResource(R.string.player_unknown_track),
                        artist = uiState.currentTrack?.artistName ?: stringResource(R.string.artists_unknown),
                        album = uiState.currentTrack?.albumName ?: stringResource(R.string.albums_unknown_title)
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    PlayerProgress(
                        positionFlow = viewModel.currentPositionSeconds,
                        duration = uiState.currentTrack?.durationSec ?: 0,
                        onSeek = viewModel::onSeek
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    PlaybackControls(
                        isPlaying = uiState.isPlaying,
                        onPlayPauseClick = { viewModel.onPlayPauseClick() },
                        onPreviousClick = { viewModel.onPreviousClick() },
                        onNextClick = { viewModel.onNextClick() },
                        isShuffleEnabled = uiState.isShuffleEnabled,
                        isRepeatEnabled = uiState.isRepeatEnabled,
                        onShuffleClick = { viewModel.toggleShuffle() },
                        onRepeatClick = { viewModel.toggleRepeat() }
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    // El chip reserva su propia área táctil de 48 dp centrando la
                    // píldora de 32 dp, así que el hueco inferior de 8 dp que
                    // aportaba el Spacer ahora sale de ese centrado: la píldora
                    // queda en el mismo sitio.
                    QueueChip(onClick = { showQueue = true })
                }
            }
        }

        // Barra de navegación fija en la parte inferior del player.
        // El reproductor no es una pestaña: `null` deja la barra sin selección.
        SharedBottomNavigationBar(
            selectedTab = null,
            onHomeClick = onHomeClick,
            onExploreClick = onExploreClick,
            onSettingsClick = onSettingsClick
        )
    }


    if (showQueue) {
        ModalBottomSheet(
            onDismissRequest = { showQueue = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            shape = VeloSheetShape,
            dragHandle = {
                Box(
                    modifier = Modifier
                        .padding(top = 12.dp, bottom = 8.dp)
                        .width(36.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f))
                )
            }
        ) {
            QueueContent(
                playlist = uiState.playlist,
                currentIndex = uiState.currentIndex,
                isPlaying = uiState.isPlaying,
                onTrackClick = { index ->
                    viewModel.onTrackSelected(index)
                    showQueue = false
                },
                onRemoveTrack = viewModel::onRemoveTrack,
                onQueueReorder = viewModel::onQueueReorder,
                blockParentOverscroll = true
            )
            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@Composable
private fun PlayerProgress(
    positionFlow: StateFlow<Int>,
    duration: Int,
    onSeek: (Int) -> Unit
) {
    val currentPosition by positionFlow.collectAsStateWithLifecycle()

    SeekBar(
        currentPosition = currentPosition,
        duration = duration,
        onSeek = onSeek
    )
}

// ─── Top Bar ──────────────────────────────────────────────────────────────────

@Composable
fun PlayerTopBar(
    modifier: Modifier = Modifier,
    onMinimizeClick: () -> Unit = {}
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        // Texto centrado REAL
        Text(
            text = stringResource(R.string.player_now_playing).uppercase(),
            color = MaterialTheme.colorScheme.primary,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 2.sp
        )

        // Botón alineado a la izquierda
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.CenterStart),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onMinimizeClick) {
                Icon(
                    Icons.Default.KeyboardArrowDown,
                    contentDescription = stringResource(R.string.player_minimize),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp)
                )
            }
        }
    }
}

// ─── Album Art with breathing animation ───────────────────────────────────────

@Composable
fun AlbumArt(
    coverArtId: String? = null,
) {
    Surface(
        modifier = Modifier
            .aspectRatio(1f)
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp)),
        color = MaterialTheme.colorScheme.surface
    ) {
        AlbumCover(
            coverArtId = coverArtId,
            contentDescription = null,
            size = 0.dp,
            cornerRadius = 28.dp,
            modifier = Modifier.fillMaxSize()
        )
    }
}

// ─── Song Info ─────────────────────────────────────────────────────────────────

@Composable
fun SongInfoSection(
    title: String,
    artist: String,
    album: String
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        MarqueeText(
            text = title,
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = 26.sp,
            fontWeight = FontWeight.ExtraBold,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = artist,
                color = MaterialTheme.colorScheme.primary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(R.string.dot_separator),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                fontSize = 15.sp
            )
            MarqueeText(
                text = album,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                fontSize = 13.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Start,
            )
        }
    }
}

// ─── Seek Bar (standalone, más respirable) ────────────────────────────────────

@Composable
fun SeekBar(
    currentPosition: Int,
    duration: Int,
    onSeek: (Int) -> Unit
) {
    // While dragging, the slider follows local state and only commits a single
    // seek when the gesture ends — otherwise every frame fires an IPC seek plus
    // a full queue serialization.
    var isDragging by remember { mutableStateOf(false) }
    var dragProgress by remember { mutableFloatStateOf(0f) }

    val progress = if (duration > 0) currentPosition.toFloat() / duration.toFloat() else 0f
    val shownPosition = if (isDragging) (dragProgress * duration).toInt() else currentPosition
    // El slider no fija altura propia: recortarlo a 20dp dejaba el área táctil
    // por debajo del mínimo de 48dp. El estado de posición se anuncia al lector.
    val positionState = stringResource(
        R.string.player_position_state,
        formatTime(shownPosition),
        formatTime(duration)
    )

    // El overload con `value` está deprecado en Material3 1.5.0: el ancla la
    // define el estado (SliderState). La semántica de arrastre no cambia: el
    // estado se sincroniza desde el progreso local en cada recomposición y el
    // seek se confirma una sola vez al soltar.
    val sliderState = rememberSliderState()
    sliderState.value = if (isDragging) dragProgress else progress

    Column(modifier = Modifier.fillMaxWidth()) {
        // Slider interactivo
        Slider(
            state = sliderState,
            onValueChange = { newProgress ->
                isDragging = true
                dragProgress = newProgress
            },
            onValueChangeFinished = {
                if (duration > 0) {
                    onSeek((dragProgress * duration).toInt())
                }
                isDragging = false
            },
            modifier = Modifier
                .fillMaxWidth()
                .semantics { stateDescription = positionState },
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
            )
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = formatTime(shownPosition),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = formatTime(duration),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

// ─── Playback Controls (sin panel, diseño abierto tipo Spotify) ───────────────

@Composable
fun PlaybackControls(
    isPlaying: Boolean = false,
    onPlayPauseClick: () -> Unit = {},
    onPreviousClick: () -> Unit = {},
    onNextClick: () -> Unit = {},
    isShuffleEnabled: Boolean = false,
    isRepeatEnabled: Boolean = false,
    onShuffleClick: () -> Unit = {},
    onRepeatClick: () -> Unit = {}
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Shuffle
        PlaybackToggle(
            icon = Icons.Outlined.Shuffle,
            checked = isShuffleEnabled,
            contentDescription = stringResource(R.string.player_shuffle),
            tint = if (isShuffleEnabled) MaterialTheme.colorScheme.primary
                   else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            onClick = onShuffleClick
        )

        // Previous
        IconButton(
            onClick = onPreviousClick,
            modifier = Modifier.size(52.dp)
        ) {
            Icon(
                Icons.Default.SkipPrevious,
                contentDescription = stringResource(R.string.player_previous),
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.9f),
                modifier = Modifier.size(36.dp)
            )
        }

        // Play / Pause — botón principal
        PlayPauseButton(
            isPlaying = isPlaying,
            onClick = onPlayPauseClick
        )

        // Next
        IconButton(
            onClick = onNextClick,
            modifier = Modifier.size(52.dp)
        ) {
            Icon(
                Icons.Default.SkipNext,
                contentDescription = stringResource(R.string.player_next),
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.9f),
                modifier = Modifier.size(36.dp)
            )
        }

        // Repeat
        PlaybackToggle(
            icon = Icons.Outlined.Repeat,
            checked = isRepeatEnabled,
            contentDescription = stringResource(R.string.player_repeat),
            tint = if (isRepeatEnabled) MaterialTheme.colorScheme.primary
                   else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            onClick = onRepeatClick
        )
    }
}

/** Tamaño del dibujo de los conmutadores de reproducción; el área táctil no. */
val PlaybackToggleIconSize: Dp = 22.dp

/**
 * Conmutador de reproducción (aleatorio / repetir).
 *
 * `toggleable` no es cosmético: publica en la semántica que el control es un
 * conmutador y cuál es su estado, así que un lector de pantalla anuncia
 * "Aleatorio, activado/desactivado" en vez de un botón sin estado. El texto del
 * estado lo aporta la plataforma (cadenas del sistema): a propósito no se añade
 * `stateDescription`, porque eso exigiría cadenas nuevas en `strings.xml` y
 * `values-en/strings.xml` para decir lo mismo. La caja de
 * 48 dp es la misma área táctil que ya medía el `IconButton`, y el dibujo sigue
 * en [PlaybackToggleIconSize]: el diseño no cambia.
 *
 * @param icon icono del control; se pinta sin descripción propia para que el
 *   lector de pantalla anuncie una sola vez la etiqueta del conmutador.
 * @param checked estado actual del conmutador.
 * @param contentDescription nombre de la acción, sin la palabra de estado: esa
 *   la aporta la semántica del propio `toggleable`.
 * @param tint color del icono, que ya distingue encendido y apagado.
 */
@Composable
private fun PlaybackToggle(
    icon: ImageVector,
    checked: Boolean,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(touchTargetSize(PlaybackToggleIconSize))
            .clip(CircleShape)
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = { onClick() },
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple()
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(PlaybackToggleIconSize)
        )
    }
}

@Composable
fun PlayPauseButton(
    isPlaying: Boolean,
    onClick: () -> Unit
) {
    val scale by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0.95f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "playPauseScale"
    )

    Box(
        modifier = Modifier
            .size(72.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
            contentDescription = if (isPlaying) stringResource(R.string.player_pause) else stringResource(R.string.play),
            tint = MaterialTheme.colorScheme.background,
            modifier = Modifier.size(34.dp)
        )
    }
}

// ─── Queue Chip ────────────────────────────────────────────────────────────────

/**
 * Altura de la píldora del chip de cola. Es el tamaño visible y no cambia: el
 * área táctil se resuelve aparte, en [touchTargetSize].
 */
val QueueChipVisualHeight: Dp = 32.dp

@Composable
fun QueueChip(onClick: () -> Unit) {
    // La píldora dibuja 32 dp, pero el dedo necesita 48: el contenedor reserva el
    // área táctil mínima y centra el chip dentro, así se ve igual y el hueco
    // inferior que antes daba el Spacer sale ahora de ese centrado.
    Box(
        modifier = Modifier
            .height(touchTargetSize(QueueChipVisualHeight))
            .clickable(
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            //shape = CircleShape,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.height(QueueChipVisualHeight)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.QueueMusic,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.player_next_up).uppercase(),
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.5.sp
                )
            }
        }
    }
}

// ─── Queue ─────────────────────────────────────────────────────────────────────

@Composable
fun QueueContent(
    playlist: List<Track>,
    currentIndex: Int,
    isPlaying: Boolean,
    onTrackClick: (Int) -> Unit,
    onRemoveTrack: (Int) -> Unit = {},
    onQueueReorder: (Int, Int) -> Unit = { _, _ -> },
    blockParentOverscroll: Boolean = false
) {
    val listState = rememberLazyListState()
    var draggingIndex by remember { mutableStateOf<Int?>(null) }
    var originIndex by remember { mutableIntStateOf(0) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var itemHeightPx by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current

    // In the queue sheet the LazyColumn sits inside a ModalBottomSheet. Material3
    // forwards any scroll delta the list can't consume to the sheet's anchored
    // draggable, so hitting the list boundary bounces the sheet toward dismiss or
    // expand in a loop until the next touch. Swallowing the leftover post-scroll
    // (and post-fling velocity) here starves the parent sheet of that delta,
    // while leaving the sheet's pre-scroll dismissal gesture untouched.
    val parentOverscrollGuard = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset = if (source == NestedScrollSource.UserInput) available else Offset.Zero

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
                available
        }
    }

    // Follow playback ONLY when the song itself changes: every reorder commit
    // shifts currentIndex, and keying on it would yank the viewport to the
    // playing song right after each drop. Skipped while a drag is active.
    val currentTrackId = playlist.getOrNull(currentIndex)?.id
    LaunchedEffect(currentTrackId) {
        if (currentTrackId != null && draggingIndex == null && currentIndex in playlist.indices) {
            listState.animateScrollToItem(currentIndex)
        }
    }

    // Stable per-track identity (duplicates get a "#n" suffix) paired with its
    // track, so the drag can reorder pairs without ever colliding keys.
    val keyedItems: List<Pair<String, Track>> = remember(playlist) {
        val seen = HashMap<String, Int>()
        playlist.map { track ->
            val occurrence = (seen[track.id] ?: 0) + 1
            seen[track.id] = occurrence
            (if (occurrence == 1) track.id else "${track.id}#${occurrence - 1}") to track
        }
    }

    // Visual copy reordered live while dragging. Media3 is NOT touched until
    // drop: one onQueueReorder(original -> final) lands as a single native
    // moveMediaItem instead of a burst of swaps.
    val visualItems = remember(keyedItems) { keyedItems.toMutableStateList() }

    val slotSpacingPx = with(density) { 2.dp.toPx() }
    fun slotStep(): Float =
        (itemHeightPx.takeIf { it > 0f } ?: with(density) { 68.dp.toPx() }) + slotSpacingPx

    fun endDrag(commit: Boolean) {
        val from = originIndex
        val to = draggingIndex
        draggingIndex = null
        dragOffsetY = 0f
        if (commit && to != null && from != to &&
            from in playlist.indices && to in playlist.indices
        ) {
            // Apply the identical move locally BEFORE notifying the manager:
            // the UI never shows a stale order while waiting for the playlist
            // emission, which then reconciles to exactly this arrangement.
            val moved = visualItems.removeAt(from)
            visualItems.add(to, moved)
            onQueueReorder(from, to)
        } else {
            visualItems.clear()
            visualItems.addAll(keyedItems)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = stringResource(R.string.player_next_up).uppercase(),
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp
                )
            }
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary
            ) {
                Text(
                    text = "${playlist.size}",
                    color = MaterialTheme.colorScheme.onPrimaryFixed,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        LazyColumn(
            state = listState,
            modifier = if (blockParentOverscroll) Modifier.nestedScroll(parentOverscrollGuard) else Modifier,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            itemsIndexed(visualItems, key = { _, item -> item.first }) { pos, item ->
                val isDragging = draggingIndex == pos
                Box(
                    modifier = Modifier
                        .zIndex(if (isDragging) 1f else 0f)
                        .offset { IntOffset(0, if (isDragging) dragOffsetY.roundToInt() else 0) }
                ) {
                    QueueTrackItem(
                        track = item.second,
                        index = pos,
                        isCurrentTrack = pos == currentIndex,
                        isPlaying = isPlaying,
                        onClick = { if (draggingIndex == null) onTrackClick(pos) },
                        onRemove = { if (draggingIndex == null) onRemoveTrack(pos) },
                        modifier = Modifier.onSizeChanged { size ->
                            if (itemHeightPx == 0f) itemHeightPx = size.height.toFloat()
                        },
                        isDragging = isDragging,
                        onDragStart = {
                            draggingIndex = pos
                            originIndex = pos
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        },
                        onDragBy = { delta ->
                            var i = draggingIndex ?: return@QueueTrackItem
                            val step = slotStep()
                            if (step <= 0f) return@QueueTrackItem
                            // Clamp so the dragged card can never fly past the
                            // first/last slots: at position i it may travel up to
                            // i steps upward (+half-step overshoot) and
                            // (lastIndex-i) steps downward.
                            val minOffset = -(i * step) - step / 2f
                            val maxOffset = ((visualItems.lastIndex - i) * step) + step / 2f
                            dragOffsetY = (dragOffsetY + delta).coerceIn(minOffset, maxOffset)
                            while (abs(dragOffsetY) > step / 2f) {
                                val target = i + if (dragOffsetY > 0f) 1 else -1
                                if (target !in visualItems.indices) break
                                val tmp = visualItems[i]
                                visualItems[i] = visualItems[target]
                                visualItems[target] = tmp
                                draggingIndex = target
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                i = target
                                dragOffsetY -= if (dragOffsetY > 0f) step else -step
                                val newMin = -(i * step) - step / 2f
                                val newMax = ((visualItems.lastIndex - i) * step) + step / 2f
                                dragOffsetY = dragOffsetY.coerceIn(newMin, newMax)
                            }
                        },
                        onDragEnd = { endDrag(commit = true) },
                        onDragCancel = { endDrag(commit = false) }
                    )
                }
            }
        }
    }
}

@Composable
fun QueueTrackItem(
    track: Track,
    index: Int,
    isCurrentTrack: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onRemove: () -> Unit = {},
    isDragging: Boolean = false,
    onDragStart: () -> Unit = {},
    onDragBy: (Float) -> Unit = {},
    onDragEnd: () -> Unit = {},
    onDragCancel: () -> Unit = {}
) {
    var offsetX by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val threshold = with(density) { 100.dp.toPx() }

    // pointerInput(Unit) launches its gesture coroutine once per node and keeps
    // the callbacks captured at first composition. Without this, after a
    // reorder the handle kept reporting the position it had when first
    // composed — dragging one row moved whichever item sat at that fossilized
    // index. rememberUpdatedState lets the never-restarting coroutine always
    // read the latest lambdas (and therefore the current slot).
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnDragBy by rememberUpdatedState(onDragBy)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val currentOnDragCancel by rememberUpdatedState(onDragCancel)

    val bgColor by animateColorAsState(
        targetValue = if (isCurrentTrack)
            MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)
        else Color.Transparent,
        label = "trackBg"
    )

    Box(
        modifier = modifier
            .graphicsLayer {
                if (isDragging) {
                    scaleX = 1.03f
                    scaleY = 1.03f
                    shadowElevation = 12f
                } else {
                    scaleX = 1f
                    scaleY = 1f
                    shadowElevation = 0f
                }
            }
            .offset { IntOffset(offsetX.roundToInt(), 0) }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onHorizontalDrag = { _, dragAmount ->
                        offsetX = (offsetX + dragAmount).coerceIn(-500f, 500f)
                    },
                    onDragEnd = {
                        if (abs(offsetX) > threshold) {
                            onRemove()
                        } else {
                            offsetX = 0f
                        }
                    },
                    onDragCancel = {
                        offsetX = 0f
                    }
                )
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(bgColor)
                .clickable(onClick = onClick)
                .padding(vertical = 8.dp, horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Portada con overlay de "playing" si es la pista actual
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(10.dp))
            ) {
                AlbumCover(
                    coverArtId = track.coverArtId,
                    contentDescription = null,
                    size = 52.dp,
                    cornerRadius = 10.dp,
                    modifier = Modifier.fillMaxSize()
                )
                // Overlay oscuro + icono solo en la pista actual
                if (isCurrentTrack) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.45f)),
                        contentAlignment = Alignment.Center
                    ) {
                        // Equalizer animado
                        EqualizerBars(isPlaying)
                    }
                }
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    color = if (isCurrentTrack)
                        MaterialTheme.colorScheme.primary
                    else
                        MaterialTheme.colorScheme.onBackground,
                    fontSize = 14.sp,
                    fontWeight = if (isCurrentTrack) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = track.artistName,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = formatTime(track.durationSec),
                    color = if (isCurrentTrack)
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
                    else
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            // Dedicated drag handle: vertical drags here reorder the queue and
            // deliberately block list scrolling; taps/swipes on the rest of the
            // row keep their jump/delete behavior untouched. Crece a 48dp de
            // área de arrastre y se anuncia con nombre propio.
            val dragHandleLabel = stringResource(R.string.queue_drag_handle)
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .semantics { contentDescription = dragHandleLabel }
                    .pointerInput(Unit) {
                        detectVerticalDragGestures(
                            onDragStart = { _ -> currentOnDragStart() },
                            onVerticalDrag = { change, dragAmount ->
                                change.consume()
                                currentOnDragBy(dragAmount)
                            },
                            onDragEnd = { currentOnDragEnd() },
                            onDragCancel = { currentOnDragCancel() }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.DragIndicator,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

// Barras de ecualizador animadas para la pista en reproducción
@Composable
fun EqualizerBars(isPlaying: Boolean) {
    if(isPlaying) {
        val infiniteTransition = rememberInfiniteTransition(label = "eq")

        val bar1 = infiniteTransition.animateFloat(
            initialValue = 0.3f, targetValue = 1f,
            animationSpec = infiniteRepeatable(
                tween(400, easing = FastOutSlowInEasing), RepeatMode.Reverse
            ), label = "b1"
        )
        val bar2 = infiniteTransition.animateFloat(
            initialValue = 1f, targetValue = 0.4f,
            animationSpec = infiniteRepeatable(
                tween(300, easing = FastOutSlowInEasing), RepeatMode.Reverse
            ), label = "b2"
        )
        val bar3 = infiniteTransition.animateFloat(
            initialValue = 0.5f, targetValue = 0.9f,
            animationSpec = infiniteRepeatable(
                tween(500, easing = FastOutSlowInEasing), RepeatMode.Reverse
            ), label = "b3"
        )

        val bars = listOf(bar1, bar2, bar3) // cada uno es State<Float>, declarado con "="

        // Se lee .value dentro del Canvas para dibujar sin recomponer en cada frame
        Canvas(Modifier.size(width = 15.dp, height = 18.dp)) {
            val barWidth = 3.dp.toPx()
            val radius = CornerRadius(2.dp.toPx())
            bars.forEachIndexed { i, bar ->
                val barHeight = size.height * bar.value
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(i * barWidth * 2, size.height - barHeight),
                    size = Size(barWidth, barHeight),
                    cornerRadius = radius,
                )
            }
        }
    }
    else{
        Icon(
            imageVector = Icons.Default.Pause,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(20.dp)
        )
    }
}

// ─── Marquee Text ──────────────────────────────────────────────────────────────

@Composable
fun MarqueeText(
    text: String,
    color: Color,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight = FontWeight.Normal,
    textAlign: androidx.compose.ui.text.style.TextAlign = androidx.compose.ui.text.style.TextAlign.Start

) {
    Text(
        text = text,
        color = color,
        fontSize = fontSize,
        fontWeight = fontWeight,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        textAlign = textAlign,
        modifier = modifier.basicMarquee(
            iterations = Int.MAX_VALUE,
            repeatDelayMillis = 3000,
            initialDelayMillis = 1500,
            velocity = 40.dp,
            spacing = MarqueeSpacing(80.dp)
        )
    )
}

// ─── Utils ─────────────────────────────────────────────────────────────────────

private fun formatTime(seconds: Int): String {
    val mins = seconds / 60
    val secs = seconds % 60
    return "%d:%02d".format(mins, secs)
}
