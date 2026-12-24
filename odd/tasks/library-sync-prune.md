# library-sync-prune — reconciliar la biblioteca local con el servidor

Reemplazar archivos de música por versiones de mayor calidad deja álbumes fantasma en la app porque el sync solo hace upsert. Este documento cubre la reconciliación. Estado: en curso.

## Specs

- S1: "estoy actualizando archivos de musica por otro de mayor calidad, es decir, misma cancion distinto archivo con mejor calidad. la app creo que no se entera bien de este cambio porque veo albumnes dupicados, uno vacio (el viejo que elimino) y el nuevo que si aparece" — Tras un sync completo de la biblioteca, los álbumes locales que el servidor ya no devuelve se eliminan junto con sus tracks, así un álbum reemplazado no deja una tarjeta fantasma.
- S2: La misma regla vale para los tracks dentro de un álbum: después de `syncTracksForAlbum` de un álbum, los tracks locales de ese álbum que el servidor ya no devuelve se eliminan (reemplazo, no acumulación).
- S3: El sync reconcilia la biblioteca completa en cada ejecución debida, sin depender de `getIndexes(ifModifiedSince)`: ese probe no refleja el reemplazo de archivos, así que un álbum que el servidor ya no lista tiene que desaparecer de la app sin re-login. El throttle entre sincronizaciones es el único límite de costo.
- S4: El audio cacheado de los `trackId` eliminados se evicta (solo entradas de caché; nunca datos del usuario).
- S5: Todo el SQL usa parámetros bound (AGENTS.md prohíbe interpolar en SQL); los borrados van en chunks por debajo del límite de parámetros de SQLite y nunca tocan otra cuenta.
- S6: Nada se poda si la petición al servidor falla o si una página vuelve vacía a mitad de camino: un sync fallido o parcial jamás borra filas locales.

## Tasks

- T1: S1, S5, S6 — reconciliar álbumes en el full sync: diff de ids locales contra los vistos en el barrido completo, borrado en chunks con parámetros bound, y poda de tracks y artistas sin álbumes que quedaron huérfanos + tests. commit: 71ebe07.
- T2: S2 — reemplazo transaccional de los tracks de un álbum en `syncTracksForAlbum` + tests. commit: e0428aa.
- T3: S3 — el sync incremental reconcilia la biblioteca cuando el servidor cambia + tests. commit: 80d41e6.
- T4: S4 — evictar el audio cacheado de los trackIds eliminados + tests. commit: c0e3d5a.
- T5: S3 — reconciliación en cada sync debido sin depender de `getIndexes(ifModifiedSince)` + tests. commit: ad28423.

## Log

- L1: "mientras termina el job, quiero que analices una situacion, estoy actualizando archivos de musica por otro de mayor calidad, es decir, misma cancion distinto archivo con mejor calidad. la app creo que no se entera bien de este cambio porque veo albumnes dupicados, uno vacio (el viejo que elimino) y el nuevo que si aparece"
- L2: "implementalo desde una rama nueva"
- L3: Evidencia de implementación (T1-T4 completadas). Límite de review-slice: un slice por commit de tarea (slice 1 = T1 71ebe07, slice 2 = T2 e0428aa, slice 3 = T3 80d41e6, slice 4 = T4 c0e3d5a), porque la rama suma unas 1300 líneas cambiadas en 4 commits y cada tarea se mantiene cerca del presupuesto de revisión de 400 líneas. Checks observados: `./gradlew :app:testDebugUnitTest` BUILD SUCCESSFUL (546 tests, 0 failures, 0 errors, 0 skipped), `./gradlew :app:compileDebugKotlin` BUILD SUCCESSFUL, `./gradlew :app:lintDebug` BUILD SUCCESSFUL (0 errors). T1, T2, T3 y T4 observaron RED antes de GREEN.
- L4: "la a la descartamos, porque acabo de ver en navidrome que solo esta 1 vez. y no quiero hacer login porque pierde la gracia de la sincronizacion"
- L5: Evidencia de implementación (T5 completada, commit ad28423, cubre S3). El álbum fantasma era local: el servidor listaba el álbum "11" de zpu una sola vez, pero la copia ya eliminada quedaba en la base local. La causa fue que el probe `getIndexes(ifModifiedSince)` nunca reportó el cambio, así que el worker omitía el barrido completo y el álbum local sobrevivía al sync. T5 elimina el probe del routing y reconcilia en cada sync debido: el throttle se acortó de 3 h a 15 min y el offset solo se reinicia tras un barrido completo y exitoso. RED observado antes de GREEN (3 de 11 casos de `SyncLibraryWorkerTest` fallaron contra el routing viejo del probe). Checks observados: `./gradlew :app:testDebugUnitTest` BUILD SUCCESSFUL (547 tests, 0 failures, 0 errors, 0 skipped) y `./gradlew :app:compileDebugKotlin` BUILD SUCCESSFUL.
