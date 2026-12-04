package fr.freedrop.app.update

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import fr.freedrop.app.data.source.HttpStatusException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Duration
import java.time.Instant

/**
 * Cherche une version plus récente dans les Releases GitHub et retient la dernière trouvée (DataStore des réglages),
 * pour le bandeau des Réglages et pour ne la notifier qu'une fois.
 * [enabled] faux (APK de développement « FreeDrop dev ») : aucune recherche, rien n'est jamais proposé.
 * [get] télécharge une URL (appel bloquant, remplaçable dans les tests) ; [repository] : « propriétaire/dépôt ».
 */
class UpdateChecker(
    private val store: DataStore<Preferences>,
    private val get: (url: String) -> String,
    private val repository: String,
    private val currentVersionCode: Int,
    val enabled: Boolean,
    private val clock: () -> Instant = Instant::now,
) {

    private val data: Flow<Preferences> = store.data.catch { e ->
        if (e is IOException) emit(emptyPreferences()) else throw e
    }

    /** Version plus récente que celle installée, trouvée à la dernière recherche ; null sinon (ou une fois installée). */
    val available: Flow<AvailableUpdate?> = data.map { prefs ->
        val code = prefs[CODE]?.takeIf { enabled && it > currentVersionCode } ?: return@map null
        val url = prefs[URL] ?: return@map null
        AvailableUpdate(code, prefs[NAME] ?: code.toString(), url, incompatible = prefs[INCOMPATIBLE] == code)
    }.distinctUntilChanged()

    /**
     * Interroge GitHub et retient le résultat. Renvoie la version plus récente, ou null si l'appli est à jour
     * (y compris quand le dépôt n'a encore aucune Release publiée). Lève une exception si GitHub ne répond pas.
     */
    suspend fun check(): AvailableUpdate? {
        if (!enabled) return null
        val release = withContext(Dispatchers.IO) { fetchLatest() }?.takeIf { it.versionCode > currentVersionCode }
        store.edit {
            if (release != null) {
                it[CODE] = release.versionCode
                it[NAME] = release.versionName
                it[URL] = release.apkUrl
            } else {
                it.remove(CODE)
                it.remove(NAME)
                it.remove(URL)
            }
            it[LAST_CHECK] = clock().toEpochMilli()
        }
        return available.first()
    }

    /**
     * Recherche en arrière-plan, au plus une fois par jour (Worker). Une nouvelle version est notifiée une seule
     * fois par [notify], qui renvoie faux si la notification n'a pas pu s'afficher (elle sera retentée le lendemain).
     * Une version déjà reconnue incompatible n'est pas notifiée.
     */
    suspend fun checkIfDue(notify: (AvailableUpdate) -> Boolean) {
        if (!enabled) return
        val last = data.first()[LAST_CHECK]?.let(Instant::ofEpochMilli)
        if (last != null && Duration.between(last, clock()) < CHECK_PERIOD) return
        val update = check() ?: return
        if (update.incompatible || data.first()[NOTIFIED] == update.versionCode) return
        if (notify(update)) store.edit { it[NOTIFIED] = update.versionCode }
    }

    /** Note que l'APK de [versionCode] est signé avec une autre clé : plus de proposition d'installation ni de notification. */
    suspend fun markIncompatible(versionCode: Int) {
        store.edit {
            it[INCOMPATIBLE] = versionCode
            it[NOTIFIED] = versionCode
        }
    }

    /** Dernière Release lisible, ou null si le dépôt n'en a aucune (GitHub répond 404). */
    private fun fetchLatest(): AvailableUpdate? {
        val body = try {
            get(latestReleaseUrl(repository))
        } catch (e: HttpStatusException) {
            if (e.code == 404) return null
            throw e
        }
        return parseRelease(body, repository)
    }

    private companion object {
        /** « Une fois par jour » avec une marge : un Worker toutes les 6 h qui passe à 23h59 ne doit pas attendre 30 h. */
        val CHECK_PERIOD: Duration = Duration.ofHours(23)
        val CODE = intPreferencesKey("update_version_code")
        val NAME = stringPreferencesKey("update_version_name")
        val URL = stringPreferencesKey("update_apk_url")
        val LAST_CHECK = longPreferencesKey("update_last_check")
        val NOTIFIED = intPreferencesKey("update_notified_code")
        val INCOMPATIBLE = intPreferencesKey("update_incompatible_code")
    }
}
