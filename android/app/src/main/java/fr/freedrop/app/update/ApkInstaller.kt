package fr.freedrop.app.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import fr.freedrop.app.data.source.APP_USER_AGENT
import fr.freedrop.app.data.source.HttpStatusException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Issue d'un appui sur « Installer ». */
enum class InstallResult {
    /** L'installeur d'Android est ouvert : la suite (confirmation, erreur éventuelle) se passe chez lui. */
    STARTED,
    /** FreeDrop n'a pas encore le droit d'installer des applis : l'écran système pour l'autoriser est ouvert. */
    NEEDS_PERMISSION,
    /** APK signé avec une autre clé que l'appli installée (ex. APK construit en local) : Android refuserait. */
    INCOMPATIBLE,
    /** APK téléchargé qui n'est pas la version annoncée (autre paquet, autre numéro, fichier abîmé). */
    INVALID,
}

/**
 * Télécharge l'APK d'une mise à jour dans le cache et le passe à l'installeur d'Android (pas d'installation
 * silencieuse : Android demande toujours confirmation). Avant, vérifie que l'APK est bien FreeDrop, dans la
 * version annoncée, et signé avec la même clé que l'appli installée.
 */
class ApkInstaller(private val context: Context, private val client: () -> OkHttpClient) {

    private val packageManager = context.packageManager

    /**
     * Télécharge [update] puis ouvre l'installeur. Sans le droit d'installer (« Installer des applis inconnues »),
     * ne télécharge rien : l'appelant ouvre l'écran d'autorisation et l'utilisateur touche à nouveau « Installer »
     * au retour. Lève une exception si le téléchargement échoue.
     */
    suspend fun install(update: AvailableUpdate): InstallResult {
        if (!packageManager.canRequestPackageInstalls()) return InstallResult.NEEDS_PERMISSION
        // Téléchargement, lecture de l'APK (plusieurs Mo) et empreintes : hors du thread principal.
        val apk = withContext(Dispatchers.IO) { download(update.apkUrl) }
        val result = withContext(Dispatchers.IO) { verify(apk, update).also { if (it != InstallResult.STARTED) apk.delete() } }
        if (result != InstallResult.STARTED) return result
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        return InstallResult.STARTED
    }

    /**
     * Toujours le même fichier : un seul APK de mise à jour en cache au plus (écrasé au téléchargement suivant ;
     * Android peut vider le cache s'il manque de place). Écrit à côté puis renommé : jamais d'APK à moitié écrit.
     */
    private fun download(url: String): File {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val apk = File(dir, "freedrop-update.apk")
        val partial = File(dir, "freedrop-update.apk.part")
        val request = Request.Builder().url(url).header("User-Agent", APP_USER_AGENT).build()
        // Quelques Mo : plus long que les 30 s des sources sur un réseau mobile lent.
        val downloadClient = client().newBuilder().callTimeout(5, TimeUnit.MINUTES).build()
        downloadClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code)
            partial.outputStream().use { response.body.byteStream().copyTo(it) }
        }
        if (!partial.renameTo(apk)) throw IOException("Renommage de l'APK impossible")
        return apk
    }

    /** [InstallResult.STARTED] si [apk] est FreeDrop, dans la version annoncée, signé avec la clé de l'appli installée. */
    private fun verify(apk: File, update: AvailableUpdate): InstallResult {
        val archive = archiveInfo(apk)
        val archiveSignatures = archive?.let(::signatures).orEmpty()
        return when {
            archive == null || archive.packageName != context.packageName || archiveSignatures.isEmpty() ||
                PackageInfoCompat.getLongVersionCode(archive) != update.versionCode.toLong() -> InstallResult.INVALID
            archiveSignatures != installedSignatures() -> InstallResult.INCOMPATIBLE
            else -> InstallResult.STARTED
        }
    }

    @Suppress("DEPRECATION") // GET_SIGNATURES : seule option avant Android 9
    private fun archiveInfo(apk: File): PackageInfo? =
        packageManager.getPackageArchiveInfo(apk.path, signatureFlag())

    @Suppress("DEPRECATION")
    private fun installedSignatures(): Set<String> =
        signatures(packageManager.getPackageInfo(context.packageName, signatureFlag()))

    /** Empreintes SHA-256 des certificats qui signent l'APK. */
    @Suppress("DEPRECATION")
    private fun signatures(info: PackageInfo): Set<String> {
        val signers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners
        } else {
            info.signatures
        }
        val sha256 = MessageDigest.getInstance("SHA-256")
        return signers.orEmpty().mapTo(HashSet()) { sig -> sha256.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) } }
    }

    @Suppress("DEPRECATION")
    private fun signatureFlag(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
}
