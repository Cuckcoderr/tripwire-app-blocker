package com.tripwire.app

import android.app.Application
import com.tripwire.app.service.WatchNotifications
import com.tripwire.app.service.WatchdogWorker
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class TripwireApp : Application() {
    override fun onCreate() {
        super.onCreate()
        WatchNotifications.ensureChannels(this)
        WatchdogWorker.schedule(this)
    }
}
