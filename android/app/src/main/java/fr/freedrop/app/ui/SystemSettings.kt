package fr.freedrop.app.ui

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.net.toUri

/**
 * Ouvre les écrans système utiles à la fiabilité des notifications, en particulier sur Xiaomi (MIUI / HyperOS).
 * Chaque ouverture a un repli : ces écrans n'existent pas sur tous les téléphones.
 */
object SystemSettings {
    private const val TAG = "SystemSettings"

    /** Écran « Démarrage automatique » de MIUI / HyperOS (absent ailleurs). */
    private val MIUI_AUTOSTART = ComponentName(
        "com.miui.securitycenter",
        "com.miui.permcenter.autostart.AutoStartManagementActivity",
    )

    /** Vrai si Android n'applique plus son optimisation de batterie à l'appli. */
    fun isIgnoringBatteryOptimizations(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    /** Demande l'exemption d'optimisation de batterie (fenêtre système), sinon ouvre la liste des applis. */
    @SuppressLint("BatteryLife") // appli hors Play Store, dont c'est justement le besoin
    fun requestIgnoreBatteryOptimizations(context: Context) = startFirst(
        context,
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri(context)),
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        appDetails(context),
    )

    /** Démarrage automatique de MIUI ; ailleurs, les paramètres de l'appli. */
    fun openAutostart(context: Context) = startFirst(context, Intent().setComponent(MIUI_AUTOSTART), appDetails(context))

    /** Paramètres de l'appli (sur MIUI : « Économiseur de batterie » s'y trouve). */
    fun openAppDetails(context: Context) = startFirst(context, appDetails(context))

    /** Réglages des notifications de l'appli, pour les réactiver après un refus. */
    fun openNotificationSettings(context: Context) = startFirst(
        context,
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
        appDetails(context),
    )

    /** « Installer des applis inconnues » pour FreeDrop (mise à jour intégrée) ; sinon les paramètres de l'appli. */
    fun openInstallPermission(context: Context) = startFirst(
        context,
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, packageUri(context)),
        appDetails(context),
    )

    private fun packageUri(context: Context) = "package:${context.packageName}".toUri()

    private fun appDetails(context: Context) =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri(context))

    /** Lance le premier intent qui marche. Écran absent ou refusé par le système : on passe au suivant. */
    private fun startFirst(context: Context, vararg intents: Intent): Boolean {
        for (intent in intents) {
            try {
                context.startActivity(intent)
                return true
            } catch (e: Exception) { // ActivityNotFoundException, SecurityException (écran non exporté)
                Log.i(TAG, "Écran indisponible : $intent", e)
            }
        }
        return false
    }
}
