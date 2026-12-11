package fr.freedrop.app

import android.app.Application
import android.content.Context
import android.util.Log
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import fr.freedrop.app.data.AppSettings
import fr.freedrop.app.data.GameRepository
import fr.freedrop.app.data.Secrets
import fr.freedrop.app.data.backup.Backup
import fr.freedrop.app.data.db.AppDatabase
import fr.freedrop.app.data.library.SteamLibrary
import fr.freedrop.app.data.source.GameSources
import fr.freedrop.app.data.source.OkHttpGet
import fr.freedrop.app.data.source.SteamRatings
import fr.freedrop.app.data.source.newHttpClient
import fr.freedrop.app.data.secretsDataStore
import fr.freedrop.app.data.settingsDataStore
import fr.freedrop.app.update.ApkInstaller
import fr.freedrop.app.update.UpdateChecker
import fr.freedrop.app.widget.GamesWidget
import fr.freedrop.app.work.CheckWorker
import fr.freedrop.app.work.GameChecker
import fr.freedrop.app.work.Notifier
import fr.freedrop.app.work.WorkManagerScheduler
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectIndexed
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Application : porte le petit conteneur de dépendances, créé une seule fois par processus. */
class FreeDropApp : Application(), SingletonImageLoader.Factory {
    val container by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        container.notifier.createChannels()
        container.appScope.launch { container.secrets.moveItadKeyFrom(container.settings) }
        followSchedules(container)
        GamesWidget.follow(this, container.appScope, container.repository.visibleGames)
    }

    /**
     * Planifications qui dépendent des réglages, tenues à jour ici plutôt que par chaque écran qui les change
     * (Réglages, import) :
     * - vérification en arrière-plan : planifiée au démarrage en gardant celle qui existe (KEEP : son heure ne
     *   recule pas à chaque lancement), puis remplacée à chaque changement de fréquence ;
     * - passages de notification (heures calmes, résumé) : reprogrammés à chaque changement ; au démarrage, les
     *   passages déjà programmés restent valables.
     */
    private fun followSchedules(container: AppContainer) {
        val prefs = container.settings.prefs
        container.appScope.launch {
            prefs.map { it.checkIntervalHours }.distinctUntilChanged().collectIndexed { index, hours ->
                CheckWorker.schedule(this@FreeDropApp, hours, replace = index > 0)
            }
        }
        container.appScope.launch {
            prefs.map { Triple(it.quiet, it.digestEnabled, it.digestHour) }.distinctUntilChanged().drop(1)
                .collect { container.checker.reschedule() }
        }
    }

    /** Coil télécharge les images avec le même client HTTP que les sources. */
    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { container.httpClient })) }
        .build()
}

/** Conteneur manuel (pas de Hilt) : les objets partagés de l'appli. */
class AppContainer(context: Context) {
    /**
     * Tâches de l'appli qui ne dépendent d'aucun écran (planification, action « Déjà récupéré »…). Une tâche qui
     * échoue est seulement journalisée : sans ce gestionnaire, son exception tuerait l'appli.
     */
    val appScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, e -> Log.w("FreeDropApp", "Tâche de fond échouée", e) },
    )
    private val database = AppDatabase.create(context)
    /** Construit au premier téléchargement (hors du thread principal), pas au démarrage. */
    val httpClient by lazy { newHttpClient() }
    val settings = AppSettings(context.settingsDataStore)
    /** Clés saisies par l'utilisateur (Steam, IsThereAnyDeal), hors sauvegarde et export. */
    val secrets = Secrets(context.secretsDataStore)
    /**
     * Clé IsThereAnyDeal : celle saisie dans les Réglages (ou encore à l'ancienne place, le temps que le démarrage la
     * déplace), sinon celle du build local ; null = source désactivée.
     */
    suspend fun itadKey(): String? = secrets.itadKey.first() ?: settings.legacyItadKey()
        ?: BuildConfig.ITAD_API_KEY.takeIf(String::isNotBlank)
    val repository = GameRepository(
        database.gameDao(), GameSources(OkHttpGet { httpClient }, ::itadKey), database.checkLogDao(), settings.prefs,
        database.libraryDao(),
        ratings = SteamRatings(OkHttpGet { httpClient }),
    )
    /** Bibliothèque Steam (W1) ; la clé est rangée à part, dans [Secrets]. */
    val library = SteamLibrary(
        OkHttpGet { httpClient }, database.libraryDao(), repository, settings, secrets,
        buildKey = BuildConfig.STEAM_API_KEY,
    )
    val notifier = Notifier(context)
    val checker = GameChecker(repository, notifier, settings, scheduler = WorkManagerScheduler(context))
    val updater = UpdateChecker(
        store = context.settingsDataStore,
        get = OkHttpGet { httpClient },
        repository = BuildConfig.GITHUB_REPOSITORY,
        currentVersionCode = BuildConfig.VERSION_CODE,
        enabled = BuildConfig.UPDATES_ENABLED,
    )
    val installer = ApkInstaller(context) { httpClient }
    val backup = Backup(repository, settings)

    /**
     * « Déjà récupéré » hors de l'appli (action d'une notification, jeu touché dans le widget) : retire la notification
     * et marque le jeu, puis [onDone]. Un échec est journalisé par [appScope].
     */
    fun claimInBackground(gameId: String, onDone: () -> Unit = {}) = markInBackground(gameId, onDone) {
        repository.setClaimed(gameId, true)
    }

    /** Action « Ignorer » d'une notification (W4) : comme « Ignorer » à l'accueil (rétablissable dans l'historique). */
    fun dismissInBackground(gameId: String, onDone: () -> Unit = {}) = markInBackground(gameId, onDone) {
        repository.setDismissed(gameId, true)
    }

    private fun markInBackground(gameId: String, onDone: () -> Unit, mark: suspend () -> Unit) {
        notifier.cancel(gameId)
        appScope.launch(Dispatchers.IO) {
            try {
                mark()
            } finally {
                onDone()
            }
        }
    }
}

val Context.appContainer: AppContainer
    get() = (applicationContext as FreeDropApp).container
