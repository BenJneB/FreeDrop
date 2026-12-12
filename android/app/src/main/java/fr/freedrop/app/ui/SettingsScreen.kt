package fr.freedrop.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TextButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.InputChip
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import fr.freedrop.app.BuildConfig
import fr.freedrop.app.R
import fr.freedrop.app.data.CHECK_INTERVALS
import fr.freedrop.app.data.KEYWORD_SUGGESTIONS
import fr.freedrop.app.data.RATING_THRESHOLDS
import fr.freedrop.app.data.REMINDER_HOURS
import fr.freedrop.app.data.SourceStatus
import fr.freedrop.app.data.UserPrefs
import fr.freedrop.app.data.library.LibraryStatus
import fr.freedrop.app.data.source.Kind
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.Store
import fr.freedrop.app.update.AvailableUpdate
import fr.freedrop.app.work.Notifier
import kotlinx.coroutines.launch
import java.time.Instant

/**
 * Réglages : bandeau de mise à jour, boutiques suivies, types de contenus, sources, fréquence des vérifications,
 * rappels, outils et fiabilité, version de l'appli.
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
    val sourceStatus by viewModel.sourceStatus.collectAsStateWithLifecycle()
    val itadKey by viewModel.itadKey.collectAsStateWithLifecycle()
    val libraryStatus by viewModel.libraryStatus.collectAsStateWithLifecycle()
    val libraryBusy by viewModel.libraryBusy.collectAsStateWithLifecycle()
    val backupBusy by viewModel.backupBusy.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(viewModel) { viewModel.messages.collect { snackbar.showSnackbar(it) } }
    val context = LocalContext.current
    LaunchedEffect(viewModel) {
        viewModel.installPermissionRequests.collect { SystemSettings.openInstallPermission(context) }
    }

    Scaffold(
        topBar = { BackTopBar(stringResource(R.string.settings_title), onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val current = prefs ?: return@Scaffold
        var tab by rememberSaveable { mutableStateOf(SettingsTab.GAMES) }
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            // Au-dessus des onglets : visible quel que soit l'onglet ouvert.
            update?.let { UpdateBanner(it, updateBusy, onInstall = viewModel::install, modifier = Modifier.padding(vertical = 8.dp)) }
            PrimaryTabRow(selectedTabIndex = tab.ordinal) {
                for (t in SettingsTab.entries) {
                    Tab(selected = t == tab, onClick = { tab = t }, text = { Text(stringResource(t.title), maxLines = 1) })
                }
            }
            // Un défilement par onglet : changer d'onglet repart du haut.
            key(tab) {
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    when (tab) {
                        SettingsTab.GAMES -> {
                            SettingsSection(stringResource(R.string.settings_stores)) { StoreChoices(current, viewModel::setStoreFollowed) }
                            SettingsSection(stringResource(R.string.settings_kinds)) { Kinds(current, viewModel::setKindEnabled) }
                            SettingsSection(stringResource(R.string.settings_keywords)) {
                                Keywords(current.excludedKeywords, onAdd = viewModel::addKeyword, onRemove = viewModel::removeKeyword)
                            }
                        }
                        SettingsTab.NOTIFICATIONS -> {
                            // Pas de titre de section : l'onglet « Alertes » ne contient que les notifications et la fréquence.
                            Column { NotificationSettings(current, viewModel) }
                            SettingsSection(stringResource(R.string.settings_frequency)) {
                                Frequency(current.checkIntervalHours, viewModel::setCheckIntervalHours)
                            }
                        }
                        SettingsTab.SOURCES -> {
                            libraryStatus?.let { status ->
                                SettingsSection(stringResource(R.string.settings_library)) {
                                    Library(status, libraryBusy, onRead = viewModel::readLibrary, onForget = viewModel::forgetLibrary)
                                }
                            }
                            SettingsSection(stringResource(R.string.settings_sources)) {
                                Sources(sourceStatus, itadKey, viewModel.buildHasItadKey, onSaveKey = viewModel::saveItadKey)
                            }
                        }
                        SettingsTab.APP -> {
                            SettingsSection(stringResource(R.string.settings_data)) {
                                BackupButtons(
                                    busy = backupBusy,
                                    fileName = viewModel::exportFileName,
                                    onExport = viewModel::export,
                                    onImport = viewModel::import,
                                )
                            }
                            SettingsSection(stringResource(R.string.settings_tools)) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Button(onClick = viewModel::checkNow, enabled = !checking) {
                                        BusyLabel(checking, busyText = R.string.check_running, idleText = R.string.check_now)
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
            }
        }
    }
}

/** Onglets des Réglages : l'écran d'un seul tenant était trop long. */
private enum class SettingsTab(@StringRes val title: Int) {
    GAMES(R.string.settings_tab_games),
    NOTIFICATIONS(R.string.settings_tab_notifications),
    SOURCES(R.string.settings_tab_sources),
    APP(R.string.settings_tab_app),
}

/** Onglet « Notifications » : rappel avant la fin, heures calmes, résumé, Prime Gaming, seuil de note. */
@Composable
private fun NotificationSettings(current: UserPrefs, viewModel: SettingsViewModel) {
    SwitchRow(stringResource(R.string.settings_reminder_text), current.remindersEnabled, viewModel::setRemindersEnabled)
    if (current.remindersEnabled) ReminderDelay(current.reminderHours, viewModel::setReminderHours)
    SwitchRow(stringResource(R.string.settings_quiet), current.quietEnabled) {
        viewModel.setQuietHours(it, current.quietStart, current.quietEnd)
    }
    if (current.quietEnabled) {
        HourRange(
            start = current.quietStart,
            end = current.quietEnd,
            onChange = { start, end -> viewModel.setQuietHours(true, start, end) },
        )
    }
    HelpText(stringResource(R.string.settings_quiet_help), modifier = Modifier.padding(horizontal = 16.dp))
    SwitchRow(stringResource(R.string.settings_digest), current.digestEnabled) {
        viewModel.setDigest(it, current.digestHour)
    }
    if (current.digestEnabled) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.settings_at))
            HourPicker(current.digestHour, label = stringResource(R.string.settings_digest)) {
                viewModel.setDigest(true, it)
            }
        }
    }
    HelpText(stringResource(R.string.settings_digest_help), modifier = Modifier.padding(horizontal = 16.dp))
    SwitchRow(stringResource(R.string.settings_prime_reminder_text), current.primeReminder, viewModel::setPrimeReminder)
    HelpText(stringResource(R.string.settings_prime_reminder_help), modifier = Modifier.padding(horizontal = 16.dp))
    MinRating(current.minRating, viewModel::setMinRating)
}

@Composable
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Column {
        SectionTitle(title, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        content()
    }
}

/**
 * Ligne entière cliquable : texte (et [help] dessous) à gauche, contrôle (case, bouton radio, interrupteur) à droite.
 */
@Composable
private fun LabeledRow(text: String, modifier: Modifier, help: String? = null, control: @Composable () -> Unit) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.bodyLarge)
            help?.let { HelpText(it) }
        }
        control()
    }
}

@Composable
private fun SwitchRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    LabeledRow(
        text = text,
        modifier = Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
    ) { Switch(checked = checked, onCheckedChange = null) }
}

@Composable
private fun CheckRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit, help: String? = null) {
    LabeledRow(
        text = text,
        help = help,
        modifier = Modifier.toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange),
    ) { Checkbox(checked = checked, onCheckedChange = null) }
}

/**
 * Cases des boutiques suivies : les grandes, puis les petites (décochées par défaut) avec leur lien « Créer un
 * compte ». Partagé par les Réglages et l'assistant de premier lancement.
 */
@Composable
fun StoreChoices(prefs: UserPrefs, onChange: (Store, Boolean) -> Unit) {
    val (small, main) = Store.entries.partition { it.small }
    for (store in main) CheckRow(store.label, prefs.follows(store), { onChange(store, it) })
    HelpText(stringResource(R.string.settings_stores_help), modifier = Modifier.padding(horizontal = 16.dp))
    SubsectionTitle(stringResource(R.string.settings_small_stores))
    for (store in small) CheckRow(store.label, prefs.follows(store), { onChange(store, it) })
    HelpText(stringResource(R.string.settings_small_stores_help), modifier = Modifier.padding(horizontal = 16.dp))
    StoreSignupLinks(small, modifier = Modifier.padding(horizontal = 8.dp))
}

/** Boutons « Créer un compte itch.io », « Créer un compte IndieGala » (ouverts dans Chrome). */
@Composable
fun StoreSignupLinks(stores: List<Store>, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Column(modifier = modifier) {
        for (store in stores) {
            val url = store.signupUrl ?: continue
            TextButton(onClick = { openInBrowser(context, url) }) {
                Text(stringResource(R.string.store_signup, store.label))
            }
        }
    }
}

@Composable
private fun Kinds(prefs: UserPrefs, onChange: (Kind, Boolean) -> Unit) {
    for (kind in Kind.entries) {
        val (label, help) = when (kind) {
            Kind.GAME -> R.string.kind_game to null
            Kind.DLC -> R.string.kind_dlc to R.string.kind_dlc_help
        }
        CheckRow(stringResource(label), kind in prefs.kinds, { onChange(kind, it) }, help = help?.let { stringResource(it) })
    }
    HelpText(stringResource(R.string.settings_kinds_help), modifier = Modifier.padding(horizontal = 16.dp))
}

/**
 * Chaque source avec son état (dernière réponse, panne), puis la clé IsThereAnyDeal et la mention de la source
 * (condition d'utilisation de son API).
 */
@Composable
private fun Sources(
    status: Map<Source, SourceStatus>,
    itadKey: String?,
    buildHasKey: Boolean,
    onSaveKey: (String) -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val now = rememberOnResume { Instant.now() }
    val hasKey = itadKey != null || buildHasKey
    Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (source in Source.entries) {
            val state = status[source] ?: SourceStatus()
            val lastAnswer = state.lastAnswer?.let { agoText(it, now) } ?: stringResource(R.string.source_never)
            val disabled = source == Source.ITAD && !hasKey
            val text = when {
                disabled -> stringResource(R.string.source_disabled)
                state.lastError != null ->
                    stringResource(R.string.source_failed, describeError(resources, state.lastError), lastAnswer)
                state.lastAnswer != null -> stringResource(R.string.source_ok, lastAnswer)
                else -> lastAnswer
            }
            Column {
                Text(source.label, style = MaterialTheme.typography.bodyLarge)
                Text(
                    text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (state.lastError != null && !disabled) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
        ItadKeyField(itadKey, buildHasKey, onSaveKey)
        TextButton(onClick = { openInBrowser(context, ITAD_SITE) }, contentPadding = PaddingValues(0.dp)) {
            Text(stringResource(R.string.itad_credit))
        }
    }
}

private const val ITAD_SITE = "https://isthereanydeal.com"
private const val STEAM_KEY_PAGE = "https://steamcommunity.com/dev/apikey"

/**
 * Réglages › Ma bibliothèque Steam (W1) : identifiant (réaffiché, il n'est pas secret), clé (jamais réaffichée),
 * état de la dernière lecture, « Vérifier » et « Oublier ».
 */
@Composable
private fun Library(
    status: LibraryStatus,
    busy: Boolean,
    onRead: (profile: String, key: String) -> Unit,
    onForget: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val now = rememberOnResume { Instant.now() }
    var profile by rememberSaveable(status.profile) { mutableStateOf(status.profile.orEmpty()) }
    val key = rememberTextFieldState()
    Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HelpText(stringResource(R.string.library_intro))
        val readAt = status.readAt
        Text(
            when {
                status.error != null -> stringResource(libraryErrorText(status.error))
                readAt != null -> (status.count ?: 0).let { count ->
                    resources.getQuantityString(R.plurals.library_count, count, count, agoText(readAt, now))
                }
                else -> stringResource(R.string.library_never)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = if (status.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = profile,
            // Un identifiant ou un lien Steam n'a jamais d'espace (le clavier en ajoute en corrigeant « steamcommunity »).
            onValueChange = { profile = it.filterNot(Char::isWhitespace) },
            label = { Text(stringResource(R.string.library_profile_label)) },
            supportingText = { Text(stringResource(R.string.library_profile_help)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            stringResource(
                when {
                    status.keyInSettings -> R.string.library_key_from_settings
                    status.keyInBuild -> R.string.library_key_from_build
                    else -> R.string.library_key_none
                },
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedSecureTextField(
            state = key,
            label = { Text(stringResource(R.string.library_key_label)) },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onRead(profile, key.text.toString().trim()); key.clearText() }, enabled = !busy && profile.isNotBlank()) {
                BusyLabel(busy, busyText = R.string.library_reading, idleText = R.string.library_read)
            }
            if (status.profile != null || status.keyInSettings) {
                OutlinedButton(onClick = onForget, enabled = !busy) { Text(stringResource(R.string.library_forget)) }
            }
        }
        HelpText(stringResource(R.string.library_key_help))
        TextButton(onClick = { openInBrowser(context, STEAM_KEY_PAGE) }, contentPadding = PaddingValues(0.dp)) {
            Text(stringResource(R.string.library_get_key))
        }
    }
}

/** Saisie de la clé IsThereAnyDeal : jamais réaffichée en clair, seulement son origine (saisie ici ou build). */
@Composable
private fun ItadKeyField(itadKey: String?, buildHasKey: Boolean, onSave: (String) -> Unit) {
    val text = rememberTextFieldState()
    Text(
        stringResource(
            when {
                itadKey != null -> R.string.itad_key_from_settings
                buildHasKey -> R.string.itad_key_from_build
                else -> R.string.itad_key_none
            },
        ),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(top = 8.dp),
    )
    OutlinedSecureTextField(
        state = text,
        label = { Text(stringResource(R.string.itad_key_label)) },
        modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { onSave(text.text.toString().trim()); text.clearText() }, enabled = text.text.isNotBlank()) {
            Text(stringResource(R.string.itad_key_save))
        }
        if (itadKey != null) {
            OutlinedButton(onClick = { onSave("") }) { Text(stringResource(R.string.itad_key_clear)) }
        }
    }
    HelpText(stringResource(R.string.itad_key_help))
}

/** Délai du rappel avant la fin : 6, 24 (par défaut) ou 48 h (W3). */
@Composable
private fun ReminderDelay(selected: Int, onSelect: (Int) -> Unit) {
    Row(
        modifier = Modifier.padding(horizontal = 16.dp).selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (hours in REMINDER_HOURS) {
            FilterChip(
                selected = hours == selected,
                onClick = { onSelect(hours) },
                label = { Text(stringResource(R.string.settings_reminder_delay_value, hours)) },
                modifier = Modifier.semantics { role = Role.RadioButton },
            )
        }
        Text(stringResource(R.string.settings_reminder_delay_suffix))
    }
}

/** « De [22 h] à [8 h] » : plage des heures calmes. */
@Composable
private fun HourRange(start: Int, end: Int, onChange: (Int, Int) -> Unit) {
    val title = stringResource(R.string.settings_quiet)
    Row(modifier = Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.settings_from))
        HourPicker(start, label = "$title, ${stringResource(R.string.settings_from)}") { onChange(it, end) }
        Text(stringResource(R.string.settings_to))
        HourPicker(end, label = "$title, ${stringResource(R.string.settings_to)}") { onChange(start, it) }
    }
}

/** Bouton « 22 h » qui ouvre la liste des heures pleines (0 à 23). [label] : ce que l'heure règle, pour TalkBack. */
@Composable
private fun HourPicker(hour: Int, label: String, onSelect: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val description = stringResource(R.string.hour_choose, label)
    Box {
        TextButton(onClick = { open = true }, modifier = Modifier.semantics { contentDescription = "$description : $hour h" }) {
            Text(stringResource(R.string.hour_value, hour))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (h in 0..23) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.hour_value, h)) },
                    onClick = {
                        open = false
                        onSelect(h)
                    },
                )
            }
        }
    }
}

/** « Seulement les jeux notés au moins » : aucun seuil, 70, 80 ou 90 % d'avis positifs (W2). */
@Composable
private fun MinRating(selected: Int?, onSelect: (Int?) -> Unit) {
    SubsectionTitle(stringResource(R.string.settings_min_rating))
    RadioRows(RATING_THRESHOLDS, selected, onSelect) { percent ->
        percent?.let { stringResource(R.string.settings_min_rating_value, it) } ?: stringResource(R.string.settings_min_rating_none)
    }
    HelpText(stringResource(R.string.settings_min_rating_help), modifier = Modifier.padding(horizontal = 16.dp))
}

/** Mots exclus (W2) : liste avec « Retirer », saisie d'un mot, suggestions pas encore ajoutées. */
@Composable
private fun Keywords(words: Set<String>, onAdd: (String) -> Unit, onRemove: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HelpText(stringResource(R.string.settings_keywords_help))
        if (words.isEmpty()) Text(stringResource(R.string.keywords_none), style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (word in words.sortedWith(String.CASE_INSENSITIVE_ORDER)) {
                val description = stringResource(R.string.keyword_remove, word)
                InputChip(
                    selected = false,
                    onClick = { onRemove(word) },
                    label = { Text(word) },
                    trailingIcon = { Text("✕") },
                    modifier = Modifier.semantics { contentDescription = description },
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(R.string.keyword_label)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = { onAdd(text); text = "" }, enabled = text.isNotBlank()) {
                Text(stringResource(R.string.keyword_add))
            }
        }
        val suggestions = KEYWORD_SUGGESTIONS.filter { s -> words.none { it.equals(s, ignoreCase = true) } }
        if (suggestions.isNotEmpty()) {
            Text(stringResource(R.string.keyword_suggestions), style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (word in suggestions) SuggestionChip(onClick = { onAdd(word) }, label = { Text(word) })
            }
        }
    }
}

@Composable
private fun Frequency(selected: Int, onSelect: (Int) -> Unit) {
    RadioRows(CHECK_INTERVALS, selected, onSelect) { stringResource(R.string.settings_frequency_hours, it) }
    HelpText(stringResource(R.string.settings_frequency_help), modifier = Modifier.padding(horizontal = 16.dp))
}

/** Une ligne avec bouton radio par option de [options] ; toute la ligne se touche (et se lit comme un bouton radio). */
@Composable
private fun <T> RadioRows(options: List<T>, selected: T, onSelect: (T) -> Unit, label: @Composable (T) -> String) {
    for (option in options) {
        LabeledRow(
            text = label(option),
            modifier = Modifier.selectable(selected = option == selected, role = Role.RadioButton, onClick = { onSelect(option) }),
        ) { RadioButton(selected = option == selected, onClick = null) }
    }
}

/** Sous-titre à l'intérieur d'une section des Réglages (« Petites boutiques », « Seulement les jeux notés… »). */
@Composable
private fun SubsectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp),
    )
}

/** Bandeau en haut des Réglages quand une version plus récente est publiée. */
@Composable
private fun UpdateBanner(
    update: AvailableUpdate,
    busy: UpdateBusy?,
    onInstall: (AvailableUpdate) -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp),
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
                    BusyLabel(busy == UpdateBusy.DOWNLOADING, R.string.update_downloading, R.string.update_install)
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
            BusyLabel(busy == UpdateBusy.CHECKING, R.string.update_checking, R.string.update_check)
        }
        HelpText(stringResource(R.string.update_help))
    }
}

/**
 * Réglages › Données (W6) : « Exporter » et « Importer » par le sélecteur de fichiers d'Android (aucune permission
 * de stockage).
 */
@Composable
private fun BackupButtons(busy: Boolean, fileName: () -> String, onExport: (Uri) -> Unit, onImport: (Uri) -> Unit) {
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(JSON_MIME)) { uri ->
        uri?.let(onExport)
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(onImport)
    }
    Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { exportLauncher.launch(fileName()) }, enabled = !busy) {
                Text(stringResource(R.string.backup_export))
            }
            // Selon le gestionnaire de fichiers, un .json est annoncé comme JSON, texte ou binaire quelconque.
            OutlinedButton(onClick = { importLauncher.launch(IMPORT_MIMES) }, enabled = !busy) {
                Text(stringResource(R.string.backup_import))
            }
        }
        HelpText(stringResource(R.string.backup_help))
    }
}

private const val JSON_MIME = "application/json"
private val IMPORT_MIMES = arrayOf(JSON_MIME, "text/plain", "application/octet-stream")

/** Contenu d'un bouton : indicateur et [busyText] pendant le travail, [idleText] sinon. */
@Composable
private fun BusyLabel(busy: Boolean, @StringRes busyText: Int, @StringRes idleText: Int) {
    if (busy) {
        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        Text(stringResource(busyText), modifier = Modifier.padding(start = 8.dp))
    } else {
        Text(stringResource(idleText))
    }
}

/** Envoie la notification de test, en demandant d'abord la permission (Android 13+) si elle manque. */
@Composable
private fun TestNotificationButton(viewModel: SettingsViewModel, snackbar: SnackbarHostState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val blockedText = stringResource(R.string.notifications_blocked)
    val showBlocked: () -> Unit = { scope.launch { snackbar.showSnackbar(blockedText) } }
    // Permission refusée, ou notifications coupées dans les réglages d'Android : rien ne s'affiche.
    val sendOrShowBlocked = { if (!viewModel.sendTestNotification()) showBlocked() }
    val request = rememberNotificationPermissionRequest { granted ->
        if (granted) sendOrShowBlocked() else showBlocked()
    }
    OutlinedButton(onClick = {
        when {
            !Notifier.needsPermission(context) -> sendOrShowBlocked()
            request.canAsk -> request.launch()
            else -> showBlocked()
        }
    }) { Text(stringResource(R.string.menu_test_notification)) }
}
