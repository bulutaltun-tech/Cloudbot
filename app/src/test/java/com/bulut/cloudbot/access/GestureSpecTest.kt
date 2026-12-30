package com.bulut.cloudbot.access

import org.junit.Assert.*
import org.junit.Test

class GestureSpecTest {
    @Test fun validTapSwipeDrag() {
        assertTrue(GestureSpec.tap(10f,20f).valid(100,100))
        assertTrue(GestureSpec.swipe(10f,20f,99f,99f).valid(100,100))
        assertTrue(GestureSpec.drag(0f,0f,99f,99f).valid(100,100))
    }
    @Test fun rejectsInvalidInputs() {
        assertFalse(GestureSpec.tap(Float.NaN,0f).valid(100,100))
        assertFalse(GestureSpec.tap(-1f,0f).valid(100,100))
        assertFalse(GestureSpec.tap(100f,0f).valid(100,100))
        assertFalse(GestureSpec.swipe(1f,1f,2f,2f,751).valid(100,100))
        assertFalse(GestureSpec.tap(0f,0f).valid(0,100))
    }
}
