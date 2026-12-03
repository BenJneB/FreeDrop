package fr.freedrop.app.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import fr.freedrop.app.R
import fr.freedrop.app.appContainer
import fr.freedrop.app.data.AppSettings
import fr.freedrop.app.data.UserPrefs
import fr.freedrop.app.work.CheckWorker
import fr.freedrop.app.work.GameChecker
import fr.freedrop.app.work.Notifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Écran Réglages : boutiques suivies, fréquence, rappel, et les boutons « Vérifier maintenant » / notification de test. */
class SettingsViewModel(
    private val app: Application,
    private val settings: AppSettings,
    private val checker: GameChecker,
    private val notifier: Notifier,
) : ViewModel() {

    /** null le temps de lire les réglages. */
    val prefs: StateFlow<UserPrefs?> = settings.prefs.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking.asStateFlow()

    private val messageChannel = Channel<String>(Channel.BUFFERED)
    val messages = messageChannel.receiveAsFlow()

    fun setStoreFollowed(store: String, followed: Boolean) = viewModelScope.launch {
        settings.setStoreFollowed(store, followed)
    }

    fun setRemindersEnabled(enabled: Boolean) = viewModelScope.launch { settings.setRemindersEnabled(enabled) }

    /** Enregistre la fréquence et replanifie tout de suite la vérification en arrière-plan. */
    fun setCheckIntervalHours(hours: Int) = viewModelScope.launch {
        settings.setCheckIntervalHours(hours)
        CheckWorker.schedule(app, hours, replace = true)
    }

    fun checkNow() {
        if (_checking.value) return
        viewModelScope.launch {
            _checking.value = true
            try {
                val errors = checker.check()
                messageChannel.send(
                    if (errors.isEmpty()) app.getString(R.string.check_done)
                    else app.getString(
                        R.string.check_partial,
                        errors.entries.joinToString(" ; ") { (source, message) -> "${source.label} : $message" },
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Échec de la vérification", e)
                messageChannel.send(app.getString(R.string.check_failed))
            } finally {
                _checking.value = false
            }
        }
    }

    /** Permission de notifier tout juste accordée : notifie les jeux en cours qui ne l'ont pas encore été. */
    fun onNotificationsAllowed() = viewModelScope.launch {
        try {
            checker.notifyPending()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Échec des notifications en attente", e)
        }
    }

    fun onPermissionAsked() = viewModelScope.launch { settings.setNotificationPermissionAsked() }

    /** Envoie la notification de test ; faux si les notifications sont bloquées. */
    fun sendTestNotification(): Boolean = notifier.notifyTest()

    companion object {
        private const val TAG = "SettingsViewModel"

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY]!!
                val container = app.appContainer
                SettingsViewModel(app, container.settings, container.checker, container.notifier)
            }
        }
    }
}
