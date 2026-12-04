package fr.freedrop.app.data.source

/**
 * Boutiques des jeux proposés, dans l'ordre de l'écran Réglages.
 * [label] est affiché, mais sert aussi de valeur enregistrée (colonne `store` de la base, boutiques cochées ou
 * décochées dans les réglages) : ne jamais le modifier pour une boutique existante. Retirer une boutique demande une
 * migration qui supprime ses jeux de la base (ex. Google Play, retiré en V7 : [fr.freedrop.app.data.db.AppDatabase]).
 * [small] : « petite » boutique (V6), décochée par défaut ; [signupUrl] : page « Créer un compte » montrée dans
 * l'assistant et les Réglages (null : pas de compte à créer) ; [shortLabel] : nom court des boutons de filtre de
 * l'accueil.
 */
enum class Store(
    val label: String,
    val small: Boolean = false,
    val signupUrl: String? = null,
    val shortLabel: String = label,
) {
    EPIC("Epic Games Store", shortLabel = "Epic"),
    STEAM("Steam"),
    GOG("GOG"),
    AMAZON("Amazon Prime (Luna)", shortLabel = "Prime"),
    UBISOFT("Ubisoft"),
    ITCH("itch.io", small = true, signupUrl = "https://itch.io/register"),
    INDIEGALA("IndieGala", small = true, signupUrl = "https://www.indiegala.com/login"),
    /** Offre d'une boutique non reconnue (souvent DRM-Free : page de l'éditeur, Stove…). */
    OTHER("Autres boutiques", small = true, shortLabel = "Divers"),
    ;

    /** Suivie tant que l'utilisateur n'a rien choisi : toutes, sauf les petites boutiques. */
    val followedByDefault: Boolean get() = !small

    companion object {
        /** Boutique enregistrée sous ce [label], ou null si inconnue. */
        fun fromLabel(label: String): Store? = entries.firstOrNull { it.label == label }
    }
}

/**
 * Type de contenu d'une offre (V6), filtré dans Réglages › Types de contenus.
 * Le nom de la constante est enregistré en base (colonne `kind`) et dans les réglages : ne pas renommer (« ANDROID »,
 * retiré en V7 avec Google Play, est ignoré dans les réglages et supprimé de la base).
 */
enum class Kind(val enabledByDefault: Boolean) {
    /** Jeux PC : tout ce que l'appli suivait avant V6. */
    GAME(true),
    /** DLC et objets de jeux (souvent des bonus de jeux free-to-play). */
    DLC(false),
}
