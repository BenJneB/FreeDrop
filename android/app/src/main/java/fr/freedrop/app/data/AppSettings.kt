package fr.freedrop.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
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
import fr.freedrop.app.data.library.LibraryError
import fr.freedrop.app.data.library.LibraryStatus
import fr.freedrop.app.data.source.Kind
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.SourceError
import fr.freedrop.app.data.source.Store
import fr.freedrop.app.work.QuietHours
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.text.Normalizer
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
    /** Seuil de note des notifications (W2), en % d'avis positifs ; null : aucun seuil. */
    val minRating: Int? = null,
    /** Mots exclus (W2) : un jeu dont le titre en contient un n'apparaît nulle part, comme une boutique décochée. */
    val excludedKeywords: Set<String> = emptySet(),
    /** Délai du rappel avant la fin d'un jeu (W3), en heures ([REMINDER_HOURS]). */
    val reminderHours: Int = DEFAULT_REMINDER_HOURS,
    /** Heures calmes (W3) : activées, et plage gardée même désactivée (réaffichée telle quelle). */
    val quietEnabled: Boolean = false,
    val quietStart: Int = DEFAULT_QUIET_START,
    val quietEnd: Int = DEFAULT_QUIET_END,
    /** Résumé quotidien (W3) au lieu d'une notification par jeu, à [digestHour] h. */
    val digestEnabled: Boolean = false,
    val digestHour: Int = DEFAULT_DIGEST_HOUR,
) {
    /** Heures calmes en vigueur ; null si désactivées (ou plage vide, début = fin). */
    val quiet: QuietHours? get() = if (quietEnabled && quietStart != quietEnd) QuietHours(quietStart, quietEnd) else null

    /** Délai du rappel avant la fin. */
    val remindBefore: Duration get() = Duration.ofHours(reminderHours.toLong())

    /** Mots exclus normalisés une fois pour toutes (hors de equals : calculés depuis [excludedKeywords]). */
    private val keywordPatterns: List<String> = excludedKeywords.map(::normalizeWords).filter(String::isNotBlank)

    /** Le titre contient un mot exclu, entier (« Demo » n'exclut pas « Demolition »), sans casse ni accents. */
    fun excludes(title: String): Boolean {
        if (keywordPatterns.isEmpty()) return false
        val words = normalizeWords(title)
        return keywordPatterns.any(words::contains)
    }

    fun follows(store: Store): Boolean = when (store) {
        in shownStores -> true
        in hiddenStores -> false
        else -> store.followedByDefault
    }

    /** Boutique suivie, type de contenu coché, aucun mot exclu dans le titre. */
    private fun matches(game: GameEntity): Boolean = follows(game.store) && game.kind in kinds && !excludes(game.title)

    /** Jeu montré à l'accueil et notifié : boutique suivie, type de contenu coché, pas déjà possédé (W1). */
    fun shows(game: GameEntity): Boolean = matches(game) && !game.owned

    /**
     * Historique : jeux des boutiques et types suivis (possédés compris, dans leur section), plus les jeux récupérés
     * de toutes les boutiques (un jeu récupéré reste acquis).
     */
    fun showsInHistory(game: GameEntity): Boolean = game.claimed || matches(game)

    /** Jeu notifié (nouveau jeu, rappel) : montré, et note inconnue ou au moins égale au seuil. */
    fun notifies(game: GameEntity): Boolean {
        val rating = game.rating
        return shows(game) && (minRating == null || rating == null || rating >= minRating)
    }
}

/** Délais du rappel proposés (Réglages › Notifications), en heures avant la fin du jeu. */
val REMINDER_HOURS = listOf(6, 24, 48)
const val DEFAULT_REMINDER_HOURS = 24
const val DEFAULT_QUIET_START = 22
const val DEFAULT_QUIET_END = 8
const val DEFAULT_DIGEST_HOUR = 18

/** Seuils de note proposés (Réglages › Notifications), en % d'avis positifs ; null : aucun seuil. */
val RATING_THRESHOLDS: List<Int?> = listOf(null, 70, 80, 90)

/** Mots proposés dans Réglages › Mots exclus (liste vide par défaut). */
val KEYWORD_SUGGESTIONS = listOf("Soundtrack", "Demo", "Costume", "Wallpaper")

/**
 * « Démo : Le Jeu™ » → « ␣demo le jeu␣ » : minuscules sans accents, mots séparés par une espace, encadrés d'espaces
 * pour comparer des mots entiers avec un simple `contains`.
 */
internal fun normalizeWords(text: String): String {
    val plain = Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, "").lowercase()
    val words = plain.split(NOT_ALNUM).filter(String::isNotEmpty)
    return if (words.isEmpty()) "" else words.joinToString(" ", prefix = " ", postfix = " ")
}

private val MARKS = Regex("\\p{M}+")
private val NOT_ALNUM = Regex("[^\\p{L}\\p{N}]+")

/** Boutons de filtre de l'accueil par défaut, et leur nombre maximal (au-delà, la barre passe sur deux lignes). */
val DEFAULT_BAR_STORES: List<Store> = listOf(Store.EPIC, Store.AMAZON, Store.UBISOFT)
const val MAX_BAR_STORES = 3

val DEFAULT_KINDS: Set<Kind> = Kind.entries.filterTo(HashSet()) { it.enabledByDefault }

/** Une source qui ne répond plus depuis ce temps est signalée par une notification ([AppSettings.sourcesToAlert]). */
val SOURCE_DOWN_ALERT: Duration = Duration.ofHours(24)

/** État d'une source pour Réglages › Sources : dernière réponse, et erreur si la dernière tentative a échoué. */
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
            minRating = prefs[MIN_RATING]?.takeIf { it in RATING_THRESHOLDS },
            excludedKeywords = prefs[KEYWORDS].orEmpty(),
            reminderHours = prefs[REMINDER_HOURS_KEY]?.takeIf { it in REMINDER_HOURS } ?: DEFAULT_REMINDER_HOURS,
            quietEnabled = prefs[QUIET_ENABLED] ?: false,
            quietStart = prefs[QUIET_START]?.takeIf { it in 0..23 } ?: DEFAULT_QUIET_START,
            quietEnd = prefs[QUIET_END]?.takeIf { it in 0..23 } ?: DEFAULT_QUIET_END,
            digestEnabled = prefs[DIGEST_ENABLED] ?: false,
            digestHour = prefs[DIGEST_HOUR]?.takeIf { it in 0..23 } ?: DEFAULT_DIGEST_HOUR,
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

    suspend fun setReminderHours(hours: Int) {
        require(hours in REMINDER_HOURS) { "Délai non proposé : $hours h" }
        store.edit { it[REMINDER_HOURS_KEY] = hours }
    }

    /** Dernier résumé quotidien envoyé (null : jamais, ou résumé tout juste activé). */
    suspend fun digestShownAt(): Instant? = store.data.first()[DIGEST_SHOWN_AT]?.let(Instant::ofEpochMilli)

    suspend fun setDigestShownAt(at: Instant) {
        store.edit { it[DIGEST_SHOWN_AT] = at.toEpochMilli() }
    }

    /** Heures calmes : [enabled], de [start] h à [end] h (heures locales, 0 à 23). */
    suspend fun setQuietHours(enabled: Boolean, start: Int, end: Int) {
        require(start in 0..23 && end in 0..23) { "Heure invalide : $start, $end" }
        store.edit { it.writeQuiet(enabled, start, end) }
    }

    /** Résumé quotidien : [enabled], à [hour] h. L'activer repart de zéro (pas de résumé des jours passés). */
    suspend fun setDigest(enabled: Boolean, hour: Int) {
        require(hour in 0..23) { "Heure invalide : $hour" }
        store.edit { it.writeDigest(enabled, hour) }
    }

    /** null : aucun seuil. */
    suspend fun setMinRating(percent: Int?) {
        require(percent in RATING_THRESHOLDS) { "Seuil non proposé : $percent" }
        store.edit { it.writeMinRating(percent) }
    }

    /** Ajoute un mot exclu (sans espaces autour) ; un mot vide ou déjà là (sans tenir compte de la casse) est ignoré. */
    suspend fun addKeyword(word: String) {
        val clean = word.trim()
        if (clean.isEmpty()) return
        store.edit {
            val words = it[KEYWORDS].orEmpty()
            if (words.none { w -> w.equals(clean, ignoreCase = true) }) it[KEYWORDS] = words + clean
        }
    }

    suspend fun removeKeyword(word: String) {
        store.edit { it[KEYWORDS] = it[KEYWORDS].orEmpty() - word }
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
        store.edit { it.writeBarStores(stores) }
    }

    /**
     * Clé IsThereAnyDeal saisie avant W6, quand elle était rangée ici (fichier sauvegardé par Android) : déplacée dans
     * [Secrets] au démarrage ([Secrets.moveItadKeyFrom]).
     */
    suspend fun legacyItadKey(): String? = data.first()[ITAD_KEY]?.takeIf(String::isNotBlank)

    suspend fun clearLegacyItadKey() {
        store.edit { it.remove(ITAD_KEY) }
    }

    /**
     * Import (W6) : remplace les réglages de [prefs], les boutons de la barre ([barStores], null : par défaut) et
     * l'identifiant Steam (gardé si [steamProfile] est null), en une écriture.
     */
    suspend fun restore(prefs: UserPrefs, barStores: List<Store>?, steamProfile: String?) {
        store.edit {
            it[HIDDEN_STORES] = prefs.hiddenStores.mapTo(HashSet()) { s -> s.label }
            it[SHOWN_STORES] = prefs.shownStores.mapTo(HashSet()) { s -> s.label }
            it[KINDS] = prefs.kinds.mapTo(HashSet()) { k -> k.name }
            it[CHECK_INTERVAL] = prefs.checkIntervalHours
            it[REMINDERS] = prefs.remindersEnabled
            it[PRIME_REMINDER] = prefs.primeReminder
            it.writeMinRating(prefs.minRating)
            it[KEYWORDS] = prefs.excludedKeywords
            it[REMINDER_HOURS_KEY] = prefs.reminderHours
            it.writeQuiet(prefs.quietEnabled, prefs.quietStart, prefs.quietEnd)
            it.writeDigest(prefs.digestEnabled, prefs.digestHour)
            if (barStores == null) it.remove(BAR_STORES) else it.writeBarStores(barStores)
            if (!steamProfile.isNullOrBlank()) it[STEAM_PROFILE] = steamProfile.trim()
        }
    }

    // Écritures partagées par les réglages un par un et par [restore].

    private fun MutablePreferences.writeQuiet(enabled: Boolean, start: Int, end: Int) {
        this[QUIET_ENABLED] = enabled
        this[QUIET_START] = start
        this[QUIET_END] = end
    }

    /** Activer le résumé repart de zéro (pas de résumé des jours passés). */
    private fun MutablePreferences.writeDigest(enabled: Boolean, hour: Int) {
        if (enabled && this[DIGEST_ENABLED] != true) remove(DIGEST_SHOWN_AT)
        this[DIGEST_ENABLED] = enabled
        this[DIGEST_HOUR] = hour
    }

    private fun MutablePreferences.writeMinRating(percent: Int?) {
        if (percent == null) remove(MIN_RATING) else this[MIN_RATING] = percent
    }

    private fun MutablePreferences.writeBarStores(stores: List<Store>) {
        this[BAR_STORES] = stores.distinct().take(MAX_BAR_STORES).joinToString(",") { it.name }
    }

    /** Identifiant Steam et résultat des lectures de la bibliothèque (W1) ; la clé est dans [Secrets]. */
    val library: Flow<LibraryStatus> = data.map { prefs ->
        LibraryStatus(
            profile = prefs[STEAM_PROFILE]?.takeIf(String::isNotBlank),
            readAt = prefs[LIBRARY_READ_AT]?.let(Instant::ofEpochMilli),
            count = prefs[LIBRARY_COUNT],
            error = prefs[LIBRARY_ERROR]?.let { name -> LibraryError.entries.find { it.name == name } },
        )
    }.distinctUntilChanged()

    suspend fun setSteamProfile(profile: String) {
        store.edit { if (profile.isBlank()) it.remove(STEAM_PROFILE) else it[STEAM_PROFILE] = profile.trim() }
    }

    /** Note une lecture : réussie ([error] null, [count] jeux trouvés) ou échouée (date et nombre précédents gardés). */
    suspend fun recordLibraryRead(at: Instant, count: Int?, error: LibraryError?) {
        store.edit {
            if (error == null) {
                it[LIBRARY_READ_AT] = at.toEpochMilli()
                if (count != null) it[LIBRARY_COUNT] = count
                it.remove(LIBRARY_ERROR)
            } else {
                it[LIBRARY_ERROR] = error.name
            }
        }
    }

    /** « Oublier » la bibliothèque : identifiant et état des lectures effacés. */
    suspend fun clearLibrary() {
        store.edit {
            it.remove(STEAM_PROFILE)
            it.remove(LIBRARY_READ_AT)
            it.remove(LIBRARY_COUNT)
            it.remove(LIBRARY_ERROR)
        }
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
        val MIN_RATING = intPreferencesKey("min_rating")
        val REMINDER_HOURS_KEY = intPreferencesKey("reminder_hours")
        val QUIET_ENABLED = booleanPreferencesKey("quiet_enabled")
        val QUIET_START = intPreferencesKey("quiet_start")
        val QUIET_END = intPreferencesKey("quiet_end")
        val DIGEST_ENABLED = booleanPreferencesKey("digest_enabled")
        val DIGEST_HOUR = intPreferencesKey("digest_hour")
        val DIGEST_SHOWN_AT = longPreferencesKey("digest_shown_at")
        val KEYWORDS = stringSetPreferencesKey("excluded_keywords")
        val STEAM_PROFILE = stringPreferencesKey("steam_profile")
        val LIBRARY_READ_AT = longPreferencesKey("library_read_at")
        val LIBRARY_COUNT = intPreferencesKey("library_count")
        val LIBRARY_ERROR = stringPreferencesKey("library_error")

        fun lastAnswerKey(source: Source) = longPreferencesKey("source_answer_${source.name}")
        fun lastErrorKey(source: Source) = stringPreferencesKey("source_error_${source.name}")
        fun downSinceKey(source: Source) = longPreferencesKey("source_down_since_${source.name}")
        fun downAlertedKey(source: Source) = booleanPreferencesKey("source_down_alerted_${source.name}")
        val CHECK_INTERVAL = intPreferencesKey("check_interval_hours")
        val REMINDERS = booleanPreferencesKey("reminders")
        val PERMISSION_ASKED = booleanPreferencesKey("notification_permission_asked")
    }
}
