package com.bulut.cloudbot.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import com.bulut.cloudbot.access.CloudAccessService
import com.bulut.cloudbot.capture.CaptureFailure
import com.bulut.cloudbot.vision.VisionFailure
import com.bulut.cloudbot.vision.DebugSnapshot
import com.bulut.cloudbot.vision.HudKind
import com.bulut.cloudbot.vision.RecognitionStatus
import com.bulut.cloudbot.vision.observe
import android.os.Handler
import android.os.Looper
import com.bulut.cloudbot.CloudBotApplication
import com.bulut.cloudbot.MainActivity
import com.bulut.cloudbot.R
import com.bulut.cloudbot.diagnostics.ErrorCode
import com.bulut.cloudbot.ui.CloudTokens
import com.bulut.cloudbot.ui.CloudUi
import kotlin.math.abs
import kotlin.math.roundToInt

/** User-started, local, visible overlay. Never restarts itself from the background. */
class OverlayService : Service() {
    companion object {
        const val EXTRA_PAGE = "cloudbot.panel.page"
        const val PREFS = "cloudbot_overlay"
        const val FAILED = "startup_failed"
        private const val ACTION_CLOSE = "com.bulut.cloudbot.overlay.CLOSE"
        private const val CHANNEL = "cloudbot_panel"
        private const val NOTIFICATION = 71
        @Volatile var panelReady = false
            private set
    }

    private val preferences by lazy { getSharedPreferences(PREFS, MODE_PRIVATE) }
    private val errors get() = (application as CloudBotApplication).errors
    private val controls = AutomationControls(object : AutomationBackend {
        override fun start() = CloudAccessService.startSession()
        override fun resume() = CloudAccessService.resumeSession()
        override fun pause() = CloudAccessService.pauseSession()
        override fun stop() = CloudAccessService.stopSession()
    })
    private val accessChanged: () -> Unit = {
        cancelTeaching()
        taskRunner.stop("Erişilebilirlik veya hedef değişti; görev durdu.")
        if (!CloudAccessService.connected || CloudAccessService.targetPackage == null) controls.reset()
        controlError = false
        captureStatus = null
        visionStatus = null
        recognitionStatus = null
        ocrStatus = null
        sceneStatus = null
        sceneOffset = 0
        recognitionGeneration++
        if (attached != null && expanded && !closing) safelyShow(true)
    }
    override fun onCreate() {
        super.onCreate()
        CloudAccessService.addListener(accessChanged)
    }
    private lateinit var windowManager: WindowManager
    private lateinit var overlayContext: Context
    private lateinit var ui: CloudUi
    private val windowOwner=OverlayWindowOwner<View>()
    private val attached: View? get()=windowOwner.current
    private var params: WindowManager.LayoutParams? = null
    private var expanded = false
    private var closing = false
    private var anchorX = 1f
    private var anchorY = .40f
    private var controlError = false
    private var captureStatus: String? = null
    private var testingCapture = false
    private var testingVision = false
    private var visionStatus: String? = null
    private var recognitionStatus: String? = null
    private var ocrStatus: String? = null
    private var sceneStatus: String? = null
    private var sceneOffset = 0
    private var debugEnabled = false
    private var debugSnapshot: DebugSnapshot? = null
    private var recognitionGeneration = 0L
    private val main = Handler(Looper.getMainLooper())

    private var taskStatus: String? = null
    private var teachingTask:com.bulut.cloudbot.automation.FarmTask?=null
    private var teaching=false
    private var teachingBusy=false
    private var teachingSaving=false
    private var teachingGeneration=0L
    private val teachingFrames=mutableListOf<DebugSnapshot>()
    private fun cancelTeaching() {
        if(!teaching) return
        teaching=false;teachingBusy=false;teachingGeneration++;teachingTask=null
        teachingFrames.forEach { it.release() };teachingFrames.clear()
        CloudAccessService.stopSession()
    }
    private fun startTeaching() {
        if(closing || teachingSaving || taskRunner.running || controls.state!=AutomationControls.State.IDLE || testingCapture || testingVision) return
        val selected=(application as CloudBotApplication).tasks.selected()
        if(selected.size!=1) {
            taskStatus="Öğretmek için Görev yönetiminde yalnızca bir görev seç."
            safelyShow(true);return
        }
        teachingTask=selected.single()
        if(!CloudAccessService.startObservation()) {
            taskStatus="Öğretme için Hay Day ön planda ve erişilebilirlik bağlı olmalı."
            safelyShow(true);return
        }
        teaching=true;teachingGeneration++
        safelyShow(true)
    }
    private fun teachingCapture() {
        val required=if(teachingTask==com.bulut.cloudbot.automation.FarmTask.HARVEST) 3 else 2
        if(!teaching || teachingBusy || teachingFrames.size>=required) return
        teachingBusy=true
        val token=teachingGeneration
        safelyShow(false)
        main.postDelayed({
            if(!teaching || token!=teachingGeneration || closing) return@postDelayed
            CloudAccessService.capture(com.bulut.cloudbot.automation.AutomationRunner.GAME_PACKAGE) { captured,reason ->
                if(!teaching || token!=teachingGeneration) return@capture
                teachingBusy=false
                val shot=captured?.let { DebugSnapshot.copy(it) }
                if(shot==null || (teachingFrames.isNotEmpty() && teachingFrames.first().geometry!=shot.geometry)) {
                    shot?.release();cancelTeaching();taskStatus="Öğretme durdu: ${reason?.name ?: "ekran değişti"}";safelyShow(true);return@capture
                }
                teachingFrames.add(shot)
                if(teachingFrames.size==required) showTeachingReview()
                else safelyShow(true)
            }
        },650)
    }
    private fun showTeachingReview() {
        val task=teachingTask ?: return
        if(task!=com.bulut.cloudbot.automation.FarmTask.HARVEST) {
            showTaskTeachingReview(task);return
        }
        if(!teaching || teachingFrames.size!=3) return
        try {
            detach()
            expanded=true
            val bounds=usableBounds()
            val lp=layout(true).apply { width=bounds.width();height=bounds.height();x=bounds.left;y=bounds.top }
            val crops=(application as CloudBotApplication).farmCatalog?.items.orEmpty()
                .filter { it.kind=="crop" }.map { com.bulut.cloudbot.vision.LearningLabel(it.id,it.name) }
                .sortedWith(compareBy<com.bulut.cloudbot.vision.LearningLabel> { it.id!="wheat" }.thenBy { it.name })
            val view=ui.teachingPreview(teachingFrames[1],true,crops) { source,crop,label,_ ->
                if(!teaching) return@teachingPreview
                if(source==null || crop==null || label==null) { cancelTeaching();safelyShow(true);return@teachingPreview }
                val frames=teachingFrames.toList()
                val pre=frames[0];val picker=frames[1];val after=frames[2]
                val diff=com.bulut.cloudbot.automation.AgentFingerprint.difference(
                    com.bulut.cloudbot.automation.AgentFingerprint.local(pre.bitmap,source),
                    com.bulut.cloudbot.automation.AgentFingerprint.local(picker.bitmap,source))
                val wheat=IntArray(25) { i ->
                    val x=(crop.x+(i%5-2)*(crop.x2-crop.x1)*.06)*pre.bitmap.width/1000
                    val y=(crop.y+(i/5-2)*(crop.y2-crop.y1)*.06)*pre.bitmap.height/1000
                    pre.bitmap.getPixel(x.toInt().coerceIn(0,pre.bitmap.width-1),y.toInt().coerceIn(0,pre.bitmap.height-1))
                }
                val valid=com.bulut.cloudbot.automation.PickerGate.valid(source,crop,diff) &&
                    (label.id!="wheat" || com.bulut.cloudbot.automation.WheatCue.supports(wheat))
                if(!valid) { cancelTeaching();taskStatus="Öğretme reddedildi: yeni orak doğrulanamadı.";safelyShow(true);return@teachingPreview }
                teachingFrames.clear();cancelTeaching()
                teachingSaving=true
                taskStatus="Öğretme örneği kaydediliyor…"
                safelyShow(true)
                val app=application as CloudBotApplication
                val generation=teachingGeneration
                app.visualReferences.worker.execute {
                    val ok=try {
                        val g=pre.geometry
                        val region=com.bulut.cloudbot.vision.learningRegion(crop,pre.bitmap.width,pre.bitmap.height)
                        val stored=g!=null && region!=null && app.harvestMemory.save(label.id,source,crop,picker,after)
                        if(stored && region!=null) app.visualLearning.save(pre.bitmap,com.bulut.cloudbot.vision.LearningDecision(region,
                            label,com.bulut.cloudbot.vision.LearningState.RIPE,false))
                        stored
                    } catch(e:Exception) { errors.record(ErrorCode.REFERENCE_FAILED,e);false }
                    catch(e:OutOfMemoryError) { errors.record(ErrorCode.REFERENCE_FAILED,e);false }
                    finally { frames.forEach { it.release() } }
                    main.post {
                        teachingSaving=false
                        if(!closing && generation==teachingGeneration) {
                            taskStatus=if(ok) "Öğretme kaydedildi • Hasat davranışı" else "Öğretme kaydedilemedi; sonuç yeterince farklı değil."
                            errors.recordAgent("TEACH","reason="+(if(ok) "SAVED" else "REJECTED"))
                            if(expanded) safelyShow(true)
                        }
                    }
                }
            }
            attachWindow(view,lp)
        } catch(e:Exception) { cancelTeaching();fail(ErrorCode.OVERLAY_FAILED,e) }
    }

    /** Observe the user's own safe action, then annotate its source/destination on a frozen BEFORE screenshot. */
    private fun showTaskTeachingReview(task:com.bulut.cloudbot.automation.FarmTask) {
        if(!teaching || teachingFrames.size!=2) return
        try {
            detach();expanded=true
            val bounds=usableBounds()
            val lp=layout(true).apply { width=bounds.width();height=bounds.height();x=bounds.left;y=bounds.top }
            val view=ui.teachingPreview(teachingFrames[0],false,emptyList()) { source,destination,_,terminal ->
                if(!teaching) return@teachingPreview
                if(source==null) { cancelTeaching();safelyShow(true);return@teachingPreview }
                val frames=teachingFrames.toList()
                val before=frames[0];val after=frames[1]
                val cue=task.cues.firstOrNull() ?: run { cancelTeaching();safelyShow(true);return@teachingPreview }
                val plan=com.bulut.cloudbot.automation.AgentPlan(task.goal,if(destination==null) "TAP" else "DRAG",
                    source,destination,"",cue,if(terminal) "User demonstrated visible task outcome" else "open next taught stage",if(destination==null) "" else cue)
                teachingFrames.clear();cancelTeaching();teachingSaving=true
                taskStatus="Öğretilen görev doğrulanıyor…";safelyShow(true)
                val app=application as CloudBotApplication;val generation=teachingGeneration
                app.visualReferences.worker.execute {
                    val ok=try { app.taskBehavior.save(task,plan,before,after) }
                        catch(e:Exception) { errors.record(ErrorCode.REFERENCE_FAILED,e);false }
                        catch(e:OutOfMemoryError) { errors.record(ErrorCode.REFERENCE_FAILED,e);false }
                        finally { frames.forEach { it.release() } }
                    main.post {
                        teachingSaving=false
                        if(!closing && generation==teachingGeneration) {
                            taskStatus=if(ok) "Öğretme kaydedildi • ${task.title}" else "Öğretme reddedildi: güvenli ve belirgin sonuç gerekli."
                            errors.recordAgent("TEACH","task=${task.name} reason="+(if(ok) "SAVED" else "REJECTED"))
                            if(expanded)safelyShow(true)
                        }
                    }
                }
            }
            attachWindow(view,lp)
        } catch(e:Exception) { cancelTeaching();fail(ErrorCode.OVERLAY_FAILED,e) }
    }

    private var reviewVisible=false
    private var restoreOnTaskStop=false
    private var runnerRefresh:Runnable?=null
    private fun cancelRunnerRefresh() {
        runnerRefresh?.let { main.removeCallbacks(it) }
        runnerRefresh=null
    }
    private val taskRunner: com.bulut.cloudbot.automation.AutomationRunner by lazy {
        com.bulut.cloudbot.automation.AutomationRunner(application as CloudBotApplication, { x,y ->
            val view = attached
            if (closing || reviewVisible || view == null || !view.isAttachedToWindow || !view.isShown) false
            else {
                val location = IntArray(2)
                view.getLocationOnScreen(location)
                x < location[0] || x >= location[0] + view.width ||
                    y < location[1] || y >= location[1] + view.height
            }
        }, { request, done -> showLearning(request,done) }, { dismissLearning() }) { status ->
            taskStatus = status
            cancelRunnerRefresh()
            if (!closing) {
                val refresh=Runnable {
                    runnerRefresh=null
                    if (!closing && !reviewVisible) {
                        if (restoreOnTaskStop && !taskRunner.running) {
                            restoreOnTaskStop=false
                            safelyShow(true)
                        } else if (expanded && attached != null) safelyShow(true)
                        else attached?.contentDescription="CloudBot • $taskStatus • Kontrol panelini aç"
                    }
                }
                runnerRefresh=refresh
                main.post(refresh)
            }
        }
    }

    private fun toggleTask() {
        if (taskRunner.running) { taskRunner.stop(); return }
        if (controls.state != AutomationControls.State.RUNNING || testingCapture || testingVision) return
        if ((application as CloudBotApplication).tasks.selected().isEmpty()) { openPage("tasks");return }
        restoreOnTaskStop=true
        safelyShow(false)
        if (!closing) taskRunner.start()
    }

    @Suppress("DEPRECATION")
    private val windowType: Int
        get() = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else WindowManager.LayoutParams.TYPE_PHONE

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CLOSE) {
            closePanel()
            return START_NOT_STICKY
        }
        if (closing) return START_NOT_STICKY
        try {
            if (!Settings.canDrawOverlays(this)) {
                fail(ErrorCode.PERMISSION_FAILED, SecurityException("Overlay permission missing"))
                return START_NOT_STICKY
            }
            // Promote immediately; creating the window is deliberately after this step.
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else startForeground(NOTIFICATION, notification)
            if (attached == null) {
                configureWindow()
                anchorX = preferences.getFloat("anchor_x",1f).coerceIn(0f,1f)
                anchorY = preferences.getFloat("anchor_y",.40f).coerceIn(0f,1f)
                show(false)
            }
            preferences.edit().putBoolean(FAILED,false).apply()
        } catch (e: Exception) {
            fail(ErrorCode.OVERLAY_FAILED,e)
        }
        return START_NOT_STICKY
    }

    private fun configureWindow() {
        overlayContext = if (Build.VERSION.SDK_INT >= 30) {
            val display = getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
                ?: error("Default display unavailable")
            createDisplayContext(display).createWindowContext(windowType,null)
        } else this
        windowManager = overlayContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        ui = CloudUi(overlayContext,true,CloudTokens.wheat)
    }

    @Suppress("DEPRECATION")
    private fun usableBounds(): Rect {
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = windowManager.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            return Rect(insets.left,insets.top,
                (metrics.bounds.width()-insets.right).coerceAtLeast(insets.left+1),
                (metrics.bounds.height()-insets.bottom).coerceAtLeast(insets.top+1))
        }
        val size = Point()
        windowManager.defaultDisplay.getSize(size)
        return Rect(0,0,size.x.coerceAtLeast(1),size.y.coerceAtLeast(1))
    }

    private fun layout(panel: Boolean): WindowManager.LayoutParams {
        val bounds = usableBounds()
        val width = ui.dp(if (panel) CloudTokens.wheatPanelWidth else CloudTokens.wheatBubble).coerceIn(1,bounds.width())
        val height = ui.dp(if (panel) CloudTokens.wheatPanelHeight else CloudTokens.wheatBubble).coerceIn(1,bounds.height())
        return WindowManager.LayoutParams(width,height,windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                (if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN else 0),
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            if (Build.VERSION.SDK_INT >= 30) {
                setFitInsetsTypes(0)
            }
            // Anchor the panel next to the bubble on the same edge, not to the screen center.
            x = bounds.left + ((bounds.width()-width)*anchorX).roundToInt()
            y = bounds.top + ((bounds.height()-height)*anchorY).roundToInt()
            title = "CloudBot"
        }
    }

    private fun show(panel: Boolean) {
        check(Settings.canDrawOverlays(this)) { "Overlay permission missing" }
        detach()
        expanded = panel
        val token=windowOwner.generation
        fun guard(action:()->Unit):()->Unit = {
            if (!closing && windowOwner.accepts(token)) action()
        }
        val status = when {
            controlError -> "İşlem başarısız • Hata günlüğünü kontrol et"
            !CloudAccessService.connected -> "Erişilebilirlik izni gerekli • Ayarlar"
            controls.state == AutomationControls.State.RUNNING -> if (taskRunner.running) "Görev motoru aktif" else "Görev motoru bekliyor"
            controls.state == AutomationControls.State.PAUSED -> "Dokunma duraklatıldı"
            else -> "Dokunma hazır\n" + (CloudAccessService.activePackage() ?: "Ön plan algılanamadı")
        }
        val view = if(panel && teaching) ui.teachingPanel(
            if(teachingTask!=com.bulut.cloudbot.automation.FarmTask.HARVEST) when(teachingFrames.size) {
                0 -> "${teachingTask?.title} • işlemden önce ekranı kaydet."
                1 -> "Oyuna dön ve yalnızca bir güvenli dokunma veya sürüklemeyi kendin yap. Sonuç ekranını kaydet. Para/elmas harcama, satın alma veya silme öğretme."
                else -> "Örnek hazırlanıyor."
            } else when(teachingFrames.size) {
                0 -> "Olgun bir ekini seçmeden önce ekranı kaydet."
                1 -> "Oyuna dön, aynı ekine dokunarak orağı aç. Sonra bu aşamayı kaydet."
                2 -> "Oyuna dön, orağı aynı ekine sürükle. Hasat bitince sonucu kaydet."
                else -> "Örnek hazırlanıyor."
            },!teachingBusy,guard { teachingCapture() },guard { safelyShow(false) },guard { cancelTeaching();safelyShow(true) })
        else if (panel) ui.wheatPanel(status,
            if (controls.state == AutomationControls.State.PAUSED) "Devam et" else "Başlat",
            controls.canStart && CloudAccessService.connected,controls.canPause,controls.canStop,
            guard { performControl(true) { controls.startOrResume() } },
            guard { performControl { controls.pause() } },
            guard { performControl { controls.stop() } },
            guard { safelyShow(false) }, guard { openPage("settings") }, guard { openPage("errors") }, guard { closePanel() },
            controls.state == AutomationControls.State.RUNNING && CloudAccessService.captureSupported && !testingCapture && !testingVision && !taskRunner.running,
            captureStatus, guard { testCapture() },
            controls.state == AutomationControls.State.RUNNING && CloudAccessService.captureSupported && !testingCapture && !testingVision && !taskRunner.running,
            visionStatus, guard { testVision() }, recognitionStatus, guard { testReference() },
            ocrStatus, guard { testOcr() },
            sceneStatus, guard { testScene() },
            debugEnabled, guard { debugEnabled = !debugEnabled; safelyShow(true) },
            controls.state == AutomationControls.State.RUNNING && CloudAccessService.captureSupported && !testingCapture && !testingVision,
            taskRunner.running,taskStatus,guard { toggleTask() },guard { openPage("tasks") },
            controls.state==AutomationControls.State.IDLE && CloudAccessService.connected && !testingCapture && !testingVision && !teachingSaving,guard { startTeaching() })
        else ui.floatingWheat(guard { safelyShow(true) }).also { installDrag(it) }
        val lp = layout(panel)
        attachWindow(view,lp)
    }

    /** All bubble, panel and preview paths share one registration owner. */
    private fun attachWindow(view:View,lp:WindowManager.LayoutParams) {
        check(!closing)
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                if (attached === v && !closing) panelReady=true
            }
            override fun onViewDetachedFromWindow(v: View) {
                if (attached !== v || windowOwner.transitioning || closing) return
                panelReady=false
                // Unexpected detach: only the same still-owned window may be recovered.
                main.post {
                    if (closing || attached !== v || v.isAttachedToWindow) return@post
                    cancelTeaching()
                    taskRunner.stop("Yüzen pencere bağlantısı kesildi; görev durdu.")
                    CloudAccessService.stopSession()
                    controls.reset()
                    restoreOnTaskStop=false
                    errors.record(ErrorCode.OVERLAY_FAILED,IllegalStateException("Overlay window detached unexpectedly"))
                    safelyShow(true)
                }
            }
        })
        params=lp
        windowOwner.add(view,{ windowManager.addView(it,lp) },::removeRegisteredWindow)
        // Registered, even if Android has not delivered the first attach callback yet.
        panelReady=true
    }

    private fun removeRegisteredWindow(view:View) {
        try {
            // A pending window may already be registered without being attached to the view tree.
            windowManager.removeViewImmediate(view)
        } catch (_:IllegalArgumentException) {
            // WindowManager reports that the view is not registered (e.g. external detach).
        }
    }

    private fun safelyShow(panel: Boolean) {
        if (closing) return
        try { show(panel) } catch (e: Exception) { fail(ErrorCode.OVERLAY_FAILED,e) }
    }

    @Suppress("ClickableViewAccessibility")
    private fun installDrag(view: View) {
        var downX = 0f
        var downY = 0f
        var originX = 0
        var originY = 0
        var dragging = false
        val slop = ViewConfiguration.get(overlayContext).scaledTouchSlop
        view.setOnTouchListener { v, event ->
            if (closing || attached !== v) return@setOnTouchListener false
            val lp = params ?: return@setOnTouchListener false
            try {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX; downY = event.rawY
                        originX = lp.x; originY = lp.y; dragging = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX-downX; val dy = event.rawY-downY
                        if (abs(dx) > slop || abs(dy) > slop) dragging = true
                        if (dragging) {
                            val bounds = usableBounds()
                            lp.x = (originX+dx.roundToInt()).coerceIn(bounds.left,(bounds.right-lp.width).coerceAtLeast(bounds.left))
                            lp.y = (originY+dy.roundToInt()).coerceIn(bounds.top,(bounds.bottom-lp.height).coerceAtLeast(bounds.top))
                            windowManager.updateViewLayout(v,lp)
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (dragging) saveAnchor(lp) else v.performClick()
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        if (dragging) saveAnchor(lp)
                        true
                    }
                    else -> true
                }
            } catch (e: Exception) {
                fail(ErrorCode.OVERLAY_FAILED,e)
                true
            }
        }
    }

    private fun saveAnchor(lp: WindowManager.LayoutParams) {
        val bounds = usableBounds()
        anchorX = ((lp.x-bounds.left).toFloat()/(bounds.width()-lp.width).coerceAtLeast(1)).coerceIn(0f,1f)
        anchorY = ((lp.y-bounds.top).toFloat()/(bounds.height()-lp.height).coerceAtLeast(1)).coerceIn(0f,1f)
        preferences.edit().putFloat("anchor_x",anchorX).putFloat("anchor_y",anchorY).apply()
    }

    private fun testCapture() {
        val pkg = CloudAccessService.targetPackage ?: return
        if (testingCapture || testingVision || controls.state != AutomationControls.State.RUNNING) return
        testingCapture = true
        captureStatus = "Ekran yakalanıyor…"
        safelyShow(true)
        if (closing) { testingCapture = false; return }
        CloudAccessService.capture(pkg) { frame, reason ->
            testingCapture = false
            captureStatus = if (frame != null) {
                "Yakalandı: " + frame.geometry.imageWidth + " × " + frame.geometry.imageHeight +
                    if (frame.mode == com.bulut.cloudbot.capture.CaptureMode.WINDOW) " • Pencere" else " • Ekran"
            } else when (reason) {
                CaptureFailure.SECURE -> "Korumalı ekran • Yakalanmadı"
                CaptureFailure.RATE_LIMIT, CaptureFailure.BUSY -> "Biraz bekle ve tekrar dene"
                CaptureFailure.STALE, CaptureFailure.SESSION -> "Oturum değişti • Yakalama durdu"
                CaptureFailure.UNSAFE_WINDOW -> "Hedef pencere doğrulanamadı"
                else -> "Yakalama başarısız: " + reason?.name
            }
            if (!closing && expanded && attached != null) safelyShow(true)
        }
    }

    private fun testVision() {
        val pkg = CloudAccessService.targetPackage ?: return
        if (testingCapture || testingVision || controls.state != AutomationControls.State.RUNNING) return
        testingVision = true
        visionStatus = "OpenCV örnek testi…"
        safelyShow(true)
        if (closing) { testingVision = false; return }
        CloudAccessService.probeVision(pkg) { result ->
            testingVision = false
            val match = result.match
            visionStatus = when {
                result.failure == VisionFailure.STALE -> "Oturum değişti • Test iptal"
                result.failure != null -> "OpenCV testi: " + result.failure.name
                match == null -> "Örnek eşleşmedi • Dokulu alanda tekrar dene (" + result.elapsedMs + " ms)"
                else -> "Örnek eşleşti • " + (match.shapeScore*100).roundToInt() + "% şekil / " +
                    (match.hsvScore*100).roundToInt() + "% renk • " + result.elapsedMs + " ms"
            }
            if (!closing && expanded && attached != null) safelyShow(true)
        }
    }

    private fun testReference() {
        val pkg = CloudAccessService.targetPackage ?: return
        if (testingCapture || testingVision || controls.state != AutomationControls.State.RUNNING) return
        val app = application as CloudBotApplication
        val ref = app.selectedVisualReference()
        if (ref == null) {
            recognitionStatus = "Ayarlardan bir görsel referans seç."
            safelyShow(true)
            return
        }
        testingVision = true
        val token = ++recognitionGeneration
        recognitionStatus = "Görsel karşılaştırılıyor…"
        safelyShow(true)
        if (closing) { testingVision = false; return }
        app.visualReferences.worker.execute {
            val bitmap = try { app.visualReferences.load(ref) }
            catch (e: Exception) { errors.record(ErrorCode.REFERENCE_FAILED,e); null }
            catch (e: OutOfMemoryError) { errors.record(ErrorCode.REFERENCE_FAILED,e); null }
            main.post {
                if (closing || token != recognitionGeneration || controls.state != AutomationControls.State.RUNNING ||
                    CloudAccessService.targetPackage != pkg || app.visualReferences.selectedId() != ref.id) {
                    bitmap?.recycle()
                    testingVision = false
                    if (!closing && expanded && attached != null) safelyShow(true)
                } else if (bitmap == null) {
                    testingVision = false
                    recognitionStatus = "Referans okunamadı • Hata günlüğüne bak."
                    if (expanded && attached != null) safelyShow(true)
                } else {
                    CloudAccessService.analyzeReference(pkg,bitmap,app.visualReferences.calibration(ref)) { result ->
                        bitmap.recycle()
                        testingVision = false
                        if (!closing && token == recognitionGeneration && CloudAccessService.targetPackage == pkg) {
                            val observation = observe(ref,result)
                            val match = observation.match
                            recognitionStatus = when (observation.status) {
                                RecognitionStatus.MATCHED -> ref.topic + " • ${result.candidates.size} sınırlı eşleşme adayı • " +
                                    ((match?.shapeScore ?: 0.0)*100).roundToInt() + "% şekil / " +
                                    ((match?.hsvScore ?: 0.0)*100).roundToInt() + "% renk"
                                RecognitionStatus.UNKNOWN -> ref.topic + " • Bilinmiyor / eşleşme yok"
                                RecognitionStatus.UNAVAILABLE -> "Karşılaştırma yapılamadı: " + result.failure?.name
                            }
                        }
                        if (!closing && expanded && attached != null) safelyShow(true)
                    }
                }
            }
        }
    }

    private fun testOcr() {
        val pkg = CloudAccessService.targetPackage ?: return
        if (testingCapture || testingVision || taskRunner.running ||
            controls.state != AutomationControls.State.RUNNING) return
        if (pkg != com.bulut.cloudbot.automation.AutomationRunner.GAME_PACKAGE) {
            ocrStatus = "OCR için Hay Day oturumu seç."
            safelyShow(true)
            return
        }
        testingVision = true
        val token = ++recognitionGeneration
        ocrStatus = "3 ayrı karede yerel OCR doğrulanıyor…"
        safelyShow(true)
        if (closing) { testingVision = false; return }
        CloudAccessService.analyzeOcr(pkg,debugEnabled) { result ->
            testingVision = false
            if (!closing && token == recognitionGeneration && CloudAccessService.targetPackage == pkg) {
                val now=System.currentTimeMillis()
                val edit=preferences.edit()
                result.counters.forEach { reading ->
                    edit.putLong("hud_value_"+reading.kind.name,reading.value)
                    edit.putLong("hud_time_"+reading.kind.name,now)
                }
                edit.apply()
                ocrStatus = buildString {
                    append("OCR • ${result.sampledFrames}/3 kare • ${result.elapsedMs} ms")
                    result.failure?.let { append(" • "+it.name) }
                    HudKind.entries.forEach { kind ->
                        val current=result.counters.firstOrNull { it.kind==kind }?.value
                        append("\n"+kind.title+": ")
                        fun fmt(value: Long) = String.format(java.util.Locale("tr","TR"),"%,d",value)
                        if (current != null) append(fmt(current)+" (doğrulandı)")
                        else {
                            append("Okunamadı / doğrulanmadı")
                            val previous=preferences.getLong("hud_value_"+kind.name,-1L)
                            val at=preferences.getLong("hud_time_"+kind.name,0L)
                            if (previous >= 0 && at > 0) append(" • Son: "+fmt(previous)+" ("+
                                java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,
                                    java.text.DateFormat.SHORT).format(java.util.Date(at))+")")
                        }
                    }
                }
                if (result.debug != null && expanded && attached != null) {
                    showDebug(result.debug); return@analyzeOcr
                }
            }
            result.debug?.release()
            if (!closing && expanded && attached != null) safelyShow(true)
        }
    }

    private fun testScene() {
        val pkg = CloudAccessService.targetPackage ?: return
        if (testingCapture || testingVision || taskRunner.running ||
            controls.state != AutomationControls.State.RUNNING) return
        if (pkg != com.bulut.cloudbot.automation.AutomationRunner.GAME_PACKAGE) {
            sceneStatus = "Nesne taraması için Hay Day oturumu seç."
            safelyShow(true); return
        }
        val app = application as CloudBotApplication
        val token = ++recognitionGeneration
        val offset = sceneOffset
        testingVision = true
        sceneStatus = "Yerel nesne taraması hazırlanıyor…"
        safelyShow(true)
        if (closing) { testingVision = false; return }
        app.visualReferences.worker.execute {
            val templates = mutableListOf<com.bulut.cloudbot.vision.SceneTemplate>()
            var index: com.bulut.cloudbot.vision.SceneCatalog.Index? = null
            try {
                val built = com.bulut.cloudbot.vision.SceneCatalog.index(app)
                for (entry in com.bulut.cloudbot.vision.scenePage(built.references,offset)) {
                    val bitmap = app.visualReferences.load(entry.reference)
                    templates.add(com.bulut.cloudbot.vision.SceneTemplate(entry.label,entry.reference,bitmap,
                        app.visualReferences.calibration(entry.reference)))
                }
                index = built
            } catch (e: Exception) { errors.record(ErrorCode.REFERENCE_FAILED,e) }
            catch (e: OutOfMemoryError) { errors.record(ErrorCode.REFERENCE_FAILED,e) }
            main.post {
                val ready = index
                if (closing || token != recognitionGeneration || controls.state != AutomationControls.State.RUNNING ||
                    CloudAccessService.targetPackage != pkg || ready == null) {
                    templates.forEach { it.bitmap.recycle() }
                    testingVision = false
                    if (token == recognitionGeneration && !closing) sceneStatus = "Nesne taraması hazırlanamadı."
                    if (!closing && expanded && attached != null) safelyShow(true)
                } else {
                    CloudAccessService.analyzeScene(pkg,templates,ready.references.size,ready.lexicon,debugEnabled) { result ->
                        templates.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
                        testingVision = false
                        if (!closing && token == recognitionGeneration && CloudAccessService.targetPackage == pkg) {
                            if (result.scannedReferences > 0 && ready.references.isNotEmpty())
                                sceneOffset = ((offset.toLong()+result.scannedReferences)%ready.references.size).toInt()
                            val errors = listOfNotNull(result.visualFailure?.let { "OpenCV: "+it.name },
                                result.ocrFailure?.let { "OCR: "+it.name })
                            val kinds = result.objects.filter { it.evidence != com.bulut.cloudbot.vision.ObjectEvidence.CATALOG_LABEL }
                                .groupingBy { it.kind }.eachCount()
                            val summary = com.bulut.cloudbot.vision.ObjectKind.values().joinToString(" • ") {
                                val name = when (it) {
                                    com.bulut.cloudbot.vision.ObjectKind.FIELD -> "Tarla"
                                    com.bulut.cloudbot.vision.ObjectKind.CROP -> "Ekin"
                                    com.bulut.cloudbot.vision.ObjectKind.PRODUCT -> "Ürün"
                                    com.bulut.cloudbot.vision.ObjectKind.MACHINE -> "Makine"
                                    com.bulut.cloudbot.vision.ObjectKind.ANIMAL -> "Hayvan"
                                    com.bulut.cloudbot.vision.ObjectKind.DETECTED_UNKNOWN -> "Diğer"
                                }
                                "$name ${kinds[it] ?: 0}"
                            }
                            sceneStatus = buildString {
                                append("Adaylar • ${result.elapsedMs} ms\n$summary")
                                append("\nOCR etiketleri (nesne sayılmaz): "+result.objects.count { it.evidence == com.bulut.cloudbot.vision.ObjectEvidence.CATALOG_LABEL })
                                append("\nGörsel referans: ${result.scannedReferences}/${result.availableReferences}")
                                if (result.availableReferences == 0) append(" (kayıtlı görsel yok)")
                                if (errors.isNotEmpty()) append("\n"+errors.joinToString(" / "))
                                result.objects.take(5).forEach { obj ->
                                    val evidence = when (obj.evidence) {
                                        com.bulut.cloudbot.vision.ObjectEvidence.FIELD_PATTERN -> "şekil adayı"
                                        com.bulut.cloudbot.vision.ObjectEvidence.CATALOG_LABEL -> "OCR etiketi"
                                        com.bulut.cloudbot.vision.ObjectEvidence.LOCAL_REFERENCE -> "görsel eşleşme"
                                        com.bulut.cloudbot.vision.ObjectEvidence.RF_DETR_CANDIDATE -> "RF-DETR adayı"
                                    }
                                    append("\n${obj.label} • $evidence • ${(obj.confidence*100).roundToInt()}/100")
                                    append(" • (${obj.screenX.roundToInt()},${obj.screenY.roundToInt()})")
                                    obj.scale?.let { append(" • x"+String.format(java.util.Locale.ROOT,"%.2f",it)) }
                                }
                                append("\nGözlem amaçlı; dokunma yapılmaz.")
                            }
                            if (result.debug != null && expanded && attached != null) {
                                showDebug(result.debug); return@analyzeScene
                            }
                        }
                        result.debug?.release()
                        if (!closing && expanded && attached != null) safelyShow(true)
                    }
                }
            }
        }
    }

    private fun showLearning(request: com.bulut.cloudbot.vision.LearningReview,
                             done: (com.bulut.cloudbot.vision.LearningDecision?)->Unit):Boolean {
        if(closing || !taskRunner.running || reviewVisible) return false
        return try {
            detach()
            expanded=false
            reviewVisible=true
            val bounds=usableBounds()
            val lp=layout(true).apply {
                width=bounds.width();height=bounds.height();x=bounds.left;y=bounds.top
            }
            val view=ui.learningPreview(request,done)
            attachWindow(view,lp)
            true
        } catch(e:Exception) {
            reviewVisible=false
            errors.record(ErrorCode.OVERLAY_FAILED,e)
            if(!closing) safelyShow(false)
            false
        }
    }
    private fun dismissLearning() {
        if(!reviewVisible) return
        reviewVisible=false
        if(!closing) safelyShow(false) else detach()
    }

    private fun showDebug(snapshot: DebugSnapshot) {
        if (closing || taskRunner.running) { snapshot.release(); return }
        try {
            detach()
            debugSnapshot=snapshot
            val bounds=usableBounds()
            val lp=layout(true).apply {
                width=bounds.width(); height=bounds.height()
                x=bounds.left; y=bounds.top
            }
            val view=ui.visionPreview(snapshot) { safelyShow(true) }
            attachWindow(view,lp)
        } catch (e: Exception) {
            snapshot.release()
            debugSnapshot=null
            fail(ErrorCode.OVERLAY_FAILED,e)
        }
    }

    private fun performControl(startAgent: Boolean = false, action: () -> Boolean) {
        if(startAgent && (application as CloudBotApplication).tasks.selected().isEmpty()) {
            openPage("tasks");return
        }
        restoreOnTaskStop=false
        taskRunner.stop()
        recognitionGeneration++
        recognitionStatus = null
        ocrStatus = null
        sceneStatus = null
        sceneOffset = 0
        visionStatus = null
        captureStatus = null
        try {
            controlError = !action()
            if (controlError) errors.record(ErrorCode.DECISION_FAILED,IllegalStateException("Engine rejected control"))
        } catch (e: Exception) {
            controlError = true
            errors.record(ErrorCode.DECISION_FAILED,e)
        }
        if (startAgent && !controlError && controls.state == AutomationControls.State.RUNNING) {
            restoreOnTaskStop=true
            safelyShow(false)
            if (!closing) taskRunner.start()
        } else safelyShow(true)
    }

    private fun pageIntent(page: String) = Intent(this,MainActivity::class.java)
        .putExtra(EXTRA_PAGE,page).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun openPage(page: String) {
        restoreOnTaskStop=false
        taskRunner.stop()
        try {
            CloudAccessService.stopSession()
            controls.reset()
            show(false)
            startActivity(pageIntent(page))
        } catch (e: Exception) { fail(ErrorCode.OVERLAY_FAILED,e) }
    }

    @Suppress("DEPRECATION")
    private fun buildNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
            ?: error("Notification manager unavailable")
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL,"CloudBot kontrol paneli",NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(this,1,pageIntent("settings"),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val close = PendingIntent.getService(this,2,Intent(this,OverlayService::class.java).setAction(ACTION_CLOSE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this,CHANNEL) else Notification.Builder(this)
        return builder.setSmallIcon(R.drawable.ic_wheat).setContentTitle("CloudBot")
            .setContentText("Yüzen kontrol paneli açık").setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(open).addAction(R.drawable.ic_wheat,"Paneli kapat",close).build()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        cancelTeaching()
        if (reviewVisible) taskRunner.stop("Ekran yönü değişti; görsel onay iptal edildi.")
        if (attached != null) safelyShow(expanded)
    }

    private fun detach() {
        panelReady = false
        cancelRunnerRefresh()
        windowOwner.remove(::removeRegisteredWindow)
        params = null
        debugSnapshot?.release()
        debugSnapshot=null
    }

    private fun fail(code: ErrorCode, e: Exception) {
        preferences.edit().putBoolean(FAILED,true).apply()
        errors.record(code,e)
        closePanel()
    }

    private fun closePanel() {
        restoreOnTaskStop=false
        closing=true
        cancelTeaching()
        taskRunner.stop()
        panelReady = false
        closing = true
        CloudAccessService.stopSession()
        controls.reset()
        // Remove synchronously before a new service start can be requested.
        try { detach() } catch(e:Exception) { errors.record(ErrorCode.OVERLAY_FAILED,e) }
        stopSelf()
    }

    override fun onDestroy() {
        restoreOnTaskStop=false
        closing=true
        cancelTeaching()
        taskRunner.stop()
        panelReady = false
        closing = true
        CloudAccessService.removeListener(accessChanged)
        CloudAccessService.stopSession()
        try {
            if (controls.canStop && !controls.stop()) {
                errors.record(ErrorCode.DECISION_FAILED,IllegalStateException("Engine did not stop"))
            }
        } catch (e: Exception) { errors.record(ErrorCode.DECISION_FAILED,e) }
        try { detach() } catch (e: Exception) { errors.record(ErrorCode.OVERLAY_FAILED,e) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}





