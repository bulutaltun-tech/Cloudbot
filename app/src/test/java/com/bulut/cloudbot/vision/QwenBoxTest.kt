package com.bulut.cloudbot.vision

import org.junit.Assert.*
import org.junit.Test

class QwenBoxTest {
    @Test fun normalizedCenter() {
        val box=QwenBox.single("""{"bbox_2d":[656,333,844,667]}""")!!
        val (x,y)=box.center(512,288)
        assertEquals(384.0,x,0.01)
        assertEquals(144.0,y,0.01)
        assertEquals(0.0,box.error(512,288,384.0,144.0),0.01)
    }
    @Test fun invalidOrAmbiguous() {
        assertNull(QwenBox.single("""{"bbox_2d":[800,200,300,400]}"""))
        assertNull(QwenBox.single("""{"bbox_2d":[0,0,1001,1000]}"""))
        assertNull(QwenBox.single("""{"bbox_2d":[-1,0,20,30]}"""))
        assertNull(QwenBox.single("""[{"bbox_2d":[0,0,100,100]},{"bbox_2d":[120,0,200,100]}]"""))
        assertNull(QwenBox.single("WAIT"))
    }
}
