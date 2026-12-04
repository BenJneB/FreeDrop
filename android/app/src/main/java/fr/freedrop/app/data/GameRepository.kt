package fr.freedrop.app.data

import fr.freedrop.app.data.db.CheckLogDao
import fr.freedrop.app.data.db.CheckLogEntry
import fr.freedrop.app.data.db.CheckOrigin
import fr.freedrop.app.data.db.GameDao
import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.db.isExpired
import fr.freedrop.app.data.db.isUpcoming
import fr.freedrop.app.data.source.FetchResult
import fr.freedrop.app.data.source.GameSources
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.SourceError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant

/** Les jeux expirés depuis plus longtemps que ça sont supprimés de la base (sauf les jeux récupérés). */
private val PURGE_AFTER: Duration = Duration.ofDays(180)

/** Un rappel part quand il reste moins que ça avant la fin d'un jeu non récupéré. */
val REMIND_BEFORE: Duration = Duration.ofHours(24)

/** Point d'entrée unique vers les jeux : la base pour l'affichage, les sources pour la mise à jour. */
class GameRepository(
    private val dao: GameDao,
    private val sources: GameSources,
    private val log: CheckLogDao,
    /** Réglages : seuls les jeux des boutiques suivies sont montrés. */
    private val prefs: Flow<UserPrefs>,
    private val clock: () -> Instant = Instant::now,
) {
    /** Jeux encore proposés, ni récupérés ni ignorés, des boutiques suivies. Suit la base et les réglages. */
    val visibleGames: Flow<List<GameEntity>> =
        combine(dao.observeVisible(), prefs) { games, prefs -> games.filter { prefs.follows(it.store) } }

    /**
     * Jeux de la base pour l'historique : ceux des boutiques suivies, plus les jeux récupérés de toutes les boutiques
     * (un jeu récupéré reste acquis même si l'on ne suit plus sa boutique).
     */
    val allGames: Flow<List<GameEntity>> =
        combine(dao.observeAll(), prefs) { games, prefs -> games.filter(prefs::showsInHistory) }

    /** Interroge les sources et met la base à jour. Renvoie les sources en panne et le nombre de jeux nouveaux en base. */
    suspend fun refresh(): RefreshResult = withContext(Dispatchers.IO) {
        val now = clock()
        val result = sources.fetchAll(now)
        var newGames = 0
        dao.mergeAndPurge(purgeBefore = now - PURGE_AFTER) { existing ->
            newGames = countNew(existing, result)
            mergeFetch(existing, result, now)
        }
        RefreshResult(result.errors, newGames)
    }

    /** Vérifications récentes (écran « Journal »), de la plus récente à la plus ancienne. */
    val checkLog: Flow<List<CheckLogEntry>> = log.observeAll()

    /** Note une vérification dans le journal (les plus anciennes au-delà de 50 sont supprimées). */
    suspend fun logCheck(origin: CheckOrigin, refresh: RefreshResult) =
        log.record(CheckLogEntry(at = clock(), origin = origin, errors = refresh.errors, newGames = refresh.newGames))

    /** Jeux en cours jamais notifiés, de toutes les boutiques (ceux des boutiques non suivies sont marqués sans notification). */
    suspend fun gamesToNotify(): List<GameEntity> = selectToNotify(dao.getNotNotified(), clock())

    /** Marque notifiés ; un jeu qui se termine dans moins de [REMIND_BEFORE] n'aura pas en plus de rappel. */
    suspend fun markNotified(ids: List<String>) = dao.markNotified(ids, remindCutoff = clock() + REMIND_BEFORE)

    /** Jeux en cours, de toutes les boutiques, qui se terminent dans moins de [REMIND_BEFORE], sans rappel envoyé. */
    suspend fun gamesToRemind(): List<GameEntity> = selectToRemind(dao.getNotReminded(), clock())

    suspend fun markReminded(ids: List<String>) = dao.markReminded(ids)

    suspend fun setClaimed(id: String, claimed: Boolean) = dao.setClaimed(id, claimed)

    suspend fun setDismissed(id: String, dismissed: Boolean) = dao.setDismissed(id, dismissed)
}

/** Résultat de [GameRepository.refresh] : erreur de chaque source en panne (vide si tout va bien), jeux nouveaux en base. */
data class RefreshResult(val errors: Map<Source, SourceError>, val newGames: Int)

/** Jeux reçus (en cours et à venir) qui n'étaient pas encore en base. */
internal fun countNew(existing: List<GameEntity>, result: FetchResult): Int {
    val known = existing.mapTo(HashSet()) { it.id }
    return (result.games + result.upcoming).map { it.id }.distinct().count { it !in known }
}

/** Parmi des jeux jamais notifiés, ceux à notifier maintenant : en cours (un jeu à venir le sera quand il démarre). */
internal fun selectToNotify(games: List<GameEntity>, now: Instant): List<GameEntity> =
    games.filter { !it.isUpcoming(now) && !it.isExpired(now) }

/** Parmi des jeux sans rappel, ceux en cours dont la fin tombe dans les [REMIND_BEFORE] à venir. */
internal fun selectToRemind(games: List<GameEntity>, now: Instant): List<GameEntity> =
    games.filter { game ->
        val end = game.endsAt ?: return@filter false
        !game.isUpcoming(now) && !game.isExpired(now) && end <= now + REMIND_BEFORE
    }

/**
 * Calcule les lignes à écrire après une vérification :
 * - un jeu reçu est créé, ou mis à jour en gardant son état local (notifié, récupéré, ignoré, rappelé, première apparition) ;
 * - un jeu absent de la réponse d'une source **qui a répondu** n'est plus proposé (`available = false`).
 *   Une source en panne ne retire donc jamais ses jeux de la liste.
 */
internal fun mergeFetch(existing: List<GameEntity>, result: FetchResult, now: Instant): List<GameEntity> {
    val byId = existing.associateBy { it.id }
    val fetched = (result.games + result.upcoming).distinctBy { it.id }
    val fetchedIds = fetched.mapTo(HashSet()) { it.id }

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
            firstSeenAt = now,
            lastSeenAt = now,
            available = true,
        )
        // Jeu déjà connu : seules les données de la source changent, l'état local est gardé.
        byId[game.id]?.let { old ->
            fresh.copy(
                firstSeenAt = old.firstSeenAt,
                notified = old.notified,
                claimed = old.claimed,
                dismissed = old.dismissed,
                reminded = old.reminded,
            )
        } ?: fresh
    }
    val gone = existing
        .filter { it.available && it.id !in fetchedIds && result.answered(it.source) }
        .map { it.copy(available = false) }
    return upserts + gone
}
