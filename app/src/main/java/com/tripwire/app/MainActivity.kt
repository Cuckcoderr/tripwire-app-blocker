package com.tripwire.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tripwire.app.core.rules.TripwireState
import com.tripwire.app.data.rules.RulesRepository
import com.tripwire.app.service.WatchService
import com.tripwire.app.system.Permissions
import com.tripwire.app.ui.TripwireNavHost
import com.tripwire.app.ui.onboarding.OnboardingScreen
import com.tripwire.app.ui.theme.TripwireTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var rules: RulesRepository

    /** Onboarding shows on first launch and whenever a required permission is missing. */
    private var showOnboarding by mutableStateOf(true)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val state by rules.state.collectAsStateWithLifecycle(TripwireState())
            TripwireTheme(mode = state.theme) {
                if (showOnboarding) {
                    OnboardingScreen(onContinue = ::finishOnboarding)
                } else {
                    TripwireNavHost()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        showOnboarding = !prefs.getBoolean(KEY_ONBOARDED, false) || !Permissions.hasRequired(this)
        if (Permissions.hasRequired(this)) WatchService.start(this)
    }

    private fun finishOnboarding() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit { putBoolean(KEY_ONBOARDED, true) }
        showOnboarding = false
        WatchService.start(this)
    }

    private companion object {
        const val PREFS = "app"
        const val KEY_ONBOARDED = "onboarded"
    }
}
