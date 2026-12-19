package fr.freedrop.app.data.source

import java.time.Instant

/**
 * Un jeu gratuit tel que renvoyé par une source (Epic, Steam, IsThereAnyDeal, GamerPower).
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
    val kind: Kind = Kind.GAME,
    /** Offre sans DRM (badge « DRM-Free »). */
    val drmFree: Boolean = false,
    /** Page qui ajoute directement le jeu au compte (commande Epic, W4) ; null : passer par [url]. */
    val claimUrl: String? = null,
)

/**
 * Prix habituel d'un jeu : [text] tel que la source l'affiche (« 19,99 € », « $19.99 »), plus le montant en
 * centimes et la devise (code ISO, ex. « EUR ») quand ils sont lisibles, pour le total économisé.
 */
data class Worth(val text: String, val cents: Long? = null, val currency: String? = null) {
    companion object {
        /**
         * [text] dont le montant lu vaut [units] unités et [decimals] (« 5 » = 50 centimes) ; montant démesuré (hors
         * des Long) : texte seul, sans faire échouer toute la source ; montant nul : null (rien à afficher).
         */
        fun parsed(text: String, units: String, decimals: String, currency: String): Worth? {
            val amount = units.toLongOrNull()?.takeIf { it < Long.MAX_VALUE / 100 } ?: return Worth(text)
            val cents = amount * 100 + decimals.padEnd(2, '0').toLong()
            return if (cents > 0) Worth(text, cents, currency) else null
        }
    }
}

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

/**
 * Clé de dédoublonnage entre sources : titre normalisé (minuscules, sans ponctuation, espaces ni ™ ®) + boutique.
 * « DOOM™ : Eternal » chez Steam et « Doom: Eternal » chez GamerPower sont le même jeu ; le même titre offert sur
 * deux boutiques reste en double (deux offres à récupérer).
 * Le type ([Kind]) n'en fait volontairement pas partie : les sources ne classent pas toujours une offre pareil
 * (liste DLC de Steam, « loot » de GamerPower, types d'ITAD), et l'y mettre créerait des doublons. Un jeu et un DLC de
 * titre identique sur la même boutique, seul cas fusionné à tort, n'arrive pas en pratique (décidé en W0, v3).
 */
fun dedupeKey(title: String, store: Store): String = titleKey(title) + "|" + store.name

/** Titre normalisé : minuscules, lettres et chiffres seulement (« DOOM™ : Eternal » → « doometernal »). */
fun titleKey(title: String): String = title.lowercase().filter(Char::isLetterOrDigit)

/**
 * Une offre par [dedupeKey] : celle de la source prioritaire (ordre de [Source] : officielles d'abord), complétée
 * par les autres pour ce qui lui manque (date de fin, prix, image, description). Ordre de première apparition gardé.
 * [complements] ne servent qu'à compléter, en dernier recours, sans jamais créer d'offre : offres Epic de GamerPower,
 * car l'API d'Epic donne souvent un prix d'origine nul pour ses cadeaux (constaté : « Skull and Bones Deluxe
 * Edition », décembre 2026) et ITAD aucun.
 */
fun dedupe(games: List<Game>, complements: List<Game> = emptyList()): List<Game> {
    val extra = complements.groupBy { dedupeKey(it.title, it.store) }
    return games.groupBy { dedupeKey(it.title, it.store) }.map { (key, same) ->
        val sorted = same.sortedBy { it.source.ordinal } // tri stable : à source égale, la première reçue
        val best = sorted.first()
        val all = sorted + extra[key].orEmpty()
        best.copy(
            imageUrl = best.imageUrl ?: all.firstNotNullOfOrNull { it.imageUrl },
            endsAt = best.endsAt ?: all.firstNotNullOfOrNull { it.endsAt },
            worth = best.worth ?: all.firstNotNullOfOrNull { it.worth },
            description = best.description ?: all.firstNotNullOfOrNull { it.description },
            drmFree = sorted.any { it.drmFree },
            claimUrl = best.claimUrl ?: all.firstNotNullOfOrNull { it.claimUrl },
        )
    }
}
