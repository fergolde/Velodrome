## Explore fast load

Pack de carga rápida de Explore: random local Room-first, caché en memoria, skeletons por sección, preload Coil, géneros con TTL, size inicial 12 + pull-to-refresh.

## Specs

- S1: "quiero que analices como se carga la pantalla de ExploreScreen e intentes mejorar el tiempo de carga sobre todo el de los albumnes aleatoreos, porque en los artista no pasa que los carga instanteamente"
- S2: "haz el punto 3 entero que tu recomiendas" + "me refiero a todo esto" (pack 1-5 rankeado completo)
- S3: P1 — randoms desde Room + aleatorizar en local, instantáneo y offline; "fresh" del servidor vía pull-to-refresh que sí llama al remoto.
- S4: P2 — no recargar en cada entrada + skeletons por sección; retener resultado en sesión; quitar spinner único de 400dp que bloquea todo.
- S5: P3 — preload Coil de la primera tanda (6-8 primeros a 128px); mantener `?size=` thumb, no full-res.
- S6: P4 — cachear getGenres con TTL (son casi estáticos).
- S7: P5 — reducir size=20 a 10-12 en primera carga; el "ver todos" trae el resto.

## Tasks

- T1 (S3): DAO Room `getRandomAlbums(limit)` bound + DataSource passthrough + `getRandomLocalAlbums` repo/use case + VM local-first + refresh remoto. Route: commit.
- T2 (S4): caché memoria singleton + flags por sección + skeletons por sección en ExploreScreen. Route: commit.
- T3 (S5): ArtworkPrefetcher preload inicial primeros N + envolver ArtistsCarousel. Route: commit.
- T4 (S6): TTL géneros en DataStore con scope de cuenta (`isGenresCacheFresh` pura y testeable). Route: commit.
- T5 (S7): size inicial 12 + PullToRefreshBox + `refresh()` en VM. Route: commit.
- T6 (S1-S7): tests espejo (VM local-first/refresh, DAO/random, TTL pura, prefetchIndices) + `./gradlew :app:testDebugUnitTest` + `lintDebug`. Route: commit si hay fixes.

## Log

- L1: request original verbatim S1.
- L2: usuario aclara S2: pack 1-5 entero, no solo P3.
- L3: rama feature/explore-fast-load desde master; sin migración Room (TTL vía DataStore para evitar v4); caché memoria en vez de re-scope nav (menor riesgo).
- L4: evidencia (5 commits, 498 líneas; excede slice ~400: entregar como PR encadenado o squash al publicar):
  - 630de8a P1 Room-first + refresh (T1).
  - 07ec1b2 caché memoria + skeletons (T2).
  - 9701445 preload Coil primera tanda (T3).
  - 4a1351a géneros TTL por cuenta (T4).
  - 23ca32b pull-to-refresh (T5).
- L5: verificación: `:app:testDebugUnitTest` + `:app:lintDebug` en verde (BUILD SUCCESSFUL); assess RDD risk=medium, native unassessable por untracked, plan=writerSelfVerification (readback del diff hecho: cancelaciones re-lanzadas, claves bound, caché por cuenta).
- L6: lote 1+3 (commit 841e35a): artistas por SQL random one-shot + fallback primer arranque; caché con artistas y TTL 30min; refresh re-sortea artistas. Suite completa + lint en verde.
