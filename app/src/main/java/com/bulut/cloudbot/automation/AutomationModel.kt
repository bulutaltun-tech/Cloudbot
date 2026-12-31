package com.bulut.cloudbot.automation

import com.bulut.cloudbot.vision.VisionMatch

/** Only user-confirmed, local visual rules are eligible for action. */
data class VisualRule(val trigger: String, val outcome: String, val priority: Int = 1) {
    init {
        require(trigger.matches(Regex("[a-f0-9]{64}")) && outcome.matches(Regex("[a-f0-9]{64}")))
        require(trigger != outcome && priority in 1..5)
    }
    val id get() = "$trigger:$outcome"
}

data class ScreenState(val matches: Map<String, VisionMatch?>, val capturedAt: Long) {
    fun match(id: String): VisionMatch? = matches[id]?.takeIf {
        it.shapeScore in .94..1.0 && it.hsvScore in .95..1.0 &&
            it.screenX.isFinite() && it.screenY.isFinite() && it.bounds.width > 0 && it.bounds.height > 0 &&
            it.bounds.x >= 0 && it.bounds.y >= 0 && it.scale.isFinite() && it.scale > 0
    }
}

data class Experience(val succeeded: Int = 0, val failed: Int = 0)

/** Future INT8 inference can rank these bounded features only; it cannot generate gestures. */
fun interface RuleRanker {
    fun score(rule: VisualRule, confidence: Double, experience: Experience): Double
}

class DecisionEngine(private val ranker: RuleRanker = RuleRanker { rule, confidence, history ->
    rule.priority + confidence + (history.succeeded - history.failed).coerceIn(-10,10) * .01
}) {
    fun choose(rules: List<VisualRule>, screen: ScreenState, history: (String) -> Experience): VisualRule? =
        rules.filter { rule ->
            screen.matches.containsKey(rule.trigger) && screen.matches.containsKey(rule.outcome) &&
                screen.match(rule.trigger) != null && screen.matches[rule.outcome] == null
        }.mapNotNull { rule ->
            val m = screen.match(rule.trigger) ?: return@mapNotNull null
            val score = ranker.score(rule,minOf(m.shapeScore,m.hsvScore),history(rule.id))
            if (score.isFinite()) rule to score else null
        }.sortedWith(compareByDescending<Pair<VisualRule,Double>> { it.second }.thenBy { it.first.id })
         .firstOrNull()?.first

    /** A second distinct observation must place the same unique trigger at a stable
     * location, with the outcome still absent, before any automated touch. */
    fun stableTrigger(rule: VisualRule, before: ScreenState, after: ScreenState): VisionMatch? {
        if (after.capturedAt <= before.capturedAt || !before.matches.containsKey(rule.outcome) ||
            before.matches[rule.outcome] != null || !after.matches.containsKey(rule.outcome) ||
            after.matches[rule.outcome] != null) return null
        val a=before.match(rule.trigger) ?: return null
        val b=after.match(rule.trigger) ?: return null
        if (!com.bulut.cloudbot.vision.sameObject(a.bounds,b.bounds) ||
            kotlin.math.abs(a.screenX-b.screenX) > minOf(a.bounds.width,b.bounds.width)*.15 ||
            kotlin.math.abs(a.screenY-b.screenY) > minOf(a.bounds.height,b.bounds.height)*.15) return null
        return b
    }

    fun verified(rule: VisualRule, after: ScreenState): Boolean =
        after.matches.containsKey(rule.trigger) && after.matches[rule.trigger] == null &&
            after.match(rule.outcome) != null
}

/** Stops on ambiguity, failure, stale observations, or finite session budget. */
object RecoveryPolicy {
    const val MAX_RULES = 2
    const val MAX_ACTIONS = 10
    const val MAX_AGE_MS = 3500L
    const val SETTLE_MS = 1200L
    const val CYCLE_DELAY_MS = 2000L
    const val BATCH_TIMEOUT_MS = 15000L
    fun fresh(now: Long, capturedAt: Long): Boolean = now >= capturedAt && now-capturedAt <= MAX_AGE_MS
}
