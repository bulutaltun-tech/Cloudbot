package com.bulut.cloudbot.vision

import com.bulut.cloudbot.capture.CaptureGeometry
import java.util.Locale
import java.text.Normalizer
import kotlin.math.abs

enum class ObjectKind { FIELD, CROP, PRODUCT, MACHINE, ANIMAL, DETECTED_UNKNOWN }
enum class ObjectEvidence { FIELD_PATTERN, CATALOG_LABEL, LOCAL_REFERENCE, RF_DETR_CANDIDATE }
enum class FieldState(val title: String) { EMPTY("Boş aday"), PLANTED("Ekili aday"), RIPE("Olgun aday"), UNKNOWN("Durum bilinmiyor") }

/** A location is in screenshot pixels; display center is not an approved tap target.
 * Confidence is an evidence score, never a calibrated probability.
 */
data class SceneObject(
    val kind: ObjectKind, val id: String?, val label: String,
    val bounds: Region, val screenX: Float, val screenY: Float,
    val confidence: Double, val evidence: ObjectEvidence, val scale: Double? = null,
    val referenceId: String? = null, val fieldState: FieldState? = null,
    val detectorClass: String? = null, val detectorClassId: Int? = null
)

data class SceneLabel(val kind: ObjectKind,val id: String,val name: String)

internal fun normalizeSceneLabel(text: String): String =
    Normalizer.normalize(text.trim().replace('_',' ').replace('-',' '),Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).replace('ı','i').replace("i\u0307","i")
        .replace(Regex("\\s+")," ")

/** Whole-label matches only; ambiguous aliases are withheld. No raw OCR text is returned. */
class SceneLexicon(entries: List<Pair<String,SceneLabel>>) {
    private val index = entries.asSequence().filter { it.first.length in 2..100 }
        .groupBy({ normalizeSceneLabel(it.first) },{ it.second })
        .mapValues { (_,labels) -> labels.distinctBy { it.kind to it.id } }
    fun resolve(text: String): SceneLabel? =
        if (text.length in 2..100) index[normalizeSceneLabel(text)]?.singleOrNull() else null
}

internal fun sceneObject(kind: ObjectKind,id: String?,label: String,bounds: Region,
                         geometry: CaptureGeometry,confidence: Double,evidence: ObjectEvidence,
                         scale: Double? = null,referenceId: String? = null): SceneObject? {
    if (!bounds.inside(geometry.imageWidth,geometry.imageHeight) ||
        !confidence.isFinite() || confidence !in 0.0..1.0 ||
        (scale != null && (!scale.isFinite() || scale <= 0))) return null
    val center=geometry.toScreen(bounds.x+(bounds.width-1)/2f,bounds.y+(bounds.height-1)/2f) ?: return null
    return SceneObject(kind,id,label,bounds,center.first,center.second,confidence,evidence,scale,referenceId)
}

internal fun sceneScales(calibration: ReferenceCalibration?,w: Int,h: Int): List<Double> {
    val base=calibration?.takeIf { it.valid() && w>0 && h>0 }?.let {
        val x=w.toDouble()/it.width
        val y=h.toDouble()/it.height
        if (x in .5..2.0 && y in .5..2.0 && abs(x/y-1.0)<=.03) (x+y)/2 else 1.0
    } ?: 1.0
    return listOf(.65,.82,1.0,1.22,1.5).map { (it*base).coerceIn(.5,2.0) }.distinct()
}

internal const val SCENE_REFERENCE_LIMIT = 4
internal fun <T> scenePage(all: List<T>, offset: Int): List<T> =
    if (all.isEmpty()) emptyList() else List(minOf(SCENE_REFERENCE_LIMIT,all.size)) {
        all[((offset.coerceAtLeast(0).toLong()+it)%all.size).toInt()]
    }

/** Field-shaped brown regions are only hypotheses. Isolated decorations are rejected.
 * Repeated similar-sized, nearby non-overlapping patches support a field cluster.
 */
internal fun repeatedFieldPatches(input: List<Region>): List<Region> {
    val patches=input.filter { it.width > 0 && it.height > 0 }.take(384)
    fun similar(a: Region,b: Region): Boolean {
        val dx=abs(a.x+a.width/2.0-b.x-b.width/2.0)
        val dy=abs(a.y+a.height/2.0-b.y-b.height/2.0)
        return !sameObject(a,b) && a.width.toDouble()/b.width in .75..1.34 &&
            a.height.toDouble()/b.height in .75..1.34 &&
            dx <= a.width*3.0 && dy <= a.height*3.0 &&
            (dx >= a.width*.45 || dy >= a.height*.45)
    }
    return patches.filter { a -> patches.count { b -> similar(a,b) } >= 2 }
}

/** Overlapping reference identities are ambiguous, not two verified objects.
 * Label bounds refer to text, so they never suppress physical-image results.
 */
internal fun mergeScene(objects: List<SceneObject>): List<SceneObject> {
    val valid=objects.filter { it.confidence.isFinite() && it.confidence in 0.0..1.0 &&
        (it.evidence != ObjectEvidence.LOCAL_REFERENCE || it.confidence >= .94) }
    val local=valid.filter { it.evidence==ObjectEvidence.LOCAL_REFERENCE && it.id?.startsWith(NEGATIVE_PREFIX)!=true }
    val conflicts=local.filter { a -> local.any { b ->
        (a.kind != b.kind || a.id != b.id) && sameObject(a.bounds,b.bounds)
    } }
    val kept=mutableListOf<SceneObject>()
    valid.filterNot { it in conflicts }.sortedWith(compareByDescending<SceneObject> { it.confidence }
        .thenBy { it.bounds.y }.thenBy { it.bounds.x }).forEach { obj ->
        if (kept.none { it.evidence==obj.evidence && it.id==obj.id &&
            it.kind==obj.kind && it.detectorClass==obj.detectorClass && sameObject(it.bounds,obj.bounds) }) kept.add(obj)
    }
    return kept.take(384)
}

data class SceneVisionResult(val objects: List<SceneObject>,val elapsedMs: Long,
                             val failure: VisionFailure? = null)
data class SceneResult(val objects: List<SceneObject>,val elapsedMs: Long,
                       val scannedReferences: Int,val availableReferences: Int,
                       val visualFailure: VisionFailure? = null,val ocrFailure: VisionFailure? = null,
                       val debug: DebugSnapshot? = null)


