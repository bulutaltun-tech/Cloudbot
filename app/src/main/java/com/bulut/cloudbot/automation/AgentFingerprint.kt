package com.bulut.cloudbot.automation

import android.graphics.Bitmap
import kotlin.math.abs

/** Lightweight RGB fingerprint. A final fresh screenshot must still match the observation. */
internal object AgentFingerprint {
    private fun pixels(image:Bitmap,box:AgentBox?,columns:Int,rows:Int):IntArray {
        val x1=box?.x1 ?: 0;val y1=box?.y1 ?: 0
        val x2=box?.x2 ?: 1000;val y2=box?.y2 ?: 1000
        return IntArray(columns*rows) { i ->
            val x=((x1+(i%columns+.5)*(x2-x1)/columns)*image.width/1000).toInt().coerceIn(0,image.width-1)
            val y=((y1+(i/columns+.5)*(y2-y1)/rows)*image.height/1000).toInt().coerceIn(0,image.height-1)
            image.getPixel(x,y)
        }
    }
    fun screen(image:Bitmap)=pixels(image,null,32,18)
    fun local(image:Bitmap,box:AgentBox)=pixels(image,box,12,12)
    fun difference(a:IntArray,b:IntArray):Double {
        if(a.size!=b.size || a.isEmpty()) return 255.0
        return a.indices.sumOf { i ->
            (abs((a[i] ushr 16 and 255)-(b[i] ushr 16 and 255))+
             abs((a[i] ushr 8 and 255)-(b[i] ushr 8 and 255))+
             abs((a[i] and 255)-(b[i] and 255))).toDouble()/3
        }/a.size
    }
}
