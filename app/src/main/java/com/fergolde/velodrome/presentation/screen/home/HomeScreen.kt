package com.fergolde.velodrome.presentation.screen.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.OfflinePin
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.fergolde.velodrome.R
import com.fergolde.velodrome.domain.model.Album
import com.fergolde.velodrome.domain.model.Playlist
import com.fergolde.velodrome.presentation.components.VeloListBottomClearance
import com.fergolde.velodrome.presentation.components.VeloSectionHeader
import com.fergolde.velodrome.ui.theme.DmSansFontFamily
import com.fergolde.velodrome.ui.theme.VeloPalette
import kotlin.time.Duration.Companion.milliseconds

// ─── SCREEN ──────────────────────────────────────────────────────────────────

/**
 * Content types de los items que se repiten en las listas perezosas.
 *
 * Las listas de esta app son heterogéneas: en la misma `LazyColumn` conviven
 * carruseles, chips, botones y filas de feedback. Declarar el `contentType` le
 * permite a Compose reutilizar la composición de un item que sale de pantalla
 * para otro de la misma forma, en vez de componerlo de cero. Los valores son
 * constantes para que el test de JVM pueda verificar que son únicos y no vacíos.
 */
internal object VeloListItemTypes {
    const val Album = "velo-item-album"
    const val Playlist = "velo-item-playlist"
    const val Artist = "velo-item-artist"
    const val Track = "velo-item-track"
    const val Placeholder = "velo-item-placeholder"
    const val Feedback = "velo-item-feedback"
}

/** Secciones de la lista heterogénea del Home, en orden de aparición. */
internal enum class HomeSection {
    Shuffle,
    NewArrivals,
    RecentlyPlayed,
    MostPlayed,
    Playlists,
    Explore,
}

/**
 * Key estable de cada sección del Home.
 *
 * Sin key, la `LazyColumn` identifica los items por posición y cualquier
 * sección que aparezca o desaparezca (las playlists) recompone a todas las que
 * están debajo. Son constantes únicas a propósito: el test de JVM lo verifica.
 */
internal fun homeSectionKey(section: HomeSection): String = when (section) {
    HomeSection.Shuffle -> "home-shuffle"
    HomeSection.NewArrivals -> "home-new-arrivals"
    HomeSection.RecentlyPlayed -> "home-recently-played"
    HomeSection.MostPlayed -> "home-most-played"
    HomeSection.Playlists -> "home-playlists"
    HomeSection.Explore -> "home-explore"
}

/**
 * Content type de cada sección del Home.
 *
 * Los tres carruseles de álbumes comparten tipo porque tienen la misma forma de
 * item: así Compose puede reutilizar el slot entre ellos.
 */
internal fun homeSectionContentType(section: HomeSection): String = when (section) {
    HomeSection.Shuffle -> "home-section-shuffle"
    HomeSection.NewArrivals,
    HomeSection.RecentlyPlayed,
    HomeSection.MostPlayed -> "home-section-album-carousel"
    HomeSection.Playlists -> "home-section-playlist-carousel"
    HomeSection.Explore -> "home-section-feature-cards"
}

/** Item de sección con key y content type estables, en vez de `item { }` posicional. */
private fun LazyListScope.homeSection(
    section: HomeSection,
    content: @Composable LazyItemScope.() -> Unit,
) = item(
    key = homeSectionKey(section),
    contentType = homeSectionContentType(section),
    content = content,
)

/**
 * True cuando ninguna sección del Home tiene contenido.
 *
 * Regla pura: las cinco listas vacías. El estado de carga no cuenta, porque el
 * screen decide el spinner antes que el mensaje de vacío.
 */
internal fun homeContentIsEmpty(uiState: HomeUiState): Boolean =
    uiState.latestAlbums.isEmpty() &&
        uiState.randomAlbums.isEmpty() &&
        uiState.topAlbums.isEmpty() &&
        uiState.recentlyPlayedAlbums.isEmpty() &&
        uiState.playlists.isEmpty()

/**
 * Estado derivado de [homeContentIsEmpty] sobre el estado de la pantalla.
 *
 * `derivedStateOf` recalcula cuando cambia el `HomeUiState` pero solo invalida
 * la composición cuando cambia el booleano: llegar a Home no recompone por cada
 * actualización del ViewModel, solo cuando el resultado deja de ser el mismo.
 * El origen se recibe como [State] para leerlo dentro del derivado; capturar el
 * valor por delegado dejaría el cálculo congelado en el primer valor.
 */
internal fun homeContentIsEmptyState(uiState: State<HomeUiState>): State<Boolean> =
    derivedStateOf { homeContentIsEmpty(uiState.value) }

@Composable
fun HomeScreen(
    viewModel: HomeViewModel = hiltViewModel(),
    onAlbumClick: (String) -> Unit = {},
    onPlaylistClick: (String) -> Unit = {},
) {
    val uiState = viewModel.uiState.collectAsStateWithLifecycle()
    // Derivado, no un valor calculado en cada recomposición: leerlo desde el
    // delegado solo invalida el `when` cuando el booleano cambia de verdad.
    val isContentEmpty by remember(uiState) { homeContentIsEmptyState(uiState) }
    val state = uiState.value

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        when {
            state.isLoading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            }

            isContentEmpty -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.home_empty),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontFamily = DmSansFontFamily,
                        fontSize = 14.sp
                    )
                }
            }

            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    // Aire inferior común: sin esto el mini-player tapa el final
                    // de la lista en cuanto la pantalla no declara su propio hueco.
                    contentPadding = PaddingValues(bottom = VeloListBottomClearance),
                ) {

                    // ── Shuffle button ─────────────────────────────────────────────────
                    homeSection(HomeSection.Shuffle) {
                        ShuffleButton(
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 15.dp),
                            onShuffle = { viewModel.playShuffle() }
                        )
                        Spacer(Modifier.height(36.dp))
                    }

                    // ── Recién Añadidos ────────────────────────────────────────────────
                    homeSection(HomeSection.NewArrivals) {
                        VeloSectionHeader(
                            eyebrow = stringResource(R.string.home_new_arrivals),
                            title   = stringResource(R.string.home_recently_added),
                            modifier = Modifier.padding(horizontal = 20.dp),
                            onViewAll = null
                        )
                        Spacer(Modifier.height(16.dp))
                        AlbumCarousel(albums = state.latestAlbums, onAlbumClick = onAlbumClick)
                        Spacer(Modifier.height(36.dp))
                    }
/*
                    // ── Aleatorios ─────────────────────────────────────────────────────
                    item {
                        VeloSectionHeader(
                            eyebrow = stringResource(R.string.home_discover),
                            title   = stringResource(R.string.home_shuffle),
                            modifier = Modifier.padding(horizontal = 20.dp),
                            onViewAll = null
                        )
                        Spacer(Modifier.height(16.dp))
                        AlbumCarousel(albums = state.randomAlbums, onAlbumClick = onAlbumClick)
                        Spacer(Modifier.height(36.dp))
                    }
*/
                    // ── Recientemente Reproducidos ─────────────────────────────────────
                    homeSection(HomeSection.RecentlyPlayed) {
                        VeloSectionHeader(
                            eyebrow = stringResource(R.string.home_just_for_you),
                            title   = stringResource(R.string.home_recently_played),
                            modifier = Modifier.padding(horizontal = 20.dp),
                            onViewAll = null
                        )
                        Spacer(Modifier.height(16.dp))
                        AlbumCarousel(albums = state.recentlyPlayedAlbums, onAlbumClick = onAlbumClick)
                        Spacer(Modifier.height(36.dp))
                    }

                    // ── Más Reproducidos ───────────────────────────────────────────────
                    homeSection(HomeSection.MostPlayed) {
                        VeloSectionHeader(
                            eyebrow = stringResource(R.string.home_your_favorites),
                            title   = stringResource(R.string.home_most_played),
                            modifier = Modifier.padding(horizontal = 20.dp),
                            onViewAll = null
                        )
                        Spacer(Modifier.height(16.dp))
                        AlbumCarousel(albums = state.topAlbums, onAlbumClick = onAlbumClick)
                        Spacer(Modifier.height(36.dp))
                    }

                    // ── Tus Playlists (servidor Navidrome) ────────────────────────────
                    homeSection(HomeSection.Playlists) {
                        if (state.playlists.isNotEmpty()) {
                            VeloSectionHeader(
                                eyebrow = "Navidrome",
                                title   = stringResource(R.string.home_playlists),
                                modifier = Modifier.padding(horizontal = 20.dp),
                                onViewAll = null
                            )
                            Spacer(Modifier.height(16.dp))
                            PlaylistCarousel(
                                playlists = state.playlists,
                                onPlaylistClick = { onPlaylistClick(it.id) }
                            )
                        }
                    }

                    // ── Explora ────────────────────────────────────────────────────────
                    homeSection(HomeSection.Explore) {
                        VeloSectionHeader(
                            eyebrow = stringResource(R.string.home_explore_eyebrow),
                            title   = stringResource(R.string.home_explore_title),
                            modifier = Modifier.padding(horizontal = 20.dp),
                            onViewAll = null
                        )
                        Spacer(Modifier.height(16.dp))
                        FeatureCardsRow(
                            modifier = Modifier.padding(horizontal = 20.dp),
                            onOfflineClick    = { viewModel.playOfflineOnly() },
                            onTop100Click     = { viewModel.playTop100() },
                            onDiscoveryClick  = { viewModel.playDiscovery() },
                            isLoadingTopTracks = state.isLoadingTopTracks,
                        )
                        Spacer(Modifier.height(36.dp))
                    }
                }
            }
        }
    }
}


// ─── SHUFFLE BUTTON ───────────────────────────────────────────────────────────

@Composable
fun ShuffleButton(
    onShuffle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = tween(100),
        label = "shuffleScale",
    )

    Button(
        onClick = {
            pressed = true
            onShuffle()
        },
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .scale(scale),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor   = MaterialTheme.colorScheme.onPrimary,
        ),
        shape = RoundedCornerShape(26.dp),
        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
    ) {
        Icon(
            imageVector = Icons.Default.Shuffle,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.home_shuffle),
            fontFamily = DmSansFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp,
        )
    }

    LaunchedEffect(pressed) {
        if (pressed) {
            kotlinx.coroutines.delay(120.milliseconds)
            pressed = false
        }
    }
}

// ─── SECTION HEADER ──────────────────────────────────────────────────────────



// ─── ALBUM CAROUSEL ───────────────────────────────────────────────────────────

@Composable
fun AlbumCarousel(
    albums: List<Album>,
    onAlbumClick: (String) -> Unit,
    artSize: Dp = 130.dp,
) {
    val listState = rememberLazyListState()
    ArtworkPrefetcher(
        state = listState,
        itemCount = albums.size,
        artworkIdAt = { albums[it].coverUrl },
        size = artSize,
    )
    LazyRow(
        state = listState,
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(albums, key = { it.id }, contentType = { VeloListItemTypes.Album }) { album ->
            VeloAlbumCard(
                album = album,
                artSize = artSize,
                onClick = { onAlbumClick(album.id) },
            )
        }
    }
}

@Composable
fun VeloAlbumCard(
    album: Album,
    artSize: Dp = 130.dp,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(artSize)
            .clickable(onClick = onClick),
    ) {
        AlbumCover(
            coverArtId      = album.coverUrl,
            contentDescription = album.title,
            size            = artSize,
            cornerRadius    = 14.dp,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = album.title,
            fontFamily = DmSansFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            maxLines = 1,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = album.artistName,
            fontFamily = DmSansFontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 11.sp,
            maxLines = 1,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

// ─── FEATURE CARDS ───────────────────────────────────────────────────────────

@Composable
private fun FeatureCardsRow(
    modifier: Modifier = Modifier,
    onOfflineClick:   () -> Unit,
    onTop100Click:    () -> Unit,
    onDiscoveryClick: () -> Unit,
    isLoadingTopTracks: Boolean = false,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        VeloFeatureCard(
            modifier = Modifier.weight(1f),
            title    = stringResource(R.string.home_feature_offline_title),
            subtitle = stringResource(R.string.home_feature_offline_subtitle),
            icon     = Icons.Default.OfflinePin,
            bgColor  = VeloPalette.FeatureOffline,
            onClick  = onOfflineClick,
        )

        VeloFeatureCard(
            modifier = Modifier.weight(1f),
            title    = stringResource(R.string.home_feature_top100_title),
            subtitle = stringResource(R.string.home_feature_top100_subtitle),
            icon     = Icons.AutoMirrored.Filled.TrendingUp,
            bgColor  = VeloPalette.FeatureTop100,
            onClick  = onTop100Click,
            isLoading = isLoadingTopTracks,
        )

        VeloFeatureCard(
            modifier = Modifier.weight(1f),
            title    = stringResource(R.string.home_feature_discovery_title),
            subtitle = stringResource(R.string.home_feature_discovery_subtitle),
            icon     = Icons.Default.TravelExplore,
            bgColor  = VeloPalette.FeatureDiscovery,
            onClick  = onDiscoveryClick,
        )
    }
}

@Composable
fun VeloFeatureCard(
    title:    String,
    subtitle: String,
    icon:     ImageVector,
    bgColor:  Color,
    onClick:  () -> Unit,
    modifier: Modifier = Modifier,
    isLoading: Boolean = false,
) {
    Surface(
        modifier  = modifier
            .height(100.dp)
            .clickable(enabled = !isLoading, onClick = onClick),
        shape     = RoundedCornerShape(18.dp),
        color     = bgColor,
        tonalElevation = 0.dp,
    ) {
        Box {
            // Decorative circle in top-right corner
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .offset(x = 10.dp, y = (-10).dp)
                    .align(Alignment.TopEnd)
                    .background(Color.White.copy(alpha = 0.05f), CircleShape)
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(14.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                if (isLoading) {
                    // Spinner en el hueco del icono mientras el Top 100 se
                    // resuelve; la tarjeta va deshabilitada vía `enabled`.
                    CircularProgressIndicator(
                        color = Color.White.copy(alpha = 0.9f),
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(22.dp),
                    )
                } else {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.9f),
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column {
                    Text(
                        text = title,
                        fontFamily = DmSansFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        color = Color.White,
                    )
                    Text(
                        text = subtitle,
                        fontFamily = DmSansFontFamily,
                        fontWeight = FontWeight.Normal,
                        fontSize = 10.sp,
                        color = Color.White.copy(alpha = 0.6f),
                    )
                }
            }
        }
    }
}

// ─── PLAYLIST CAROUSEL ────────────────────────────────────────────────────────

@Composable
fun PlaylistCarousel(
    playlists: List<Playlist>,
    onPlaylistClick: (Playlist) -> Unit,
    artSize: Dp = 130.dp,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(playlists, key = { it.id }, contentType = { VeloListItemTypes.Playlist }) { playlist ->
            PlaylistCard(
                playlist = playlist,
                onClick = { onPlaylistClick(playlist) },
                artSize = artSize,
            )
        }
    }
}

@Composable
fun PlaylistCard(
    playlist: Playlist,
    onClick: () -> Unit,
    artSize: Dp = 130.dp,
) {
    Column(
        modifier = Modifier
            .width(artSize)
            .clickable(onClick = onClick),
    ) {
        Box(modifier = Modifier.size(artSize)) {
            AlbumCover(
                coverArtId = playlist.coverArtId,
                contentDescription = playlist.name,
                size = artSize,
                cornerRadius = 14.dp,
            )
            Surface(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(40.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.9f),
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = formatPlaylistName(playlist.name),
            fontFamily = DmSansFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            maxLines = 1,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = "${playlist.songCount} ${stringResource(R.string.home_playlist_songs)}",
            fontFamily = DmSansFontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 11.sp,
            maxLines = 1,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

private fun formatPlaylistName(raw: String): String {
    return raw
        .replace('_', ' ')
        .replace(Regex("\\s*\\d+\\s*automatic$", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\s+automatic$", RegexOption.IGNORE_CASE), "")
        .trim()
}
