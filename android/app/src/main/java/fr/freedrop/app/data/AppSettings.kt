package fr.freedrop.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.time.Instant

/** Un seul DataStore par fichier et par processus : d'où cette propriété de niveau fichier. */
val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** Dates des dernières vérifications réussies (au moins une source a répondu). Null : jamais. */
data class CheckTimes(val any: Instant? = null, val background: Instant? = null)

/** Petits réglages et états de l'appli, hors de la base des jeux. */
class AppSettings(private val store: DataStore<Preferences>) {

    /** Fichier illisible (corrompu) : on repart des valeurs par défaut plutôt que de planter. */
    private val data: Flow<Preferences> = store.data.catch { e ->
        if (e is IOException) emit(emptyPreferences()) else throw e
    }

    /** Vrai une fois l'assistant de premier lancement terminé. */
    val onboardingDone: Flow<Boolean> = data.map { it[ONBOARDING_DONE] ?: false }

    val checkTimes: Flow<CheckTimes> = data.map { prefs ->
        CheckTimes(
            any = prefs[LAST_CHECK]?.let(Instant::ofEpochMilli),
            background = prefs[LAST_BACKGROUND_CHECK]?.let(Instant::ofEpochMilli),
        )
    }

    suspend fun setOnboardingDone() {
        store.edit { it[ONBOARDING_DONE] = true }
    }

    /** Note une vérification réussie ; [background] : faite par le Worker, et non à l'ouverture de l'appli. */
    suspend fun recordCheck(at: Instant, background: Boolean) {
        store.edit {
            it[LAST_CHECK] = at.toEpochMilli()
            if (background) it[LAST_BACKGROUND_CHECK] = at.toEpochMilli()
        }
    }

    private companion object {
        val ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")
        val LAST_CHECK = longPreferencesKey("last_check")
        val LAST_BACKGROUND_CHECK = longPreferencesKey("last_background_check")
    }
}
