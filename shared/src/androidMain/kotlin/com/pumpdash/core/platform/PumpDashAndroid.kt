package com.pumpdash.core.platform

import android.content.Context

/**
 * The Android actuals need a Context for file and Keystore access. The app's
 * Application class calls [init] once.
 */
object PumpDashAndroid {
    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    val context: Context
        get() = appContext ?: error("PumpDashAndroid.init(context) has not been called")
}
