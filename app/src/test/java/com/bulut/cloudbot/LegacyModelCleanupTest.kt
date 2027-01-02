package com.bulut.cloudbot

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LegacyModelCleanupTest {
    @get:Rule val tmp=TemporaryFolder()
    @Test fun removesOnlyRetiredModelFilesAndIsIdempotent() {
        val dir=tmp.newFolder("qwen3vl-52d6c8ffea26cc873ac5ad116f8631268d7eb503")
        val weights=File(dir,"Qwen3VL-2B-Instruct-Q4_K_M.gguf").apply { writeText("fixture") }
        val partial=File(dir,"mmproj-Qwen3VL-2B-Instruct-Q8_0.gguf.part").apply { writeText("fixture") }
        val unrelated=File(dir,"keep.txt").apply { writeText("keep") }
        val model=tmp.newFile("cloudbot-rfdetr-nano-v2.onnx")
        assertTrue(LegacyModelCleanup.removeWeights(tmp.root))
        assertFalse(weights.exists());assertFalse(partial.exists())
        assertTrue(unrelated.exists());assertTrue(model.exists())
        assertTrue(LegacyModelCleanup.removeWeights(tmp.root))
        val legacy=tmp.newFile("cloudbot-yolo11n-717.onnx")
        assertTrue(LegacyModelCleanup.removeRetiredDetector(tmp.root))
        assertFalse(legacy.exists());assertTrue(model.exists())
        assertTrue(LegacyModelCleanup.removeRetiredDetector(tmp.root))
    }
}
