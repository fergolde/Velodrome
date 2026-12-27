package com.fergolde.velodrome.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "albums",
    indices = [
        Index(value = ["title"]),
        Index(value = ["artistName"])
    ]
)
data class AlbumEntity(
    @PrimaryKey
    val id: String,
    val artistId: String,
    val artistName: String,
    // La collation NOCASE permite que el índice de title sirva a los
    // ORDER BY title COLLATE NOCASE de AlbumDao sin reordenar cada página.
    @ColumnInfo(collate = ColumnInfo.NOCASE)
    val title: String,
    val year: Int?,
    val genre: String?,
    val coverUrl: String?
)
