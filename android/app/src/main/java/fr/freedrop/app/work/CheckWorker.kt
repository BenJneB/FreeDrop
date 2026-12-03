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
import fr.freedrop.app.data.source.Source
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/** Vérification en arrière-plan, toutes les [PERIOD_HOURS] heures quand le réseau est là. */
class CheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = try {
        val errors = applicationContext.appContainer.checker.check(background = true)
        // Toutes les sources en panne : réessayer plus tôt que la prochaine période (délai croissant de WorkManager).
        if (errors.size == Source.entries.size) Result.retry() else Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Vérification en arrière-plan échouée", e)
        Result.retry()
    }

    companion object {
        private const val TAG = "CheckWorker"
        private const val WORK_NAME = "check-games"
        private const val PERIOD_HOURS = 6L

        /**
         * Planifie la vérification périodique. KEEP : une planification existante est gardée (pas de remise à zéro
         * à chaque ouverture). WorkManager la conserve après un redémarrage du téléphone ou une mise à jour de l'appli.
         * Premier passage après une période : l'ouverture de l'appli fait déjà une vérification.
         */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<CheckWorker>(PERIOD_HOURS, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay(PERIOD_HOURS, TimeUnit.HOURS)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
