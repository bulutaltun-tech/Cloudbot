package com.bulut.cloudbot.vision

import android.content.Context
import com.bulut.cloudbot.knowledge.FarmCatalog
import org.opencv.android.OpenCVLoader
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc

/** Offline synthetic fixture check only; never used by a gesture or visual rule. */
object CatalogCalibration {
    fun verify(context: Context): Boolean {
        check(OpenCVLoader.initLocal())
        val templateBytes = FarmCatalog.calibration(context,"synthetic_template") ?: return false
        val sceneBytes = FarmCatalog.calibration(context,"synthetic_scene") ?: return false
        val encodedTemplate = MatOfByte(*templateBytes)
        val encodedScene = MatOfByte(*sceneBytes)
        val mats = mutableListOf<Mat>()
        try {
            val template = Imgcodecs.imdecode(encodedTemplate,Imgcodecs.IMREAD_GRAYSCALE).also { mats.add(it) }
            val scene = Imgcodecs.imdecode(encodedScene,Imgcodecs.IMREAD_GRAYSCALE).also { mats.add(it) }
            check(template.cols()==32 && template.rows()==24 && scene.cols()==96 && scene.rows()==72)
            val scores = Mat().also { mats.add(it) }
            Imgproc.matchTemplate(scene,template,scores,Imgproc.TM_CCOEFF_NORMED)
            val peak = Core.minMaxLoc(scores)
            return peak.maxVal >= .99 && peak.maxLoc.x == 41.0 && peak.maxLoc.y == 17.0
        } finally {
            mats.asReversed().forEach { it.release() }
            encodedTemplate.release()
            encodedScene.release()
        }
    }
}
