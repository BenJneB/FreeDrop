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
    /** Prix habituel du jeu ; null si la source ne le donne pas. */
    val worth: Worth? = null,
    /** Courte présentation du jeu ; null si vide ou égale au titre (voir [cleanDescription]). */
    val description: String? = null,
)

/**
 * Prix habituel d'un jeu : [text] tel que la source l'affiche (« 19,99 € », « $19.99 »), plus le montant en
 * centimes et la devise (code ISO, ex. « EUR ») quand ils sont lisibles, pour le total économisé.
 */
data class Worth(val text: String, val cents: Long? = null, val currency: String? = null)

/** Description à garder : sans espaces superflus, null si vide ou identique au titre (Epic la remplit souvent ainsi). */
fun cleanDescription(description: String?, title: String): String? {
    val text = description?.normalizeSpaces()?.takeIf(String::isNotEmpty) ?: return null
    return text.takeUnless { it.equals(title.normalizeSpaces(), ignoreCase = true) }
}

/** Espaces insécables (fréquents chez Epic) remplacés par des espaces simples, puis texte rogné. */
private fun String.normalizeSpaces() = replace('\u00A0', ' ').replace('\u202F', ' ').trim()

/** L'offre n'a pas encore commencé. Seule règle « à venir » de l'appli (parseur Epic, base, accueil). */
fun isUpcoming(startsAt: Instant?, now: Instant): Boolean = startsAt != null && startsAt > now

/** L'offre est terminée, même si la source ne l'a pas encore retirée. Seule règle « terminé » de l'appli. */
fun isExpired(endsAt: Instant?, now: Instant): Boolean = endsAt != null && endsAt <= now

/** Garde le premier jeu de chaque titre (comparaison en minuscules), dans l'ordre reçu. */
fun dedupeByTitle(games: List<Game>): List<Game> = games.distinctBy { it.title.lowercase() }
