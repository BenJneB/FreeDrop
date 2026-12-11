package fr.freedrop.app.work

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import fr.freedrop.app.appContainer
import kotlinx.coroutines.CancellationException
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/**
 * Heures calmes (W3), en heures locales : de [start] (compris) à [end] (exclu), éventuellement à cheval sur minuit
 * (22 h → 8 h). Une plage vide (début = fin) ne se crée pas : voir `UserPrefs.quiet`.
 */
data class QuietHours(val start: Int, val end: Int) {
    init {
        require(start in 0..23 && end in 0..23 && start != end) { "Plage invalide : $start h → $end h" }
    }

    fun contains(time: ZonedDateTime): Boolean {
        val hour = time.hour
        return if (start < end) hour in start until end else hour >= start || hour < end
    }

    /** Prochaine fin de plage strictement après [now] (celle de la plage en cours si [now] y est). */
    fun nextEnd(now: ZonedDateTime): ZonedDateTime = nextAt(end, now)

    /** Prochain début de plage strictement après [now]. */
    fun nextStart(now: ZonedDateTime): ZonedDateTime = nextAt(start, now)
}

/** Prochaine occurrence de [hour] h 00 strictement après [now] (aujourd'hui ou demain). */
fun nextAt(hour: Int, now: ZonedDateTime): ZonedDateTime {
    val today = now.truncatedTo(ChronoUnit.HOURS).withHour(hour)
    return if (today.isAfter(now)) today else today.plusDays(1)
}

/**
 * Heure du prochain résumé quotidien : [hour] h, repoussé à la fin des heures calmes si elle tombe dedans.
 */
fun nextDigest(hour: Int, quiet: QuietHours?, now: ZonedDateTime): ZonedDateTime {
    val at = nextAt(hour, now)
    return if (quiet != null && quiet.contains(at)) quiet.nextEnd(at) else at
}

/** Marge avant les heures calmes : les rappels des jeux qui se terminent pendant la plage partent à ce moment. */
val BEFORE_QUIET_MARGIN: Duration = Duration.ofMinutes(30)

/** Prochain passage « juste avant les heures calmes » : [BEFORE_QUIET_MARGIN] avant le prochain début de plage. */
fun beforeQuiet(quiet: QuietHours, now: ZonedDateTime): ZonedDateTime =
    quiet.nextStart(now.plus(BEFORE_QUIET_MARGIN)).minus(BEFORE_QUIET_MARGIN)

/** Passages de notification programmés à heure fixe (en plus des vérifications périodiques). */
enum class NotifyRun {
    /** Fin des heures calmes : annonce des jeux retenus pendant la plage, rappels dus. */
    QUIET_END,

    /** Juste avant les heures calmes : rappels des jeux qui se terminent pendant la plage. */
    BEFORE_QUIET,

    /** Résumé quotidien des nouveaux jeux. */
    DIGEST,
}

/** Programme un passage de notification ; remplaçable dans les tests. */
interface NotifyScheduler {
    /** Programme [run] à [at] (remplace un passage déjà programmé du même type). */
    fun schedule(run: NotifyRun, at: Instant)

    fun cancel(run: NotifyRun)

    /** Ne programme rien (tests qui n'en ont pas besoin). */
    object None : NotifyScheduler {
        override fun schedule(run: NotifyRun, at: Instant) = Unit
        override fun cancel(run: NotifyRun) = Unit
    }
}

/** Passages programmés avec WorkManager (sans contrainte de réseau : il ne s'agit que d'afficher). */
class WorkManagerScheduler(private val context: Context, private val clock: () -> Instant = Instant::now) : NotifyScheduler {

    override fun schedule(run: NotifyRun, at: Instant) {
        val request = OneTimeWorkRequestBuilder<NotifyWorker>()
            .setInitialDelay(Duration.between(clock(), at).coerceAtLeast(Duration.ZERO))
            .setInputData(workDataOf(NotifyWorker.KEY_RUN to run.name))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(workName(run), ExistingWorkPolicy.REPLACE, request)
    }

    override fun cancel(run: NotifyRun) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(run))
    }

    private fun workName(run: NotifyRun) = "notify-${run.name}"
}

/** Exécute un passage programmé ([NotifyRun]), puis programme le suivant. */
class NotifyWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val run = inputData.getString(KEY_RUN)?.let { name -> NotifyRun.entries.find { it.name == name } }
            ?: return Result.failure()
        return try {
            applicationContext.appContainer.checker.runScheduled(run)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Passage de notification $run échoué", e)
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "NotifyWorker"
        const val KEY_RUN = "run"
    }
}
