package com.bulut.cloudbot.ui
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.pow

class CloudTokensTest {
    @Test fun themeModeFallbackAndSelection() {
        assertEquals(ThemeMode.SYSTEM,ThemeMode.from(null))
        assertEquals(ThemeMode.SYSTEM,ThemeMode.from("bad"))
        assertEquals(ThemeMode.DARK,ThemeMode.from("DARK"))
        assertTrue(CloudTokens.isDark(ThemeMode.SYSTEM,true))
        assertFalse(CloudTokens.isDark(ThemeMode.LIGHT,true))
        assertTrue(CloudTokens.isDark(ThemeMode.DARK,false))
    }
    private fun luminance(c:Int):Double {
        fun linear(n:Int):Double { val v=n/255.0; return if(v<=0.04045) v/12.92 else ((v+0.055)/1.055).pow(2.4) }
        return .2126*linear(c ushr 16 and 255)+.7152*linear(c ushr 8 and 255)+.0722*linear(c and 255)
    }
    private fun contrast(a:Int,b:Int):Double {
        val x=luminance(a); val y=luminance(b); return (maxOf(x,y)+.05)/(minOf(x,y)+.05)
    }
    @Test fun textAndButtonContrast() {
        for(p in listOf(CloudTokens.light,CloudTokens.dark)) {
            for(bg in listOf(p.background,p.surface,p.surfaceAlt)) {
                assertTrue(contrast(p.text,bg)>=4.5); assertTrue(contrast(p.muted,bg)>=4.5)
            }
            assertTrue(contrast(p.primary,p.onPrimary)>=4.5)
            assertTrue(contrast(p.danger,p.onDanger)>=4.5)
        }
    }
}
