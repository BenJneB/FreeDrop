package fr.freedrop.app.ui

import android.app.Application
import android.util.Log
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.freedrop.app.data.db.CheckOrigin
import fr.freedrop.app.work.GameChecker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Lance une vérification depuis un écran : une seule à la fois ([running] vrai pendant qu'elle tourne), et une
 * erreur (base de données : disque plein, verrou…) devient un message au lieu de tuer l'appli.
 * Message envoyé à [show] : [done] si tout va bien (aucun si null), [partial] avec le détail des sources en panne,
 * ou [failed].
 */
internal fun ViewModel.launchCheck(
    app: Application,
    checker: GameChecker,
    origin: CheckOrigin,
    running: MutableStateFlow<Boolean>,
    @StringRes done: Int?,
    @StringRes partial: Int,
    @StringRes failed: Int,
    show: suspend (String) -> Unit,
) {
    if (running.value) return
    viewModelScope.launch {
        running.value = true
        try {
            val errors = checker.check(origin).errors
            when {
                errors.isNotEmpty() -> show(app.getString(partial, describeErrors(app.resources, errors)))
                done != null -> show(app.getString(done))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("UiCheck", "Échec de la vérification", e)
            show(app.getString(failed))
        } finally {
            running.value = false
        }
    }
}
