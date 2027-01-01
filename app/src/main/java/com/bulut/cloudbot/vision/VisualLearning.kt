package com.bulut.cloudbot.vision

import android.graphics.Bitmap
import android.content.Context
import com.bulut.cloudbot.automation.AgentBox
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.nio.ByteBuffer

enum class LearningState(val title: String) {
    UNKNOWN("Belirsiz"), RIPE("Olgun / hasada hazır"), GROWING("Büyüyor"),
    EMPTY("Boş"), IDLE("Boşta"), WORKING("Çalışıyor"), READY("Üretim hazır"),
    ICON("Ürün / simge"), OTHER("Diğer")
}
data class LearningLabel(val id: String,val name: String)
data class LearningReview(val snapshot: DebugSnapshot,val region: Region,val proposed: LearningLabel,
                          val state: LearningState,val reason: String,val choices: List<LearningLabel>)
data class LearningDecision(val region: Region,val label: LearningLabel,val state: LearningState,val negative: Boolean)
data class LearnedExample(val label: LearningLabel,val state: LearningState,val negative: Boolean,val digest: String) {
    val reference get() = VisualReference("learned_visual", "${label.id}:${state.name}:${if(negative) "n" else "p"}:$digest")
}
internal const val NEGATIVE_PREFIX = "learn_negative:"
internal const val LEARNED_LIMIT = 512
internal enum class LearningMatch { UNKNOWN, APPROVED, NEGATIVE }

/** Same normalized box maps to a bounded pixel crop; never expands an invalid model box. */
internal fun learningRegion(box: AgentBox?,w: Int,h: Int): Region? {
    if (box == null || !box.valid() || w <= 0 || h <= 0) return null
    val x = (box.x1.toLong()*w/1000).toInt()
    val y = (box.y1.toLong()*h/1000).toInt()
    val right = ((box.x2.toLong()*w+999)/1000).toInt()
    val bottom = ((box.y2.toLong()*h+999)/1000).toInt()
    return Region(x,y,right-x,bottom-y).takeIf { validReferenceCrop(it,w,h) }
}

internal fun learningMatch(examples: List<LearnedExample>, objects: List<SceneObject>,
                           id: String,state: LearningState,region: Region,exactDigest: String? = null): LearningMatch {
    val matches = objects.filter { it.evidence==ObjectEvidence.LOCAL_REFERENCE &&
        it.confidence >= .96 && sameObject(it.bounds,region) }.mapNotNull { obj ->
        examples.firstOrNull { it.reference.id == obj.referenceId }
    } + examples.filter { exactDigest != null && it.digest == exactDigest }
    if (matches.any { (it.negative && it.label.id == id) || (!it.negative && it.label.id != id) })
        return LearningMatch.NEGATIVE
    if (matches.any { !it.negative && it.label.id == id && (state == LearningState.UNKNOWN || it.state == state) })
        return LearningMatch.APPROVED
    return LearningMatch.UNKNOWN
}

/** Exact pixel duplicates can be recognized even if the texture matcher cannot use them. */
internal fun learningDigest(image: Bitmap,r: Region): String {
    require(validReferenceCrop(r,image.width,image.height))
    val pixels=IntArray(r.width*r.height)
    image.getPixels(pixels,0,r.width,r.x,r.y,r.width,r.height)
    val bytes=ByteBuffer.allocate(8+pixels.size*4)
    bytes.putInt(r.width);bytes.putInt(r.height)
    pixels.forEach { bytes.putInt(it) }
    return MessageDigest.getInstance("SHA-256").digest(bytes.array())
        .joinToString("") { (it.toInt() and 255).toString(16).padStart(2,'0') }
}

/** Private, bounded user-authorized examples. Only explicit review callbacks call save.
 * Image and registry are separate; absent files are ignored, and failed writes are rolled back.
 * Existing manual reference files are never overwritten. */
class VisualLearning(private val context: Context, private val store: VisualReferenceStore) {
    private val prefs = context.getSharedPreferences("visual_learning_v1", Context.MODE_PRIVATE)
    @Synchronized fun examples(): List<LearnedExample> {
        val array = JSONArray(prefs.getString("examples","[]") ?: "[]")
        require(array.length() <= LEARNED_LIMIT)
        return (0 until array.length()).map { i ->
            val j = array.getJSONObject(i)
            LearnedExample(LearningLabel(j.getString("id"),j.getString("name")),
                LearningState.valueOf(j.getString("state")),j.getBoolean("negative"),j.getString("digest"))
        }.filter { store.has(it.reference) }
    }
    @Synchronized fun save(image: Bitmap, decision: LearningDecision): Boolean {
        val r = decision.region
        require(validReferenceCrop(r,image.width,image.height))
        require(decision.label.id.matches(Regex("[a-zA-Z0-9_:-]{1,64}")))
        require(decision.label.name.length in 1..120)
        val crop = Bitmap.createBitmap(image,r.x,r.y,r.width,r.height)
        try {
            val digest=learningDigest(image,r)
            val example = LearnedExample(decision.label,decision.state,decision.negative,digest)
            val current = examples()
            if (current.any { it.reference.id == example.reference.id }) return false
            // A new explicit label replaces conflicting positive labels of the exact same pixels.
            // Distinct crops/scale variants are preserved; negative examples of other labels remain.
            val replaced=current.filter { e -> e.digest==digest &&
                ((!e.negative && !example.negative) || e.label.id==example.label.id) }
            val retained=current-replaced.toSet()
            require(retained.size < LEARNED_LIMIT) { "Visual learning memory full" }
            val array = JSONArray()
            (listOf(example)+retained).forEach { e ->
                array.put(JSONObject().put("id",e.label.id).put("name",e.label.name)
                    .put("state",e.state.name).put("negative",e.negative).put("digest",e.digest))
            }
            try {
                store.writeLearned(example.reference,crop,ReferenceCalibration(image.width,image.height))
                check(prefs.edit().putString("examples",array.toString()).commit())
            } catch (e: Throwable) {
                store.delete(example.reference)
                throw e
            }
            replaced.forEach { runCatching { store.delete(it.reference) } }
            return true
        } finally { if (crop !== image) crop.recycle() }
    }
}
