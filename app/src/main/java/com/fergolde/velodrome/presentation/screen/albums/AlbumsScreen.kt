package com.fergolde.velodrome.presentation.screen.albums

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import com.fergolde.velodrome.R
import com.fergolde.velodrome.domain.model.Album
import com.fergolde.velodrome.domain.model.AlbumSortOrder
import com.fergolde.velodrome.presentation.components.UniversalOptionsSheet
import com.fergolde.velodrome.presentation.components.VeloErrorWithRetry
import com.fergolde.velodrome.presentation.components.VeloSearchBar
import com.fergolde.velodrome.presentation.components.adaptiveGridColumns
import com.fergolde.velodrome.presentation.components.currentWindowWidthSizeClass
import com.fergolde.velodrome.presentation.screen.home.AlbumCover
import com.fergolde.velodrome.presentation.screen.home.ArtworkPrefetcher
import com.fergolde.velodrome.presentation.screen.home.VeloListItemTypes
import com.fergolde.velodrome.ui.theme.DmSansFontFamily

/**
 * Columnas de la grilla de álbumes según el ancho de ventana (S1).
 *
 * La cuenta por clase la resuelve [adaptiveGridColumns]: el teléfono conserva
 * sus tres columnas y las clases de tablet suman.
 */
internal fun albumGridColumns(widthSizeClass: WindowWidthSizeClass): Int =
    adaptiveGridColumns(widthSizeClass, compact = 3, medium = 4, expanded = 5)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlbumsScreen(
    viewModel: AlbumsViewModel = hiltViewModel(),
    onAlbumClick: (Album) -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val pagedAlbums = viewModel.pagedAlbums.collectAsLazyPagingItems()

    var showOptions by remember { mutableStateOf(false) }
    var selectedAlbum by remember { mutableStateOf<Album?>(null) }
    val sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden)
    // S1: las columnas salen del ancho de ventana, ya resuelto por el helper
    // compartido. `GridCells.Fixed` se memoriza por clase de ancho: es un valor
    // estable y su identidad no tiene por qué cambiar en cada recomposición.
    val widthSizeClass = currentWindowWidthSizeClass()
    val gridState = rememberLazyGridState()
    val gridColumns = remember(widthSizeClass) {
        GridCells.Fixed(albumGridColumns(widthSizeClass))
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 15.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    VeloSearchBar(
                        query = uiState.searchQuery,
                        onQueryChange = viewModel::onSearchQueryChange,
                        onClearClick = { viewModel.onSearchQueryChange("") },
                        hint = stringResource(R.string.albums_search_hint),
                    )
                }
                AlbumsSortMenu(
                    sortOrder = uiState.sortOrder,
                    onSortOrderChange = viewModel::onSortOrderChange
                )
            }
            Spacer(modifier = Modifier.height(36.dp))

            Box(modifier = Modifier.fillMaxSize()) {
                when {
                    uiState.isSearching -> {
                        LazyVerticalGrid(
                            columns = gridColumns,
                            state = gridState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 100.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(
                                uiState.searchResults,
                                key = { it.id },
                                contentType = { VeloListItemTypes.Album },
                            ) { album ->
                                AlbumGridCard(
                                    album = album,
                                    onClick = { onAlbumClick(album) },
                                    onLongClick = {
                                        selectedAlbum = album
                                        showOptions = true
                                    }
                                )
                            }
                        }
                    }

                    pagedAlbums.loadState.refresh is LoadState.Loading -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        }
                    }

                    // El error de refresh usa el bloque compartido de
                    // GlobalScaffold: antes había una copia privada aquí y
                    // otra en ArtistsScreen. El padding pasa de 20dp a los
                    // 24dp del compartido (diferencia mínima, unificado).
                    pagedAlbums.loadState.refresh is LoadState.Error -> {
                        val error = (pagedAlbums.loadState.refresh as LoadState.Error).error
                        VeloErrorWithRetry(
                            message = error.localizedMessage ?: stringResource(R.string.error_loading),
                            onRetry = { pagedAlbums.retry() },
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    pagedAlbums.itemCount == 0 -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = stringResource(R.string.albums_empty),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontFamily = DmSansFontFamily,
                                fontSize = 14.sp
                            )
                        }
                    }

                    else -> {
                        ArtworkPrefetcher(
                            state = gridState,
                            itemCount = pagedAlbums.itemCount,
                            artworkIdAt = { pagedAlbums[it]?.coverUrl },
                            size = 200.dp,
                        )
                        LazyVerticalGrid(
                            columns = gridColumns,
                            state = gridState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 100.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(
                                count = pagedAlbums.itemCount,
                                key = pagedAlbums.itemKey { it.id },
                                contentType = { VeloListItemTypes.Album },
                            ) { index ->
                                val album = pagedAlbums[index]
                                if (album != null) {
                                    AlbumGridCard(
                                        album = album,
                                        onClick = { onAlbumClick(album) },
                                        onLongClick = {
                                            selectedAlbum = album
                                            showOptions = true
                                        }
                                    )
                                }
                            }

                            pagedAlbums.apply {
                                when (loadState.append) {
                                    is LoadState.Loading -> item(contentType = VeloListItemTypes.Feedback) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(16.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(24.dp),
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }

                                    is LoadState.Error -> {
                                        val error = (loadState.append as LoadState.Error).error
                                        item(contentType = VeloListItemTypes.Feedback) {
                                            VeloErrorWithRetry(
                                                message = error.localizedMessage ?: stringResource(R.string.error_loading),
                                                onRetry = { pagedAlbums.retry() },
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                    }

                                    else -> {}
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showOptions && selectedAlbum != null) {
            ModalBottomSheet(
                onDismissRequest = { showOptions = false },
                sheetState = sheetState
            ) {
                UniversalOptionsSheet(
                    title = selectedAlbum!!.title,
                    subtitle = "Album - ${selectedAlbum!!.artistName}",
                    coverArtId = selectedAlbum!!.coverUrl,
                    onPlayNow = {
                        viewModel.onPlayAlbumNow(selectedAlbum!!)
                        showOptions = false
                    },
                    onPlayNext = {
                        viewModel.onPlayAlbumNext(selectedAlbum!!)
                        showOptions = false
                    },
                    onAddToQueue = {
                        viewModel.onAddAlbumToQueue(selectedAlbum!!)
                        showOptions = false
                    }
                )
            }
        }
    }
}

@Composable
fun AlbumGridCard(album: Album, onClick: () -> Unit = {}, onLongClick: () -> Unit = {}) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            ),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.5f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                AlbumCover(
                    coverArtId = album.coverUrl,
                    // El título ya se pinta como texto debajo: la portada es
                    // decorativa y no debe repetirlo al lector de pantalla.
                    contentDescription = null,
                    size = 200.dp,
                    cornerRadius = 8.dp,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            // Altura uniforme en toda la rejilla: portada cuadrada (1:1) y
            // título y artista en una única línea con `lineHeight` fijo,
            // así ninguna tarjeta crece por un título largo.
            Text(
                text = album.title,
                color = MaterialTheme.colorScheme.onBackground,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                text = album.artistName,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/**
 * Control de orden de la pantalla de álbumes (S1/S5): botón con el icono de
 * orden que despliega las cuatro opciones, con marca en la vigente. Espejo
 * de `ArtistSortMenu` del detalle de artista.
 */
@Composable
private fun AlbumsSortMenu(
    sortOrder: AlbumSortOrder,
    onSortOrderChange: (AlbumSortOrder) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                Icons.AutoMirrored.Filled.Sort,
                contentDescription = stringResource(R.string.albums_sort_content_description)
            )
        }

        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            AlbumSortOrder.entries.forEach { order ->
                DropdownMenuItem(
                    text = { Text(albumSortOrderLabel(order)) },
                    onClick = {
                        expanded = false
                        onSortOrderChange(order)
                    },
                    trailingIcon = {
                        if (order == sortOrder) {
                            Icon(Icons.Default.Check, contentDescription = null)
                        }
                    }
                )
            }
        }
    }
}

/** Texto visible de cada criterio de orden, resuelto en composición (S5). */
@Composable
private fun albumSortOrderLabel(order: AlbumSortOrder): String = stringResource(
    when (order) {
        AlbumSortOrder.TITLE_ASC -> R.string.albums_sort_title_asc
        AlbumSortOrder.TITLE_DESC -> R.string.albums_sort_title_desc
        AlbumSortOrder.YEAR_ASC -> R.string.albums_sort_year_asc
        AlbumSortOrder.YEAR_DESC -> R.string.albums_sort_year_desc
    }
)
