package fr.freedrop.app.update

import fr.freedrop.app.data.source.SourceJson
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Version publiée sur GitHub, plus récente ou non que celle installée. */
data class AvailableUpdate(
    val versionCode: Int,
    val versionName: String,
    /** Lien de téléchargement de l'APK, toujours sur github.com (vérifié par [parseRelease]). */
    val apkUrl: String,
    /** Déjà téléchargée une fois et signée avec une autre clé que l'appli installée : impossible à installer. */
    val incompatible: Boolean = false,
)

/** Adresse de la dernière Release publiée (hors brouillons et pré-versions) de [repository] (« propriétaire/dépôt »). */
fun latestReleaseUrl(repository: String) = "https://api.github.com/repos/$repository/releases/latest"

/** Ligne écrite par .github/workflows/android.yml en tête du corps de chaque Release. */
private val VERSION_CODE_LINE = Regex("""^versionCode: (\d+)\s*$""", RegexOption.MULTILINE)
private const val TAG_PREFIX = "android-v"

/**
 * Lit la réponse de `releases/latest`. Null si la Release n'est pas une version de l'appli lisible : pas de ligne
 * `versionCode: N` (Releases d'avant la V2), pas d'APK, ou APK hors des téléchargements de [repository].
 */
internal fun parseRelease(body: String, repository: String): AvailableUpdate? {
    val release = SourceJson.decodeFromString<GitHubRelease>(body)
    if (release.draft || release.prerelease) return null
    val versionCode = release.body?.let { VERSION_CODE_LINE.find(it) }?.groupValues?.get(1)?.toIntOrNull() ?: return null
    val downloads = "https://github.com/$repository/releases/download/"
    val apkUrl = release.assets
        .mapNotNull { it.url }
        .firstOrNull { it.startsWith(downloads) && it.endsWith(".apk") }
        ?: return null
    val versionName = release.tagName?.removePrefix(TAG_PREFIX)?.takeIf(String::isNotBlank) ?: versionCode.toString()
    return AvailableUpdate(versionCode, versionName, apkUrl)
}

@Serializable
private class GitHubRelease(
    @SerialName("tag_name") val tagName: String? = null,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubAsset> = emptyList(),
)

@Serializable
private class GitHubAsset(@SerialName("browser_download_url") val url: String? = null)
