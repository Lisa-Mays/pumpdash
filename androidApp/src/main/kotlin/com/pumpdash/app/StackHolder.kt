package com.pumpdash.app

import android.content.Context
import android.os.Build
import com.pumpdash.core.dashboard.PumpDashStack

/** One stack per process, built on first use and kept for the activity's lifetime. */
object StackHolder {
    @Volatile
    private var instance: PumpDashStack? = null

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

    /** Demo Mode: sample data instead of the user's, kept across launches until turned off. */
    var demoMode: Boolean
        get() = sp.getBoolean("demo.mode", false)
        set(v) = sp.edit().putBoolean("demo.mode", v).apply()

    /** The user says Sugarmate is linked to Tandem Source, so the pump uploads about every 5 minutes. */
    var fiveMinuteUploadsConfirmed: Boolean
        get() = sp.getBoolean("uploads.fiveMinuteConfirmed", false)
        set(v) = sp.edit().putBoolean("uploads.fiveMinuteConfirmed", v).apply()

    /** When the hourly-uploads suggestion was last put away (epoch ms, 0 = never); it comes back after a week. */
    var sugarmatePromptDismissedAt: Long
        get() = sp.getLong("sugarmatePrompt.dismissedAt", 0L)
        set(v) = sp.edit().putLong("sugarmatePrompt.dismissedAt", v).apply()

    companion object {
        /**
         * The version of the not-for-medical-use notice shown on first run. Raise
         * it when the notice's wording changes in substance, and everyone is asked
         * to agree again before the dashboard.
         */
        const val NOTICE_VERSION = 1

        /** The demo account App Review signs in with (and anyone can): it opens Demo Mode. */
        const val DEMO_USERNAME = "demo"
        const val DEMO_PASSWORD = "demo"

        fun isDemoAccount(username: String, password: String): Boolean =
            username.trim().lowercase() == DEMO_USERNAME && password == DEMO_PASSWORD
    }
}
