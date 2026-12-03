package fr.freedrop.app.ui

import android.Manifest
import android.util.Log
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.freedrop.app.R
import fr.freedrop.app.appContainer
import fr.freedrop.app.data.CheckTimes
import fr.freedrop.app.data.UserPrefs
import fr.freedrop.app.work.Notifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Instant

/**
 * Écran « Fiabilité des notifications » : dernières vérifications réussies (pour voir si l'arrière-plan tourne),
 * état des notifications, et réglages Xiaomi pour que MIUI ne tue pas les vérifications.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReliabilityScreen(onBack: () -> Unit) {
    val settings = LocalContext.current.appContainer.settings
    val times by settings.checkTimes.collectAsStateWithLifecycle(CheckTimes())
    val prefs by settings.prefs.collectAsStateWithLifecycle(UserPrefs())
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.reliability_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Section(stringResource(R.string.reliability_last_check)) { LastChecks(times, prefs.checkIntervalHours) }
            Section(stringResource(R.string.reliability_notifications)) { NotificationPermissionStep() }
            Section(stringResource(R.string.reliability_background)) { BackgroundSteps() }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        content()
    }
}

@Composable
private fun LastChecks(times: CheckTimes, intervalHours: Int) {
    val now = rememberOnResume { Instant.now() }
    Text(stringResource(R.string.last_check_any, checkTimeText(times.any, now)))
    Text(stringResource(R.string.last_check_background, checkTimeText(times.background, now)))
    Text(
        stringResource(R.string.last_check_help, intervalHours),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun checkTimeText(at: Instant?, now: Instant): String =
    if (at == null) stringResource(R.string.last_check_never)
    else stringResource(R.string.last_check_at, formatDateTime(at), agoText(at, now))

/**
 * État des notifications avec le bouton qui convient : demande de permission (Android 13+, une fois),
 * puis, si elle a été refusée ou si les notifications sont coupées, les réglages d'Android.
 * Utilisé par l'assistant et par l'écran Fiabilité.
 */
@Composable
fun NotificationPermissionStep() {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val container = context.appContainer
    val scope = rememberCoroutineScope()
    var canNotify by remember { mutableStateOf(container.notifier.canNotify()) }
    val askedBefore by container.settings.notificationPermissionAsked.collectAsStateWithLifecycle(initialValue = false)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        canNotify = container.notifier.canNotify()
        scope.launch {
            container.settings.setNotificationPermissionAsked()
            // Jeux déjà en base mais jamais notifiés faute de permission : notifiés maintenant.
            if (canNotify) {
                try {
                    container.checker.notifyPending()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("NotificationStep", "Échec des notifications en attente", e)
                }
            }
        }
    }
    // Retour des réglages d'Android : l'utilisateur a pu changer d'avis.
    LifecycleResumeEffect(Unit) {
        canNotify = container.notifier.canNotify()
        onPauseOrDispose { }
    }

    StatusLine(ok = canNotify, text = stringResource(if (canNotify) R.string.notif_allowed else R.string.notif_denied))
    if (!canNotify) {
        // Android n'affiche plus la fenêtre après deux refus : on le sait quand la permission a déjà été demandée
        // et qu'Android ne propose plus d'explication. Dans ce cas, seuls les réglages d'Android permettent d'autoriser.
        val canAsk = Notifier.needsPermission(context) && (
            !askedBefore || (activity != null && ActivityCompat.shouldShowRequestPermissionRationale(
                activity, Manifest.permission.POST_NOTIFICATIONS,
            ))
        )
        Button(onClick = {
            if (canAsk) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            else SystemSettings.openNotificationSettings(context)
        }) {
            Text(stringResource(if (canAsk) R.string.notif_allow else R.string.notif_open_settings))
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

/** Valeur relue à chaque retour sur l'écran (ex. après un passage dans les réglages d'Android). */
@Composable
private fun <T> rememberOnResume(read: () -> T): T {
    var value by remember { mutableStateOf(read()) }
    LifecycleResumeEffect(Unit) {
        value = read()
        onPauseOrDispose { }
    }
    return value
}
