package com.bulut.cloudbot.vision

import org.junit.Assert.*
import org.junit.Test
import com.bulut.cloudbot.capture.CaptureGeometry
import kotlin.math.abs

class HudAndFieldTest {
    @Test fun hudSeparatesObservedCountersAtTwoResolutions() {
        for (scale in listOf(1,2)) {
            val rois=hudRegions(1100*scale,498*scale)
            fun t(s: String,x: Int,y: Int,w: Int,h: Int)=HudToken(s,Region(x*scale,y*scale,w*scale,h*scale))
            val tokens=listOf(t("352",914,16,35,22),t("227",955,16,37,22),
                t("34",966,51,26,22),t("72",34,21,23,23),t("425",955,102,35,23),
                t("4",1080,20,17,23),t("99",904,432,20,21))
            val readings=rois.mapValues { (kind,roi) -> readHud(kind,roi,tokens)?.value }
            assertEquals(mapOf(HudKind.GOLD to 352227L,HudKind.DIAMOND to 34L,
                HudKind.LEVEL to 72L,HudKind.EVENT to 425L),readings)
        }
    }
    @Test fun ambiguousOrMissingCountersAreNotZero() {
        val roi=Region(0,0,180,40)
        fun t(s: String,x: Int,y: Int)=HudToken(s,Region(x,y,30,20))
        assertNull(readHud(HudKind.GOLD,roi,listOf(t("34",105,10),t("72",140,10))))
        assertNull(readHud(HudKind.GOLD,roi,listOf(t("12",105,10),t("345",140,20))))
        assertNull(readHud(HudKind.GOLD,roi,emptyList()))
        assertEquals(1234567L,readHud(HudKind.GOLD,roi,listOf(t("1.234.567",145,10)))?.value)
        assertTrue(hudRegions(500,1000).isEmpty())
    }
    @Test fun clippedDigitsAreNeverConfirmedAsPartialNumbers() {
        val roi=Region(0,0,180,40)
        assertNull(readHud(HudKind.GOLD,roi,listOf(HudToken("227",Region(150,10,30,20)))))
        assertNull(readHud(HudKind.GOLD,roi,listOf(HudToken("3",Region(-3,10,8,20)),
            HudToken("227",Region(145,10,30,20)))))
    }
    @Test fun hundredAdjacentDiamondCellsRemainSeparate() {
        val w=420; val h=280; val tw=32; val th=20
        val mask=ByteArray(w*h)
        val all=(0 until 10).flatMap { row -> (0 until 10).map { col ->
            Region(160+(col-row)*tw/2,20+(col+row)*th/2,tw,th)
        }}
        for (b in all) for (y in 0 until th) for (x in 0 until tw) {
            if (abs((x+.5)/tw-.5)+abs((y+.5)/th-.5)<=.5)
                mask[(b.y+y)*w+b.x+x]=255.toByte()
        }
        val split=splitFieldMask(mask,w,h,listOf(all[0],all[1],all[10]))
        assertEquals(all.toSet(),split.toSet())
        val g=CaptureGeometry(0,0,w,h,w,h)
        val candidates=split.map { sceneObject(ObjectKind.FIELD,null,"field",it,g,.55,ObjectEvidence.FIELD_PATTERN)!! }
        assertEquals(100,mergeScene(candidates).size)
        assertTrue(splitFieldMask(mask,w,h,listOf(all[0])).isEmpty())
    }
}
