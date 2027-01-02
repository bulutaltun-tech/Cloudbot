package com.bulut.cloudbot.automation

internal data class WorldState(val task:FarmTask,val observedAt:Long,val fingerprint:IntArray,
    val candidates:Int,val learned:Boolean,val ripe:Boolean,val stockKnown:Int,
    val objects:List<TrackedObservation> = emptyList(),
    val stock:Map<String,com.bulut.cloudbot.knowledge.InventoryObservation> = emptyMap(),
    val sceneChanged:Boolean=true,val builtin:Boolean=false)
internal object TransitionGate {
    fun distinct(scene:Double,target:Double)=scene.isFinite() && target.isFinite() && scene>=1.5 && target>=8.0
    fun matchesResult(scene:Double,source:Double,dest:Double)=scene in 0.0..4.0 && source in 0.0..5.0 && dest in 0.0..5.0
}
