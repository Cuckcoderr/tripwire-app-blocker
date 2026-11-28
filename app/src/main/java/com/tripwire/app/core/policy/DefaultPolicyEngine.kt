package com.tripwire.app.core.policy

import java.time.ZonedDateTime
import javax.inject.Inject

/**
 * Collects every active reason to block an app (used-up limits, scheduled blocks, manual
 * blocks). If there is at least one, the app is blocked until the reason that ends last.
 */
class DefaultPolicyEngine @Inject constructor() : PolicyEngine {

    override fun decide(rules: Rules, usage: UsageSnapshot, pkg: String, now: ZonedDateTime): BlockDecision {
        val limits = LimitEvaluator.evaluate(rules.limitsFor(pkg), usage, rules, now)
        val reasons = limits.reasons + ScheduleEvaluator.activeBlocks(rules, pkg, now)

        // The page shows the reason that ends last; on a tie the first listed wins
        // (hourly, daily, opens, scheduled, manual).
        reasons.maxByOrNull { it.until.toInstant() }?.let { latest ->
            return BlockDecision.Blocked(latest.reason, latest.until)
        }

        val nextCheckAt = listOfNotNull(limits.runsOutAt, ScheduleEvaluator.nextStart(rules, pkg, now))
            .minByOrNull { it.toInstant() }
        return BlockDecision.Allowed(limits.tightest, nextCheckAt)
    }
}
