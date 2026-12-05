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
import androidx.datastore.preferences.core.stringPreferencesKey
import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.db.decodeSourceError
import fr.freedrop.app.data.db.encodeSourceError
import fr.freedrop.app.data.source.Kind
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.SourceError
import fr.freedrop.app.data.source.Store
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.time.Duration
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
    /**
     * Boutiques décochées et cochées par l'utilisateur ; une boutique absente des deux garde son réglage par défaut
     * ([Store.followedByDefault]) : une boutique nouvelle est suivie, une petite boutique ne l'est pas.
     */
    val hiddenStores: Set<Store> = emptySet(),
    val shownStores: Set<Store> = emptySet(),
    /** Types de contenus affichés et notifiés (Réglages › Types de contenus). */
    val kinds: Set<Kind> = DEFAULT_KINDS,
    val checkIntervalHours: Int = DEFAULT_CHECK_INTERVAL,
    /** Rappel 24 h avant la fin d'un jeu non récupéré. */
    val remindersEnabled: Boolean = true,
    /** Rappel mensuel « Voir les jeux Prime Gaming » (aucune source ne les donne sans compte). */
    val primeReminder: Boolean = false,
) {
    fun follows(store: Store): Boolean = when (store) {
        in shownStores -> true
        in hiddenStores -> false
        else -> store.followedByDefault
    }

    /** Jeu montré à l'accueil et notifié : boutique suivie et type de contenu coché. */
    fun shows(game: GameEntity): Boolean = follows(game.store) && game.kind in kinds

    /** Historique : jeux montrés, plus les jeux récupérés de toutes les boutiques (un jeu récupéré reste acquis). */
    fun showsInHistory(game: GameEntity): Boolean = game.claimed || shows(game)
}

/** Boutons de filtre de l'accueil par défaut, et leur nombre maximal (au-delà, la barre passe sur deux lignes). */
val DEFAULT_BAR_STORES: List<Store> = listOf(Store.EPIC, Store.AMAZON, Store.UBISOFT)
const val MAX_BAR_STORES = 3

val DEFAULT_KINDS: Set<Kind> = Kind.entries.filterTo(HashSet()) { it.enabledByDefault }

/** État d'une source pour Réglages › Sources : dernière réponse, et erreur si la dernière tentative a échoué. */
/** Une source qui ne répond plus depuis ce temps est signalée par une notification ([AppSettings.sourcesToAlert]). */
val SOURCE_DOWN_ALERT: Duration = Duration.ofHours(24)

data class SourceStatus(val lastAnswer: Instant? = null, val lastError: SourceError? = null)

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
            shownStores = prefs[SHOWN_STORES].orEmpty().mapNotNullTo(HashSet(), Store::fromLabel),
            kinds = prefs[KINDS]?.mapNotNullTo(HashSet()) { name -> Kind.entries.find { it.name == name } } ?: DEFAULT_KINDS,
            checkIntervalHours = prefs[CHECK_INTERVAL]?.takeIf { it in CHECK_INTERVALS } ?: DEFAULT_CHECK_INTERVAL,
            remindersEnabled = prefs[REMINDERS] ?: true,
            primeReminder = prefs[PRIME_REMINDER] ?: false,
        )
    }.distinctUntilChanged() // toute écriture du fichier réémet : seuls les vrais changements comptent

    /** Les boutiques cochées et décochées sont enregistrées sous leur libellé ([Store.label]). */
    suspend fun setStoreFollowed(shop: Store, followed: Boolean) {
        store.edit {
            val hidden = it[HIDDEN_STORES].orEmpty()
            val shown = it[SHOWN_STORES].orEmpty()
            it[HIDDEN_STORES] = if (followed) hidden - shop.label else hidden + shop.label
            it[SHOWN_STORES] = if (followed) shown + shop.label else shown - shop.label
        }
    }

    suspend fun setKindEnabled(kind: Kind, enabled: Boolean) {
        store.edit {
            val kinds = it[KINDS] ?: DEFAULT_KINDS.mapTo(HashSet()) { k -> k.name }
            it[KINDS] = if (enabled) kinds + kind.name else kinds - kind.name
        }
    }

    suspend fun setPrimeReminder(enabled: Boolean) {
        store.edit { it[PRIME_REMINDER] = enabled }
    }

    /** Mois (« 2026-12 ») du dernier rappel Prime Gaming envoyé, null si jamais. */
    suspend fun primeRemindedMonth(): String? = data.first()[PRIME_REMINDED_MONTH]

    suspend fun setPrimeRemindedMonth(month: String) {
        store.edit { it[PRIME_REMINDED_MONTH] = month }
    }

    /** Boutiques des boutons de filtre de l'accueil, dans l'ordre choisi (au plus [MAX_BAR_STORES]). */
    val barStores: Flow<List<Store>> = data.map { prefs ->
        prefs[BAR_STORES]?.split(',')?.mapNotNull { name -> Store.entries.find { it.name == name } }
            ?.distinct()?.take(MAX_BAR_STORES)
            ?: DEFAULT_BAR_STORES
    }.distinctUntilChanged()

    suspend fun setBarStores(stores: List<Store>) {
        store.edit { it[BAR_STORES] = stores.take(MAX_BAR_STORES).joinToString(",") { s -> s.name } }
    }

    /** Clé IsThereAnyDeal saisie dans Réglages › Sources (prioritaire sur celle du build), null si aucune. */
    val itadKey: Flow<String?> = data.map { it[ITAD_KEY]?.takeIf(String::isNotBlank) }.distinctUntilChanged()

    /** Enregistre la clé saisie ; vide = retour à celle du build, s'il y en a une. */
    suspend fun setItadKey(key: String) {
        store.edit { if (key.isBlank()) it.remove(ITAD_KEY) else it[ITAD_KEY] = key.trim() }
    }

    /** État de chaque source, d'après les vérifications passées (Réglages › Sources). */
    val sourceStatus: Flow<Map<Source, SourceStatus>> = data.map { prefs ->
        Source.entries.associateWith { source ->
            SourceStatus(
                lastAnswer = prefs[lastAnswerKey(source)]?.let(Instant::ofEpochMilli),
                lastError = prefs[lastErrorKey(source)]?.let(::decodeSourceError),
            )
        }
    }.distinctUntilChanged()

    /**
     * Note le résultat de chaque source [queried] lors d'une vérification faite à [at]. Début d'une panne retenu
     * pour [sourcesToAlert], sauf sans réseau (le téléphone, pas la source) et si aucune source n'a répondu
     * ([allFailed] : sans doute le réseau aussi).
     */
    suspend fun recordSources(at: Instant, queried: Set<Source>, errors: Map<Source, SourceError>, allFailed: Boolean = false) {
        store.edit {
            for (source in queried) {
                val error = errors[source]
                if (error == null) {
                    it[lastAnswerKey(source)] = at.toEpochMilli()
                    it.remove(lastErrorKey(source))
                    it.remove(downSinceKey(source))
                    it.remove(downAlertedKey(source))
                } else {
                    it[lastErrorKey(source)] = encodeSourceError(error)
                    if (!allFailed && error != SourceError.NoNetwork && downSinceKey(source) !in it) {
                        it[downSinceKey(source)] = at.toEpochMilli()
                    }
                }
            }
        }
    }

    /**
     * Sources de [queried] en panne depuis au moins [SOURCE_DOWN_ALERT] à [now] et pas encore signalées pour cette
     * panne : une seule notification par panne, la suivante après une réponse.
     */
    suspend fun sourcesToAlert(now: Instant, queried: Set<Source>): List<Source> {
        val prefs = data.first()
        return queried.filter { source ->
            val since = prefs[downSinceKey(source)] ?: return@filter false
            prefs[downAlertedKey(source)] != true && !Instant.ofEpochMilli(since).isAfter(now - SOURCE_DOWN_ALERT)
        }
    }

    suspend fun setSourcesAlerted(sources: List<Source>) {
        store.edit { for (source in sources) it[downAlertedKey(source)] = true }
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
        val SHOWN_STORES = stringSetPreferencesKey("shown_stores")
        val KINDS = stringSetPreferencesKey("kinds")
        val PRIME_REMINDER = booleanPreferencesKey("prime_reminder")
        val PRIME_REMINDED_MONTH = stringPreferencesKey("prime_reminded_month")
        val ITAD_KEY = stringPreferencesKey("itad_api_key")
        val BAR_STORES = stringPreferencesKey("bar_stores")

        fun lastAnswerKey(source: Source) = longPreferencesKey("source_answer_${source.name}")
        fun lastErrorKey(source: Source) = stringPreferencesKey("source_error_${source.name}")
        fun downSinceKey(source: Source) = longPreferencesKey("source_down_since_${source.name}")
        fun downAlertedKey(source: Source) = booleanPreferencesKey("source_down_alerted_${source.name}")
        val CHECK_INTERVAL = intPreferencesKey("check_interval_hours")
        val REMINDERS = booleanPreferencesKey("reminders")
        val PERMISSION_ASKED = booleanPreferencesKey("notification_permission_asked")
    }
}
