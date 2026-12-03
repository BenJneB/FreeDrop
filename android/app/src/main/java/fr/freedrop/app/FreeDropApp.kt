package fr.freedrop.app

import android.app.Application
import android.content.Context
import fr.freedrop.app.data.GameRepository
import fr.freedrop.app.data.db.AppDatabase
import fr.freedrop.app.data.source.GameSources

/** Application : porte le petit conteneur de dépendances, créé une seule fois par processus. */
class FreeDropApp : Application() {
    val container by lazy { AppContainer(this) }
}

/** Conteneur manuel (pas de Hilt) : les objets partagés de l'appli. */
class AppContainer(context: Context) {
    private val database = AppDatabase.create(context)
    val repository = GameRepository(database.gameDao(), GameSources())
}

val Context.appContainer: AppContainer
    get() = (applicationContext as FreeDropApp).container
