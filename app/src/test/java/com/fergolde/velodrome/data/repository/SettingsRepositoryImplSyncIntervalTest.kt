package com.fergolde.velodrome.data.repository

import android.content.SharedPreferences
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * La ventana de sincronización (S7) se configura en horas: sin valor guardado
 * vale 12 y el setter la acota entre 1 y 168 para que nunca quede fuera de rango.
 */
class SettingsRepositoryImplSyncIntervalTest {

    private lateinit var tempDir: File
    private lateinit var scope: CoroutineScope
    private lateinit var dataStore: DataStore<Preferences>
    private lateinit var repository: SettingsRepositoryImpl

    @Before
    fun setup() {
        tempDir = Files.createTempDirectory("velodrome-settings-test").toFile()
        scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        dataStore = PreferenceDataStoreFactory.create(scope = scope) {
            File(tempDir, "settings.preferences_pb")
        }
        repository = SettingsRepositoryImpl(
            dataStore = dataStore,
            cachePrefs = mockk<SharedPreferences>(relaxed = true)
        )
    }

    @After
    fun tearDown() {
        scope.cancel()
        tempDir.deleteRecursively()
    }

    @Test
    fun `sin preferencia guardada la ventana es de 12 horas`() = runTest {
        assertEquals(12, SettingsRepositoryImpl.DEFAULT_SYNC_INTERVAL_HOURS)
        assertEquals(12, repository.syncIntervalHours.first())
    }

    @Test
    fun `las horas elegidas se guardan y se vuelven a leer`() = runTest {
        repository.setSyncIntervalHours(24)

        assertEquals(24, repository.syncIntervalHours.first())
    }

    @Test
    fun `las horas se acotan entre 1 y 168`() = runTest {
        repository.setSyncIntervalHours(0)
        assertEquals(1, repository.syncIntervalHours.first())

        repository.setSyncIntervalHours(999)
        assertEquals(168, repository.syncIntervalHours.first())
    }

    @Test
    fun `cambiar las horas no toca el resto de preferencias`() = runTest {
        repository.setAccentColor("#123456")
        repository.setSyncIntervalHours(48)

        assertEquals("#123456", repository.accentColor.first())
        assertEquals(48, repository.syncIntervalHours.first())
    }
}
