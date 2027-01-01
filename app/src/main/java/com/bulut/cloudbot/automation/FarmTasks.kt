package com.bulut.cloudbot.automation

import android.content.Context
import java.util.Locale

/** A user-selected task is narrower than the model's broad goal enum. */
enum class FarmTask(val group:String,val title:String,val goal:FarmGoal,val instruction:String,val cues:List<String> = emptyList()) {
    HARVEST("Tarım","Olgun ekinleri hasat et",FarmGoal.HARVEST,"Harvest a single ripe field crop"),
    PLANT("Tarım","Boş tarlaları ek",FarmGoal.PLANT,"Plant a visible empty field",listOf("field","seed","crop")),
    ORCHARD("Tarım","Ağaçlardan meyve topla",FarmGoal.COLLECT,"Collect ripe fruit from a visible tree",listOf("tree","orchard")),
    BUSH("Tarım","Çalılardan meyve topla",FarmGoal.COLLECT,"Collect ripe fruit from a visible bush",listOf("bush")),
    FEED("Hayvancılık","Çiftlik hayvanlarını besle",FarmGoal.FEED,"Feed a farm animal, not a pet",listOf("cow","chicken","sheep","pig","goat","farm animal","feed trough")),
    ANIMAL_COLLECT("Hayvancılık","Hayvansal ürünleri topla",FarmGoal.COLLECT,"Collect a visible farm animal product",listOf("cow","chicken","sheep","pig","goat","milk","egg","wool","bacon")),
    PET_FEED("Hayvancılık","Evcil hayvanları besle",FarmGoal.FEED,"Feed a visible pet",listOf("pet","dog","cat","horse","rabbit","donkey","puppy","kitten")),
    FEED_MILL("Hayvancılık","Yem üret",FarmGoal.PRODUCE,"Produce animal feed at a feed mill",listOf("feed mill","animal feed")),
    MACHINE_COLLECT("Üretim","Makinelerden ürün topla",FarmGoal.COLLECT,"Collect a finished product from a production machine",listOf("machine","production","bakery","oven","mill")),
    PRODUCE("Üretim","Üretim başlat",FarmGoal.PRODUCE,"Start a visible machine recipe other than animal feed",listOf("machine","recipe","production","bakery","oven")),
    QUEUE("Üretim","Üretim sırasını doldur",FarmGoal.PRODUCE,"Fill an existing free production queue slot without buying slots",listOf("queue","slot")),
    TRUCK("Ticaret ve sevkiyat","Kamyon siparişlerini tamamla",FarmGoal.ORDER,"Complete a visible truck order, not a boat crate",listOf("truck")),
    BOAT_CRATE("Ticaret ve sevkiyat","Gemi kasalarını doldur",FarmGoal.ORDER,"Fill a visible boat crate; do not send the boat",listOf("boat crate","ship crate","boat box","cargo crate")),
    BOAT_SEND("Ticaret ve sevkiyat","Gemiyi gönder",FarmGoal.ORDER,"Send a ready boat only",listOf("send boat","send ship","depart boat","boat departure")),
    SHOP("Ticaret ve sevkiyat","Yol kenarı dükkânında satış yap",FarmGoal.SELL,"Sell in a visible roadside shop, not to visitors",listOf("roadside","shop")),
    VISITOR_SELL("Ticaret ve sevkiyat","Ziyaretçilere ürün sat",FarmGoal.SELL,"Sell to a visible farm visitor, not the shop",listOf("visitor")),
    FISH("Balıkçılık","Balık tut",FarmGoal.FISH,"Fish at a visible fishing spot",listOf("fish","fishing","lure")),
    LURE("Balıkçılık","Olta yemi üret",FarmGoal.PRODUCE,"Make a fishing lure at the lure workbench",listOf("lure","tackle")),
    LOBSTER("Balıkçılık","Istakoz topla",FarmGoal.COLLECT,"Collect a ready lobster",listOf("lobster")),
    DUCK("Balıkçılık","Ördek tüyü topla",FarmGoal.COLLECT,"Collect a ready duck feather",listOf("duck","feather")),
    TOWN_ARRIVE("Kasaba","Ziyaretçileri karşıla",FarmGoal.TOWN,"Receive a visible train visitor",listOf("train","station","arrive")),
    TOWN_SERVE("Kasaba","Ziyaretçilere hizmet et",FarmGoal.TOWN,"Serve a visible town visitor in a building",listOf("serve","town building","service")),
    TOWN_REWARD("Kasaba","Kasaba ödüllerini topla",FarmGoal.TOWN,"Collect completed town visitor rewards",listOf("town reward","visitor reward")),
    DERBY("Etkinlikler","Derbi görevlerini yap",FarmGoal.EVENT,"Handle visible derby tasks",listOf("derby")),
    EVENT("Etkinlikler","Etkinlik görevlerini yap",FarmGoal.EVENT,"Handle a visible non-derby event",listOf("event")),
    FREE_REWARD("Etkinlikler","Ücretsiz ödülleri topla",FarmGoal.EVENT,"Claim an explicitly free visible reward without spending currency",listOf("free reward","free gift")),
    STOCK_AUDIT("Stok","Depo ve silo ekranını kontrol et",FarmGoal.STOCK,"Inspect the visible barn or silo stock screen without buying, selling or deleting",listOf("barn","silo","stock"));
}

internal object TaskPolicy {
    private fun contains(text:String,cue:String):Boolean =
        Regex("(?<![a-z0-9])"+Regex.escape(cue)+"(?![a-z0-9])").containsMatchIn(text)
    fun intermediate(plan:AgentPlan):Boolean = plan.gesture=="TAP" &&
        Regex("(?i)\\b(open|opens|opened|picker|menu|dialog|select|selected)\\b").containsMatchIn(plan.expected)
    fun permits(task:FarmTask,plan:AgentPlan,kind:String?,pickerVerified:Boolean):Boolean {
        if(plan.goal==FarmGoal.WAIT) return true
        if(plan.goal!=task.goal) return false
        if(task==FarmTask.HARVEST) return kind=="crop" &&
            if(pickerVerified) plan.gesture=="DRAG" else plan.gesture=="TAP"
        val text=(plan.evidence+" "+plan.destinationEvidence+" "+plan.expected).lowercase(Locale.ROOT)
        if(task.cues.none { contains(text,it) }) return false
        // Never let adjacent checkbox choices silently substitute for the active task.
        val forbidden=when(task) {
            FarmTask.TRUCK -> listOf("boat","ship","crate")
            FarmTask.BOAT_CRATE -> listOf("truck","send boat","send ship","depart")
            FarmTask.BOAT_SEND -> listOf("truck","fill crate","fill boat crate","fill ship crate")
            FarmTask.SHOP -> listOf("visitor")
            FarmTask.VISITOR_SELL -> listOf("roadside","shop")
            FarmTask.FEED -> listOf("pet","dog","cat","horse","rabbit")
            FarmTask.PRODUCE -> listOf("feed mill","animal feed","lure","queue")
            FarmTask.EVENT -> listOf("derby","free reward","free gift")
            FarmTask.ORCHARD -> listOf("bush")
            FarmTask.BUSH -> listOf("tree")
            else -> emptyList()
        }
        return forbidden.none { contains(text,it) }
    }
}

enum class TaskStage { READY, PLAN, REVIEW, CONFIRM, ACTION_PENDING, PICKER_VERIFIED, FOLLOWUP, VERIFIED, WAIT, REJECTED, INTERRUPTED }

data class TaskProgress(val stage:TaskStage,val nextAt:Long)

/** No persisted gestures or coordinates. A restart requires a fresh user-started session. */
class TaskStore(context:Context) {
    private val prefs=context.getSharedPreferences("farm_task_queue_v1",Context.MODE_PRIVATE)
    fun selected():Set<FarmTask> = FarmTask.entries.filter { it.name in prefs.getStringSet("selected",emptySet()).orEmpty() }.toSet()
    fun saveSelection(tasks:Set<FarmTask>) {
        prefs.edit().putStringSet("selected",tasks.map { it.name }.toSet()).apply()
    }
    fun progress(task:FarmTask):TaskProgress {
        val stage=runCatching { TaskStage.valueOf(prefs.getString("stage_"+task.name,"READY") ?: "READY") }.getOrDefault(TaskStage.READY)
        return TaskProgress(stage,prefs.getLong("next_"+task.name,0))
    }
    fun record(task:FarmTask,stage:TaskStage,nextAt:Long=0) {
        prefs.edit().putString("stage_"+task.name,stage.name).putLong("next_"+task.name,nextAt).apply()
    }
    fun next(now:Long):FarmTask? {
        val chosen=selected()
        val order=FarmTask.entries
        val cursor=prefs.getInt("cursor",0).coerceIn(0,order.lastIndex)
        val next=(order.indices).asSequence().map { order[(cursor+it)%order.size] }.firstOrNull {
            it in chosen && TaskTiming.ready(now,progress(it).nextAt)
        } ?: return null
        prefs.edit().putInt("cursor",(next.ordinal+1)%order.size).apply()
        return next
    }
    fun resetInterrupted() {
        val editor=prefs.edit()
        FarmTask.entries.forEach { task ->
            if(progress(task).stage in setOf(TaskStage.PLAN,TaskStage.REVIEW,TaskStage.CONFIRM,TaskStage.ACTION_PENDING,TaskStage.PICKER_VERIFIED,TaskStage.FOLLOWUP))
                editor.putString("stage_"+task.name,TaskStage.INTERRUPTED.name).putLong("next_"+task.name,0)
        }
        editor.apply()
    }
}

internal object TaskTiming {
    const val WAIT_MS=45_000L
    const val REJECT_MS=20_000L
    const val SUCCESS_MS=8_000L
    const val HARVEST_SUCCESS_MS=1_500L
    const val SAME_SCENE_MS=60_000L
    fun ready(now:Long,nextAt:Long):Boolean = nextAt<=now || nextAt-now>120_000L
    fun suppressSameScene(now:Long,previousAt:Long,difference:Double):Boolean =
        now>=previousAt && now-previousAt<SAME_SCENE_MS && difference<=2.0
}


