package com.bulut.cloudbot.vision

import com.bulut.cloudbot.automation.AgentBox
import org.junit.Assert.*
import org.junit.Test

class YoloOutputTest {
    private val labels=listOf("ripe_wheat","tool_foice","empty_field","unsafe_ui")
    private fun head()=Array(4+labels.size) { FloatArray(YoloOutput.ANCHORS) }
    private fun hit(a:Array<FloatArray>, i:Int, x:Float,y:Float,w:Float,h:Float,cls:Int,p:Float) {
        a[0][i]=x;a[1][i]=y;a[2][i]=w;a[3][i]=h;a[4+cls][i]=p
    }
    @Test fun landscapeLetterboxMapsBackToOriginal() {
        val a=head();hit(a,0,320f,320f,64f,32f,0,.95f)
        val result=YoloOutput.decode(a,labels,2400,1200).single()
        assertEquals("ripe_wheat",result.label)
        assertEquals(AgentBox(450,450,550,550),result.box)
    }
    @Test fun duplicateAndLowConfidenceSuppressed() {
        val a=head();hit(a,0,320f,320f,64f,64f,0,.95f);hit(a,1,320f,320f,64f,64f,0,.90f);hit(a,2,420f,320f,64f,64f,0,.50f)
        assertEquals(1,YoloOutput.decode(a,labels,640,640).size)
    }
    @Test fun paddedBoxDoesNotBecomeTarget() {
        val a=head();hit(a,0,320f,140f,64f,64f,0,.95f)
        assertTrue(YoloOutput.decode(a,labels,2400,1200).isEmpty())
    }
    @Test fun unsafeScoreVetoesEvenWhenAnotherClassWins() {
        val a=head();hit(a,0,320f,320f,64f,64f,0,.95f);a[7][0]=.40f
        assertEquals("unsafe_ui",YoloOutput.decode(a,labels,640,640).single().label)
    }
    @Test(expected=IllegalArgumentException::class) fun invalidShapeFailsClosed() { YoloOutput.decode(arrayOf(FloatArray(1)),labels,640,640) }
    @Test(expected=IllegalArgumentException::class) fun notProbabilityFailsClosed() { val a=head();a[4][0]=Float.NaN;YoloOutput.decode(a,labels,640,640) }
}
