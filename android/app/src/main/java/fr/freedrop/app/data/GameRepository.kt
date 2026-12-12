package fr.freedrop.app.data

import fr.freedrop.app.data.backup.BackupMerge
import fr.freedrop.app.data.backup.mergeBackup
import fr.freedrop.app.data.db.CheckLogDao
import fr.freedrop.app.data.db.CheckLogEntry
import fr.freedrop.app.data.db.CheckOrigin
import fr.freedrop.app.data.db.GameDao
import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.db.LibraryDao
import fr.freedrop.app.data.db.SQL_CHUNK
import fr.freedrop.app.data.db.isExpired
import fr.freedrop.app.data.db.isUpcoming
import fr.freedrop.app.data.library.OwnedGames
import fr.freedrop.app.data.source.FetchResult
import fr.freedrop.app.data.source.GameSources
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.SourceError
import fr.freedrop.app.data.source.SteamRatings
import fr.freedrop.app.data.source.dedupeKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant

/** Les jeux expirés depuis plus longtemps que ça sont supprimés de la base (sauf les jeux récupérés). */
private val PURGE_AFTER: Duration = Duration.ofDays(180)

/** Notes cherchées par vérification au plus : la première vérification après la mise à jour en a beaucoup. */
private const val RATE_PER_CHECK = 40

/** Délai du rappel par défaut (réglable en W3 : 6, 24 ou 48 h). */
val REMIND_BEFORE: Duration = Duration.ofHours(DEFAULT_REMINDER_HOURS.toLong())

/** Point d'entrée unique vers les jeux : la base pour l'affichage, les sources pour la mise à jour. */
class GameRepository(
    private val dao: GameDao,
    private val sources: GameSources,
    private val log: CheckLogDao,
    /** Réglages : seuls les jeux des boutiques suivies sont montrés. */
    private val prefs: Flow<UserPrefs>,
    /** Bibliothèque Steam (W1) : les jeux possédés sont marqués `owned` à chaque vérification. */
    private val library: LibraryDao,
    private val clock: () -> Instant = Instant::now,
    /** Notes des joueurs (W2) ; null : jeux jamais notés (tests). */
    private val ratings: SteamRatings? = null,
) {
    /** Jeux encore proposés, ni récupérés ni ignorés, des boutiques et types suivis. Suit la base et les réglages. */
    val visibleGames: Flow<List<GameEntity>> =
        combine(dao.observeVisible(), prefs) { games, prefs -> games.filter(prefs::shows) }

    /**
     * Jeux de la base pour l'historique : ceux des boutiques et types suivis, plus les jeux récupérés de toutes les
     * boutiques (un jeu récupéré reste acquis même si l'on ne suit plus sa boutique).
     */
    val allGames: Flow<List<GameEntity>> =
        combine(dao.observeAll(), prefs) { games, prefs -> games.filter(prefs::showsInHistory) }

    /** Interroge les sources et met la base à jour. Renvoie les sources en panne et le nombre de jeux nouveaux en base. */
    suspend fun refresh(): RefreshResult = withContext(Dispatchers.IO) {
        val now = clock()
        val result = sources.fetchAll(now)
        val owned = OwnedGames(library.getAll())
        var newGames = 0
        dao.mergeAndPurge(purgeBefore = now - PURGE_AFTER) { existing ->
            mergeFetch(existing, result, now).also { newGames = it.newGames }.let { it.rows.map(owned::mark) to it.deletedIds }
        }
        RefreshResult(result.errors, newGames, result.allFailed, result.queried)
    }

    /**
     * Cherche la note des jeux encore proposés qui n'en ont jamais eu, parmi ceux qui s'affichent (boutiques, types
     * et mots exclus : un DLC masqué n'est pas cherché tant que son type est décoché). Au plus [RATE_PER_CHECK] par
     * vérification, les plus récents d'abord : la note sert surtout aux nouveaux jeux, avant leur notification.
     */
    suspend fun rateNewGames() = withContext(Dispatchers.IO) {
        val source = ratings ?: return@withContext
        val current = prefs.first()
        val games = dao.getUnrated().filter(current::shows).take(RATE_PER_CHECK)
        if (games.isNotEmpty()) dao.setRatings(source.ratings(games))
    }

    /** Vérifications récentes (écran « Journal »), de la plus récente à la plus ancienne. */
    val checkLog: Flow<List<CheckLogEntry>> = log.observeAll()

    /** Note une vérification dans le journal (les plus anciennes au-delà de 50 sont supprimées). */
    suspend fun logCheck(origin: CheckOrigin, refresh: RefreshResult) =
        log.record(
            CheckLogEntry(
                at = clock(), origin = origin, errors = refresh.errors, newGames = refresh.newGames,
                allFailed = refresh.allFailed,
            ),
        )

    /** Jeux en cours jamais notifiés, de toutes les boutiques (ceux des boutiques non suivies sont marqués sans notification). */
    suspend fun gamesToNotify(): List<GameEntity> = selectToNotify(dao.getNotNotified(), clock())

    /** Marque notifiés ; un jeu qui se termine dans moins de [remindBefore] n'aura pas en plus de rappel. */
    suspend fun markNotified(ids: List<String>, remindBefore: Duration = REMIND_BEFORE) {
        val cutoff = clock() + remindBefore
        // Par paquets : SQLite d'Android 8-10 refuse plus de 999 paramètres par requête.
        for (chunk in ids.chunked(SQL_CHUNK)) dao.markNotified(chunk, remindCutoff = cutoff)
    }

    /**
     * Jeux en cours, de toutes les boutiques, sans rappel envoyé, qui se terminent dans moins de [before], ou avant
     * [until] (fin des heures calmes à venir : leur rappel part avant la plage).
     */
    suspend fun gamesToRemind(before: Duration = REMIND_BEFORE, until: Instant? = null): List<GameEntity> =
        selectToRemind(dao.getNotReminded(), clock(), before, until)

    suspend fun markReminded(ids: List<String>) {
        for (chunk in ids.chunked(SQL_CHUNK)) dao.markReminded(chunk)
    }

    suspend fun setClaimed(id: String, claimed: Boolean) = setClaimed(listOf(id), claimed)

    /** En une requête par paquet ([SQL_CHUNK]) : « Récupérer tout » ne relance pas les écrans jeu par jeu. */
    suspend fun setClaimed(ids: List<String>, claimed: Boolean) {
        val at = clock()
        for (chunk in ids.chunked(SQL_CHUNK)) dao.setClaimed(chunk, claimed, at)
    }

    suspend fun setDismissed(id: String, dismissed: Boolean) = setDismissed(listOf(id), dismissed)

    suspend fun setDismissed(ids: List<String>, dismissed: Boolean) {
        for (chunk in ids.chunked(SQL_CHUNK)) dao.setDismissed(chunk, dismissed)
    }

    /** Tous les jeux de la base, pour l'export (W6). */
    suspend fun allGamesForBackup(): List<GameEntity> = withContext(Dispatchers.IO) { dao.getAll() }

    /** Fusionne des jeux importés (voir [mergeBackup]), puis recalcule les jeux possédés. */
    suspend fun importGames(games: List<GameEntity>): BackupMerge = withContext(Dispatchers.IO) {
        lateinit var merge: BackupMerge
        dao.mergeImport { existing -> mergeBackup(existing, games).also { merge = it }.rows }
        applyLibrary()
        merge
    }

    /** « Ce n'est pas le cas » : fausse correspondance avec la bibliothèque, le jeu redevient visible. */
    suspend fun rejectOwned(id: String) = dao.rejectOwned(id)

    /**
     * Recalcule `owned` de tous les jeux d'après la bibliothèque en base (après une lecture, ou « Oublier »).
     * Un jeu qui devient possédé disparaît de l'accueil ; il sera marqué notifié, sans notification, à la prochaine
     * vérification (voir [UserPrefs.shows]).
     */
    suspend fun applyLibrary() = withContext(Dispatchers.IO) {
        val owned = OwnedGames(library.getAll())
        // Jeux dont l'état change : ceux qui ne l'étaient pas deviennent possédés, et inversement.
        val (nowOwned, noLongerOwned) = dao.getAll().filter { owned.mark(it).owned != it.owned }.partition { !it.owned }
        for (chunk in nowOwned.map { it.id }.chunked(SQL_CHUNK)) dao.setOwned(chunk, true)
        for (chunk in noLongerOwned.map { it.id }.chunked(SQL_CHUNK)) dao.setOwned(chunk, false)
    }
}

/**
 * Résultat de [GameRepository.refresh] : erreur de chaque source en panne (vide si tout va bien), jeux nouveaux en
 * base, et [allFailed] si aucune source interrogée n'a répondu.
 */
data class RefreshResult(
    val errors: Map<Source, SourceError>,
    val newGames: Int,
    val allFailed: Boolean,
    /** Sources interrogées (IsThereAnyDeal seulement avec une clé). */
    val queried: Set<Source>,
)

/** Parmi des jeux jamais notifiés, ceux à notifier maintenant : en cours (un jeu à venir le sera quand il démarre). */
internal fun selectToNotify(games: List<GameEntity>, now: Instant): List<GameEntity> =
    games.filter { !it.isUpcoming(now) && !it.isExpired(now) }

/** Parmi des jeux sans rappel, ceux en cours dont la fin tombe dans les [before] à venir, ou avant [until]. */
internal fun selectToRemind(
    games: List<GameEntity>,
    now: Instant,
    before: Duration = REMIND_BEFORE,
    until: Instant? = null,
): List<GameEntity> =
    games.filter { game ->
        val end = game.endsAt ?: return@filter false
        !game.isUpcoming(now) && !game.isExpired(now) && (end <= now + before || (until != null && end <= until))
    }

/**
 * Calcule les lignes à écrire après une vérification :
 * - un jeu reçu est créé, ou mis à jour en gardant son état local (notifié, récupéré, ignoré, rappelé, première apparition) ;
 * - un jeu absent de la réponse d'une source **qui a répondu** n'est plus proposé (`available = false`).
 *   Une source en panne ne retire donc jamais ses jeux de la liste.
 *
 * Plusieurs sources (V6) : un même jeu ([dedupeKey]) n'est gardé qu'une fois en base.
 * - Une offre reçue d'une nouvelle source qui en remplace une autre (Steam direct au lieu de GamerPower) reprend
 *   l'état de l'ancienne ligne, encore proposée : pas de seconde notification, « récupéré » gardé ;
 * - une offre d'une source moins prioritaire est écartée tant qu'une source plus prioritaire, en panne cette
 *   fois-ci, la propose encore en base : sinon la panne ferait réapparaître le doublon ;
 * - la ligne remplacée est supprimée, et non marquée « plus proposée » : sinon le jeu, encore en cours, apparaîtrait
 *   aussi dans « Terminés » de l'historique (ou deux fois dans « Récupérés », l'état étant repris). De même pour une
 *   ancienne ligne terminée non récupérée d'une offre de nouveau proposée.
 */
internal fun mergeFetch(existing: List<GameEntity>, result: FetchResult, now: Instant): Merge {
    val byId = existing.associateBy { it.id }
    val available = existing.filter { it.available }
    // Doublon tenu par une source en panne : priorité (ordre de Source) de la meilleure d'entre elles.
    val heldByFailedSource = available.filter { !result.answered(it.source) }
        .groupBy { dedupeKey(it.title, it.store) }
        .mapValues { (_, rows) -> rows.minOf { it.source.ordinal } }
    val availableByKey = available.groupBy { dedupeKey(it.title, it.store) }
    val fetched = (result.games + result.upcoming).distinctBy { it.id }.filter { game ->
        (heldByFailedSource[dedupeKey(game.title, game.store)] ?: Int.MAX_VALUE) >= game.source.ordinal
    }
    val fetchedIds = fetched.mapTo(HashSet()) { it.id }

    var newGames = 0
    val replaced = HashSet<String>()
    val upserts = fetched.map { game ->
        val fresh = GameEntity(
            id = game.id,
            source = game.source,
            title = game.title,
            store = game.store,
            url = game.url,
            imageUrl = game.imageUrl,
            startsAt = game.startsAt,
            endsAt = game.endsAt,
            worth = game.worth?.text,
            worthCents = game.worth?.cents,
            currency = game.worth?.currency,
            description = game.description,
            kind = game.kind,
            drmFree = game.drmFree,
            claimUrl = game.claimUrl,
            firstSeenAt = now,
            lastSeenAt = now,
            available = true,
        )
        // Jeu déjà connu (même id, ou même offre venue d'une autre source) : seules les données de la source
        // changent, l'état local est gardé.
        val old = byId[game.id]
            ?: availableByKey[dedupeKey(game.title, game.store)]?.firstOrNull { it.id !in fetchedIds }
                ?.also { replaced += it.id } // retirée plus bas, même si sa source est en panne
        old?.let {
            // Ce qu'une autre source avait complété (date de fin, prix de GamerPower pour une offre Steam) est gardé
            // si elle est en panne cette fois-ci : sinon le rappel avant la fin serait perdu le temps de la panne.
            val keepWorth = fresh.worth == null
            fresh.copy(
                imageUrl = fresh.imageUrl ?: it.imageUrl,
                endsAt = fresh.endsAt ?: it.endsAt,
                worth = if (keepWorth) it.worth else fresh.worth,
                worthCents = if (keepWorth) it.worthCents else fresh.worthCents,
                currency = if (keepWorth) it.currency else fresh.currency,
                description = fresh.description ?: it.description,
                claimUrl = fresh.claimUrl ?: it.claimUrl,
                firstSeenAt = it.firstSeenAt,
                notified = it.notified,
                claimed = it.claimed,
                claimedAt = it.claimedAt,
                dismissed = it.dismissed,
                reminded = it.reminded,
                owned = it.owned,
                ownedRejected = it.ownedRejected,
                rating = it.rating,
                ratingChecked = it.ratingChecked,
            )
        } ?: fresh.also { newGames++ }
    }
    val gone = existing
        .filter { it.available && it.id !in fetchedIds && it.id !in replaced && result.answered(it.source) }
        .map { it.copy(available = false) }
    // Doublons de ce qui reste proposé après cette vérification : lignes remplacées, et anciennes lignes terminées
    // non récupérées (un jeu récupéré lors d'une offre précédente reste dans l'historique).
    val goneIds = gone.mapTo(HashSet()) { it.id }
    val stillAvailableKeys = (upserts + available.filter { it.id !in goneIds && it.id !in replaced })
        .mapTo(HashSet()) { dedupeKey(it.title, it.store) }
    val deleted = replaced + existing
        .filter { it.id !in fetchedIds && !it.claimed && (!it.available || it.id in goneIds) }
        .filter { dedupeKey(it.title, it.store) in stillAvailableKeys }
        .map { it.id }
    val deletedSet = deleted.toSet()
    return Merge((upserts + gone).filter { it.id !in deletedSet }, deletedSet.toList(), newGames)
}

/** Lignes à écrire, ids à supprimer, et combien de jeux reçus (en cours et à venir) n'étaient pas encore en base. */
internal data class Merge(val rows: List<GameEntity>, val deletedIds: List<String>, val newGames: Int)
