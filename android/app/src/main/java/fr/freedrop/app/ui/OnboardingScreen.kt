package fr.freedrop.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import fr.freedrop.app.R

private const val PAGE_COUNT = 3

/** Assistant de premier lancement : notifications, réglages Xiaomi, puis rappel de se connecter dans Chrome. */
@Composable
fun OnboardingScreen(onFinish: () -> Unit) {
    var page by rememberSaveable { mutableIntStateOf(0) }
    BackHandler(enabled = page > 0) { page-- }

    Scaffold { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp)) {
            Text(
                stringResource(R.string.onboarding_step, page + 1, PAGE_COUNT),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            key(page) { // chaque page repart en haut
                Column(
                    modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    when (page) {
                        0 -> Page(R.string.onboarding_notif_title, R.string.onboarding_notif_text) { NotificationPermissionStep() }
                        1 -> Page(R.string.onboarding_background_title, R.string.onboarding_background_text) { BackgroundSteps() }
                        else -> Page(R.string.onboarding_accounts_title, R.string.onboarding_accounts_text) {
                            Text(
                                stringResource(R.string.onboarding_later),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (page > 0) TextButton(onClick = { page-- }) { Text(stringResource(R.string.back)) } else Spacer(Modifier)
                val last = page == PAGE_COUNT - 1
                Button(onClick = { if (last) onFinish() else page++ }) {
                    Text(stringResource(if (last) R.string.onboarding_finish else R.string.onboarding_next))
                }
            }
        }
    }
}

@Composable
private fun Page(title: Int, text: Int, content: @Composable () -> Unit) {
    Text(stringResource(title), style = MaterialTheme.typography.headlineSmall)
    Text(stringResource(text), style = MaterialTheme.typography.bodyLarge)
    content()
}
