package fr.freedrop.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import fr.freedrop.app.BuildConfig
import fr.freedrop.app.R
import fr.freedrop.app.data.CHECK_INTERVALS
import fr.freedrop.app.data.UserPrefs
import fr.freedrop.app.data.source.Store
import fr.freedrop.app.update.AvailableUpdate
import fr.freedrop.app.work.Notifier
import kotlinx.coroutines.launch

/**
 * Réglages : bandeau de mise à jour, boutiques suivies, fréquence des vérifications, rappel avant la fin, outils et
 * fiabilité, version de l'appli.
 */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenReliability: () -> Unit,
    viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.Factory),
) {
    val prefs by viewModel.prefs.collectAsStateWithLifecycle()
    val checking by viewModel.checking.collectAsStateWithLifecycle()
    val update by viewModel.update.collectAsStateWithLifecycle()
    val updateBusy by viewModel.updateBusy.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(viewModel) { viewModel.messages.collect { snackbar.showSnackbar(it) } }

    Scaffold(
        topBar = { BackTopBar(stringResource(R.string.settings_title), onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val current = prefs ?: return@Scaffold
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            update?.let { UpdateBanner(it, updateBusy, onInstall = viewModel::install) }
            SettingsSection(stringResource(R.string.settings_stores)) { Stores(current, viewModel::setStoreFollowed) }
            SettingsSection(stringResource(R.string.settings_frequency)) {
                Frequency(current.checkIntervalHours, viewModel::setCheckIntervalHours)
            }
            SettingsSection(stringResource(R.string.settings_reminder)) {
                LabeledRow(
                    text = stringResource(R.string.settings_reminder_text),
                    modifier = Modifier.toggleable(
                        value = current.remindersEnabled,
                        role = Role.Switch,
                        onValueChange = viewModel::setRemindersEnabled,
                    ),
                ) { Switch(checked = current.remindersEnabled, onCheckedChange = null) }
            }
            SettingsSection(stringResource(R.string.settings_tools)) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(onClick = viewModel::checkNow, enabled = !checking) {
                        if (checking) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(stringResource(R.string.check_running), modifier = Modifier.padding(start = 8.dp))
                        } else {
                            Text(stringResource(R.string.check_now))
                        }
                    }
                    TestNotificationButton(viewModel, snackbar)
                    OutlinedButton(onClick = onOpenReliability) { Text(stringResource(R.string.reliability_title)) }
                }
            }
            SettingsSection(stringResource(R.string.settings_app)) {
                AppVersion(viewModel.updatesEnabled, updateBusy, onCheck = viewModel::checkForUpdate)
            }
        }
    }
}

@Composable
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Column {
        SectionTitle(title, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        content()
    }
}

/** Ligne entière cliquable : texte à gauche, contrôle (case, bouton radio, interrupteur) à droite. */
@Composable
private fun LabeledRow(text: String, modifier: Modifier, control: @Composable () -> Unit) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        control()
    }
}

@Composable
private fun Stores(prefs: UserPrefs, onChange: (Store, Boolean) -> Unit) {
    for (store in Store.entries) {
        val followed = prefs.follows(store)
        LabeledRow(
            text = store.label,
            modifier = Modifier.toggleable(value = followed, role = Role.Checkbox, onValueChange = { onChange(store, it) }),
        ) { Checkbox(checked = followed, onCheckedChange = null) }
    }
    HelpText(stringResource(R.string.settings_stores_help), modifier = Modifier.padding(horizontal = 16.dp))
}

@Composable
private fun Frequency(selected: Int, onSelect: (Int) -> Unit) {
    for (hours in CHECK_INTERVALS) {
        LabeledRow(
            text = stringResource(R.string.settings_frequency_hours, hours),
            modifier = Modifier.selectable(selected = hours == selected, role = Role.RadioButton, onClick = { onSelect(hours) }),
        ) { RadioButton(selected = hours == selected, onClick = null) }
    }
    HelpText(stringResource(R.string.settings_frequency_help), modifier = Modifier.padding(horizontal = 16.dp))
}

/** Bandeau en haut des Réglages quand une version plus récente est publiée. */
@Composable
private fun UpdateBanner(update: AvailableUpdate, busy: UpdateBusy?, onInstall: (AvailableUpdate) -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.update_available, update.versionName),
                style = MaterialTheme.typography.titleMedium,
            )
            if (update.incompatible) {
                Text(stringResource(R.string.update_incompatible), style = MaterialTheme.typography.bodyMedium)
            } else {
                Text(stringResource(R.string.update_install_help), style = MaterialTheme.typography.bodyMedium)
                Button(onClick = { onInstall(update) }, enabled = busy == null) {
                    if (busy == UpdateBusy.DOWNLOADING) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.update_downloading), modifier = Modifier.padding(start = 8.dp))
                    } else {
                        Text(stringResource(R.string.update_install))
                    }
                }
            }
        }
    }
}

/** Version installée et recherche manuelle d'une mise à jour (absente de l'APK de développement). */
@Composable
private fun AppVersion(updatesEnabled: Boolean, busy: UpdateBusy?, onCheck: () -> Unit) {
    Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.settings_version, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodyLarge)
        if (!updatesEnabled) {
            HelpText(stringResource(R.string.update_disabled_dev))
            return@Column
        }
        OutlinedButton(onClick = onCheck, enabled = busy == null) {
            if (busy == UpdateBusy.CHECKING) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.update_checking), modifier = Modifier.padding(start = 8.dp))
            } else {
                Text(stringResource(R.string.update_check))
            }
        }
        HelpText(stringResource(R.string.update_help))
    }
}

/** Envoie la notification de test, en demandant d'abord la permission (Android 13+) si elle manque. */
@Composable
private fun TestNotificationButton(viewModel: SettingsViewModel, snackbar: SnackbarHostState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val blockedText = stringResource(R.string.notifications_blocked)
    val showBlocked = { scope.launch { snackbar.showSnackbar(blockedText) } }
    val request = rememberNotificationPermissionRequest { granted ->
        if (granted) viewModel.sendTestNotification() else showBlocked()
    }
    OutlinedButton(onClick = {
        when {
            !Notifier.needsPermission(context) -> if (!viewModel.sendTestNotification()) showBlocked()
            request.canAsk -> request.launch()
            else -> showBlocked()
        }
    }) { Text(stringResource(R.string.menu_test_notification)) }
}
