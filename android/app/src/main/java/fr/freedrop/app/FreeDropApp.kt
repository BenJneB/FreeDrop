package fr.freedrop.app

import android.app.Application
import android.content.Context
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import fr.freedrop.app.data.GameRepository
import fr.freedrop.app.data.db.AppDatabase
import fr.freedrop.app.data.source.GameSources
import fr.freedrop.app.data.source.OkHttpGet
import fr.freedrop.app.data.source.newHttpClient

/** Application : porte le petit conteneur de dépendances, créé une seule fois par processus. */
class FreeDropApp : Application(), SingletonImageLoader.Factory {
    val container by lazy { AppContainer(this) }

    /** Coil télécharge les images avec le même client HTTP que les sources. */
    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { container.httpClient })) }
        .build()
}

/** Conteneur manuel (pas de Hilt) : les objets partagés de l'appli. */
class AppContainer(context: Context) {
    private val database = AppDatabase.create(context)
    /** Construit au premier téléchargement (hors du thread principal), pas au démarrage. */
    val httpClient by lazy { newHttpClient() }
    val repository = GameRepository(database.gameDao(), GameSources(OkHttpGet { httpClient }))
}

val Context.appContainer: AppContainer
    get() = (applicationContext as FreeDropApp).container
