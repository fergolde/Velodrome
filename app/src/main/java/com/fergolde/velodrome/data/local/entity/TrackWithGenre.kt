package com.fergolde.velodrome.data.local.entity

import androidx.room.Embedded

/**
 * Fila de las muestras acotadas de la radio inteligente: el tema tal cual
 * está en Room más el género de su álbum, resuelto con LEFT JOIN para que
 * los temas guardados sin fila de álbum (radio aleatoria) conserven su
 * género nulo en vez de desaparecer de la muestra.
 */
data class TrackWithGenreEntity(
    @Embedded val track: TrackEntity,
    val genre: String?
)
