package com.tripwire.app.data.rules

import androidx.datastore.core.DataStore
import com.tripwire.app.core.rules.ChangeGate
import com.tripwire.app.core.rules.Edit
import com.tripwire.app.core.rules.TripwireState
import com.tripwire.app.core.time.TimeSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.time.ZonedDateTime
import javax.inject.Inject
import javax.inject.Singleton

/** Single source of truth for the user's rules and settings. */
@Singleton
class RulesRepository @Inject constructor(
    private val store: DataStore<RulesDocument>,
    private val time: TimeSource,
) {
    /** The stored state. Call [current] for the state with due changes applied. */
    val state: Flow<TripwireState> = store.data.map { it.toDomain() }.distinctUntilChanged()

    /** The current state, applying (and saving) any pending changes that are due. */
    suspend fun current(): TripwireState {
        var result = TripwireState()
        store.updateData { doc ->
            val stored = doc.toDomain()
            val applied = ChangeGate.applyDue(stored, time.now())
            result = applied
            if (applied === stored) doc else applied.toDocument()
        }
        return result
    }

    /** Applies an edit built from the current state and saves it. */
    suspend fun edit(change: (state: TripwireState, now: ZonedDateTime) -> Edit): Edit {
        var result: Edit? = null
        store.updateData { doc ->
            val now = time.now()
            val before = ChangeGate.applyDue(doc.toDomain(), now)
            val edit = change(before, now).let { it.copy(state = ChangeGate.trackLimitStarts(before, it.state, now)) }
            result = edit
            edit.state.toDocument()
        }
        return checkNotNull(result)
    }
}
