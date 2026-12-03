package fr.freedrop.app.data.source

import java.time.Instant

/**
 * Un jeu gratuit tel que renvoyé par une source (Epic, GamerPower).
 * L'état local (notifié, récupéré, ignoré) est gardé dans la base : voir [fr.freedrop.app.data.db.GameEntity].
 */
data class Game(
    val id: String,
    val title: String,
    /** "Epic Games Store", "GOG", "Steam", "Amazon Prime (Luna)", "Ubisoft"… */
    val store: String,
    val url: String,
    val imageUrl: String?,
    /** Début de l'offre ; renseigné surtout pour les jeux « à venir ». */
    val startsAt: Instant?,
    /** Fin de l'offre ; null si inconnue (GamerPower `"N/A"`). */
    val endsAt: Instant?,
)

/** Garde le premier jeu de chaque titre (comparaison en minuscules), dans l'ordre reçu. */
fun dedupeByTitle(games: List<Game>): List<Game> = games.distinctBy { it.title.lowercase() }
