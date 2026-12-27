package com.fergolde.velodrome.data.local

import androidx.sqlite.db.SupportSQLiteDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

/**
 * Fija que la migración 3→4 recrea `albums` con `title` NOCASE,
 * con el DDL exacto que Room genera para [AlbumEntity], preservando los datos.
 */
class AlbumMigrationTest {
    private val expected = listOf(
        "CREATE TABLE IF NOT EXISTS `albums_new` (`id` TEXT NOT NULL, `artistId` TEXT NOT NULL, " +
            "`artistName` TEXT NOT NULL, `title` TEXT NOT NULL COLLATE NOCASE, `year` INTEGER, " +
            "`genre` TEXT, `coverUrl` TEXT, PRIMARY KEY(`id`))",
        "INSERT INTO `albums_new` (`id`, `artistId`, `artistName`, `title`, `year`, `genre`, `coverUrl`) " +
            "SELECT `id`, `artistId`, `artistName`, `title`, `year`, `genre`, `coverUrl` FROM `albums`",
        "DROP TABLE `albums`",
        "ALTER TABLE `albums_new` RENAME TO `albums`",
        "CREATE INDEX IF NOT EXISTS `index_albums_title` ON `albums` (`title`)",
        "CREATE INDEX IF NOT EXISTS `index_albums_artistName` ON `albums` (`artistName`)",
    )

    private class RecordingDatabase {
        val statements = mutableListOf<String>()
        val db: SupportSQLiteDatabase = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java),
        ) { proxy, method, args ->
            when {
                method.name == "execSQL" -> { statements += args!![0] as String; null }
                method.name == "toString" -> "RecordingDatabase"
                method.name == "hashCode" -> System.identityHashCode(proxy)
                method.name == "equals" -> proxy === args?.get(0)
                else -> throw UnsupportedOperationException("MIGRATION_3_4 solo debe ejecutar execSQL: ${method.name}")
            }
        } as SupportSQLiteDatabase
    }

    @Test
    fun `migration recreates albums with NOCASE title and the exact indices Room expects`() {
        val recorder = RecordingDatabase()
        VelodromeDatabase.MIGRATION_3_4.migrate(recorder.db)
        assertEquals(expected, recorder.statements)
    }

    @Test
    fun `migration goes from version 3 to 4`() {
        assertEquals(3, VelodromeDatabase.MIGRATION_3_4.startVersion)
        assertEquals(4, VelodromeDatabase.MIGRATION_3_4.endVersion)
    }

    @Test
    fun `migration preserves data before dropping and declares NOCASE`() {
        val recorder = RecordingDatabase()
        VelodromeDatabase.MIGRATION_3_4.migrate(recorder.db)
        val joined = recorder.statements.joinToString("\n")
        assertTrue("falta COLLATE NOCASE: $joined", joined.contains("`title` TEXT NOT NULL COLLATE NOCASE"))
        val insertIndex = recorder.statements.indexOfFirst { it.startsWith("INSERT INTO `albums_new`") }
        val dropIndex = recorder.statements.indexOfFirst { it == "DROP TABLE `albums`" }
        assertTrue("INSERT debe preceder a DROP", insertIndex in 0 until dropIndex)
        recorder.statements.forEach { sql ->
            val upper = sql.uppercase()
            assertTrue("sentencia destructiva fuera de la recreación: $sql", !upper.contains("DELETE"))
            assertTrue("no debe tocar otras tablas: $sql", !upper.contains("`tracks`") && !upper.contains("`artists`"))
        }
    }
}
