package com.tripwire.app.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.Display
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class InteractiveDisplay @Inject constructor(@ApplicationContext private val context: Context) {
    private val power = context.getSystemService(PowerManager::class.java)
    private val displays = context.getSystemService(DisplayManager::class.java)

    fun isOn(): Boolean = power?.isInteractive == true &&
        displays?.getDisplay(Display.DEFAULT_DISPLAY)?.state == Display.STATE_ON

    val changes = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                trySend(isOn())
            }
        }
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                if (displayId == Display.DEFAULT_DISPLAY) trySend(isOn())
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            }, ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        displays?.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        trySend(isOn())
        awaitClose {
            context.unregisterReceiver(receiver)
            displays?.unregisterDisplayListener(listener)
        }
    }.distinctUntilChanged()
}
