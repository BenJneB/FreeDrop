package fr.freedrop.app.work

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import fr.freedrop.app.appContainer
import fr.freedrop.app.data.db.CheckOrigin
import fr.freedrop.app.widget.GamesWidget
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/**
 * Vérification en arrière-plan, toutes les 3, 6 ou 12 h (réglage) quand le réseau est là, suivie de la recherche
 * d'une nouvelle version de l'appli (une fois par jour).
 */
class CheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = applicationContext.appContainer
        // Bibliothèque Steam (au plus une fois par jour) avant les jeux : les offres déjà possédées ne sont pas
        // notifiées. Son échec ne change rien à la vérification (bibliothèque précédente gardée).
        try {
            container.library.readIfDue()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Lecture de la bibliothèque Steam échouée", e)
        }
        val result = try {
            val refresh = container.checker.check(CheckOrigin.BACKGROUND)
            // Toutes les sources en panne : réessayer plus tôt que la prochaine période (délai croissant de WorkManager).
            if (refresh.allFailed) Result.retry() else Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Vérification en arrière-plan échouée", e)
            Result.retry()
        }
        // Le widget suit déjà la base (GamesWidget.follow), mais Android peut arrêter le processus dès la fin du
        // travail : le mettre à jour ici, avant de rendre la main.
        GamesWidget.refresh(applicationContext)
        // Nouvelle version de l'appli, au plus une fois par jour. Indépendante des jeux : son échec ne change rien
        // au résultat (elle sera retentée au passage suivant).
        try {
            container.updater.checkIfDue(container.notifier::notifyUpdate)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Recherche de mise à jour échouée", e)
        }
        return result
    }

    companion object {
        private const val TAG = "CheckWorker"
        private const val WORK_NAME = "check-games"

        /**
         * Planifie la vérification toutes les [hours] heures. Au démarrage de l'appli ([replace] faux), KEEP garde la
         * planification existante (pas de remise à zéro à chaque ouverture) ; WorkManager la conserve après un
         * redémarrage du téléphone ou une mise à jour de l'appli. Quand la fréquence change ([replace] vrai), UPDATE
         * applique la nouvelle période sans repartir de zéro.
         * Premier passage après une période : l'ouverture de l'appli fait déjà une vérification.
         */
        fun schedule(context: Context, hours: Int, replace: Boolean = false) {
            val request = PeriodicWorkRequestBuilder<CheckWorker>(hours.toLong(), TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay(hours.toLong(), TimeUnit.HOURS)
                .build()
            val policy = if (replace) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, policy, request)
        }
    }
}
