package com.pumpdash.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.graphics.Color
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri

/** Web pages the app links to. */
object Links {
    /** The hosted privacy policy, required in the app as well as in the store listing. */
    const val PRIVACY = "https://pumpdash.app/privacy"
    const val TERMS = "https://pumpdash.app/terms"
    const val SUPPORT = "https://pumpdash.app/support"

    /**
     * Sugarmate, which makes the pump upload about every 5 minutes once linked to Tandem Source.
     * The download link is Sugarmate by Tandem's own Google Play listing, with no tracking
     * parameters; the Play Store app opens it directly where it is installed.
     */
    const val SUGARMATE_DOWNLOAD = "https://play.google.com/store/apps/details?id=com.tandemdiabetes.sugarmate"
    const val SUGARMATE_HELP = "https://help.sugarmate.io/collections/2658795-getting-started"

    /**
     * Opens one of the app's web pages (the policies, support, Sugarmate's
     * help) in a Custom Tab over the app: the page in the phone's browser with
     * an X that returns to the exact screen the user was on, as the iPhone's
     * in-app Safari does. Without a browser that supports Custom Tabs it opens
     * in whatever browser there is. Store links do not come here: they open
     * the Play Store app.
     */
    fun openPage(context: Context, url: String) {
        val black = CustomTabColorSchemeParams.Builder().setToolbarColor(Color.BLACK).build()
        val tab = CustomTabsIntent.Builder()
            .setShowTitle(true)
            .setColorScheme(CustomTabsIntent.COLOR_SCHEME_DARK)
            .setDefaultColorSchemeParams(black)
            .build()
        try {
            tab.launchUrl(context, url.toUri())
        } catch (e: ActivityNotFoundException) {
            // No browser on the phone at all: nothing to open the page with.
        }
    }
}
