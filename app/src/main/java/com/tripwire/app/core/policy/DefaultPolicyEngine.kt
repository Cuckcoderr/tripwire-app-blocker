package com.tripwire.app.core.policy

import java.time.ZonedDateTime
import javax.inject.Inject

/**
 * Collects every active reason to block an app (used-up limits, scheduled blocks, manual
 * blocks). If there is at least one, the app is blocked until the reason that ends last.
 */
class DefaultPolicyEngine @Inject constructor() : PolicyEngine {

    override fun decide(rules: Rules, usage: UsageSnapshot, pkg: String, now: ZonedDateTime): BlockDecision {
        val individual = LimitEvaluator.evaluate(rules.limitsFor(pkg), usage, rules, now)
        val budgets = rules.sharedGroupsFor(pkg).map { group ->
            val total = usage.sharedUsage[group.id]
            LimitEvaluator.evaluate(
                AppLimits(hourlyMin = group.sharedBudget.hourlyMin, dailyMin = group.sharedBudget.dailyMin),
                UsageSnapshot(pkg, total?.msThisHour ?: 0, total?.msToday ?: 0, 0),
                rules,
                now,
                groupName = group.name,
            )
        }
        val limits = listOf(individual) + budgets
        val reasons = limits.flatMap { it.reasons } + ScheduleEvaluator.activeBlocks(rules, pkg, now)

        // The page shows the reason that ends last; on a tie the first listed wins
        // (individual limits, shared budgets, scheduled blocks, then manual blocks).
        reasons.maxByOrNull { it.until.toInstant() }?.let { latest ->
            return BlockDecision.Blocked(latest.reason, latest.until)
        }

        val firstToRunOut = limits.mapNotNull { limit -> limit.runsOutAt?.let { it to limit.tightest } }
            .minByOrNull { it.first.toInstant() }
        val nextCheckAt = listOfNotNull(firstToRunOut?.first, ScheduleEvaluator.nextStart(rules, pkg, now))
            .minByOrNull { it.toInstant() }
        return BlockDecision.Allowed(firstToRunOut?.second ?: individual.tightest, nextCheckAt)
    }
}
