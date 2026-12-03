package fr.freedrop.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri
import fr.freedrop.app.R

private const val CHROME = "com.android.chrome"

/**
 * Intent qui ouvre [url] dans un onglet personnalisé, de préférence de **Chrome** (où l'utilisateur est connecté
 * à ses comptes), même si le navigateur par défaut est un autre (ex. le navigateur Mi).
 * Sert aussi de cible aux notifications.
 */
fun customTabIntent(context: Context, url: String): Intent {
    val intent = CustomTabsIntent.Builder().setShowTitle(true).build().intent
    CustomTabsClient.getPackageName(context, listOf(CHROME), true)?.let { intent.setPackage(it) }
    return intent.setData(url.toUri())
}

/** Ouvre [url] avec [customTabIntent]. Repli : navigateur par défaut, puis message. */
fun openInBrowser(context: Context, url: String) {
    try {
        context.startActivity(customTabIntent(context, url))
    } catch (_: ActivityNotFoundException) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.no_browser, Toast.LENGTH_LONG).show()
        }
    }
}
