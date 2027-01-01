package com.bulut.cloudbot.automation

/** A drag must change both a distinct tool and the specific crop; pixel change alone
 * is not semantic confirmation. The caller also requires a verified example. */
internal object HarvestTransitionGate {
    fun distinct(source:AgentBox,crop:AgentBox,toolDifference:Double,cropDifference:Double):Boolean =
        PickerGate.valid(source,crop,toolDifference) && cropDifference.isFinite() && cropDifference>=8.0 &&
            crop.x2-crop.x1<=180 && crop.y2-crop.y1<=220
}
