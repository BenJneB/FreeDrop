package fr.freedrop.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Fichier à part pour les clés saisies par l'utilisateur (Steam, IsThereAnyDeal), exclu de la sauvegarde Android
 * (res/xml/backup_rules.xml et data_extraction_rules.xml) et de l'export (W6).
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

    /** Clé IsThereAnyDeal saisie dans Réglages › Sources (prioritaire sur celle du build), null si aucune. */
    val itadKey: Flow<String?> =
        store.dataOrEmpty().map { it[ITAD_KEY]?.takeIf(String::isNotBlank) }.distinctUntilChanged()

    /** Enregistre la clé ; vide = effacée (retour à celle du build, s'il y en a une). */
    suspend fun setItadKey(key: String) {
        store.edit { if (key.isBlank()) it.remove(ITAD_KEY) else it[ITAD_KEY] = key.trim() }
    }

    /**
     * Déplace ici la clé IsThereAnyDeal rangée avant W6 dans les réglages (sauvegardés par Android). Écrite avant
     * d'être effacée : un arrêt entre les deux la laisse aux deux endroits, jamais nulle part.
     */
    suspend fun moveItadKeyFrom(settings: AppSettings) {
        val legacy = settings.legacyItadKey() ?: return
        if (itadKey.first() == null) setItadKey(legacy)
        settings.clearLegacyItadKey()
    }

    private companion object {
        val STEAM_KEY = stringPreferencesKey("steam_api_key")
        val ITAD_KEY = stringPreferencesKey("itad_api_key")
    }
}
