package fr.freedrop.app.data.source

/*
 * GamerPower (et parfois IsThereAnyDeal) garde des offres itch.io terminées, ou se trompe : constaté le 2026-12-04,
 * « Lonely in the Winter » et « Ba Bị » annoncés offerts mais à 3 $ et 5 $ sur itch.io. La page du jeu fait foi.
 */

/** Promotion à 100 % (« On Sale! 100% Off »). */
private val ITCH_FULL_DISCOUNT = Regex("""class="sale_rate"[^>]*>\s*100%""")
/** Prix libre à partir de 0 (« Name your own price »), contrairement à « $5.00 USD or more ». */
private val ITCH_NAME_YOUR_PRICE = Regex("""Name your own price""", RegexOption.IGNORE_CASE)
/** Prix affiché dans le bloc d'achat. */
private val ITCH_PRICE = Regex("""itemprop="price"""")

/**
 * D'après la page itch.io d'un jeu : true s'il est vraiment gratuit (promotion à 100 % ou prix libre), false s'il a un
 * prix, null si la page ne permet pas de le dire (page inattendue : l'offre est gardée).
 */
internal fun itchPageIsFree(html: String): Boolean? = when {
    ITCH_FULL_DISCOUNT.containsMatchIn(html) || ITCH_NAME_YOUR_PRICE.containsMatchIn(html) -> true
    ITCH_PRICE.containsMatchIn(html) -> false
    else -> null
}
