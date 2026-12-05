package com.tripwire.app.core.rules

import com.tripwire.app.core.policy.AppGroup

/** A saved set of apps and duration for starting a manual block. */
data class FocusPreset(
    val id: String,
    val name: String,
    val minutes: Int,
    val apps: Set<String>,
    val groupIds: Set<String>,
) {
    fun appsIn(groups: List<AppGroup>): Set<String> =
        apps + groups.filter { it.id in groupIds }.flatMap { it.apps }
}
