package com.fergolde.velodrome.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fergolde.velodrome.R
import com.fergolde.velodrome.domain.model.Track
import com.fergolde.velodrome.presentation.screen.home.AlbumCover
import kotlinx.coroutines.flow.StateFlow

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

@Composable
fun MiniPlayer(
    modifier: Modifier = Modifier,
    currentTrack: Track?,
    isPlaying: Boolean,
    positionFlow: StateFlow<Long>,
    onPlayPauseClick: () -> Unit,
    onClick: () -> Unit = {},
    onNextClick: () -> Unit = {},
    onPreviousClick: () -> Unit = {}
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(16.dp))          // clip primero
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick)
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