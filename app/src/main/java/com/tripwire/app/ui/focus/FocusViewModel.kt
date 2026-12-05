package com.tripwire.app.ui.focus

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tripwire.app.core.rules.ChangeGate
import com.tripwire.app.core.rules.Edit
import com.tripwire.app.core.rules.FocusPreset
import com.tripwire.app.data.rules.RulesRepository
import com.tripwire.app.system.AppInfo
import com.tripwire.app.system.InstalledApps
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class FocusViewModel @Inject constructor(
    private val rules: RulesRepository,
    private val installed: InstalledApps,
) : ViewModel() {
    val state = rules.state.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    suspend fun blockableApps(): List<AppInfo> = installed.blockable()

    suspend fun save(preset: FocusPreset) {
        rules.edit { state, _ ->
            val index = state.focusPresets.indexOfFirst { it.id == preset.id }
            val presets = if (index == -1) state.focusPresets + preset else {
                state.focusPresets.toMutableList().apply { set(index, preset) }
            }
            Edit(state.copy(focusPresets = presets), null)
        }
    }

    suspend fun delete(id: String) {
        rules.edit { state, _ ->
            Edit(state.copy(focusPresets = state.focusPresets.filterNot { it.id == id }), null)
        }
    }

    suspend fun start(id: String): Boolean {
        val available = blockableApps().mapTo(mutableSetOf()) { it.pkg }
        val blockId = UUID.randomUUID().toString()
        val result = rules.edit { state, now ->
            val preset = state.focusPresets.firstOrNull { it.id == id } ?: return@edit Edit(state, null)
            ChangeGate.startManualBlock(
                state = state,
                id = blockId,
                apps = preset.appsIn(state.rules.groups).intersect(available),
                minutes = preset.minutes,
                now = now,
                label = preset.name,
            )
        }
        return result.state.rules.manualBlocks.any { it.id == blockId }
    }
}
