package fr.freedrop.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import fr.freedrop.app.data.db.GameEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.time.Instant

/** Un seul DataStore par fichier et par processus : d'où cette propriété de niveau fichier. */
val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** Dates des dernières vérifications réussies (au moins une source a répondu). Null : jamais. */
data class CheckTimes(val any: Instant? = null, val background: Instant? = null)

/** Boutiques proposées par les sources, dans l'ordre de l'écran Réglages (mêmes libellés que [GameEntity.store]). */
val STORES = listOf("Epic Games Store", "Steam", "GOG", "Amazon Prime (Luna)", "Ubisoft")

/** Fréquences de vérification en arrière-plan proposées, en heures. */
val CHECK_INTERVALS = listOf(3, 6, 12)
const val DEFAULT_CHECK_INTERVAL = 6

/** Réglages choisis par l'utilisateur (écran Réglages). */
data class UserPrefs(
    /** Boutiques décochées : on garde les exclues, pour qu'une boutique nouvelle soit suivie par défaut. */
    val hiddenStores: Set<String> = emptySet(),
    val checkIntervalHours: Int = DEFAULT_CHECK_INTERVAL,
    /** Rappel 24 h avant la fin d'un jeu non récupéré. */
    val remindersEnabled: Boolean = true,
) {
    fun follows(store: String): Boolean = store !in hiddenStores

    /** Historique : boutiques suivies, plus les jeux récupérés de toutes les boutiques (un jeu récupéré reste acquis). */
    fun showsInHistory(game: GameEntity): Boolean = game.claimed || follows(game.store)
}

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

    val prefs: Flow<UserPrefs> = data.map { prefs ->
        UserPrefs(
            hiddenStores = prefs[HIDDEN_STORES].orEmpty(),
            checkIntervalHours = prefs[CHECK_INTERVAL]?.takeIf { it in CHECK_INTERVALS } ?: DEFAULT_CHECK_INTERVAL,
            remindersEnabled = prefs[REMINDERS] ?: true,
        )
    }

    suspend fun setStoreFollowed(name: String, followed: Boolean) {
        store.edit {
            val hidden = it[HIDDEN_STORES].orEmpty()
            it[HIDDEN_STORES] = if (followed) hidden - name else hidden + name
        }
    }

    suspend fun setCheckIntervalHours(hours: Int) {
        require(hours in CHECK_INTERVALS) { "Fréquence non proposée : $hours h" }
        store.edit { it[CHECK_INTERVAL] = hours }
    }

    suspend fun setRemindersEnabled(enabled: Boolean) {
        store.edit { it[REMINDERS] = enabled }
    }

    /** Vrai une fois la permission de notifier demandée au moins une fois (Android 13+). */
    val notificationPermissionAsked: Flow<Boolean> = data.map { it[PERMISSION_ASKED] ?: false }

    suspend fun setNotificationPermissionAsked() {
        store.edit { it[PERMISSION_ASKED] = true }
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
        val HIDDEN_STORES = stringSetPreferencesKey("hidden_stores")
        val CHECK_INTERVAL = intPreferencesKey("check_interval_hours")
        val REMINDERS = booleanPreferencesKey("reminders")
        val PERMISSION_ASKED = booleanPreferencesKey("notification_permission_asked")
    }
}
