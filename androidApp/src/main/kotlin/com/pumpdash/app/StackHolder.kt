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

    /** Demo Mode: sample data instead of the user's, kept across launches until turned off. */
    var demoMode: Boolean
        get() = sp.getBoolean("demo.mode", false)
        set(v) = sp.edit().putBoolean("demo.mode", v).apply()
}
