package com.bulut.cloudbot.automation

import com.bulut.cloudbot.knowledge.InventoryAssessment
import com.bulut.cloudbot.knowledge.InventoryObservation
import com.bulut.cloudbot.vision.SceneObject
import com.bulut.cloudbot.vision.sameObject

/** No frame ownership: retain only bounded object observations and fresh catalog stock.
 * Tracking aids planning, never authorizes a gesture. */
internal data class TrackedObservation(val id:Long,val candidate:SceneObject,val sightings:Int)
internal class WorldTracker {
    private var tracks=emptyList<TrackedObservation>()
    private var previous:IntArray?=null
    private var nextId=1L
    fun reset(){tracks=emptyList();previous=null;nextId=1}
    fun observe(task:FarmTask,now:Long,fingerprint:IntArray,objects:List<SceneObject>,
                inventory:Map<String,InventoryObservation>,learned:Boolean,ripe:Boolean,builtin:Boolean=false):WorldState {
        val changed=previous?.let { AgentFingerprint.difference(it,fingerprint)>2.0 } ?: true
        val remaining=tracks.toMutableList()
        tracks=objects.take(384).map { candidate ->
            val matches=remaining.filter { old -> old.candidate.kind==candidate.kind &&
                old.candidate.id==candidate.id && old.candidate.evidence==candidate.evidence &&
                sameObject(old.candidate.bounds,candidate.bounds) }
            val old=matches.singleOrNull()
            if(old!=null) { remaining.remove(old);TrackedObservation(old.id,candidate,(old.sightings+1).coerceAtMost(100)) }
            else TrackedObservation(nextId++,candidate,1)
        }
        previous=fingerprint.copyOf()
        val stock=inventory.filterValues { now>=it.observedAt && now-it.observedAt<=InventoryAssessment.MAX_AGE_MS }
        return WorldState(task,now,fingerprint,tracks.size,learned,ripe,stock.size,tracks,stock,changed,builtin)
    }
}
