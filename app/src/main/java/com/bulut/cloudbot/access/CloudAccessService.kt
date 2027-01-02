package com.bulut.cloudbot.access

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.Path
import android.os.Build
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityWindowInfo
import com.bulut.cloudbot.capture.CaptureFailure
import com.bulut.cloudbot.capture.CaptureFrame
import com.bulut.cloudbot.capture.CaptureGeometry
import com.bulut.cloudbot.capture.CaptureMode
import com.bulut.cloudbot.vision.MatchOptions
import com.bulut.cloudbot.vision.Region
import com.bulut.cloudbot.vision.VisionEngine
import com.bulut.cloudbot.vision.VisionFailure
import com.bulut.cloudbot.vision.VisionResult
import com.bulut.cloudbot.vision.ReferenceCalibration
import com.bulut.cloudbot.vision.OcrEngine
import com.bulut.cloudbot.vision.OcrResult
import com.bulut.cloudbot.vision.HudConsensus
import com.bulut.cloudbot.vision.DebugSnapshot
import com.bulut.cloudbot.vision.hudRegions
import com.bulut.cloudbot.vision.SceneResult
import com.bulut.cloudbot.vision.SceneVisionResult
import com.bulut.cloudbot.vision.SceneTemplate
import com.bulut.cloudbot.vision.SceneLexicon
import com.bulut.cloudbot.vision.mergeScene
import android.graphics.Point
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.bulut.cloudbot.CloudBotApplication
import com.bulut.cloudbot.diagnostics.ErrorCode

/** Local gesture transport. Android alone binds this service after explicit user permission. */
class CloudAccessService : AccessibilityService() {
    companion object {
        @Volatile private var service: CloudAccessService? = null
        private val listeners = mutableSetOf<() -> Unit>()
        @Volatile private var lastLifecycle="NOT_CONNECTED"
        val connected: Boolean get() = service != null
        fun status(context:Context):String {
            val name=android.content.ComponentName(context,CloudAccessService::class.java)
            val enabled=runCatching {
                android.provider.Settings.Secure.getString(context.contentResolver,android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                    .orEmpty().split(':').any { android.content.ComponentName.unflattenFromString(it)==name }
            }.getOrDefault(false)
            return when {
                connected && enabled -> "Bağlı • ${lastLifecycle}"
                connected -> "Bağlı, sistem izin durumu değişiyor"
                enabled -> "İzin açık, Android servisi bağlı değil • ${lastLifecycle}. İzni kapatıp aç ve oyunda yeniden Başlat."
                else -> "İzin kapalı • ${lastLifecycle}"
            }
        }
        val targetPackage: String? get() = service?.target
        fun addListener(listener: () -> Unit) { listeners.add(listener) }
        fun removeListener(listener: () -> Unit) { listeners.remove(listener) }
        private fun notifyListeners() { listeners.toList().forEach { listener ->
            try { listener() } catch(e:Exception) { service?.journal?.record(ErrorCode.OVERLAY_FAILED,e) }
        } }
        fun activePackage(): String? = service?.foregroundPackage()
        val captureSupported get() = Build.VERSION.SDK_INT >= 30
        /** The caller owns the reference bitmap until the asynchronous result is delivered. */
        fun analyze(expectedPackage: String, template: Bitmap, options: MatchOptions,
                    result: (VisionResult) -> Unit) {
            check(Looper.myLooper() == Looper.getMainLooper())
            val instance = service
            if (instance == null) result(VisionResult(null,0,VisionFailure.UNAVAILABLE))
            else instance.analyzeFrame(expectedPackage,template,options,result)
        }
        /** One validated screen snapshot for all supplied local references. */
        fun analyzeBatch(expectedPackage: String, templates: Map<String,Bitmap>,
                         result: (Map<String,com.bulut.cloudbot.vision.VisionMatch?>?,Long) -> Unit) {
            check(Looper.myLooper() == Looper.getMainLooper())
            val instance = service
            if (instance == null) result(null,0L)
            else instance.analyzeBatchFrame(expectedPackage,templates,result)
        }
        /** User-requested comparison against one local reference, without actions. */
        fun analyzeReference(expectedPackage: String, template: Bitmap, calibration: ReferenceCalibration? = null, result: (VisionResult) -> Unit) {
            check(Looper.myLooper() == Looper.getMainLooper())
            val instance = service
            if (instance == null) result(VisionResult(null,0,VisionFailure.UNAVAILABLE))
            else instance.analyzeFrame(expectedPackage,template,null,result,calibration)
        }
        /** Manually requested local OCR; never generates an action. */
        fun analyzeOcr(expectedPackage: String,debug: Boolean = false,result: (OcrResult) -> Unit) {
            check(Looper.myLooper() == Looper.getMainLooper())
            val instance = service
            if (instance == null) result(OcrResult(emptyList(),0,VisionFailure.UNAVAILABLE))
            else instance.analyzeOcrFrame(expectedPackage,debug,result)
        }
        /** Read-only same-frame scene analysis, restricted to the supported game session. */
        fun analyzeScene(expectedPackage: String, templates: List<SceneTemplate>, available: Int,
                         lexicon: SceneLexicon, debug: Boolean = false, useOcr:Boolean = true, result: (SceneResult) -> Unit) {
            check(Looper.myLooper() == Looper.getMainLooper())
            val instance = service
            if (instance == null || expectedPackage != com.bulut.cloudbot.automation.AutomationRunner.GAME_PACKAGE)
                result(SceneResult(emptyList(),0,0,available,VisionFailure.UNAVAILABLE,VisionFailure.UNAVAILABLE))
            else instance.analyzeSceneFrame(expectedPackage,templates,available,lexicon,debug,useOcr,result)
        }
        fun probeVision(expectedPackage: String,result: (VisionResult) -> Unit) {
            check(Looper.myLooper() == Looper.getMainLooper())
            val instance = service
            if (instance == null) result(VisionResult(null,0,VisionFailure.UNAVAILABLE))
            else instance.analyzeFrame(expectedPackage,null,null,result)
        }
        /** Main-thread-only. Each request yields one borrowed frame or a failure. */
        fun capture(expectedPackage: String, result: (CaptureFrame?, CaptureFailure?) -> Unit) {
            check(Looper.myLooper() == Looper.getMainLooper())
            val instance = service
            if (instance == null) result(null,CaptureFailure.UNAVAILABLE)
            else if (instance.analyzing) result(null,CaptureFailure.BUSY)
            else instance.requestCapture(expectedPackage,result)
        }
        fun startSession(): Boolean = service?.begin() == true
        fun startObservation(): Boolean = service?.begin(true) == true
        fun resumeSession(): Boolean = service?.resume() == true
        fun pauseSession(): Boolean = service?.pause() == true
        fun stopSession(): Boolean { service?.end(); return true }
        /** Main-thread-only; returns accepted, not completed. No queue or retries. */
        fun dispatch(spec: GestureSpec, expectedPackage: String, result: (Boolean) -> Unit): Boolean =
            service?.send(spec,expectedPackage,result) == true
    }

    private val journal get() = (application as CloudBotApplication).errors
    private val main = Handler(Looper.getMainLooper())
    private val vision = lazy { VisionEngine(journal) }
    private var analyzing = false
    private var target: String? = null
    private var paused = false
    private var observationOnly = false
    private var busy = false
    private var epoch = 0L
    private var captureSerial = 0L
    private var pendingCapture: Long? = null
    private var cancelCapture: (() -> Unit)? = null
    private var lastCaptureAt = -500L

    private data class WindowSnapshot(val id: Int, val bounds: Rect, val screen: Rect,
                                      val rotation: Int, val mode: CaptureMode)

    private fun lifecycle(reason:String) {
        lastLifecycle=reason
        journal.recordAgent("ACCESS_LIFE","reason=$reason busy=$busy targetBound=${target!=null}")
    }
    override fun onServiceConnected() {
        super.onServiceConnected()
        end()
        service = this
        lifecycle("CONNECTED")
        notifyListeners()
    }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // No event text, node content or package history is collected or stored.
        val currentTarget = target ?: return
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event?.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            val active = foregroundPackage()
            // The non-focusable CloudBot panel itself is not a new automation target.
            if (!allowed(currentTarget) || (active != null && active != packageName && active != currentTarget)) {
                lifecycle("TARGET_CHANGED")
                end()
                notifyListeners()
            }
        }
    }
    override fun onInterrupt() {
        lifecycle("INTERRUPTED")
        end()
        notifyListeners()
    }
    override fun onUnbind(intent: Intent?): Boolean {
        lifecycle("UNBOUND")
        disconnect()
        return super.onUnbind(intent)
    }
    override fun onDestroy() {
        lifecycle("DESTROYED")
        disconnect()
        if (vision.isInitialized()) vision.value.close()
        super.onDestroy()
    }
    private fun disconnect() {
        end()
        if (service === this) {
            service = null
            notifyListeners()
        }
    }

    @Suppress("DEPRECATION")
    private fun foregroundPackage(): String? {
        if (Looper.myLooper() != Looper.getMainLooper()) return null
        return try {
            val root = rootInActiveWindow ?: return null
            try { root.packageName?.toString() } finally { root.recycle() }
        } catch (e: Exception) {
            journal.record(ErrorCode.GESTURE_FAILED,e)
            null
        }
    }

    private fun allowed(pkg: String): Boolean {
        if (pkg == packageName || pkg == "android" || pkg == "com.android.systemui" ||
            pkg == "com.android.settings" || pkg.contains("permissioncontroller") ||
            pkg.contains("packageinstaller")) return false
        val keyguard = getSystemService(KeyguardManager::class.java) ?: return false
        return !keyguard.isKeyguardLocked
    }

    private fun begin(observe:Boolean=false): Boolean {
        if (Looper.myLooper() != Looper.getMainLooper() || busy || target != null) { lifecycle("BEGIN_BLOCKED");return false }
        val pkg = foregroundPackage() ?: run { lifecycle("ROOT_UNAVAILABLE");return false }
        if (!allowed(pkg)) { lifecycle("TARGET_BLOCKED");return false }
        if(observe && pkg != com.bulut.cloudbot.automation.AutomationRunner.GAME_PACKAGE) return false
        target = pkg
        observationOnly = observe
        paused = false
        epoch++
        lifecycle("SESSION_STARTED")
        return true
    }
    private fun resume(): Boolean {
        val pkg = target ?: return false
        if (!paused || busy || !allowed(pkg) || foregroundPackage() != pkg) return false
        paused = false
        epoch++
        return true
    }
    private fun pause(): Boolean {
        if (target == null || paused) return false
        paused = true
        epoch++
        cancelCapture?.invoke()
        return true
    }
    private fun end() {
        target = null
        observationOnly = false
        paused = false
        epoch++
        cancelCapture?.invoke()
        (application as CloudBotApplication).detectorVision.release()
        // Android offers no direct cancellation of a dispatched gesture. Never inject a
        // second gesture to cancel it. Its callback clears busy; max duration is 750 ms.
    }

    @Suppress("DEPRECATION")
    private fun send(spec: GestureSpec, expectedPackage: String, result: (Boolean) -> Unit): Boolean {
        val denied=when {
            Looper.myLooper() != Looper.getMainLooper() -> "WRONG_THREAD"
            service !== this -> "DISCONNECTED"
            observationOnly -> "OBSERVATION_ONLY"
            paused -> "PAUSED"
            busy -> "GESTURE_BUSY"
            analyzing -> "VISION_BUSY"
            pendingCapture != null -> "CAPTURE_PENDING"
            target != expectedPackage -> "TARGET_CHANGED"
            !allowed(expectedPackage) -> "TARGET_BLOCKED"
            foregroundPackage() != expectedPackage -> "FOREGROUND_CHANGED"
            else -> null
        }
        if(denied!=null) { journal.recordAgent("ACCESS", "reason=$denied");return false }
        return try {
            val size = Point()
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealSize(size)
            if (!spec.valid(size.x,size.y)) { journal.recordAgent("ACCESS","reason=INVALID_DISPLAY_COORDINATE");return false }
            val path = Path().apply { moveTo(spec.x,spec.y); lineTo(spec.endX,spec.endY) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path,0,spec.durationMs)).build()
            val token = epoch
            busy = true
            var finished=false
            fun finish(ok:Boolean) {
                if(finished) return
                finished=true;busy=false
                deliver(result,ok && token==epoch && service===this)
            }
            val timeout=Runnable {
                if(!finished) {
                    lifecycle("GESTURE_TIMEOUT")
                    end()
                    finish(false)
                    notifyListeners()
                }
            }
            val accepted = dispatchGesture(gesture,object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription) {
                    main.removeCallbacks(timeout)
                    finish(true)
                }
                override fun onCancelled(gestureDescription: GestureDescription) {
                    main.removeCallbacks(timeout)
                    if(!finished && token == epoch && service === this@CloudAccessService)
                        journal.record(ErrorCode.GESTURE_FAILED,IllegalStateException("Gesture cancelled by Android"))
                    finish(false)
                }
            },main)
            if (!accepted) {
                finished=true;busy=false
                lifecycle("GESTURE_REJECTED")
                journal.record(ErrorCode.GESTURE_FAILED,IllegalStateException("Gesture rejected by Android"))
            } else main.postDelayed(timeout,2500)
            accepted
        } catch (e: Exception) {
            busy = false
            journal.record(ErrorCode.GESTURE_FAILED,e)
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun snapshot(pkg: String): WindowSnapshot? {
        if (Build.VERSION.SDK_INT < 30 || !allowed(pkg)) return null
        val root = rootInActiveWindow ?: return null
        val id = try {
            if (root.packageName?.toString() != pkg) return null
            root.windowId
        } finally { root.recycle() }
        val display = (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay
        if (display.displayId != Display.DEFAULT_DISPLAY) return null
        val size = Point()
        display.getRealSize(size)
        val screen = Rect(0,0,size.x,size.y)
        val visible = windows
        try {
            val window = visible.firstOrNull { it.id == id && it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                ?: return null
            if (window.displayId != Display.DEFAULT_DISPLAY) return null
            val bounds = Rect()
            window.getBoundsInScreen(bounds)
            if (bounds.isEmpty || !screen.contains(bounds)) return null
            val mode = if (Build.VERSION.SDK_INT >= 34) CaptureMode.WINDOW else CaptureMode.DISPLAY
            // A full-display screenshot is accepted only on legacy supported versions and
            // only if the target occupies the whole display with no overlapping reported window.
            // Never use a full display screenshot as a workaround for a secure/failed window.
            if (mode == CaptureMode.DISPLAY) {
                if (bounds != screen) return null
                if (visible.any { other ->
                    if (other.id == id || other.layer < window.layer) false
                    else {
                        val area = Rect()
                        other.getBoundsInScreen(area)
                        Rect.intersects(bounds,area)
                    }
                }) return null
            }
            return WindowSnapshot(id,bounds,screen,display.rotation,mode)
        } finally { visible.forEach { it.recycle() } }
    }

    private fun analyzeBatchFrame(pkg: String, templates: Map<String,Bitmap>,
        callback: (Map<String,com.bulut.cloudbot.vision.VisionMatch?>?,Long) -> Unit) {
        if (analyzing) { callback(null,0L); return }
        val token = epoch
        analyzing = true
        requestCapture(pkg) { frame, _ ->
            if (frame == null) {
                analyzing = false
                callback(null,0L)
            } else {
                val at = SystemClock.elapsedRealtime()
                val initial = try { snapshot(pkg) } catch (e: Exception) {
                    journal.record(ErrorCode.VISION_FAILED,e); null
                }
                if (initial == null) {
                    analyzing = false
                    callback(null,0L)
                } else vision.value.submitBatch(frame,templates) { result ->
                    analyzing = false
                    val current = if (token != epoch || service !== this || paused || target != pkg) null
                    else try { snapshot(pkg) } catch (e: Exception) {
                        journal.record(ErrorCode.VISION_FAILED,e); null
                    }
                    callback(if (current == initial && token == epoch && !paused && target == pkg) result else null,at)
                }
            }
        }
    }

    private fun analyzeFrame(pkg: String,template: Bitmap?,options: MatchOptions?,
                             callback: (VisionResult) -> Unit,calibration: ReferenceCalibration? = null) {
        if (analyzing) { callback(VisionResult(null,0,VisionFailure.BUSY)); return }
        val token = epoch
        analyzing = true
        requestCapture(pkg) { frame, reason ->
            if (frame == null) {
                analyzing = false
                callback(VisionResult(null,0,when (reason) {
                    CaptureFailure.BUSY, CaptureFailure.RATE_LIMIT -> VisionFailure.BUSY
                    CaptureFailure.STALE, CaptureFailure.SESSION -> VisionFailure.STALE
                    else -> VisionFailure.CAPTURE_FAILED
                }))
            } else {
                val initial = try { snapshot(pkg) } catch (e: Exception) {
                    journal.record(ErrorCode.VISION_FAILED,e); null
                }
                if (initial == null) {
                    analyzing = false
                    callback(VisionResult(null,0,VisionFailure.STALE))
                } else {
                    val deliverResult: (VisionResult) -> Unit = { result ->
                        analyzing = false
                        val current = if (token != epoch || service !== this || paused || target != pkg) null
                        else try { snapshot(pkg) } catch (e: Exception) {
                            journal.record(ErrorCode.VISION_FAILED,e); null
                        }
                        callback(if (token == epoch && service === this && !paused && target == pkg && current == initial)
                            result else VisionResult(null,result.elapsedMs,VisionFailure.STALE))
                    }
                    if (template != null) {
                        val selectedOptions = options ?: MatchOptions(
                            Region(0,0,frame.bitmap.width,frame.bitmap.height),
                            shapeThreshold = .90,colorThreshold = .92,
                            scales = calibration?.scales(frame.bitmap.width,frame.bitmap.height) ?: listOf(.85,1.0,1.15))
                        vision.value.submit(frame,template,selectedOptions,deliverResult)
                    } else vision.value.probe(frame,deliverResult)
                }
            }
        }
    }

    private fun analyzeSceneFrame(pkg: String,templates: List<SceneTemplate>,available: Int,
                                  lexicon: SceneLexicon,debug: Boolean,useOcr:Boolean,callback: (SceneResult) -> Unit) {
        fun failed(reason: VisionFailure,elapsed: Long = 0L) =
            SceneResult(emptyList(),elapsed,0,available,reason,reason)
        if (analyzing) { callback(failed(VisionFailure.BUSY)); return }
        val token = epoch
        analyzing = true
        requestCapture(pkg) { frame,reason ->
            val initial = if (frame == null) null else try { snapshot(pkg) } catch (e: Exception) {
                journal.record(ErrorCode.VISION_FAILED,e); null
            }
            if (frame == null || initial == null) {
                analyzing = false
                callback(failed(when (reason) {
                    CaptureFailure.BUSY,CaptureFailure.RATE_LIMIT -> VisionFailure.BUSY
                    CaptureFailure.STALE,CaptureFailure.SESSION -> VisionFailure.STALE
                    else -> VisionFailure.CAPTURE_FAILED
                }))
            } else {
                val start = SystemClock.elapsedRealtime()
                val frozen = if (debug) DebugSnapshot.copy(frame) else null
                var visual: SceneVisionResult? = null
                var ocr: OcrResult? = if(useOcr) null else OcrResult(emptyList(),0)
                var detected: List<com.bulut.cloudbot.vision.SceneObject>? = null
                var delivered = false
                val timeout = Runnable {
                    if (!delivered) {
                        delivered = true
                        frozen?.release()
                        // Keep the gate until both workers finish; no unsafe parallel retry.
                        callback(failed(VisionFailure.UNAVAILABLE,15000L))
                    }
                }
                fun finish() {
                    val a = visual ?: return
                    val b = ocr ?: return
                    val y = detected ?: return
                    analyzing = false
                    main.removeCallbacks(timeout)
                    if (delivered) return
                    delivered = true
                    val valid = token == epoch && service === this && !paused && target == pkg &&
                        (try { snapshot(pkg) == initial } catch (e: Exception) {
                            journal.record(ErrorCode.VISION_FAILED,e); false
                        })
                    val elapsed = SystemClock.elapsedRealtime()-start
                    if (valid) {
                        val objects = mergeScene(a.objects+b.objects+y)
                        callback(SceneResult(objects,elapsed,if (a.failure == null) templates.size else 0,
                            available,a.failure,b.failure,frozen?.copy(objects=objects,numbers=b.candidates)))
                    } else {
                        frozen?.release()
                        callback(failed(VisionFailure.STALE,elapsed))
                    }
                }
                main.postDelayed(timeout,15000L)
                // Both calls snapshot pixels before returning; the borrowed frame never escapes.
                vision.value.submitScene(frame,templates) { visual = it; finish() }
                if(useOcr) OcrEngine.recognize(frame,journal,lexicon) { ocr = it; finish() }
                val detector=(application as CloudBotApplication).detectorVision
                // The optional detector cannot hold the existing reflex path indefinitely.
                val detectorTimeout=Runnable { if(detected==null) { journal.recordAgent("RF_DETR","skip=TIMEOUT ms="+detector.timeoutMs);detected=emptyList();finish() } }
                main.postDelayed(detectorTimeout,detector.timeoutMs)
                detector.submit(frame,lexicon) {
                    main.removeCallbacks(detectorTimeout)
                    if(detected==null) { detected=it;finish() }
                }
            }
        }
    }

    private fun analyzeOcrFrame(pkg: String,debug: Boolean,callback: (OcrResult) -> Unit) {
        if (analyzing) { callback(OcrResult(emptyList(),0,VisionFailure.BUSY)); return }
        if (pkg != com.bulut.cloudbot.automation.AutomationRunner.GAME_PACKAGE) {
            callback(OcrResult(emptyList(),0,VisionFailure.INVALID_INPUT)); return
        }
        val token = epoch
        val start = SystemClock.elapsedRealtime()
        val consensus = HudConsensus()
        var initial: WindowSnapshot? = null
        var initialGeometry: CaptureGeometry? = null
        var frozen: DebugSnapshot? = null
        var lastRaw = emptyList<com.bulut.cloudbot.vision.HudReading>()
        var delivered = false
        var inFlight = false
        analyzing = true
        fun valid(): Boolean = token == epoch && service === this && !paused && target == pkg &&
            (try { initial == null || snapshot(pkg) == initial } catch (e: Exception) {
                journal.record(ErrorCode.VISION_FAILED,e); false
            })
        fun finish(failure: VisionFailure?) {
            if (delivered) return
            delivered = true
            // Never release the analysis gate while a pending ML Kit task owns its bitmap.
            if (!inFlight) analyzing = false
            val confirmed = if (failure == null) consensus.confirmed() else emptyList()
            val image = if (failure == null) frozen?.let { snapshot -> snapshot.copy(
                rois=hudRegions(snapshot.sourceWidth,snapshot.sourceHeight),
                rawCounters=lastRaw,confirmedCounters=confirmed) } else null
            if (image == null) frozen?.release()
            frozen = null
            callback(OcrResult(emptyList(),SystemClock.elapsedRealtime()-start,failure,
                counters=confirmed,sampledFrames=consensus.count,debug=image))
        }
        val timeout = Runnable { finish(VisionFailure.UNAVAILABLE) }
        main.postDelayed(timeout,20000L)
        fun next() {
            if (delivered) return
            if (!valid()) { main.removeCallbacks(timeout); finish(VisionFailure.STALE); return }
            inFlight = true
            requestCapture(pkg) { frame, reason ->
                if (delivered) { inFlight = false; analyzing = false; return@requestCapture }
                if (frame == null || !valid()) {
                    inFlight = false
                    main.removeCallbacks(timeout)
                    finish(if (!valid() || reason == CaptureFailure.STALE || reason == CaptureFailure.SESSION)
                        VisionFailure.STALE else VisionFailure.CAPTURE_FAILED)
                    return@requestCapture
                }
                if (initial == null) {
                    initial = try { snapshot(pkg) } catch (e: Exception) {
                        journal.record(ErrorCode.VISION_FAILED,e); null
                    }
                    initialGeometry = frame.geometry
                }
                if (initial == null || initialGeometry != frame.geometry ||
                    hudRegions(frame.geometry.imageWidth,frame.geometry.imageHeight).isEmpty()) {
                    inFlight = false
                    main.removeCallbacks(timeout)
                    finish(VisionFailure.INVALID_INPUT)
                    return@requestCapture
                }
                val timestamp = frame.timestamp
                if (debug) {
                    frozen?.release()
                    frozen = DebugSnapshot.copy(frame)
                }
                OcrEngine.recognize(frame,journal) { result ->
                    inFlight = false
                    if (delivered) { analyzing = false; return@recognize }
                    if (!valid() || result.failure != null || !consensus.add(timestamp,result.counters)) {
                        main.removeCallbacks(timeout)
                        finish(if (!valid()) VisionFailure.STALE else result.failure ?: VisionFailure.INVALID_INPUT)
                        return@recognize
                    }
                    lastRaw = result.counters
                    if (consensus.count == 3) {
                        main.removeCallbacks(timeout)
                        finish(null)
                    } else {
                        // Screenshot requests must be at least 500 ms apart. Each OCR vote
                        // comes from a separate new screenshot of the same window.
                        main.postDelayed({ next() },650L)
                    }
                }
            }
        }
        next()
    }

    private fun requestCapture(pkg: String, callback: (CaptureFrame?, CaptureFailure?) -> Unit) {
        if (Build.VERSION.SDK_INT < 30) { callback(null,CaptureFailure.UNAVAILABLE); return }
        if (service !== this || paused || target != pkg || !allowed(pkg)) {
            callback(null,CaptureFailure.SESSION); return
        }
        if (pendingCapture != null || busy) { callback(null,CaptureFailure.BUSY); return }
        val now = SystemClock.elapsedRealtime()
        if (now - lastCaptureAt < 500L) { callback(null,CaptureFailure.RATE_LIMIT); return }
        val before = try { snapshot(pkg) } catch (e: Exception) {
            journal.record(ErrorCode.CAPTURE_FAILED,e); callback(null,CaptureFailure.ANDROID_ERROR); return
        }
        if (before == null) { callback(null,CaptureFailure.UNSAFE_WINDOW); return }
        val serial = ++captureSerial
        val token = epoch
        pendingCapture = serial
        lastCaptureAt = now
        fun finish(frame: CaptureFrame?, failure: CaptureFailure?) {
            if (pendingCapture != serial) return
            pendingCapture = null
            cancelCapture = null
            try { callback(frame,failure) } catch (e: Exception) { journal.record(ErrorCode.CAPTURE_FAILED,e) }
        }
        fun failure(reason: CaptureFailure, detail: String? = null) {
            if (pendingCapture != serial) return
            if (detail != null) journal.record(ErrorCode.CAPTURE_FAILED,IllegalStateException(detail))
            finish(null,reason)
        }
        // Cancel delivery now, but hold the one-request gate until the OS returns or times out.
        cancelCapture = {
            if (pendingCapture == serial) {
                cancelCapture = null
                try { callback(null,CaptureFailure.STALE) } catch (e: Exception) { journal.record(ErrorCode.CAPTURE_FAILED,e) }
            }
        }
        main.postDelayed({
            if (pendingCapture == serial) {
                if (token != epoch || service !== this) {
                    pendingCapture = null; cancelCapture = null
                } else failure(CaptureFailure.TIMEOUT,"Screenshot callback timed out")
            }
        },5000L)
        val listener = object : TakeScreenshotCallback {
            override fun onSuccess(screenshot: ScreenshotResult) {
                val buffer = screenshot.hardwareBuffer
                try {
                    if (pendingCapture != serial) return
                    if (token != epoch || service !== this@CloudAccessService) {
                        pendingCapture = null; cancelCapture = null; return
                    }
                    if (paused || target != pkg || snapshot(pkg) != before) {
                        failure(CaptureFailure.STALE); return
                    }
                    if (buffer.width.toLong() * buffer.height > 8_000_000L) {
                        failure(CaptureFailure.MEMORY_LIMIT,"Capture exceeds pixel budget"); return
                    }
                    val geometry = CaptureGeometry(before.bounds.left,before.bounds.top,
                        before.bounds.width(),before.bounds.height(),buffer.width,buffer.height)
                    if (!geometry.valid() || (before.mode == CaptureMode.DISPLAY &&
                        (buffer.width != before.screen.width() || buffer.height != before.screen.height()))) {
                        failure(CaptureFailure.GEOMETRY,"Capture dimensions do not match target"); return
                    }
                    val hardware = Bitmap.wrapHardwareBuffer(buffer,screenshot.colorSpace)
                        ?: error("Screenshot buffer unavailable")
                    try {
                        val bitmap = hardware.copy(Bitmap.Config.ARGB_8888,false)
                            ?: error("Screenshot bitmap copy unavailable")
                        try {
                            finish(CaptureFrame(bitmap,geometry,before.mode,screenshot.timestamp),null)
                        } finally { bitmap.recycle() }
                    } finally { hardware.recycle() }
                } catch (e: Exception) {
                    journal.record(ErrorCode.CAPTURE_FAILED,e)
                    failure(CaptureFailure.ANDROID_ERROR)
                } catch (e: OutOfMemoryError) {
                    journal.record(ErrorCode.CAPTURE_FAILED,e)
                    failure(CaptureFailure.MEMORY_LIMIT)
                } finally { buffer.close() }
            }
            override fun onFailure(errorCode: Int) {
                if (pendingCapture != serial) return
                if (token != epoch || service !== this@CloudAccessService) {
                    pendingCapture = null; cancelCapture = null; return
                }
                val reason = when (errorCode) {
                    ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> CaptureFailure.RATE_LIMIT
                    ERROR_TAKE_SCREENSHOT_SECURE_WINDOW -> CaptureFailure.SECURE
                    else -> CaptureFailure.ANDROID_ERROR
                }
                failure(reason,if (reason == CaptureFailure.RATE_LIMIT) null else "Android screenshot error $errorCode")
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= 34) takeScreenshotOfWindow(before.id,mainExecutor,listener)
            else takeScreenshot(Display.DEFAULT_DISPLAY,mainExecutor,listener)
        } catch (e: Exception) {
            journal.record(ErrorCode.CAPTURE_FAILED,e)
            failure(CaptureFailure.ANDROID_ERROR)
        }
    }

    private fun deliver(callback: (Boolean) -> Unit, completed: Boolean) {
        try { callback(completed) } catch (e: Exception) { journal.record(ErrorCode.GESTURE_FAILED,e) }
    }
}



