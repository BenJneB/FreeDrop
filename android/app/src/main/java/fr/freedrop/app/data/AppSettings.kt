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
import fr.freedrop.app.data.source.Store
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.time.Instant

/** Un seul DataStore par fichier et par processus : d'où cette propriété de niveau fichier. */
val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** Fichier illisible (corrompu) : on repart des valeurs par défaut plutôt que de planter. */
fun DataStore<Preferences>.dataOrEmpty(): Flow<Preferences> = data.catch { e ->
    if (e is IOException) emit(emptyPreferences()) else throw e
}

/** Dates des dernières vérifications réussies (au moins une source a répondu). Null : jamais. */
data class CheckTimes(val any: Instant? = null, val background: Instant? = null)

/** Fréquences de vérification en arrière-plan proposées, en heures. */
val CHECK_INTERVALS = listOf(3, 6, 12)
const val DEFAULT_CHECK_INTERVAL = 6

/** Réglages choisis par l'utilisateur (écran Réglages). */
data class UserPrefs(
    /** Boutiques décochées : on garde les exclues, pour qu'une boutique nouvelle soit suivie par défaut. */
    val hiddenStores: Set<Store> = emptySet(),
    val checkIntervalHours: Int = DEFAULT_CHECK_INTERVAL,
    /** Rappel 24 h avant la fin d'un jeu non récupéré. */
    val remindersEnabled: Boolean = true,
) {
    fun follows(store: Store): Boolean = store !in hiddenStores

    /** Historique : boutiques suivies, plus les jeux récupérés de toutes les boutiques (un jeu récupéré reste acquis). */
    fun showsInHistory(game: GameEntity): Boolean = game.claimed || follows(game.store)
}

/** Petits réglages et états de l'appli, hors de la base des jeux. */
class AppSettings(private val store: DataStore<Preferences>) {

    private val data: Flow<Preferences> = store.dataOrEmpty()

    /** Vrai une fois l'assistant de premier lancement terminé. */
    val onboardingDone: Flow<Boolean> = data.map { it[ONBOARDING_DONE] ?: false }.distinctUntilChanged()

    val checkTimes: Flow<CheckTimes> = data.map { prefs ->
        CheckTimes(
            any = prefs[LAST_CHECK]?.let(Instant::ofEpochMilli),
            background = prefs[LAST_BACKGROUND_CHECK]?.let(Instant::ofEpochMilli),
        )
    }.distinctUntilChanged()

    val prefs: Flow<UserPrefs> = data.map { prefs ->
        UserPrefs(
            hiddenStores = prefs[HIDDEN_STORES].orEmpty().mapNotNullTo(HashSet(), Store::fromLabel),
            checkIntervalHours = prefs[CHECK_INTERVAL]?.takeIf { it in CHECK_INTERVALS } ?: DEFAULT_CHECK_INTERVAL,
            remindersEnabled = prefs[REMINDERS] ?: true,
        )
    }.distinctUntilChanged() // toute écriture du fichier réémet : seuls les vrais changements comptent

    /** Les boutiques décochées sont enregistrées sous leur libellé ([Store.label]). */
    suspend fun setStoreFollowed(shop: Store, followed: Boolean) {
        store.edit {
            val hidden = it[HIDDEN_STORES].orEmpty()
            it[HIDDEN_STORES] = if (followed) hidden - shop.label else hidden + shop.label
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
    val notificationPermissionAsked: Flow<Boolean> = data.map { it[PERMISSION_ASKED] ?: false }.distinctUntilChanged()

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
