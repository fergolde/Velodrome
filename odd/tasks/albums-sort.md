# albums-sort — orden configurable en la pantalla de álbumes

Pantalla: `presentation/screen/albums/AlbumsScreen.kt`. Añade orden por nombre de álbum o año de lanzamiento, ascendente y descendente. Estado: en curso.

## Specs

- S1: "quiero en esa misma pantalla poder ordenador por nombre del album o por el año del lanzamiento, y dentro de ello de forma ascendente y descendente" — La pantalla de álbumes ofrece cuatro órdenes: título del álbum ascendente, título del álbum descendente, año de lanzamiento ascendente y año de lanzamiento descendente.
- S2: El orden por defecto es título ascendente, que es el comportamiento actual.
- S3: El orden se aplica a la lista completa de álbumes de la biblioteca (paginada) y a la lista de resultados de búsqueda.
- S4: Los álbumes sin año (`year == null`) van últimos en ambos sentidos del orden por año; los empates se desempatan por título sin distinguir mayúsculas y luego por `id`, para que la paginación sea determinista.
- S5: El control de orden vive en la pantalla de álbumes y expone las cuatro opciones con textos en español (`res/values/strings.xml`) e inglés (`res/values/en/strings.xml`).

## Tasks

- T1: S1, S2, S4 — dominio y datos: enum `AlbumSortOrder`, comparador puro, consultas DAO ordenadas con parámetros bound, datasource y `AlbumRepository.getAlbumsPaged(order)` + tests. commit: a2a8dfd.
- T2: S1, S2, S3, S5 — presentación: estado de orden en `AlbumsViewModel`, reinicio del Pager al cambiar el orden, menú de orden en `AlbumsScreen`, strings es/en + tests. commit: a4f3913.

## Log

- L1: "tambien quiero en esa misma pantalla poder ordenador por nombre del album o por el año del lanzamiento, y dentro de ello de forma ascendente y descendente implemtalo. pasa el cambio anterior a una rama y trabaja en esto nuevo en esa rama tambien"
- L2: Evidencia y límite de la revisión: slice 1 = `351995c` + `a2a8dfd` (412 líneas cambiadas de autor), slice 2 = `a4f3913` (la rama totaliza 696 líneas cambiadas de autor en 3 commits); checks ejecutados — `./gradlew :app:testDebugUnitTest` BUILD SUCCESSFUL (509 tests, 0 failures), `./gradlew :app:compileDebugKotlin` BUILD SUCCESSFUL, `./gradlew :app:lintDebug` BUILD SUCCESSFUL.
