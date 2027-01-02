package com.bulut.cloudbot.automation

import java.util.Locale

/** Stable action categories for plans and existing taught behavior records; not a scheduled task list. */
enum class FarmTask(val group:String,val title:String,val goal:FarmGoal,val cues:List<String> = emptyList()) {
    HARVEST("Tarım","Olgun ekinleri hasat et",FarmGoal.HARVEST),
    PLANT("Tarım","Boş tarlaları ek",FarmGoal.PLANT,listOf("field","seed","crop")),
    ORCHARD("Tarım","Ağaçlardan meyve topla",FarmGoal.COLLECT,listOf("tree","orchard")),
    BUSH("Tarım","Çalılardan meyve topla",FarmGoal.COLLECT,listOf("bush")),
    FEED("Hayvancılık","Çiftlik hayvanlarını besle",FarmGoal.FEED,listOf("cow","chicken","sheep","pig","goat","farm animal","feed trough")),
    ANIMAL_COLLECT("Hayvancılık","Hayvansal ürünleri topla",FarmGoal.COLLECT,listOf("cow","chicken","sheep","pig","goat","milk","egg","wool","bacon")),
    PET_FEED("Hayvancılık","Evcil hayvanları besle",FarmGoal.FEED,listOf("pet","dog","cat","horse","rabbit","donkey","puppy","kitten")),
    FEED_MILL("Hayvancılık","Yem üret",FarmGoal.PRODUCE,listOf("feed mill","animal feed")),
    MACHINE_COLLECT("Üretim","Makinelerden ürün topla",FarmGoal.COLLECT,listOf("machine","production","bakery","oven","mill")),
    PRODUCE("Üretim","Üretim başlat",FarmGoal.PRODUCE,listOf("machine","recipe","production","bakery","oven")),
    QUEUE("Üretim","Üretim sırasını doldur",FarmGoal.PRODUCE,listOf("queue","slot")),
    TRUCK("Ticaret ve sevkiyat","Kamyon siparişlerini tamamla",FarmGoal.ORDER,listOf("truck")),
    BOAT_CRATE("Ticaret ve sevkiyat","Gemi kasalarını doldur",FarmGoal.ORDER,listOf("boat crate","ship crate","boat box","cargo crate")),
    BOAT_SEND("Ticaret ve sevkiyat","Gemiyi gönder",FarmGoal.ORDER,listOf("send boat","send ship","depart boat","boat departure")),
    SHOP("Ticaret ve sevkiyat","Yol kenarı dükkânında satış yap",FarmGoal.SELL,listOf("roadside","shop")),
    VISITOR_SELL("Ticaret ve sevkiyat","Ziyaretçilere ürün sat",FarmGoal.SELL,listOf("visitor")),
    FISH("Balıkçılık","Balık tut",FarmGoal.FISH,listOf("fish","fishing","lure")),
    LURE("Balıkçılık","Olta yemi üret",FarmGoal.PRODUCE,listOf("lure","tackle")),
    LOBSTER("Balıkçılık","Istakoz topla",FarmGoal.COLLECT,listOf("lobster")),
    DUCK("Balıkçılık","Ördek tüyü topla",FarmGoal.COLLECT,listOf("duck","feather")),
    TOWN_ARRIVE("Kasaba","Ziyaretçileri karşıla",FarmGoal.TOWN,listOf("train","station","arrive")),
    TOWN_SERVE("Kasaba","Ziyaretçilere hizmet et",FarmGoal.TOWN,listOf("serve","town building","service")),
    TOWN_REWARD("Kasaba","Kasaba ödüllerini topla",FarmGoal.TOWN,listOf("town reward","visitor reward")),
    DERBY("Etkinlikler","Derbi görevlerini yap",FarmGoal.EVENT,listOf("derby")),
    EVENT("Etkinlikler","Etkinlik görevlerini yap",FarmGoal.EVENT,listOf("event")),
    FREE_REWARD("Etkinlikler","Ücretsiz ödülleri topla",FarmGoal.EVENT,listOf("free reward","free gift")),
    STOCK_AUDIT("Stok","Depo ve silo ekranını kontrol et",FarmGoal.STOCK,listOf("barn","silo","stock")),
    RESTOCK("Stok","Altınla gerekli malzeme al",FarmGoal.BUY,listOf("coin restock")),
    EXPLORE("Keşif","Güvenli ekran keşfi",FarmGoal.NAVIGATE);
}

internal object TaskPolicy {
    private fun contains(text:String,cue:String):Boolean =
        Regex("(?<![a-z0-9])"+Regex.escape(cue)+"(?![a-z0-9])").containsMatchIn(text)
    fun intermediate(plan:AgentPlan):Boolean = plan.gesture=="TAP" &&
        Regex("(?i)\\b(open|opens|opened|picker|menu|dialog|select|selected)\\b").containsMatchIn(plan.expected)
    fun permits(task:FarmTask,plan:AgentPlan,kind:String?,pickerVerified:Boolean):Boolean {
        if(plan.goal==FarmGoal.WAIT) return true
        if(plan.goal!=task.goal) return false
        if(task==FarmTask.RESTOCK) return plan.purchase!=null && plan.targetLimits() && kind!=null && kind!="machine"
        if(task==FarmTask.EXPLORE) return Navigation.permits(plan)
        if(task==FarmTask.HARVEST) return (kind=="crop" || (plan.item.isBlank() &&
            (plan.evidence=="unidentified ripe field" && plan.expected=="open field picker probe" ||
                pickerVerified && plan.evidence=="visible sickle" && plan.destinationEvidence=="selected field"))) &&
            if(pickerVerified) plan.gesture=="DRAG" else plan.gesture=="TAP"
        val text=(plan.evidence+" "+plan.destinationEvidence+" "+plan.expected).lowercase(Locale.ROOT)
        if(task.cues.none { contains(text,it) }) return false
        // Preserve the scope of an individual observed action.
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

internal enum class ActionStage { PLAN, REVIEW, CONFIRM, ACTION_PENDING, PICKER_VERIFIED, FOLLOWUP, VERIFIED, WAIT, REJECTED, INTERRUPTED }

internal object ActionTiming {
    const val CONFIRM_RETRY_MS=12_000L
    const val LONG_RETRY_MS=120_000L
    const val SUCCESS_MS=8_000L
    const val HARVEST_SUCCESS_MS=1_500L
}
