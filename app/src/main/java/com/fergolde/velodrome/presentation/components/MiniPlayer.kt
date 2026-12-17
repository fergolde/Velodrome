package com.fergolde.velodrome.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.*
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fergolde.velodrome.R
import com.fergolde.velodrome.domain.model.Track
import com.fergolde.velodrome.presentation.screen.home.AlbumCover
import com.fergolde.velodrome.util.formatDuration
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Avance de la barra de progreso del mini-player, de 0 a 1.
 *
 * Es una función pura para que el test de JVM fije la aritmética sin Compose.
 * Sin duración conocida (track nulo o duración 0) el progreso es 0, igual que
 * antes de aislar la lectura de la posición. El resultado se acota a 0..1
 * porque [androidx.compose.foundation.layout.fillMaxWidth] lanza con fracciones
 * fuera de ese rango.
 */
internal fun progressFraction(positionMs: Long, durationSec: Int): Float =
    if (durationSec > 0) {
        ((positionMs / 1000).toInt().toFloat() / durationSec.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

/**
 * Destino de seek en milisegundos para una fracción del ancho táctil (S4).
 *
 * Función pura para fijar en JVM el clamping y el caso de duración nula sin
 * levantar Compose. La fracción se acota a 0..1; una duración no positiva no
 * tiene destino válido y devuelve 0. Un NaN se trata como 0 para que no se cuele
 * como posición inválida en el reproductor.
 */
internal fun seekTargetMs(fraction: Float, durationSec: Int): Long {
    if (durationSec <= 0) return 0L
    val clamped = if (fraction.isNaN()) 0f else fraction.coerceIn(0f, 1f)
    return (clamped.toDouble() * durationSec * 1000.0).roundToLong()
}

/** Variante del MiniPlayer según la clase de ancho de ventana (S3). */
internal enum class MiniPlayerLayout { Compact, Medium, Expanded }

/**
 * Elige la variante del MiniPlayer para una clase de ancho (S3).
 *
 * `Compact` conserva el teléfono de siempre; `Medium` y `Expanded` son las dos
 * orientaciones de tablet, con la misma anatomía y distinta proporción del seek.
 * Cualquier clase no reconocida cae en `Compact`, el layout con menos superficie
 * de cambio.
 */
internal fun miniPlayerLayoutFor(widthSizeClass: WindowWidthSizeClass): MiniPlayerLayout =
    when (widthSizeClass) {
        WindowWidthSizeClass.Medium -> MiniPlayerLayout.Medium
        WindowWidthSizeClass.Expanded -> MiniPlayerLayout.Expanded
        else -> MiniPlayerLayout.Compact
    }

@Composable
fun MiniPlayer(
    modifier: Modifier = Modifier,
    currentTrack: Track?,
    isPlaying: Boolean,
    positionFlow: StateFlow<Long>,
    onPlayPauseClick: () -> Unit,
    onClick: () -> Unit = {},
    onNextClick: () -> Unit = {},
    onPreviousClick: () -> Unit = {},
    onSeek: (Long) -> Unit = {}
) {
    val layout = miniPlayerLayoutFor(currentWindowWidthSizeClass())
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(16.dp))          // clip primero
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick)
    ) {
        when (layout) {
            MiniPlayerLayout.Compact -> CompactMiniPlayerContent(
                currentTrack = currentTrack,
                isPlaying = isPlaying,
                positionFlow = positionFlow,
                onPlayPauseClick = onPlayPauseClick,
                onNextClick = onNextClick,
                onPreviousClick = onPreviousClick,
            )
            MiniPlayerLayout.Medium -> MediumMiniPlayerContent(
                currentTrack = currentTrack,
                isPlaying = isPlaying,
                positionFlow = positionFlow,
                onPlayPauseClick = onPlayPauseClick,
                onNextClick = onNextClick,
                onPreviousClick = onPreviousClick,
                onSeek = onSeek,
            )
            MiniPlayerLayout.Expanded -> ExpandedMiniPlayerContent(
                currentTrack = currentTrack,
                isPlaying = isPlaying,
                positionFlow = positionFlow,
                onPlayPauseClick = onPlayPauseClick,
                onNextClick = onNextClick,
                onPreviousClick = onPreviousClick,
                onSeek = onSeek,
            )
        }
    }
}

/**
 * Contenido del MiniPlayer de teléfono (`Compact`).
 *
 * Es la guarda de regresión: conserva exactamente el layout y las medidas de
 * siempre (68dp de alto, portada 44dp, barra decorativa de 2dp).
 */
@Composable
private fun CompactMiniPlayerContent(
    currentTrack: Track?,
    isPlaying: Boolean,
    positionFlow: StateFlow<Long>,
    onPlayPauseClick: () -> Unit,
    onNextClick: () -> Unit,
    onPreviousClick: () -> Unit,
) {
    Column {
        // Contenido principal
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(68.dp)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Portada
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                AlbumCover(
                    coverArtId = currentTrack?.coverArtId,
                    contentDescription = null,
                    size = 44.dp,
                    cornerRadius = 8.dp
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            // Título y artista
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = currentTrack?.title
                        ?: stringResource(R.string.player_unknown_track),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = currentTrack?.artistName
                        ?: stringResource(R.string.artists_unknown),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Controles — IconButton da área táctil correcta de 48dp
            IconButton(onClick = onPreviousClick) {
                Icon(
                    Icons.Default.SkipPrevious,
                    contentDescription = stringResource(R.string.player_previous),
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(24.dp)
                )
            }

            // Botón play/pause: el círculo visible sigue en 36dp, pero el
            // área táctil/semántica es de 48dp (mínimo accesible).
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = onPlayPauseClick
                    ),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isPlaying)
                            stringResource(R.string.player_pause)
                        else
                            stringResource(R.string.play),
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            IconButton(onClick = onNextClick) {
                Icon(
                    Icons.Default.SkipNext,
                    contentDescription = stringResource(R.string.player_next),
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(24.dp)
                )
            }
        }

        // Barra de progreso integrada en la parte inferior del contenedor.
        // La posición se recoge dentro de la barra: llega a 1 Hz y solo
        // recompone esta hoja, no la portada, el título ni los controles.
        MiniPlayerProgressBar(
            positionFlow = positionFlow,
            durationSec = currentTrack?.durationSec ?: 0,
        )
    }
}

/**
 * Contenido tablet vertical o estrecha (`Medium`): misma anatomía que `Expanded`
 * con el seek plegado como línea interactiva al borde inferior de la tira (S3).
 */
@Composable
private fun MediumMiniPlayerContent(
    currentTrack: Track?,
    isPlaying: Boolean,
    positionFlow: StateFlow<Long>,
    onPlayPauseClick: () -> Unit,
    onNextClick: () -> Unit,
    onPreviousClick: () -> Unit,
    onSeek: (Long) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MiniPlayerTabletCover(currentTrack)
            MiniPlayerTabletInfo(
                currentTrack = currentTrack,
                modifier = Modifier.weight(1f),
            )
            MiniPlayerTabletTransport(
                isPlaying = isPlaying,
                onPlayPauseClick = onPlayPauseClick,
                onNextClick = onNextClick,
                onPreviousClick = onPreviousClick,
            )
        }
        MediumSeekLine(
            positionFlow = positionFlow,
            durationSec = currentTrack?.durationSec ?: 0,
            onSeek = onSeek,
        )
    }
}

/**
 * Contenido tablet ancha (`Expanded`): portada e info a la izquierda, scrubber
 * interactivo en el centro y transporte a la derecha (S1-S4).
 */
@Composable
private fun ExpandedMiniPlayerContent(
    currentTrack: Track?,
    isPlaying: Boolean,
    positionFlow: StateFlow<Long>,
    onPlayPauseClick: () -> Unit,
    onNextClick: () -> Unit,
    onPreviousClick: () -> Unit,
    onSeek: (Long) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(76.dp)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        MiniPlayerTabletCover(currentTrack)
        MiniPlayerTabletInfo(
            currentTrack = currentTrack,
            modifier = Modifier.weight(1f),
        )
        ExpandedSeek(
            positionFlow = positionFlow,
            durationSec = currentTrack?.durationSec ?: 0,
            onSeek = onSeek,
            modifier = Modifier.weight(2f),
        )
        MiniPlayerTabletTransport(
            isPlaying = isPlaying,
            onPlayPauseClick = onPlayPauseClick,
            onNextClick = onNextClick,
            onPreviousClick = onPreviousClick,
        )
    }
}

/** Portada de tablet: 56dp y, al tocarla, el gesto de la tira abre el reproductor. */
@Composable
private fun MiniPlayerTabletCover(currentTrack: Track?) {
    Box(
        modifier = Modifier
            .size(56.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        AlbumCover(
            coverArtId = currentTrack?.coverArtId,
            contentDescription = null,
            size = 56.dp,
            cornerRadius = 12.dp,
        )
    }
}

/** Título y artista compartidos por las dos orientaciones de tablet. */
@Composable
private fun MiniPlayerTabletInfo(
    currentTrack: Track?,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = currentTrack?.title
                ?: stringResource(R.string.player_unknown_track),
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = currentTrack?.artistName
                ?: stringResource(R.string.artists_unknown),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Transporte de tablet: hit-areas de 56/64dp con separación de 8dp, sin agrandar
 * los iconos ni el círculo visible de play/pause (S2).
 */
@Composable
private fun MiniPlayerTabletTransport(
    isPlaying: Boolean,
    onPlayPauseClick: () -> Unit,
    onNextClick: () -> Unit,
    onPreviousClick: () -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MiniPlayerTransportIconButton(
            size = 56.dp,
            onClick = onPreviousClick,
            icon = Icons.Default.SkipPrevious,
            contentDescription = stringResource(R.string.player_previous),
        )
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                    onClick = onPlayPauseClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isPlaying)
                        stringResource(R.string.player_pause)
                    else
                        stringResource(R.string.play),
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        MiniPlayerTransportIconButton(
            size = 56.dp,
            onClick = onNextClick,
            icon = Icons.Default.SkipNext,
            contentDescription = stringResource(R.string.player_next),
        )
    }
}

@Composable
private fun MiniPlayerTransportIconButton(
    size: Dp,
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(24.dp),
        )
    }
}

/**
 * Scrubber central de `Expanded`. Lee [positionFlow] en esta hoja para que el
 * tick de 1 Hz solo recomponga el seek, no el resto de la tira.
 */
@Composable
private fun ExpandedSeek(
    positionFlow: StateFlow<Long>,
    durationSec: Int,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentPosition by positionFlow.collectAsStateWithLifecycle()
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val fractional = dragFraction ?: progressFraction(currentPosition, durationSec)
    val shownPositionMs = dragFraction?.let { seekTargetMs(it, durationSec) } ?: currentPosition
    val shownSec = (shownPositionMs / 1000).coerceAtLeast(0L).toInt()
    val remainingSec = (durationSec - shownSec).coerceAtLeast(0)
    val seekLabel = stringResource(R.string.player_seek)
    val positionState = stringResource(
        R.string.player_position_state,
        formatDuration(shownSec),
        formatDuration(durationSec.coerceAtLeast(0)),
    )
    val latestOnSeek by rememberUpdatedState(onSeek)
    val latestDuration by rememberUpdatedState(durationSec)
    var widthPx by remember { mutableFloatStateOf(0f) }
    val thumbHalfPx = with(LocalDensity.current) { 7.dp.toPx() }
    val tabularStyle = TextStyle(fontFeatureSettings = "tnum")

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = formatDuration(shownSec),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
            style = tabularStyle,
            maxLines = 1,
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(28.dp)
                .onSizeChanged { widthPx = it.width.toFloat() }
                .semantics {
                    contentDescription = seekLabel
                    stateDescription = positionState
                    progressBarRangeInfo = ProgressBarRangeInfo(fractional, 0f..1f)
                }
                .seekInput(
                    widthPx = { widthPx },
                    durationSec = { latestDuration },
                    onFractionChange = { dragFraction = it },
                    onSeekFraction = { fraction ->
                        latestOnSeek(seekTargetMs(fraction, latestDuration))
                    },
                )
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .align(Alignment.CenterStart)
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(fractional)
                    .height(6.dp)
                    .align(Alignment.CenterStart)
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.primary)
            )
            if (widthPx > 0f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .offset {
                            IntOffset((fractional * widthPx - thumbHalfPx).roundToInt(), 0)
                        }
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                )
            }
        }
        Text(
            text = "-${formatDuration(remainingSec)}",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
            style = tabularStyle,
            maxLines = 1,
        )
    }
}

/**
 * Seek plegado de `Medium`: línea interactiva de 20dp de alto y ancho completo
 * pegada al borde inferior de la tira. También lee [positionFlow] en su propia
 * hoja para aislar la recomposición de 1 Hz.
 */
@Composable
private fun MediumSeekLine(
    positionFlow: StateFlow<Long>,
    durationSec: Int,
    onSeek: (Long) -> Unit,
) {
    val currentPosition by positionFlow.collectAsStateWithLifecycle()
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val fractional = dragFraction ?: progressFraction(currentPosition, durationSec)
    val shownPositionMs = dragFraction?.let { seekTargetMs(it, durationSec) } ?: currentPosition
    val shownSec = (shownPositionMs / 1000).coerceAtLeast(0L).toInt()
    val seekLabel = stringResource(R.string.player_seek)
    val positionState = stringResource(
        R.string.player_position_state,
        formatDuration(shownSec),
        formatDuration(durationSec.coerceAtLeast(0)),
    )
    val latestOnSeek by rememberUpdatedState(onSeek)
    val latestDuration by rememberUpdatedState(durationSec)
    var widthPx by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(20.dp)
            .onSizeChanged { widthPx = it.width.toFloat() }
            .semantics {
                contentDescription = seekLabel
                stateDescription = positionState
                progressBarRangeInfo = ProgressBarRangeInfo(fractional, 0f..1f)
            }
            .seekInput(
                widthPx = { widthPx },
                durationSec = { latestDuration },
                onFractionChange = { dragFraction = it },
                onSeekFraction = { fraction ->
                    latestOnSeek(seekTargetMs(fraction, latestDuration))
                },
            )
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(start = 14.dp, end = 14.dp, bottom = 4.dp)
                .height(4.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(fractional)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.primary)
            )
        }
    }
}

/**
 * Gesto compartido de tap y arrastre sobre el seek.
 *
 * Actualiza la fracción local mientras se arrastra para que la barra siga el
 * dedo sin esperar al reproductor, y confirma un único seek al soltar. Los
 * lambdas leen estado persistente (`rememberUpdatedState` en la hoja) para que
 * el bloque de `pointerInput` no se reinicie en cada tick ni quede con la
 * duración del track anterior.
 */
private fun Modifier.seekInput(
    widthPx: () -> Float,
    durationSec: () -> Int,
    onFractionChange: (Float?) -> Unit,
    onSeekFraction: (Float) -> Unit,
): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        down.consume()
        val pointerId = down.id
        val startWidth = widthPx()
        var fraction = if (startWidth > 0f) {
            (down.position.x / startWidth).coerceIn(0f, 1f)
        } else {
            0f
        }
        onFractionChange(fraction)
        try {
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                if (!change.pressed) {
                    change.consume()
                    break
                }
                val width = widthPx()
                if (width > 0f) {
                    val next = (change.position.x / width).coerceIn(0f, 1f)
                    if (next != fraction) {
                        fraction = next
                        onFractionChange(fraction)
                    }
                }
                change.consume()
            }
            if (durationSec() > 0) {
                onSeekFraction(fraction)
            }
        } finally {
            onFractionChange(null)
        }
    }
}

/**
 * Barra de progreso del mini-player.
 *
 * Se lleva la lectura de [positionFlow] a este composable hoja para que la
 * actualización periódica de la posición (1 Hz) invalide solo este nodo. El
 * resto del mini-player se recompone únicamente cuando cambia el track o el
 * estado de reproducción.
 */
@Composable
private fun MiniPlayerProgressBar(
    positionFlow: StateFlow<Long>,
    durationSec: Int,
) {
    val currentPosition by positionFlow.collectAsStateWithLifecycle()

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(2.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(progressFraction(currentPosition, durationSec))
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.primary)
        )
    }
}
