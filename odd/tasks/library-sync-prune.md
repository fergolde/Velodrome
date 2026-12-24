# library-sync-prune — reconciliar la biblioteca local con el servidor

Reemplazar archivos de música por versiones de mayor calidad deja álbumes fantasma en la app porque el sync solo hace upsert. Este documento cubre la reconciliación. Estado: en curso.

## Specs

- S1: "estoy actualizando archivos de musica por otro de mayor calidad, es decir, misma cancion distinto archivo con mejor calidad. la app creo que no se entera bien de este cambio porque veo albumnes dupicados, uno vacio (el viejo que elimino) y el nuevo que si aparece" — Tras un sync completo de la biblioteca, los álbumes locales que el servidor ya no devuelve se eliminan junto con sus tracks, así un álbum reemplazado no deja una tarjeta fantasma.
- S2: La misma regla vale para los tracks dentro de un álbum: después de `syncTracksForAlbum` de un álbum, los tracks locales de ese álbum que el servidor ya no devuelve se eliminan (reemplazo, no acumulación).
- S3: Cuando el servidor avisa que cambió la biblioteca, el sync reconcilia la biblioteca completa en vez de solo insertar los últimos 50 álbumes.
- S4: El audio cacheado de los `trackId` eliminados se evicta (solo entradas de caché; nunca datos del usuario).
- S5: Todo el SQL usa parámetros bound (AGENTS.md prohíbe interpolar en SQL); los borrados van en chunks por debajo del límite de parámetros de SQLite y nunca tocan otra cuenta.
- S6: Nada se poda si la petición al servidor falla o si una página vuelve vacía a mitad de camino: un sync fallido o parcial jamás borra filas locales.

## Tasks

- T1: S1, S5, S6 — reconciliar álbumes en el full sync: diff de ids locales contra los vistos en el barrido completo, borrado en chunks con parámetros bound, y poda de tracks y artistas sin álbumes que quedaron huérfanos + tests. commit: pendiente.
- T2: S2 — reemplazo transaccional de los tracks de un álbum en `syncTracksForAlbum` + tests. commit: pendiente.
- T3: S3 — el sync incremental reconcilia la biblioteca cuando el servidor cambia + tests. commit: pendiente.
- T4: S4 — evictar el audio cacheado de los trackIds eliminados + tests. commit: pendiente.

## Log

- L1: "mientras termina el job, quiero que analices una situacion, estoy actualizando archivos de musica por otro de mayor calidad, es decir, misma cancion distinto archivo con mejor calidad. la app creo que no se entera bien de este cambio porque veo albumnes dupicados, uno vacio (el viejo que elimino) y el nuevo que si aparece"
- L2: "implementalo desde una rama nueva"
