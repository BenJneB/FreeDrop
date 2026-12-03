package fr.freedrop.app.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import fr.freedrop.app.R
import fr.freedrop.app.data.CHECK_INTERVALS
import fr.freedrop.app.data.STORES
import fr.freedrop.app.data.UserPrefs
import fr.freedrop.app.work.Notifier
import kotlinx.coroutines.launch

/** Réglages : boutiques suivies, fréquence des vérifications, rappel avant la fin, outils et fiabilité. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenReliability: () -> Unit,
    viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.Factory),
) {
    val prefs by viewModel.prefs.collectAsStateWithLifecycle()
    val checking by viewModel.checking.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(viewModel) { viewModel.messages.collect { snackbar.showSnackbar(it) } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val current = prefs ?: return@Scaffold
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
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
                    OutlinedButton(onClick = onOpenReliability) { Text(stringResource(R.string.menu_reliability)) }
                }
            }
        }
    }
}

@Composable
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Column {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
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
private fun Stores(prefs: UserPrefs, onChange: (String, Boolean) -> Unit) {
    for (store in STORES) {
        val followed = prefs.follows(store)
        LabeledRow(
            text = store,
            modifier = Modifier.toggleable(value = followed, role = Role.Checkbox, onValueChange = { onChange(store, it) }),
        ) { Checkbox(checked = followed, onCheckedChange = null) }
    }
    Text(
        stringResource(R.string.settings_stores_help),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
}

@Composable
private fun Frequency(selected: Int, onSelect: (Int) -> Unit) {
    for (hours in CHECK_INTERVALS) {
        LabeledRow(
            text = stringResource(R.string.settings_frequency_hours, hours),
            modifier = Modifier.selectable(selected = hours == selected, role = Role.RadioButton, onClick = { onSelect(hours) }),
        ) { RadioButton(selected = hours == selected, onClick = null) }
    }
    Text(
        stringResource(R.string.settings_frequency_help),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
}

/** Envoie la notification de test, en demandant d'abord la permission (Android 13+) si elle manque. */
@Composable
private fun TestNotificationButton(viewModel: SettingsViewModel, snackbar: SnackbarHostState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val blockedText = stringResource(R.string.notifications_blocked)
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        viewModel.onPermissionAsked()
        if (granted) {
            viewModel.onNotificationsAllowed()
            viewModel.sendTestNotification()
        } else {
            scope.launch { snackbar.showSnackbar(blockedText) }
        }
    }
    OutlinedButton(onClick = {
        if (Notifier.needsPermission(context)) {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else if (!viewModel.sendTestNotification()) {
            scope.launch { snackbar.showSnackbar(blockedText) }
        }
    }) { Text(stringResource(R.string.menu_test_notification)) }
}
