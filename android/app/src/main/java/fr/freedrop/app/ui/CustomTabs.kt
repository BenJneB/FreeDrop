package fr.freedrop.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri

private const val CHROME = "com.android.chrome"

/**
 * Ouvre [url] dans un onglet personnalisé, de préférence de **Chrome** (où l'utilisateur est connecté à ses comptes),
 * même si le navigateur par défaut est un autre (ex. le navigateur Mi). Repli : navigateur par défaut, puis message.
 */
fun openInBrowser(context: Context, url: String) {
    val uri = url.toUri()
    val customTab = CustomTabsIntent.Builder().setShowTitle(true).build()
    CustomTabsClient.getPackageName(context, listOf(CHROME), true)?.let { customTab.intent.setPackage(it) }
    try {
        customTab.launchUrl(context, uri)
    } catch (_: ActivityNotFoundException) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "Aucun navigateur pour ouvrir la page", Toast.LENGTH_LONG).show()
        }
    }
}
