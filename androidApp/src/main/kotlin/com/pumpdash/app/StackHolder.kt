package com.pumpdash.app

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import com.pumpdash.core.dashboard.DisplayModelBuilder
import com.pumpdash.core.presentation.BoardLayout
import com.pumpdash.core.presentation.CardLayout
import com.pumpdash.core.dashboard.PumpDashStack

/** One stack per process, built on first use and kept for the activity's lifetime. */
object StackHolder {
    @Volatile
    private var instance: PumpDashStack? = null

    /** The Tandem region the stack was built with; a change in Settings applies after a restart. */
    @Volatile
    var regionInUse: String? = null
        private set

    fun get(context: Context): PumpDashStack {
        instance?.let { return it }
        synchronized(this) {
            instance?.let { return it }
            val prefs = Prefs(context)
            val version = runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }.getOrNull() ?: "0"
            val stack = PumpDashStack(
                regionId = prefs.tandemRegion,
                keychainGroup = null,
                appGroup = null,
                userAgent = "PumpDash/$version (Android ${Build.VERSION.RELEASE})",
                pumpZoneId = null,
            )
            regionInUse = prefs.tandemRegion
            instance = stack
            return stack
        }
    }
}

/** Small, non-secret preferences. Secrets go through the shared secure store. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("pumpdash", Context.MODE_PRIVATE)

    var tandemRegion: String
        get() = sp.getString("tandem.region", "US") ?: "US"
        set(v) = sp.edit().putString("tandem.region", v).apply()

    var showMmol: Boolean
        get() = sp.getBoolean("units.mmol", false)
        set(v) = sp.edit().putBoolean("units.mmol", v).apply()

    /** The user agreed to the current not-for-medical-use notice on this device. */
    val hasAgreedToNotice: Boolean
        get() = sp.getInt("notice.agreedVersion", 0) >= NOTICE_VERSION

    /** Records the agreement, its notice version and when it was given. */
    fun recordNoticeAgreement() {
        sp.edit().putInt("notice.agreedVersion", NOTICE_VERSION).putLong("notice.agreedAt", System.currentTimeMillis()).apply()
    }

    /** Forgets the agreement, so the first-run steps show again (Delete all data). */
    fun clearNoticeAgreement() {
        sp.edit().remove("notice.agreedVersion").remove("notice.agreedAt").apply()
    }

    /** The Connect Dexcom step after the Tandem sign-in is finished: signed in, or "Not now". */
    var dexcomStepDone: Boolean
        get() = sp.getBoolean("dexcom.stepDone", false)
        set(v) = sp.edit { putBoolean("dexcom.stepDone", v) }

    /** Demo Mode: sample data instead of the user's, kept across launches until turned off. */
    /** Keep the Tandem sign-in so the app signs back in by itself; on unless turned off. */
    var staySignedIn: Boolean
        get() = sp.getBoolean("tandem.staySignedIn", true)
        set(v) = sp.edit().putBoolean("tandem.staySignedIn", v).apply()

    fun clearStaySignedIn() = sp.edit().remove("tandem.staySignedIn").apply()

    var demoMode: Boolean
        get() = sp.getBoolean("demo.mode", false)
        set(v) = sp.edit().putBoolean("demo.mode", v).apply()

    /** Days between infusion site changes (1, 2 or 3) that the Site countdown runs to. */
    var siteChangeDays: Int
        get() = sp.getInt("consumables.siteDays", DisplayModelBuilder.DEFAULT_SITE_CHANGE_DAYS)
            .takeIf { it in SITE_DAY_CHOICES } ?: DisplayModelBuilder.DEFAULT_SITE_CHANGE_DAYS
        set(v) = sp.edit().putInt("consumables.siteDays", v).apply()

    /** Days of sensor life (10 or 15) that the Sensor countdown runs to. */
    var sensorDays: Int
        get() = sp.getInt("consumables.sensorDays", DisplayModelBuilder.DEFAULT_SENSOR_DAYS)
            .takeIf { it in SENSOR_DAY_CHOICES } ?: DisplayModelBuilder.DEFAULT_SENSOR_DAYS
        set(v) = sp.edit().putInt("consumables.sensorDays", v).apply()

    /** Site and Sensor show the time until the next change instead of since the last; each is switched by tapping it. */
    var siteShowsDue: Boolean
        get() = sp.getBoolean("home.siteShowsDue", false)
        set(v) = sp.edit().putBoolean("home.siteShowsDue", v).apply()

    var sensorShowsDue: Boolean
        get() = sp.getBoolean("home.sensorShowsDue", false)
        set(v) = sp.edit().putBoolean("home.sensorShowsDue", v).apply()

    /** Back to a new install's intervals and the usual "since" view (Delete all data). */
    fun clearConsumables() {
        sp.edit().remove("consumables.siteDays").remove("consumables.sensorDays")
            .remove("home.siteShowsDue").remove("home.sensorShowsDue").apply()
    }

    /** The detail cards' order and hidden cards (CardLayout.stored); "" is the default. */
    var cardsLayout: String
        get() = sp.getString(CardLayout.STORAGE_KEY, "") ?: ""
        set(v) = sp.edit().putString(CardLayout.STORAGE_KEY, v).apply()

    /** Where each board item goes on Home (BoardLayout.stored); "" is the default. */
    var boardLayout: String
        get() = sp.getString(BoardLayout.STORAGE_KEY, "") ?: ""
        set(v) = sp.edit().putString(BoardLayout.STORAGE_KEY, v).apply()

    /** Home's own arrangement back to the default (Delete all data). */
    fun clearLayouts() {
        sp.edit().remove(CardLayout.STORAGE_KEY).remove(BoardLayout.STORAGE_KEY).apply()
    }

    /** Settings from earlier builds, no longer used: removed by Delete all data. */
    fun clearRetiredSettings() {
        sp.edit().remove("uploads.fiveMinuteConfirmed").remove("sugarmatePrompt.dismissedAt").apply()
    }

    companion object {
        /**
         * The version of the not-for-medical-use notice shown on first run. Raise
         * it when the notice's wording changes in substance, and everyone is asked
         * to agree again before the dashboard.
         */
        const val NOTICE_VERSION = 1

        /** Site-change intervals Settings offers, in days. */
        val SITE_DAY_CHOICES = listOf(1, 2, 3)

        /** Sensor lives Settings offers, in days: 10 (Dexcom G6 and G7) or 15 (15-day sensors). */
        val SENSOR_DAY_CHOICES = listOf(10, 15)

        /** The demo account App Review signs in with (and anyone can): it opens Demo Mode. */
        const val DEMO_USERNAME = "demo"
        const val DEMO_PASSWORD = "demo"

        fun isDemoAccount(username: String, password: String): Boolean =
            username.trim().lowercase() == DEMO_USERNAME && password == DEMO_PASSWORD
    }
}
