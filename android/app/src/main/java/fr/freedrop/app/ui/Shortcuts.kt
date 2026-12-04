package fr.freedrop.app.ui

import androidx.annotation.StringRes
import fr.freedrop.app.R

/** Page des jeux offerts aux abonnés Prime (aucune source ne la donne sans compte). */
const val PRIME_GAMING_URL = "https://gaming.amazon.com/home"

/**
 * Raccourci en bas de l'accueil vers la page des jeux gratuits d'une boutique **que l'appli ne surveille pas** :
 * une boutique couverte par une source (Epic, Steam, GOG…) n'en a pas, l'accueil montre déjà ses offres.
 */
class StoreShortcut(@StringRes val label: Int, val url: String)

/** Prime Gaming d'abord (demandé dans le plan), puis les boutiques sans source. */
val STORE_SHORTCUTS = listOf(
    StoreShortcut(R.string.shortcut_prime_gaming, PRIME_GAMING_URL),
    StoreShortcut(R.string.shortcut_humble, "https://www.humblebundle.com/store/search?sort=discount&price=free"),
)
