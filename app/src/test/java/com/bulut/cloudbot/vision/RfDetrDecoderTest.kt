package com.bulut.cloudbot.vision

import org.junit.Assert.*
import org.junit.Test

class RfDetrDecoderTest {
    private fun boxes()=Array(300){floatArrayOf(.5f,.5f,.25f,.5f)}
    private fun logits()=Array(300){FloatArray(713){-100f}}
    @Test fun normalizedBoxAndSigmoidAndClassOrder() {
        val l=logits();l[0][684]=3f;l[0][0]=99f
        val result=RfDetrDecoder.decode(boxes(),l,1600,800)
        assertEquals(1,result.size)
        assertEquals(683,result[0].classId)
        assertEquals(.95257f,result[0].score,.0001f)
        assertEquals(Region(600,200,400,400),result[0].bounds)
    }
    @Test fun rejectsInvalidCoordinatesAndKeepsMultipleQueries() {
        val b=boxes();val l=logits()
        l[0][32]=3f;l[1][32]=2f;l[2][32]=99f;b[2][0]=Float.NaN
        val result=RfDetrDecoder.decode(b,l,1600,800)
        assertEquals(2,result.size)
        assertTrue(result[0].score>result[1].score)
    }
    @Test fun rawCocoIdsMapEntireVocabularyIncludingLastChannel() {
        val l=logits()
        val raw=listOf(1,32,293,294,295,296,297,298,366,684,712)
        raw.forEachIndexed { i,id -> l[i][id]=5f }
        l[20][0]=99f
        assertEquals(raw.map { it-1 }.toSet(),RfDetrDecoder.decode(boxes(),l,1600,800).map { it.classId }.toSet())
    }
    @Test(expected=IllegalArgumentException::class)
    fun rejectsWrongShape(){ RfDetrDecoder.decode(boxes(),Array(300){FloatArray(712)},800,400) }
}
