package com.asterfall.accountbook.data.storage

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.asterfall.accountbook.domain.repository.SettingsRepository
import com.asterfall.accountbook.domain.repository.ThemeMode
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

class DataStoreSettingsRepository internal constructor(scope: CoroutineScope, file: () -> File) :
    SettingsRepository {
    constructor(context: Context) : this(
        CoroutineScope(Dispatchers.IO + SupervisorJob()),
        { File(context.noBackupFilesDir, "appearance.preferences_pb") }
    )

    private val store = PreferenceDataStoreFactory.create(scope = scope, produceFile = file)
    private val theme = stringPreferencesKey("theme")

    override fun observeTheme() = store.data.catch {
        if (it !is IOException) throw it
        emit(emptyPreferences())
    }.map { preferences ->
        ThemeMode.entries.firstOrNull { it.name == preferences[theme] } ?: ThemeMode.SYSTEM
    }

    override suspend fun setTheme(mode: ThemeMode) {
        store.edit { it[theme] = mode.name }
    }
}
