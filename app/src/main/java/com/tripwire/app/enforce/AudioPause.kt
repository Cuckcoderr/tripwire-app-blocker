package com.tripwire.app.enforce

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.MainThread
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Uses shared Android audio focus while media is playing and a block cover is up.
 * On Android 12+ a full gain request lets the system fade out eligible media.
 */
@Singleton
class AudioPause @Inject constructor(@ApplicationContext context: Context) {

    private val audio = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val giveBack = Runnable { abandon() }
    private var request: AudioFocusRequest? = null

    /** Take or regain focus for a covered app with active media. */
    @MainThread
    fun pause() {
        handler.removeCallbacks(giveBack)
        if (request != null || !audio.isMusicActive) return
        val gain = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AudioManager.AUDIOFOCUS_GAIN
        } else {
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
        }
        lateinit var next: AudioFocusRequest
        next = AudioFocusRequest.Builder(gain)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build(),
            )
            .setOnAudioFocusChangeListener({ change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS && request === next) abandon()
            }, handler)
            .build()
        if (runCatching { audio.requestAudioFocus(next) }.getOrNull() == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            request = next
        }
    }

    /** Releases focus so playback can be started again. */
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
