package fr.freedrop.app.ui

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.annotation.StringRes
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
import fr.freedrop.app.data.Secrets
import fr.freedrop.app.data.SourceStatus
import fr.freedrop.app.data.backup.Backup
import fr.freedrop.app.data.backup.ImportResult
import fr.freedrop.app.data.UserPrefs
import fr.freedrop.app.data.db.CheckOrigin
import fr.freedrop.app.data.library.LibraryError
import fr.freedrop.app.data.library.LibraryStatus
import fr.freedrop.app.data.library.SteamLibrary
import fr.freedrop.app.data.source.Kind
import fr.freedrop.app.data.source.Source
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.LocalDate

/** Ce que fait la mise à jour intégrée en ce moment (bouton désactivé, indicateur de progression). */
enum class UpdateBusy { CHECKING, DOWNLOADING }

/**
 * Écran Réglages : boutiques suivies, types de contenus, sources (et clé IsThereAnyDeal), fréquence, rappels, mise à
 * jour de l'appli, et les boutons « Vérifier maintenant » / notification de test.
 */
class SettingsViewModel(
    private val app: Application,
    private val settings: AppSettings,
    private val checker: GameChecker,
    private val notifier: Notifier,
    private val updater: UpdateChecker,
    private val installer: ApkInstaller,
    private val library: SteamLibrary,
    private val secrets: Secrets,
    private val backup: Backup,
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

    fun setKindEnabled(kind: Kind, enabled: Boolean) = viewModelScope.launch { settings.setKindEnabled(kind, enabled) }

    fun setPrimeReminder(enabled: Boolean) = viewModelScope.launch { settings.setPrimeReminder(enabled) }

    fun setMinRating(percent: Int?) = viewModelScope.launch { settings.setMinRating(percent) }

    fun setReminderHours(hours: Int) = viewModelScope.launch { settings.setReminderHours(hours) }

    /** Heures calmes et résumé : enregistrés, puis passages de notification reprogrammés (W3). */
    fun setQuietHours(enabled: Boolean, start: Int, end: Int) = viewModelScope.launch {
        settings.setQuietHours(enabled, start, end)
        checker.reschedule()
    }

    fun setDigest(enabled: Boolean, hour: Int) = viewModelScope.launch {
        settings.setDigest(enabled, hour)
        checker.reschedule()
    }

    fun addKeyword(word: String) = viewModelScope.launch { settings.addKeyword(word) }

    fun removeKeyword(word: String) = viewModelScope.launch { settings.removeKeyword(word) }

    /** État de chaque source d'après les vérifications passées. */
    val sourceStatus: StateFlow<Map<Source, SourceStatus>> =
        settings.sourceStatus.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** Clé IsThereAnyDeal saisie dans les Réglages (null : aucune, celle du build sert s'il y en a une). */
    val itadKey: StateFlow<String?> = secrets.itadKey.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Le build local contient une clé IsThereAnyDeal (jamais les APK de la CI). */
    val buildHasItadKey: Boolean = BuildConfig.ITAD_API_KEY.isNotBlank()

    /** Enregistre la clé saisie ; vide = effacée (retour à celle du build). */
    fun saveItadKey(key: String) = viewModelScope.launch {
        secrets.setItadKey(key)
        messageChannel.send(app.getString(if (key.isBlank()) R.string.itad_key_cleared else R.string.itad_key_saved))
    }

    /** Bibliothèque Steam (W1) : identifiant, origine de la clé, dernière lecture. null le temps de la lire. */
    val libraryStatus: StateFlow<LibraryStatus?> =
        library.status.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _libraryBusy = MutableStateFlow(false)
    val libraryBusy: StateFlow<Boolean> = _libraryBusy.asStateFlow()

    /** « Vérifier » : enregistre l'identifiant (et la clé saisie), puis lit la bibliothèque. */
    fun readLibrary(profile: String, key: String) = runLibraryTask {
        library.setCredentials(profile, key)
        val error = library.read()
        val count = library.status.first().count ?: 0
        messageChannel.send(
            if (error == null) app.resources.getQuantityString(R.plurals.library_done, count, count)
            else app.getString(libraryErrorText(error)),
        )
    }

    fun forgetLibrary() = runLibraryTask {
        library.forget()
        messageChannel.send(app.getString(R.string.library_forgotten))
    }

    /** Une seule lecture à la fois ; une erreur inattendue (base) est journalisée sans planter. */
    private fun runLibraryTask(block: suspend () -> Unit) {
        if (_libraryBusy.value) return
        _libraryBusy.value = true
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Bibliothèque Steam : échec", e)
                messageChannel.send(app.getString(R.string.library_error_unreadable))
            } finally {
                _libraryBusy.value = false
            }
        }
    }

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

    /** Demandes d'ouvrir l'écran « Installer des applis inconnues » : l'écran le lance avec son contexte d'activité. */
    private val installPermissionChannel = Channel<Unit>(Channel.CONFLATED)
    val installPermissionRequests = installPermissionChannel.receiveAsFlow()

    /** Bouton « Rechercher une mise à jour » : le bandeau apparaît si une version plus récente existe. */
    fun checkForUpdate() = runUpdateTask(UpdateBusy.CHECKING, R.string.update_check_failed) {
        if (updater.check() == null) messageChannel.send(app.getString(R.string.update_up_to_date, BuildConfig.VERSION_NAME))
    }

    /**
     * Bouton « Installer » : télécharge l'APK puis ouvre l'installeur d'Android. Sans le droit d'installer des
     * applis, fait ouvrir l'écran pour l'accorder ; l'utilisateur touche à nouveau « Installer » au retour.
     */
    fun install(update: AvailableUpdate) = runUpdateTask(UpdateBusy.DOWNLOADING, R.string.update_download_failed) {
        when (installer.install(update)) {
            InstallResult.STARTED -> Unit
            InstallResult.NEEDS_PERMISSION -> {
                messageChannel.send(app.getString(R.string.update_allow_install))
                installPermissionChannel.send(Unit)
            }
            // Plus de bouton « Installer » ni de notification pour cette version : pas de boucle d'échecs.
            InstallResult.INCOMPATIBLE -> updater.markIncompatible(update.versionCode)
            InstallResult.INVALID -> messageChannel.send(app.getString(R.string.update_invalid))
        }
    }

    /**
     * Une seule recherche ou un seul téléchargement à la fois ; l'écran affiche [UpdateBusy] pendant ce temps.
     * Un échec (réseau, GitHub) devient le message [failed].
     */
    private fun runUpdateTask(kind: UpdateBusy, @StringRes failed: Int, block: suspend () -> Unit) {
        if (_updateBusy.value != null) return
        _updateBusy.value = kind
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Mise à jour : échec de $kind", e)
                messageChannel.send(app.getString(failed))
            } finally {
                _updateBusy.value = null
            }
        }
    }

    private val _backupBusy = MutableStateFlow(false)
    val backupBusy: StateFlow<Boolean> = _backupBusy.asStateFlow()

    /** Nom proposé au sélecteur de fichiers : « freedrop-2026-12-11.json ». */
    fun exportFileName(): String = "freedrop-${LocalDate.now()}.json"

    /** Écrit l'export dans le fichier choisi (W6). */
    fun export(uri: Uri) = runBackupTask(R.string.backup_export_failed) {
        val out = app.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Fichier introuvable : $uri")
        out.use { backup.export(it) }
        messageChannel.send(app.getString(R.string.backup_exported))
    }

    /** Importe le fichier choisi, puis replanifie la vérification et les passages de notification (réglages changés). */
    fun import(uri: Uri) = runBackupTask(R.string.backup_import_failed) {
        val input = app.contentResolver.openInputStream(uri) ?: throw IOException("Fichier introuvable : $uri")
        val result = input.use { backup.import(it) }
        if (result is ImportResult.Done) {
            CheckWorker.schedule(app, settings.prefs.first().checkIntervalHours, replace = true)
            checker.reschedule()
        }
        messageChannel.send(importText(result))
    }

    private fun importText(result: ImportResult): String = when (result) {
        is ImportResult.Done -> {
            val res = app.resources
            buildString {
                append(res.getQuantityString(R.plurals.backup_imported_added, result.added, result.added))
                append(res.getQuantityString(R.plurals.backup_imported_updated, result.updated, result.updated))
                if (result.skipped > 0) {
                    append(res.getQuantityString(R.plurals.backup_imported_skipped, result.skipped, result.skipped))
                }
            }
        }
        is ImportResult.TooNew -> app.getString(R.string.backup_too_new)
        ImportResult.Unreadable -> app.getString(R.string.backup_unreadable)
    }

    /** Un export ou un import à la fois ; une erreur d'écriture ou de lecture devient le message [failed]. */
    private fun runBackupTask(@StringRes failed: Int, block: suspend () -> Unit) {
        if (_backupBusy.value) return
        _backupBusy.value = true
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Export ou import : échec", e)
                messageChannel.send(app.getString(failed))
            } finally {
                _backupBusy.value = false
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
                    container.library, container.secrets, container.backup,
                )
            }
        }
    }
}

/** Texte d'une erreur de lecture de la bibliothèque Steam. */
@StringRes
fun libraryErrorText(error: LibraryError): Int = when (error) {
    LibraryError.NOT_SET -> R.string.library_error_not_set
    LibraryError.PROFILE_NOT_FOUND -> R.string.library_error_profile
    LibraryError.PRIVATE -> R.string.library_error_private
    LibraryError.KEY_REJECTED -> R.string.library_error_key
    LibraryError.NETWORK -> R.string.library_error_network
    LibraryError.UNREADABLE -> R.string.library_error_unreadable
}
