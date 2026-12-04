package fr.freedrop.app.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import fr.freedrop.app.BuildConfig
import fr.freedrop.app.R
import fr.freedrop.app.appContainer
import fr.freedrop.app.data.AppSettings
import fr.freedrop.app.data.UserPrefs
import fr.freedrop.app.data.db.CheckOrigin
import fr.freedrop.app.data.source.Store
import fr.freedrop.app.update.ApkInstaller
import fr.freedrop.app.update.AvailableUpdate
import fr.freedrop.app.update.InstallResult
import fr.freedrop.app.update.UpdateChecker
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

/** Ce que fait la mise à jour intégrée en ce moment (bouton désactivé, indicateur de progression). */
enum class UpdateBusy { CHECKING, DOWNLOADING }

/**
 * Écran Réglages : boutiques suivies, fréquence, rappel, mise à jour de l'appli, et les boutons
 * « Vérifier maintenant » / notification de test.
 */
class SettingsViewModel(
    private val app: Application,
    private val settings: AppSettings,
    private val checker: GameChecker,
    private val notifier: Notifier,
    private val updater: UpdateChecker,
    private val installer: ApkInstaller,
) : ViewModel() {

    /** null le temps de lire les réglages. */
    val prefs: StateFlow<UserPrefs?> = settings.prefs.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking.asStateFlow()

    private val messageChannel = Channel<String>(Channel.BUFFERED)
    val messages = messageChannel.receiveAsFlow()

    fun setStoreFollowed(store: Store, followed: Boolean) = viewModelScope.launch {
        settings.setStoreFollowed(store, followed)
    }

    fun setRemindersEnabled(enabled: Boolean) = viewModelScope.launch { settings.setRemindersEnabled(enabled) }

    /** Enregistre la fréquence et replanifie tout de suite la vérification en arrière-plan. */
    fun setCheckIntervalHours(hours: Int) = viewModelScope.launch {
        settings.setCheckIntervalHours(hours)
        CheckWorker.schedule(app, hours, replace = true)
    }

    fun checkNow() = launchCheck(
        app, checker, CheckOrigin.BUTTON, _checking,
        done = R.string.check_done, partial = R.string.check_partial, failed = R.string.check_failed,
    ) { messageChannel.send(it) }

    /** Mise à jour intégrée proposée par ce paquet (faux dans « FreeDrop dev »). */
    val updatesEnabled: Boolean get() = updater.enabled

    /** Nouvelle version trouvée par la dernière recherche (bandeau « Installer »), null sinon. */
    val update: StateFlow<AvailableUpdate?> =
        updater.available.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _updateBusy = MutableStateFlow<UpdateBusy?>(null)
    val updateBusy: StateFlow<UpdateBusy?> = _updateBusy.asStateFlow()

    /** Bouton « Rechercher une mise à jour » : le bandeau apparaît si une version plus récente existe. */
    fun checkForUpdate() = runUpdateTask(UpdateBusy.CHECKING) {
        val found = try {
            updater.check()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Recherche de mise à jour impossible", e)
            messageChannel.send(app.getString(R.string.update_check_failed))
            return@runUpdateTask
        }
        if (found == null) messageChannel.send(app.getString(R.string.update_up_to_date, BuildConfig.VERSION_NAME))
    }

    /**
     * Bouton « Installer » : télécharge l'APK puis ouvre l'installeur d'Android. Sans le droit d'installer des
     * applis, ouvre l'écran pour l'accorder ; l'utilisateur touche à nouveau « Installer » au retour.
     */
    fun install(update: AvailableUpdate) = runUpdateTask(UpdateBusy.DOWNLOADING) {
        val result = try {
            installer.install(update)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Téléchargement de la mise à jour impossible", e)
            messageChannel.send(app.getString(R.string.update_download_failed))
            return@runUpdateTask
        }
        when (result) {
            InstallResult.STARTED -> Unit
            InstallResult.NEEDS_PERMISSION -> {
                messageChannel.send(app.getString(R.string.update_allow_install))
                SystemSettings.openInstallPermission(app)
            }
            // Plus de bouton « Installer » ni de notification pour cette version : pas de boucle d'échecs.
            InstallResult.INCOMPATIBLE -> updater.markIncompatible(update.versionCode)
            InstallResult.INVALID -> messageChannel.send(app.getString(R.string.update_invalid))
        }
    }

    /** Une seule recherche ou un seul téléchargement à la fois ; l'écran affiche [UpdateBusy] pendant ce temps. */
    private fun runUpdateTask(kind: UpdateBusy, block: suspend () -> Unit) {
        if (_updateBusy.value != null) return
        _updateBusy.value = kind
        viewModelScope.launch {
            try {
                block()
            } finally {
                _updateBusy.value = null
            }
        }
    }

    /** Envoie la notification de test ; faux si les notifications sont bloquées. */
    fun sendTestNotification(): Boolean = notifier.notifyTest()

    companion object {
        private const val TAG = "SettingsViewModel"

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY]!!
                val container = app.appContainer
                SettingsViewModel(
                    app, container.settings, container.checker, container.notifier, container.updater, container.installer,
                )
            }
        }
    }
}
