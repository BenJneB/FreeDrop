package fr.freedrop.app.data.source

import java.time.Instant

/**
 * Un jeu gratuit tel que renvoyé par une source (Epic, GamerPower).
 * L'état local (notifié, récupéré, ignoré) est gardé dans la base : voir [fr.freedrop.app.data.db.GameEntity].
 */
data class Game(
    val id: String,
    val source: Source,
    val title: String,
    val store: Store,
    val url: String,
    val imageUrl: String?,
    /** Début de l'offre ; renseigné surtout pour les jeux « à venir ». */
    val startsAt: Instant?,
    /** Fin de l'offre ; null si inconnue (GamerPower `"N/A"`). */
    val endsAt: Instant?,
)

/** L'offre n'a pas encore commencé. Seule règle « à venir » de l'appli (parseur Epic, base, accueil). */
fun isUpcoming(startsAt: Instant?, now: Instant): Boolean = startsAt != null && startsAt > now

/** L'offre est terminée, même si la source ne l'a pas encore retirée. Seule règle « terminé » de l'appli. */
fun isExpired(endsAt: Instant?, now: Instant): Boolean = endsAt != null && endsAt <= now

/** Garde le premier jeu de chaque titre (comparaison en minuscules), dans l'ordre reçu. */
fun dedupeByTitle(games: List<Game>): List<Game> = games.distinctBy { it.title.lowercase() }
