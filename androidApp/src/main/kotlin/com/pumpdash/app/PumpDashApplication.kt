package com.pumpdash.app

import android.app.Application
import com.pumpdash.core.platform.PumpDashAndroid

class PumpDashApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        PumpDashAndroid.init(this)
    }
}
