# albums-sort — orden configurable en la pantalla de álbumes

Pantalla: `presentation/screen/albums/AlbumsScreen.kt`. Añade orden por nombre de álbum o año de lanzamiento, ascendente y descendente. Estado: en curso.

## Specs

- S1: "quiero en esa misma pantalla poder ordenador por nombre del album o por el año del lanzamiento, y dentro de ello de forma ascendente y descendente" — La pantalla de álbumes ofrece cuatro órdenes: título del álbum ascendente, título del álbum descendente, año de lanzamiento ascendente y año de lanzamiento descendente.
- S2: El orden por defecto es título ascendente, que es el comportamiento actual.
- S3: El orden se aplica a la lista completa de álbumes de la biblioteca (paginada) y a la lista de resultados de búsqueda.
- S4: Los álbumes sin año (`year == null`) van últimos en ambos sentidos del orden por año; los empates se desempatan por título sin distinguir mayúsculas y luego por `id`, para que la paginación sea determinista.
- S5: El control de orden vive en la pantalla de álbumes y expone las cuatro opciones con textos en español (`res/values/strings.xml`) e inglés (`res/values/en/strings.xml`).

## Tasks

- T1: S1, S2, S4 — dominio y datos: enum `AlbumSortOrder`, comparador puro, consultas DAO ordenadas con parámetros bound, datasource y `AlbumRepository.getAlbumsPaged(order)` + tests. commit: pendiente.
- T2 (implementado): S1, S2, S3, S5 — presentación: estado de orden en `AlbumsViewModel`, reinicio del Pager al cambiar el orden, menú de orden en `AlbumsScreen`, strings es/en + tests. commit: pendiente.

## Log

- L1: "tambien quiero en esa misma pantalla poder ordenador por nombre del album o por el año del lanzamiento, y dentro de ello de forma ascendente y descendente implemtalo. pasa el cambio anterior a una rama y trabaja en esto nuevo en esa rama tambien"
