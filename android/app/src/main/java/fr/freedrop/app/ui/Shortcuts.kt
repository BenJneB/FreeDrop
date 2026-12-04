package fr.freedrop.app.ui

import fr.freedrop.app.data.source.Store

/** Page des jeux offerts aux abonnés Prime (ouverte par le rappel mensuel). */
const val PRIME_GAMING_URL = "https://gaming.amazon.com/home"

/** Jeux de [store] seulement ; tous si null. */
internal fun HomeState.filteredBy(store: Store?): HomeState =
    if (store == null) this else copy(current = current.filter { it.store == store }, upcoming = upcoming.filter { it.store == store })
