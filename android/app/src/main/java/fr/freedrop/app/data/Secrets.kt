package fr.freedrop.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Fichier à part pour les clés saisies par l'utilisateur, à exclure de la sauvegarde Android (W6). La clé Steam (W1)
 * y est rangée ; la clé IsThereAnyDeal y sera déplacée en W6.
 */
val Context.secretsDataStore: DataStore<Preferences> by preferencesDataStore(name = "secrets")

class Secrets(private val store: DataStore<Preferences>) {

    /** Clé Web API Steam saisie dans Réglages › Ma bibliothèque, null si aucune. */
    val steamKey: Flow<String?> =
        store.dataOrEmpty().map { it[STEAM_KEY]?.takeIf(String::isNotBlank) }.distinctUntilChanged()

    /** Enregistre la clé ; vide = effacée. */
    suspend fun setSteamKey(key: String) {
        store.edit { if (key.isBlank()) it.remove(STEAM_KEY) else it[STEAM_KEY] = key.trim() }
    }

    private companion object {
        val STEAM_KEY = stringPreferencesKey("steam_api_key")
    }
}
