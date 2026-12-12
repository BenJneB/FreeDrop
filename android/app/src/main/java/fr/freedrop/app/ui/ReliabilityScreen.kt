package fr.freedrop.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.freedrop.app.R
import fr.freedrop.app.appContainer
import fr.freedrop.app.data.CheckTimes
import fr.freedrop.app.data.UserPrefs
import java.time.Instant

/**
 * Écran « Fiabilité des notifications » : dernières vérifications réussies (pour voir si l'arrière-plan tourne),
 * lien vers le journal, état des notifications, et réglages Xiaomi pour que MIUI ne tue pas les vérifications.
 */
@Composable
fun ReliabilityScreen(onBack: () -> Unit, onOpenJournal: () -> Unit) {
    val settings = LocalContext.current.appContainer.settings
    val times by settings.checkTimes.collectAsStateWithLifecycle(CheckTimes())
    val prefs by settings.prefs.collectAsStateWithLifecycle(UserPrefs())
    Scaffold(topBar = { BackTopBar(stringResource(R.string.reliability_title), onBack) }) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Section(stringResource(R.string.reliability_last_check)) {
                LastChecks(times, prefs.checkIntervalHours)
                OutlinedButton(onClick = onOpenJournal) { Text(stringResource(R.string.journal_open)) }
            }
            Section(stringResource(R.string.reliability_notifications)) { NotificationPermissionStep() }
            Section(stringResource(R.string.reliability_background)) { BackgroundSteps() }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(title)
        content()
    }
}

@Composable
private fun LastChecks(times: CheckTimes, intervalHours: Int) {
    val now = rememberOnResume { Instant.now() }
    Text(stringResource(R.string.last_check_any, checkTimeText(times.any, now)))
    Text(stringResource(R.string.last_check_background, checkTimeText(times.background, now)))
    HelpText(stringResource(R.string.last_check_help, intervalHours))
}

@Composable
private fun checkTimeText(at: Instant?, now: Instant): String =
    if (at == null) stringResource(R.string.last_check_never)
    else stringResource(R.string.last_check_at, formatDateTime(at), agoText(at, now))

/**
 * État des notifications avec le bouton qui convient : demande de permission (Android 13+),
 * puis, si elle a été refusée pour de bon ou si les notifications sont coupées, les réglages d'Android.
 * Utilisé par l'assistant et par l'écran Fiabilité.
 */
@Composable
fun NotificationPermissionStep() {
    val context = LocalContext.current
    val notifier = context.appContainer.notifier
    // Relu au retour de la fenêtre de permission comme des réglages d'Android : l'utilisateur a pu changer d'avis.
    val canNotify = rememberOnResume { notifier.canNotify() }
    val request = rememberNotificationPermissionRequest()

    StatusLine(ok = canNotify, text = stringResource(if (canNotify) R.string.notif_allowed else R.string.notif_denied))
    if (!canNotify) {
        Button(onClick = { if (request.canAsk) request.launch() else SystemSettings.openNotificationSettings(context) }) {
            Text(stringResource(if (request.canAsk) R.string.notif_allow else R.string.notif_open_settings))
        }
    }
}

/** Les réglages Xiaomi (section 7 du plan) : démarrage automatique, batterie, cadenas. */
@Composable
fun BackgroundSteps() {
    val context = LocalContext.current
    val ignoringBattery = rememberOnResume { SystemSettings.isIgnoringBatteryOptimizations(context) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Step(stringResource(R.string.step_autostart_title), stringResource(R.string.step_autostart_text)) {
            Button(onClick = { SystemSettings.openAutostart(context) }) {
                Text(stringResource(R.string.step_autostart_button))
            }
        }
        Step(stringResource(R.string.step_battery_title), stringResource(R.string.step_battery_text)) {
            if (ignoringBattery) {
                StatusLine(ok = true, text = stringResource(R.string.battery_ok))
            } else {
                Button(onClick = { SystemSettings.requestIgnoreBatteryOptimizations(context) }) {
                    Text(stringResource(R.string.battery_request))
                }
            }
            OutlinedButton(onClick = { SystemSettings.openAppDetails(context) }) {
                Text(stringResource(R.string.open_app_settings))
            }
        }
        Step(stringResource(R.string.step_lock_title), stringResource(R.string.step_lock_text)) {}
    }
}

@Composable
private fun Step(title: String, text: String, actions: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text(text, style = MaterialTheme.typography.bodyMedium)
        actions()
    }
}

/** « ✓ Notifications autorisées » ou « ✗ Notifications bloquées ». */
@Composable
private fun StatusLine(ok: Boolean, text: String) {
    Text(
        text = (if (ok) "✓ " else "✗ ") + text,
        style = MaterialTheme.typography.bodyLarge,
        color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
    )
}
