# Miniplayer accesible en tablet

Rediseño del `MiniPlayer` para tablet según el diseño elegido
`design/tablet-miniplayer/01-barra-por-zonas.html` (versión con seek
interactivo). El teléfono (`Compact`) no cambia: es la guarda de regresión.
Todo el trabajo va en la rama `feature/miniplayer-tablet` para que el
usuario lo pruebe antes de integrar nada a `master`.

## Specs

- **S1** — El usuario reporta: "en la version tablet cuando la tengo en horizontal, el miniplayer es muy pequeño para pulsar los botones". En tablet los controles del `MiniPlayer` deben ser cómodos de pulsar con el pulgar.
- **S2** — "hay algo que se pueda mejorar para que sea mas accesible sin ir a lo facil que es agrandarlo": la mejora es hit-area y separación, no iconos más grandes. Iconos y círculo visible se mantienen en su tamaño actual (24dp / 36dp); los hit-areas pasan a prev/next 56dp y play/pause 64dp, con separación entre controles (donde el ancho lo permite).
- **S3** — "puedes unificar el diseño para horizontal y vertical en formato tablet": una sola anatomía de componentes (portada, info, seek, transporte) en ambas orientaciones de tablet; solo cambian las proporciones según `currentWindowWidthSizeClass` (`presentation/components/AdaptiveLayout.kt`).
- **S4** — "implementalo la 01, pero la version anterior con la barra interactiva": seek interactivo como en el artboard elegido. En tablet ancha (`WindowWidthSizeClass.Expanded`): scrubber central con thumb y tiempos actual/restante, hit de 28dp de alto. En tablet compacta (`Medium`): línea interactiva pegada al borde inferior de la tira, hit de 20dp de alto × ancho completo. La línea decorativa de 2dp actual es reemplazada por ese seek interactivo, que también muestra el progreso. Tocar y arrastrar hacen seek vía `seekTo(positionMs)`.
- **S5** — "en rama separada y lo pruebo": el trabajo vive en `feature/miniplayer-tablet`; `master` queda intacto. El usuario prueba el resultado antes de cualquier integración.

## Tasks

- **T1 (S4)** — Seek interactivo en el `MiniPlayer` + wiring de `seekTo` hasta el reproductor (interfaz `PlayerManager`, `SharedPlayerViewModel`, host en `VelodromeApp.kt`). Función pura nueva `seekTargetMs(fraction, durationSec)` con test. Ruta: `gentle-ai-worker`. Commit: e0bc609a9248.
- **T2 (S1, S2)** — Hit-areas del transporte 56/64dp con iconos sin cambiar, portada 56dp. Ruta: `gentle-ai-worker`. Commit: e0bc609a9248.
- **T3 (S3)** — Unificación H/V por `currentWindowWidthSizeClass`; `Compact` intacto. Ruta: `gentle-ai-worker`. Commit: e0bc609a9248.
- **T4 (S2, S4)** — Tests JVM espejo (funciones puras + layout) y strings de accesibilidad en `values/` y `values-en/`. Ruta: `gentle-ai-worker`. Commit: e0bc609a9248.

## Log

- **L1** (usuario): "ahora quiero que te enfoques en mejorar la interfaz, en la version tablet cuando la tengo en horizontal, el miniplayer es muy pequeño para pulsar los botones. hay algo que se pueda mejorar para que sea mas accesible sin ir a lo facil que es agrandarlo. puedes unificar el diseño para horizontal y vertical en formato tablet. te puedes inspirar en otras app de musica. dame varios diseños para poder elegir"
- **L2** (usuario): "me gusta el 01, pero que diferencias hay de accesibiliad con lo que tenemos. lo de meter la barra de progreso nueva no la quiero porque rompe la estetica de la app"
- **L3** (usuario): "implementalo la 01, pero la version anterior con la barra interactiva. en rama separada y lo pruebo" — decisión final: artboard 01 en su versión original con seek interactivo, rama `feature/miniplayer-tablet`. Se descartó la variante sin scrubber de L2.
- Diseño elegido: `design/tablet-miniplayer/01-barra-por-zonas.html`; `02-riel-lateral.html` y `03-tira-expansible.html` quedan como alternativas descartadas.
- Devolución del tap sobre la portada: abre el reproductor igual que el resto de la tira (no navega al álbum; anotación del artboard descartada para no sumar alcance).
- **L4** (evidencia): implementación completa en el commit e0bc609a9248 — RED/GREEN/PRESERVE documentado por el writer, 497 tests y `lintDebug` verdes, spot-check del padre confirmó (BUILD SUCCESSFUL). Desvíos honestos del mock: tira Medium de 84dp (el artboard decía 76dp) para que el hit de 64dp no solape el seek; `PlayerManager.seekTo` ya existía y no se tocó; el gesto seek vs. clickable externo no tiene test instrumentado — queda cubierto por la prueba del usuario en tablet (S5).
- **L5** (slice): unidad única de ~1550 líneas (≈635 Kotlin + tests + feature doc + 3 artboards HTML); supera la rebanada de ~400 líneas porque incluye los artefactos de diseño como evidencia. La forma de entrega (PR/merge a master) la decide el usuario al probar.
- **L6** (usuario): "dale, acuerdate de subir solamente versionname antes de subirlo e integrarlo en la main. luego borra la rama completamente" — entrega decidida: bump de versionName solamente (3.1.0 → 3.2.0, versionCode 48 intacto), push de la rama, merge --no-ff a master, push de master y borrado completo de feature/miniplayer-tablet (local y remota).
