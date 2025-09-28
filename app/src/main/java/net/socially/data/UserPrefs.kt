package net.socially.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.map
import androidx.datastore.preferences.preferencesDataStore

private val Context.userPrefs by preferencesDataStore(name = "user_prefs")

object UserPrefs {
    private val KEY_LAST_EMAIL = stringPreferencesKey("last_email")

    fun lastEmailFlow(context: Context) =
        context.userPrefs.data.map { it[KEY_LAST_EMAIL] ?: "" }

    suspend fun setLastEmail(context: Context, email: String) {
        context.userPrefs.edit { p -> p[KEY_LAST_EMAIL] = email }
    }
}
