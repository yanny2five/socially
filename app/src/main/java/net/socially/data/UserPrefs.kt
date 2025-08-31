package net.socially.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.userPrefsDataStore by preferencesDataStore("user_prefs")

object UserPrefs {
    private val KEY_UID = stringPreferencesKey("uid")
    private val KEY_EMAIL = stringPreferencesKey("email")
    private val KEY_NAME = stringPreferencesKey("display_name")

    data class LoginInfo(
        val uid: String? = null,
        val email: String? = null,
        val displayName: String? = null
    )

    fun loginInfo(context: Context): Flow<LoginInfo> =
        context.userPrefsDataStore.data.map { p: Preferences ->
            LoginInfo(
                uid = p[KEY_UID],
                email = p[KEY_EMAIL],
                displayName = p[KEY_NAME]
            )
        }

    suspend fun saveLogin(
        context: Context,
        uid: String,
        email: String?,
        displayName: String?
    ) {
        context.userPrefsDataStore.edit { p ->
            p[KEY_UID] = uid
            if (email != null) p[KEY_EMAIL] = email else p.remove(KEY_EMAIL)
            if (displayName != null) p[KEY_NAME] = displayName else p.remove(KEY_NAME)
        }
    }

    suspend fun clear(context: Context) {
        context.userPrefsDataStore.edit { it.clear() }
    }
}
