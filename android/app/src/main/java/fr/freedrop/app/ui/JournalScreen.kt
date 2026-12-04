package fr.freedrop.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.freedrop.app.R
import fr.freedrop.app.appContainer
import fr.freedrop.app.data.db.CHECK_LOG_SIZE
import fr.freedrop.app.data.db.CheckLogEntry
import fr.freedrop.app.data.db.CheckOrigin
import fr.freedrop.app.data.source.allSourcesFailed

/**
 * Écran « Journal des vérifications » (depuis Fiabilité) : les dernières vérifications, avec leur origine, les
 * sources en panne et le nombre de nouveaux jeux. Sert à voir si le téléphone bloque l'arrière-plan.
 */
@Composable
fun JournalScreen(onBack: () -> Unit) {
    val repository = LocalContext.current.appContainer.repository
    // null le temps de lire la base.
    val entries by repository.checkLog.collectAsStateWithLifecycle(initialValue = null)

    Scaffold(topBar = { BackTopBar(stringResource(R.string.journal_title), onBack) }) { padding ->
        val current = entries ?: return@Scaffold
        if (current.isEmpty()) {
            EmptyState(stringResource(R.string.journal_empty), modifier = Modifier.padding(padding))
            return@Scaffold
        }
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 16.dp)) {
            item(key = "help") {
                HelpText(
                    stringResource(R.string.journal_help, CHECK_LOG_SIZE),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            items(current, key = { it.id }) { entry ->
                JournalItem(entry)
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun JournalItem(entry: CheckLogEntry) {
    val resources = LocalResources.current
    ListItem(
        headlineContent = { Text(formatDateTime(entry.at)) },
        overlineContent = { Text(stringResource(originText(entry.origin))) },
        supportingContent = {
            Column {
                if (allSourcesFailed(entry.errors)) {
                    Text(stringResource(R.string.journal_all_failed), color = MaterialTheme.colorScheme.error)
                } else {
                    Text(
                        if (entry.newGames == 0) stringResource(R.string.journal_no_new_games)
                        else pluralStringResource(R.plurals.journal_new_games, entry.newGames, entry.newGames),
                    )
                }
                if (entry.errors.isNotEmpty()) {
                    Text(
                        stringResource(R.string.journal_errors, describeErrors(resources, entry.errors)),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
    )
}

private fun originText(origin: CheckOrigin): Int = when (origin) {
    CheckOrigin.OPEN -> R.string.journal_origin_open
    CheckOrigin.PULL -> R.string.journal_origin_pull
    CheckOrigin.BACKGROUND -> R.string.journal_origin_background
    CheckOrigin.BUTTON -> R.string.journal_origin_button
}
