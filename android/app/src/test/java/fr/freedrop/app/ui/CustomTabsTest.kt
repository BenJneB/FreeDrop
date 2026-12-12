package fr.freedrop.app.ui

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import androidx.browser.customtabs.CustomTabsService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * Repli du navigateur (revue v2) : Chrome n'est pas désactivable par adb sur le téléphone de test (appli système),
 * d'où ce test. Un seul test, car le paquet de Chrome est mis en cache pour toute la vie du processus.
 */
@RunWith(RobolectricTestRunner::class)
class CustomTabsTest {

    /** Comme dans l'appli : appelé depuis un écran (une activité), jamais depuis l'Application. */
    private val context = Robolectric.buildActivity(Activity::class.java).setup().get()
    private val packages = shadowOf(context.packageManager)
    private val chromeService = ComponentName(CHROME, "org.chromium.chrome.browser.customtabs.CustomTabsConnectionService")
    private val chromeActivity = ComponentName(CHROME, "com.google.android.apps.chrome.IntentDispatcher")
    private val miBrowser = ComponentName("com.mi.globalbrowser", "com.android.browser.BrowserActivity")

    private fun installBrowser(activity: ComponentName) {
        packages.addActivityIfNotPresent(activity)
        packages.addIntentFilterForActivity(
            activity,
            IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addDataScheme("https")
            },
        )
    }

    private fun installChrome() {
        installBrowser(chromeActivity)
        packages.addServiceIfNotPresent(chromeService)
        packages.addIntentFilterForService(chromeService, IntentFilter(CustomTabsService.ACTION_CUSTOM_TABS_CONNECTION))
    }

    private fun lastStarted(): Intent? = shadowOf(context).nextStartedActivity

    @Test
    fun `Chrome prefere, puis navigateur par defaut quand Chrome disparait`() {
        shadowOf(context.application).checkActivities(true) // startActivity sans cible lève ActivityNotFoundException
        installBrowser(miBrowser)
        installChrome()

        openInBrowser(context, "https://example.com/jeu")
        assertEquals(CHROME, lastStarted()?.`package`)

        // Chrome désactivé ou désinstallé après la mise en cache : l'appli doit retomber sur le navigateur par défaut.
        packages.removeActivity(chromeActivity)
        packages.removeService(chromeService)
        openInBrowser(context, "https://example.com/jeu")
        val fallback = lastStarted()
        assertNull(fallback?.`package`)
        assertEquals("https://example.com/jeu", fallback?.dataString)
    }

    private companion object {
        const val CHROME = "com.android.chrome"
    }
}
