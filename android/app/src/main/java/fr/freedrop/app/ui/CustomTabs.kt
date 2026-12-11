package fr.freedrop.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri
import fr.freedrop.app.R
import fr.freedrop.app.data.db.GameEntity

private const val CHROME = "com.android.chrome"

/** Résultat de [chromePackage] : null = pas encore cherché, "" = Chrome absent. */
@Volatile private var chromeLookup: String? = null

/**
 * Paquet de Chrome s'il gère les onglets personnalisés, cherché une fois par processus (et non à chaque notification).
 * Chrome installé ou désinstallé entre-temps : pris en compte au prochain lancement de l'appli.
 */
private fun chromePackage(context: Context): String? {
    val found = chromeLookup
        ?: (CustomTabsClient.getPackageName(context, listOf(CHROME), true) ?: "").also { chromeLookup = it }
    return found.ifEmpty { null }
}

/**
 * Intent qui ouvre [url] dans un onglet personnalisé, de préférence de **Chrome** (où l'utilisateur est connecté
 * à ses comptes), même si le navigateur par défaut est un autre (ex. le navigateur Mi). Sans Chrome, c'est un
 * simple `ACTION_VIEW` : le navigateur par défaut l'ouvre. Sert aussi de cible aux notifications.
 */
fun customTabIntent(context: Context, url: String): Intent {
    val intent = CustomTabsIntent.Builder().setShowTitle(true).build().intent
    chromePackage(context)?.let { intent.setPackage(it) }
    return intent.setData(url.toUri())
}

/**
 * Ouvre [url] avec [customTabIntent]. Échec (Chrome désinstallé ou désactivé depuis la recherche mise en cache) :
 * nouvelle recherche, donc navigateur par défaut si Chrome n'est plus là, puis simple `ACTION_VIEW`, puis message.
 */
fun openInBrowser(context: Context, url: String) {
    repeat(2) {
        try {
            context.startActivity(customTabIntent(context, url))
            return
        } catch (_: ActivityNotFoundException) {
            chromeLookup = null
        }
    }
    // Chrome toujours trouvé mais qui refuse l'onglet : simple ouverture par le navigateur par défaut.
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return
    } catch (_: ActivityNotFoundException) {
    }
    Toast.makeText(context, R.string.no_browser, Toast.LENGTH_LONG).show()
}

/**
 * « Partager » (W4) : titre, boutique et lien du jeu par le partage d'Android. Lien de la fiche (pas la page de
 * commande, propre à chaque compte), tel que la source le donne : les liens affiliés d'IsThereAnyDeal restent intacts.
 */
fun shareGame(context: Context, game: GameEntity) {
    val text = context.getString(R.string.share_text, game.title, game.store.label, game.url)
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, context.getString(R.string.action_share)))
}
