package com.tripwire.app.enforce

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.annotation.MainThread
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Silences a covered app by taking audio focus, as a phone call does: the app that's playing is
 * told to pause, and may resume when focus is given back. Only that app is affected; nothing
 * else's volume changes. Most media apps follow this; some games ignore it.
 */
@Singleton
class AudioPause @Inject constructor(@ApplicationContext context: Context) {

    private val audio = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val giveBack = Runnable { abandon() }
    private var request: AudioFocusRequest? = null

    /** Asks the app that's playing to pause. */
    @MainThread
    fun pause() {
        handler.removeCallbacks(giveBack)
        if (request != null) return
        val r = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build(),
            )
            .build()
        if (runCatching { audio.requestAudioFocus(r) }.getOrNull() == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) request = r
    }

    /** Gives focus back now, so the app on screen can carry on playing. */
    @MainThread
    fun resume() {
        handler.removeCallbacks(giveBack)
        abandon()
    }

    /**
     * Gives focus back shortly, after the user has left the app. Right away, the app could pick
     * up playing for a moment while it's still closing.
     */
    @MainThread
    fun resumeAfterLeaving() {
        if (request == null) return
        handler.removeCallbacks(giveBack)
        handler.postDelayed(giveBack, LEAVE_DELAY_MS)
    }

    private fun abandon() {
        request?.let { runCatching { audio.abandonAudioFocusRequest(it) } }
        request = null
    }

    private companion object {
        const val LEAVE_DELAY_MS = 1_500L
    }
}
