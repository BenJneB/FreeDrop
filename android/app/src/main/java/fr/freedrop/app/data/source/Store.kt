package fr.freedrop.app.data.source

/**
 * Boutiques des jeux proposés, dans l'ordre de l'écran Réglages.
 * [label] est affiché, mais sert aussi de valeur enregistrée (colonne `store` de la base, boutiques décochées dans
 * les réglages) : ne jamais le modifier pour une boutique existante.
 */
enum class Store(val label: String) {
    EPIC("Epic Games Store"),
    STEAM("Steam"),
    GOG("GOG"),
    AMAZON("Amazon Prime (Luna)"),
    UBISOFT("Ubisoft"),
    ;

    companion object {
        /** Boutique enregistrée sous ce [label], ou null si inconnue. */
        fun fromLabel(label: String): Store? = entries.firstOrNull { it.label == label }
    }
}
