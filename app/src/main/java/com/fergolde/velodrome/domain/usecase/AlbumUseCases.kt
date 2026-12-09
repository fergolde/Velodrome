package com.fergolde.velodrome.domain.usecase

import com.fergolde.velodrome.domain.model.Album
import com.fergolde.velodrome.domain.repository.AlbumRepository
import javax.inject.Inject

/**
 * Álbumes recién añadidos al servidor.
 *
 * Contrato: devuelve el `Result` del repositorio sin transformar; `size` es el
 * tope solicitado, no un tamaño garantizado, y el fallo llega como
 * `Result.failure` (red o autenticación), nunca como excepción.
 */
class GetLatestAlbumsUseCase @Inject constructor(
    private val repository: AlbumRepository
) {
    suspend operator fun invoke(size: Int = 20): Result<List<Album>> {
        return repository.getLatestAlbums(size)
    }
}

/**
 * Álbumes más reproducidos del servidor.
 *
 * Contrato: devuelve el `Result` del repositorio sin transformar; `size` es el
 * tope solicitado, no un tamaño garantizado.
 */
class GetTopAlbumsUseCase @Inject constructor(
    private val repository: AlbumRepository
) {
    suspend operator fun invoke(size: Int = 20): Result<List<Album>> {
        return repository.getTopAlbums(size)
    }
}

/**
 * Géneros conocidos por la biblioteca.
 *
 * Contrato: devuelve el `Result` del repositorio sin transformar. La lectura
 * puede resolverse desde la caché con TTL del repositorio; para garantizar red,
 * [RefreshGenresUseCase].
 */
class GetGenresUseCase @Inject constructor(
    private val repository: AlbumRepository
) {
    suspend operator fun invoke(): Result<List<String>> {
        return repository.getGenres()
    }
}

/**
 * Refresco forzado de géneros para el pull-to-refresh (salta la caché TTL).
 *
 * Contrato: devuelve el `Result` del repositorio sin transformar. Es el único
 * punto de esta feature que garantiza consulta a red.
 */
class RefreshGenresUseCase @Inject constructor(
    private val repository: AlbumRepository
) {
    suspend operator fun invoke(): Result<List<String>> {
        return repository.refreshGenres()
    }
}

/**
 * Álbumes escuchados recientemente por el usuario.
 *
 * Contrato: devuelve el `Result` del repositorio sin transformar; `size` es el
 * tope solicitado, no un tamaño garantizado.
 */
class GetRecentlyPlayedAlbumsUseCase @Inject constructor(
    private val repository: AlbumRepository
) {
    suspend operator fun invoke(size: Int = 20): Result<List<Album>> {
        return repository.getRecentlyPlayedAlbums(size)
    }
}

/**
 * Álbumes aleatorios pedidos al servidor.
 *
 * Contrato: devuelve el `Result` del repositorio sin transformar; el orden lo
 * decide el servidor y no se reordena aquí. Para el primer pintado sin red,
 * [GetRandomLocalAlbumsUseCase].
 */
class GetRandomAlbumsUseCase @Inject constructor(
    private val repository: AlbumRepository
) {
    suspend operator fun invoke(size: Int = 20): Result<List<Album>> {
        return repository.getRandomAlbums(size)
    }
}

/**
 * Muestra aleatoria local para el primer pintado de Explore, sin red.
 *
 * Contrato: devuelve la lista directamente (vacía si la tabla local está vacía)
 * en vez de `Result`, porque no hay red que pueda fallar.
 */
class GetRandomLocalAlbumsUseCase @Inject constructor(
    private val repository: AlbumRepository
) {
    suspend operator fun invoke(size: Int): List<Album> {
        return repository.getRandomLocalAlbums(size)
    }
}

/**
 * Detalle de un álbum por id.
 *
 * Contrato: devuelve el `Result` del repositorio sin transformar; un id
 * desconocido llega como `Result.failure`, no como álbum vacío.
 */
class GetAlbumUseCase @Inject constructor(
    private val repository: AlbumRepository
) {
    suspend operator fun invoke(albumId: String) = repository.getAlbum(albumId)
}

/**
 * Búsqueda de álbumes en la base local por título o nombre de artista.
 *
 * Contrato: devuelve la lista directamente, vacía si no hay coincidencias, y
 * nunca consulta el servidor.
 */
class SearchLocalAlbumsUseCase @Inject constructor(
    private val repository: AlbumRepository
) {
    suspend operator fun invoke(query: String): List<Album> {
        return repository.searchLocal(query)
    }
}

/**
 * Año mínimo presente en la biblioteca local, para acotar filtros de año.
 *
 * Contrato: devuelve el `Int` del repositorio; con la tabla vacía el valor lo
 * decide el repositorio.
 */
class GetMinYearUseCase @Inject constructor(
    private val repository: AlbumRepository
) {
    suspend operator fun invoke(): Int = repository.getMinYear()
}

/**
 * Número de álbumes de la base local (COUNT(*), sin materializar la tabla).
 *
 * Contrato: devuelve el `Int` del repositorio; es una sonda de vacío barata.
 */
class GetAlbumCountUseCase @Inject constructor(
    private val repository: AlbumRepository
) {
    suspend operator fun invoke(): Int = repository.albumCount()
}

/**
 * Instantánea de la biblioteca local de álbumes (offline).
 *
 * Contrato: devuelve la lista directamente con lo sincronizado hasta ahora y no
 * descarga nada.
 */
class GetLocalAlbumsUseCase @Inject constructor(
    private val repository: AlbumRepository
) {
    suspend operator fun invoke(): List<Album> = repository.getLocalAlbums()
}

// ========== WRAPPER ==========

/**
 * Agregador de los casos de uso de álbumes.
 *
 * No añade comportamiento: solo agrupa las dependencias para inyectar un único
 * objeto en el ViewModel.
 */
class AlbumUseCases @Inject constructor(
    val getLatestAlbums: GetLatestAlbumsUseCase,
    val getTopAlbums: GetTopAlbumsUseCase,
    val getGenres: GetGenresUseCase,
    val getRecentlyPlayedAlbums: GetRecentlyPlayedAlbumsUseCase,
    val getRandomAlbums: GetRandomAlbumsUseCase,
    val getRandomLocalAlbums: GetRandomLocalAlbumsUseCase,
    val refreshGenres: RefreshGenresUseCase,
    val getAlbum: GetAlbumUseCase,
    val searchLocal: SearchLocalAlbumsUseCase,
    val getMinYear: GetMinYearUseCase,
    val albumCount: GetAlbumCountUseCase,
    val getLocalAlbums: GetLocalAlbumsUseCase
)