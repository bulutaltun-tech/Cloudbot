package com.bulut.cloudbot

import android.app.Activity
import com.bulut.cloudbot.access.CloudAccessService
import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.bulut.cloudbot.overlay.OverlayService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import com.bulut.cloudbot.diagnostics.ErrorCode
import com.bulut.cloudbot.diagnostics.ErrorEntry
import com.bulut.cloudbot.diagnostics.ErrorJournal
import com.bulut.cloudbot.ui.CloudKind
import com.bulut.cloudbot.ui.CloudTokens
import com.bulut.cloudbot.ui.CloudUi
import com.bulut.cloudbot.ui.CloudTextStyle
import com.bulut.cloudbot.ui.ThemeMode
import com.bulut.cloudbot.knowledge.CatalogItem
import com.bulut.cloudbot.vision.VisualReference
import com.bulut.cloudbot.update.UpdatePhase
import com.bulut.cloudbot.download.TransferService

class MainActivity : Activity() {
    private enum class Page { HOME, SETTINGS, ERRORS, KNOWLEDGE, VISUAL, UPDATE, QWEN, TASKS }
    private val preferences by lazy { getSharedPreferences("cloudbot_ui", MODE_PRIVATE) }
    private var page = Page.HOME
    private var startupRecovery = false
    private var panelLaunchPending = false
    private var awaitingOverlay = false
    private var resumed = false
    private var notificationPending = false
    private var mode = ThemeMode.SYSTEM
    private lateinit var ui: CloudUi
    private var pendingReference: VisualReference? = null
    private var referenceBusy = false
    private var yoloImporting = false
    private var cropDialog: android.app.Dialog? = null
    private val cloudApp get() = application as CloudBotApplication
    private val updateChanged: () -> Unit = {
        if (resumed && !isFinishing && !isDestroyed && page == Page.UPDATE) render()
    }
    private val errors get() = (application as CloudBotApplication).errors
    private val qwenChanged: () -> Unit = {
        if (resumed && !isFinishing && !isDestroyed && page == Page.QWEN) render()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        mode = ThemeMode.from(preferences.getString("theme", null))
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val dark = CloudTokens.isDark(mode, systemDark)
        setTheme(if (dark) R.style.CloudThemeDark else R.style.CloudTheme)
        super.onCreate(savedInstanceState)
        page = savedInstanceState?.getString("page")
            ?.let { runCatching { Page.valueOf(it) }.getOrNull() } ?: when (intent.getStringExtra(OverlayService.EXTRA_PAGE)) {
                "settings" -> Page.SETTINGS
                "tasks" -> Page.TASKS
                "errors" -> Page.ERRORS
                "qwen" -> Page.QWEN
                "update" -> Page.UPDATE
                else -> Page.HOME
            }
        awaitingOverlay = savedInstanceState?.getBoolean("awaitingOverlay") ?: false
        notificationPending = savedInstanceState?.getBoolean("notificationPending") ?: false
        val pendingModule = savedInstanceState?.getString("reference_module")
        val pendingTopic = savedInstanceState?.getString("reference_topic")
        if (pendingModule != null && pendingTopic != null) {
            pendingReference = validReference(pendingModule,pendingTopic)
        }
        ui = CloudUi(this,dark)
        cloudApp.updates.addListener(updateChanged)
        cloudApp.qwenVision.addListener(qwenChanged)
        val priorCrash = runCatching { errors.read().firstOrNull { it.code == ErrorCode.APP_CRASH } }.getOrNull()
        if (priorCrash != null && priorCrash.timeMillis > preferences.getLong("recovered_crash_at",0L)) {
            showStartupRecovery()
        } else render()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("page",page.name)
        pendingReference?.let {
            outState.putString("reference_module",it.moduleId)
            outState.putString("reference_topic",it.topic)
        }
        outState.putBoolean("awaitingOverlay",awaitingOverlay)
        outState.putBoolean("notificationPending",notificationPending)
        super.onSaveInstanceState(outState)
    }
    private val accessChanged:()->Unit = { if(resumed && !startupRecovery && page==Page.SETTINGS) render() }
    override fun onResume() {
        super.onResume()
        resumed = true
        CloudAccessService.addListener(accessChanged)
        if (startupRecovery) return
        // Opening or returning to the app must never start the overlay by itself.
        // Only resume a panel request explicitly initiated before a permission screen.
        val pendingNotification = notificationPending
        notificationPending = false
        val returningFromOverlayPermission = awaitingOverlay
        awaitingOverlay = false
        render()
        if (pendingNotification || (returningFromOverlayPermission && Settings.canDrawOverlays(this))) {
            window.decorView.post {
                if (resumed && !isFinishing && !isDestroyed && !startupRecovery) {
                    if (pendingNotification) startPanelService() else launchPanel()
                }
            }
        }
    }
    override fun onPause() {
        resumed = false
        CloudAccessService.removeListener(accessChanged)
        super.onPause()
    }
    override fun onStop() {
        super.onStop()
    }
    override fun onDestroy() {
        cloudApp.qwenVision.removeListener(qwenChanged)
        cropDialog?.dismiss()
        cloudApp.updates.removeListener(updateChanged)
        super.onDestroy()
    }
    private fun navigate(destination: Page) {
        page = destination
        // Navigation changes the Activity's page only; panel launch is a separate action.
        render()
    }
    private fun requestOverlay() {
        if (Settings.canDrawOverlays(this)) { launchPanel(); return }
        try {
            awaitingOverlay = true
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            awaitingOverlay = false
            reportActionFailure(ErrorCode.PERMISSION_FAILED,e)
        }
    }
    private fun launchPanel() {
        if (!Settings.canDrawOverlays(this)) { render(); return }
        if (OverlayService.panelReady || panelLaunchPending || startupRecovery) { render(); return }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !preferences.getBoolean("notificationRequested",false)) {
            preferences.edit().putBoolean("notificationRequested",true).apply()
            try {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 51)
                return
            } catch (e: Exception) {
                errors.record(ErrorCode.PERMISSION_FAILED,e)
            }
        }
        startPanelService()
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if (requestCode == 51 && !isFinishing) {
            if (resumed) startPanelService() else notificationPending = true
        }
    }
    private fun startPanelService() {
        if (!resumed) { notificationPending = true; return }
        if (!Settings.canDrawOverlays(this)) { render(); return }
        if (panelLaunchPending || startupRecovery) return
        if (OverlayService.panelReady) { render(); return }
        panelLaunchPending = true
        try {
            getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE).edit().putBoolean(OverlayService.FAILED,false).apply()
            val service = Intent(this, OverlayService::class.java)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(service) else startService(service)
            awaitPanelReady(30)
        } catch (e: Exception) {
            panelLaunchPending = false
            reportActionFailure(ErrorCode.OVERLAY_FAILED,e)
        }
    }

    private fun awaitPanelReady(remaining: Int) {
        if (isDestroyed || isFinishing || !resumed || startupRecovery) {
            panelLaunchPending = false
            return
        }
        if (OverlayService.panelReady) {
            panelLaunchPending = false
            // The floating panel is ready; keep the Activity and selected page visible.
            render()
            return
        }
        val failed = getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE)
            .getBoolean(OverlayService.FAILED,false)
        if (failed || remaining <= 0) {
            panelLaunchPending = false
            if (!failed) {
                stopService(Intent(this,OverlayService::class.java))
                errors.record(ErrorCode.OVERLAY_FAILED,IllegalStateException("Panel startup timed out"))
            }
            render()
            if (!startupRecovery) ui.dialog("Panel açılmadı","Ana ekran açık kaldı. Hata günlüğünü kontrol et.",emptyList())
            return
        }
        window.decorView.postDelayed({ awaitPanelReady(remaining-1) },150L)
    }

    private fun render() {
        try {
            renderNormal()
        } catch (e: Exception) {
            errors.record(ErrorCode.APP_CRASH,e)
            showStartupRecovery()
        } catch (e: LinkageError) {
            errors.record(ErrorCode.APP_CRASH,e)
            showStartupRecovery()
        }
    }

    private fun showStartupRecovery() {
        startupRecovery = true
        awaitingOverlay = false
        notificationPending = false
        panelLaunchPending = false
        val entries = runCatching { errors.read() }.getOrDefault(emptyList())
        val crash = entries.firstOrNull { it.code == ErrorCode.APP_CRASH }
        val recent = (listOfNotNull(crash) + entries.filter { it !== crash }).take(5)
        val report = if (recent.isEmpty()) "Henüz kayıtlı hata yok." else recent.joinToString("\n\n") { it.report() }
        ui.recoveryScreen(this,report,{
            try {
                val clipboard = getSystemService(ClipboardManager::class.java) ?: error("Clipboard unavailable")
                clipboard.setPrimaryClip(ClipData.newPlainText("CloudBot hata günlüğü",report))
                android.widget.Toast.makeText(this,"Hata kaydı kopyalandı",android.widget.Toast.LENGTH_SHORT).show()
            } catch (e: Exception) { errors.record(ErrorCode.CLIPBOARD_FAILED,e) }
        },{
            val previous = entries.firstOrNull { it.code == ErrorCode.APP_CRASH }?.timeMillis ?: 0L
            preferences.edit().putLong("recovered_crash_at",previous).apply()
            startupRecovery = false
            page = Page.HOME
            render()
        })
    }

    private fun renderNormal() {
        val shell = ui.shell(page != Page.HOME,{ navigate(Page.HOME) },{ navigate(Page.SETTINGS) })
        if (page == Page.ERRORS) {
            renderErrors(shell)
        } else if (page == Page.KNOWLEDGE) {
            renderKnowledge(shell)
        } else if (page == Page.VISUAL) {
            renderVisualLibrary(shell)
        } else if (page == Page.QWEN) {
            renderQwen(shell)
        } else if (page == Page.UPDATE) {
            renderUpdate(shell)
        } else if (page == Page.TASKS) {
            val store=cloudApp.tasks
            val selected=store.selected().toMutableSet()
            ui.add(shell.body,ui.text("Görev yönetimi",CloudTextStyle.TITLE))
            ui.add(shell.body,ui.text("Yalnızca işaretlediğin görevler çalışır. Kaydet ve oyunda Başlat."))
            val count=ui.text("Seçili: ${selected.size}",CloudTextStyle.CAPTION)
            ui.add(shell.body,count)
            val boxes=mutableMapOf<com.bulut.cloudbot.automation.FarmTask,android.widget.CheckBox>()
            ui.add(shell.body,ui.button("Tümünü seç",CloudKind.SECONDARY) { boxes.values.forEach { it.isChecked=true } })
            ui.add(shell.body,ui.button("Seçimleri temizle",CloudKind.SECONDARY) { boxes.values.forEach { it.isChecked=false } })
            for((group,tasks) in com.bulut.cloudbot.automation.FarmTask.entries.groupBy { it.group }) {
                val card=ui.card()
                ui.add(card,ui.text(group,CloudTextStyle.SUBTITLE))
                for(task in tasks) {
                    val check=ui.check(task.title,task in selected) { checked ->
                        if(checked) selected.add(task) else selected.remove(task)
                        count.text="Seçili: ${selected.size}"
                    }
                    boxes[task]=check
                    ui.add(card,check,CloudTokens.smallSpacing)
                    val progress=store.progress(task)
                    if(progress.stage!=com.bulut.cloudbot.automation.TaskStage.READY)
                        ui.add(card,ui.text("Son aşama: ${progress.stage.name}",CloudTextStyle.CAPTION),CloudTokens.smallSpacing)
                }
                ui.add(shell.body,card)
            }
            ui.add(shell.body,ui.button("Görevleri kaydet") {
                store.saveSelection(selected);navigate(Page.SETTINGS)
            })
        } else if (page == Page.SETTINGS) {
            ui.add(shell.body, ui.text("Ayarlar",CloudTextStyle.TITLE))
            val overlay = ui.card()
            ui.add(overlay,ui.text("Yüzen kontrol paneli",CloudTextStyle.SUBTITLE))
            ui.add(overlay,ui.text(when {
                OverlayService.panelReady -> "Yüzen panel açık"
                Settings.canDrawOverlays(this) -> "Ekran üstü izin açık"
                else -> "Ekran üstü izin gerekli"
            },CloudTextStyle.CAPTION))
            ui.add(overlay,ui.button("Paneli aç") { requestOverlay() })
            ui.add(overlay,ui.button("Paneli kapat",CloudKind.SECONDARY) {
                stopService(Intent(this,OverlayService::class.java))
                render()
            })
            ui.add(shell.body,overlay)
            val access = ui.card()
            ui.add(access,ui.text("Erişilebilirlik servisi",CloudTextStyle.SUBTITLE))
            ui.add(access,ui.text(CloudAccessService.status(this),CloudTextStyle.CAPTION))
            ui.add(access,ui.text("Dokunma izni yalnızca Android ayarlarından verilir. Başlat, açık uygulamaya bir oturum bağlar; hiçbir görev kendiliğinden başlamaz."))
            ui.add(access,ui.button("Erişilebilirlik ayarları",CloudKind.SECONDARY) {
                try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                catch (e: Exception) { reportActionFailure(ErrorCode.PERMISSION_FAILED,e) }
            })
            ui.add(access,ui.button("Durumu yenile",CloudKind.SECONDARY) { render() })
            ui.add(shell.body,access)
            ui.add(shell.body,ui.button("Görev yönetimi • ${cloudApp.tasks.selected().size} seçili",CloudKind.SECONDARY) { navigate(Page.TASKS) })
            val knowledge = ui.card()
            ui.add(knowledge,ui.setting("Oyun bilgi kataloğu","Mekanikler",R.drawable.ic_info) {
                navigate(Page.KNOWLEDGE)
            })
            ui.add(shell.body,knowledge)
            val visuals = ui.card()
            ui.add(visuals,ui.setting("Görsel kütüphane","Referanslar",R.drawable.ic_info) {
                navigate(Page.VISUAL)
            })
            ui.add(shell.body,visuals)
            val qwen = ui.card()
            ui.add(qwen,ui.setting("Görsel yapay zekâ","YOLO · OpenCV · Qwen",R.drawable.ic_info) { navigate(Page.QWEN) })
            ui.add(shell.body,qwen)
            val appearance = ui.card()
            ui.add(appearance,ui.text("Görünüm",CloudTextStyle.SUBTITLE))
            ui.add(appearance, ui.setting("Tema",mode.label,R.drawable.ic_moon) {
                ui.dialog("Tema","Uygulama görünümünü seç.",ThemeMode.entries.map { item ->
                    item.label to { preferences.edit().putString("theme",item.name).apply(); recreate() }
                })
            })
            ui.add(shell.body,appearance)
            val updates = ui.card()
            ui.add(updates,ui.setting("Güncellemeleri kontrol et","Delta",R.drawable.ic_info) {
                navigate(Page.UPDATE)
                if (cloudApp.updates.state.phase in setOf(UpdatePhase.IDLE,UpdatePhase.CURRENT,UpdatePhase.FAILURE)) cloudApp.updates.check()
            })
            ui.add(shell.body,updates)
            val diagnostics = ui.card()
            ui.add(diagnostics,ui.text("Tanılama",CloudTextStyle.SUBTITLE))
            ui.add(diagnostics,ui.setting("Hata günlüğü","Kayıtlar",R.drawable.ic_info) {
                navigate(Page.ERRORS)
            })
            ui.add(shell.body,diagnostics)
            val about=ui.card()
            ui.add(about,ui.setting("Uygulama bilgisi","0.1." + cloudApp.updates.currentBuild(),R.drawable.ic_info) {
                ui.dialog("CloudBot 0.1." + cloudApp.updates.currentBuild(),"Ekran yakalama, görsel analiz ve yerel referans kütüphanesi altyapısı. Cihaz testi gereklidir.",emptyList())
            })
            ui.add(shell.body,about)
        } else {
            ui.add(shell.body,ui.text("Yüzen kontrol paneli",CloudTextStyle.TITLE))
            val state = ui.card()
            ui.add(state,ui.text("Buğday simgesi",CloudTextStyle.SUBTITLE))
            if (OverlayService.panelReady)
                ui.add(state,ui.text("Yüzen panel açık.",CloudTextStyle.CAPTION))
            ui.add(state,ui.text("CloudBot ekran kenarında çalışır. Simgeyi sürükleyebilir veya dokunarak kontrol panelini açabilirsin."))
            ui.add(state,ui.text(if (Settings.canDrawOverlays(this)) "Ekran üstü izin açık." else "Panel için diğer uygulamaların üzerinde gösterme izni gerekiyor.",CloudTextStyle.CAPTION))
            ui.add(state,ui.button(if (Settings.canDrawOverlays(this)) "Paneli aç" else "İzin ver") { requestOverlay() })
            ui.add(state,ui.button("Hata günlüğü",CloudKind.SECONDARY) { navigate(Page.ERRORS) })
            ui.add(shell.body,state)
        }
        ui.attach(this,shell)
    }

    private fun renderQwen(shell: CloudUi.Shell) {
        val engine=cloudApp.qwenVision
        val state=engine.state
        ui.add(shell.body,ui.text("Görsel yapay zekâ",CloudTextStyle.TITLE))
        ui.add(shell.body,ui.button("Ayarlara dön",CloudKind.SECONDARY) { navigate(Page.SETTINGS) })
        val panel=ui.card()
        ui.add(panel,ui.text("Qwen3-VL 2B • Gerektiğinde muhakeme",CloudTextStyle.SUBTITLE))
        ui.add(panel,ui.text("Model yaklaşık 1,55 GB; APK dışında. İndirdikten sonra Hay Day açıkken buğday panelinden Başlat. Model oturum boyunca bellekte kalır."))
        ui.add(panel,ui.text(state.text,CloudTextStyle.CAPTION))
        if (!engine.supported) ui.add(panel,ui.text("Android 28+ ARM64 gereklidir."))
        else if (state.busy) ui.add(panel,ui.button(if(engine.agentRunning) "Durdur" else "Duraklat",CloudKind.SECONDARY) { engine.cancel() })
        else ui.add(panel,ui.button(if (engine.installed) "Modeli doğrula" else if(engine.partialAvailable) "İndirmeye devam et" else "Modeli indir") { engine.download();downloadNotifications() })
        if(state.result.isNotBlank()) ui.add(panel,ui.text(state.result))
        ui.add(shell.body,panel)
        val detector=cloudApp.yoloVision
        val yolo=ui.card()
        ui.add(yolo,ui.text("YOLO11n • Yerel refleks",CloudTextStyle.SUBTITLE))
        ui.add(yolo,ui.text(detector.status))
        ui.add(yolo,ui.text("717 sınıflı doğrulanmış ONNX model APK içinde hazır gelir. YOLO adayları OpenCV ve öğrenme doğrulamasını destekler; model seçmeniz gerekmez.",CloudTextStyle.CAPTION))
        if(yoloImporting) ui.add(yolo,ui.text("Model doğrulanıyor…"))
        else ui.add(yolo,ui.button("ONNX modelini yeniden yükle",CloudKind.SECONDARY) {
            try { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE);type="*/*"
            },73) } catch(e:Exception) { reportActionFailure(ErrorCode.VISION_FAILED,e) }
        })
        if(detector.installed) {
            ui.add(yolo,ui.button(if(detector.enabled) "YOLO'yu kapat" else "YOLO'yu aç",CloudKind.SECONDARY) { detector.enable(!detector.enabled);render() })
            ui.add(yolo,ui.button(if(detector.accelerated) "NNAPI denemesini kapat" else "NNAPI hızlandırmayı dene",CloudKind.SECONDARY) { detector.acceleration(!detector.accelerated);render() })
        }
        ui.add(shell.body,yolo)
    }

    private fun renderKnowledge(shell: CloudUi.Shell) {
        ui.add(shell.body,ui.text("Oyun bilgi kataloğu",CloudTextStyle.TITLE))
        ui.add(shell.body,ui.button("Ayarlara dön",CloudKind.SECONDARY) { navigate(Page.SETTINGS) })
        ui.add(shell.body,ui.button("Ürünler, makineler ve tarifler",CloudKind.SECONDARY) { showFarmCatalog() })
        val catalog = (application as CloudBotApplication).farmKnowledge
        if (catalog == null) {
            ui.add(shell.body,ui.text("Katalog okunamadı. Hata günlüğünü kontrol et.",CloudTextStyle.CAPTION))
            return
        }
        ui.add(shell.body,ui.text(catalog.modules.size.toString() + " mekanik ailesi · " + catalog.topicCount + " konu",CloudTextStyle.SUBTITLE))
        ui.add(shell.body,ui.text("Seviye tek başına erişim garantisi değildir. Katalog bilgi amaçlıdır; görev çalıştırmaz.",CloudTextStyle.CAPTION))
        catalog.modules.groupBy { it.area }.forEach { (area, modules) ->
            val card = ui.card()
            ui.add(card,ui.text(area,CloudTextStyle.SUBTITLE))
            modules.forEach { module ->
                val level = module.minFarmLevel?.let { "Seviye " + it + "+" } ?: "Koşul doğrulanmalı"
                ui.add(card,ui.setting(module.title,level,R.drawable.ic_info) {
                    val details = listOf(
                        level,
                        if (module.seasonal) "Aktif etkinlik gerekli." else "",
                        "Konular: " + module.mechanics.joinToString(", "),
                        "Gerekli gözlemler: " + module.observations.joinToString(", ")
                    ).filter { it.isNotBlank() }.joinToString("\n\n")
                    ui.dialog(module.title,details,emptyList())
                })
            }
            ui.add(shell.body,card)
        }
    }

    private fun validReference(moduleId: String,topic: String): VisualReference? =
        cloudApp.knownReference(moduleId,topic)

    private fun showFarmCatalog() {
        val db = cloudApp.farmCatalog
        if (db == null) {
            ui.dialog("Ürün ve tarif kataloğu","Katalog okunamadı; hata günlüğünü kontrol et.",emptyList())
            return
        }
        val groups = listOf("crop" to "Tarla ürünleri","machine" to "Makineler",
            "manufactured" to "Üretim tarifleri","ingredient" to "Diğer malzemeler")
        val options = groups.map { (kind,label) ->
            val items = db.items.filter { it.kind == kind }
            "$label (${items.size})" to {
                if (kind == "manufactured") {
                    val machines = items.groupBy { it.machineId }
                    ui.dialog(label,"Makine seç.",machines.map { (id,products) ->
                        (id?.let { db.item(it)?.name } ?: "Diğer") to { showCatalogItems(label,products) }
                    })
                } else showCatalogItems(label,items)
            }
        } + listOf(
            "Hayvanlar, kasaba, balıkçılık ve etkinlikler" to { showCatalogDomains() },
            "OpenCV test görsellerini doğrula" to { testCatalogCalibration() })
        ui.dialog("Çevrimdışı ürün kataloğu","Topluluk kaynaklarından araştırılan normal süreler ve azami satış fiyatları. Seviye erişim garantisi değildir. Stoklar elle girilir; eski kayıtlar bilinmiyor sayılır. Eksik tarifler tamamlanmış sayılmaz.",options)
    }

    private fun showCatalogDomains() {
        val db = cloudApp.farmCatalog ?: return
        val groups = listOf("farm_animal" to "Çiftlik hayvanları", "pet" to "Evcil hayvanlar",
            "sanctuary" to "Koruma alanı", "town_building" to "Kasaba hizmet binaları",
            "area" to "Bölgeler", "tree_crop" to "Meyve ağaçları ve çalılar", "event" to "Etkinlik türleri", "fish_species" to "Balık türleri", "town_visitor" to "Kasaba ziyaretçileri", "upcoming_feature" to "Duyurulan gelecek özellikler")
        ui.dialog("Oyun bilgileri", "Kaynaklı statik gözlemler; topluluk raporları, çelişkiler ve gelecek önizlemeleri ayrı belirtilir. Güncel etkinlik takvimi değildir.", groups.map { (kind, label) ->
            val entries = db.domains.filter { it.category == kind }
            "$label (${entries.size})" to {
                ui.dialog(label, "Bir kayıt seç.", entries.map { entry ->
                    entry.name to {
                        val details = mutableListOf<String>()
                        entry.level?.let { details.add("Bölge veya erişim seviyesi: $it") }
                        entry.reputationLevel?.let { details.add("İtibar seviyesi: $it") }
                        entry.facts.forEach { fact -> details.add("${fact.field}: ${fact.value} ${fact.unit}") }
                        details.add("Kayıt kaynağı: ${entry.source}")
                        entry.facts.map { it.source }.distinct().filter { it != entry.source }.forEach { details.add("Ek bilgi kaynağı: $it") }
                        val visualOptions=entry.recognitionReferences().mapIndexed { i,ref ->
                            ("Tanıma görseli ${i+1}" + if (cloudApp.visualReferences.has(ref)) " • Yerel" else " • Eksik") to { showReference(ref) }
                        }
                        ui.dialog(entry.name,details.joinToString("\n"),visualOptions)
                    }
                })
            }
        })
    }

    private fun showCatalogItems(title: String,items: List<CatalogItem>) {
        ui.dialog(title,"Bir kayıt seç.",items.map { item ->
            (item.name + (item.level?.let { " • Sv. $it" } ?: "")) to { showCatalogItem(item) }
        })
    }

    private fun showCatalogItem(item: CatalogItem) {
        val db = cloudApp.farmCatalog ?: return
        val details = mutableListOf(
            "Seviye: " + (item.level?.toString() ?: "Doğrulanmadı"),
            "Normal süre: " + (item.minutes?.let { "$it dakika" } ?: if (item.productionSeconds == 0) "Anlık" else "Belirtilmedi")
        )
        item.masteredSeconds?.let { details.add("Ustalık süresi: ${it / 60} dakika") }
        item.masterySource?.let { details.add("Ustalık kaynağı: $it") }
        item.feedServings?.let { details.add("Besleme porsiyonu: $it") }
        item.batchSource?.let { details.add("Çıktı kaynağı: $it") }
        item.machineId?.let { details.add("Makine: " + (db.item(it)?.name ?: it)) }
        item.buildCoins?.let { details.add("İlk makine maliyeti: $it altın") }
        item.unitPrice?.let { details.add(if (it == 0) "Yol kenarı dükkânında satılmaz" else "Azami tek ürün fiyatı: $it altın") }
        item.maxPrice10?.takeIf { it > 0 }?.let { details.add("Yol kenarı dükkânı azami 10 adet: $it altın") }
        item.price10Source?.let { details.add("10 adet fiyat kaynağı: $it") }
        item.xpMin?.let { details.add("XP: " + if (item.xpMax != null && item.xpMax != it) "$it–${item.xpMax}" else it.toString()) }
        item.buildSeconds?.let { details.add("İnşa süresi: $it saniye") }
        item.footprint?.let { details.add("Alan: $it") }
        item.reputationLevel?.let { details.add("Kasaba itibar seviyesi: $it") }
        item.origin?.let { details.add("Üretim kaynağı: " + it.replace('_',' ')) }
        item.wikiName?.let { details.add("Wiki kayıt adı: " + it.replace('_',' ')) }
        db.machineInstances(item.id).drop(1).forEach { instance ->
            details.add("Makine #${instance.ordinal}: Sv. ${instance.level}, ${instance.cost ?: "Bilinmiyor"} altın")
        }
        db.acquisitionRequirements(item.id).groupBy { it.optionGroup }.forEach { (group, requirements) ->
            details.add("Edinme seçeneği $group: " + requirements.joinToString { r ->
                "${r.quantity} × " + (db.item(r.itemId)?.name ?: r.itemId)
            })
        }
        if (item.kind == "manufactured" || item.kind == "crop") details.add("Parti çıktısı: " + (item.batchOutput?.toString() ?: "Bilinmiyor"))
        val inventory = try { cloudApp.inventory.snapshot() } catch (e: Exception) {
            errors.record(ErrorCode.KNOWLEDGE_FAILED,e); emptyMap()
        }
        val stock = inventory[item.id]
        if (item.kind != "machine") details.add("Son elle bildirilen adet: " + (stock?.amount?.toString() ?: "Bilinmiyor"))
        val availability = com.bulut.cloudbot.knowledge.InventoryAssessment.assess(db.ingredients(item.id),inventory,System.currentTimeMillis()).associateBy { it.itemId }
        if (item.kind == "manufactured") {
            details.add(if (item.recipeComplete) "Malzemeler:" else "Tarif henüz doğrulanmadı.")
            db.ingredients(item.id).forEach { ingredient ->
                val state = availability[ingredient.itemId]
                val status = when (state?.state) {
                    com.bulut.cloudbot.knowledge.IngredientState.SUFFICIENT -> "bildirilen stok yeterli"
                    com.bulut.cloudbot.knowledge.IngredientState.SHORTAGE -> "bildirilen stok eksik"
                    else -> "stok bilinmiyor/eski"
                }
                details.add("${ingredient.quantity} × " + (db.item(ingredient.itemId)?.name ?: ingredient.itemId) + " • " + status)
            }
            details.add("Bağlı malzeme türü: " + db.dependencies(item.id).size)
            db.ingredients(item.id).map { it.source }.distinct().forEach { details.add("Tarif kaynağı: $it") }
        }
        details.add("Kaynak: " + item.source)
        val options = item.references().map { ref ->
            val name = if (ref.topic.endsWith(":before")) "Başlangıç görseli" else "Sonuç görseli"
            (name + if (cloudApp.visualReferences.has(ref)) " • Yerel görsel var" else " • Eksik") to { showReference(ref) }
        }
        val stockOptions = if (item.kind == "machine") emptyList() else listOf("Stok adedini güncelle" to {
            ui.inventoryDialog(item.name,stock?.amount,{ qty ->
                try { cloudApp.inventory.save(item,qty); showCatalogItem(item) }
                catch (e: Exception) { reportActionFailure(ErrorCode.KNOWLEDGE_FAILED,e) }
            },{
                try { cloudApp.inventory.forget(item.id); showCatalogItem(item) }
                catch (e: Exception) { reportActionFailure(ErrorCode.KNOWLEDGE_FAILED,e) }
            })
        })
        val ingredientOptions = db.ingredients(item.id).mapNotNull { ingredient ->
            db.item(ingredient.itemId)?.let { dependency -> ("Malzeme: " + dependency.name) to { showCatalogItem(dependency) } }
        }
        ui.dialog(item.name,details.joinToString("\n"),stockOptions + ingredientOptions + options)
    }

    private fun testCatalogCalibration() {
        cloudApp.visualReferences.worker.execute {
            val verified = try { com.bulut.cloudbot.vision.CatalogCalibration.verify(this) }
            catch (e: Exception) { errors.record(ErrorCode.VISION_FAILED,e); false }
            catch (e: LinkageError) { errors.record(ErrorCode.VISION_FAILED,e); false }
            runOnUiThread {
                if (!isDestroyed && !isFinishing)
                    ui.dialog("OpenCV tanılama",if (verified) "Özgün test şekli beklenen konumda bulundu. Bu, oyun nesnesi tanıma testi değildir." else "Tanılama başarısız; hata günlüğünü kontrol et.",emptyList())
            }
        }
    }

    private fun renderVisualLibrary(shell: CloudUi.Shell) {
        ui.add(shell.body,ui.text("Görsel kütüphane",CloudTextStyle.TITLE))
        ui.add(shell.body,ui.button("Ayarlara dön",CloudKind.SECONDARY) { navigate(Page.SETTINGS) })
        val catalog = cloudApp.farmKnowledge
        if (catalog == null) {
            ui.add(shell.body,ui.text("Bilgi kataloğu okunamadı.",CloudTextStyle.CAPTION))
            return
        }
        ui.add(shell.body,ui.button("Ürün ve makine görselleri",CloudKind.SECONDARY) { showFarmCatalog() })
        val automation = com.bulut.cloudbot.automation.AutomationKnowledge(cloudApp)
        val ruleCard = ui.card()
        ui.add(ruleCard,ui.text("Görev kuralları",CloudTextStyle.SUBTITLE))
        ui.add(ruleCard,ui.text("Bir görseli başlangıç, farklı bir görseli sonuç olarak seç. Sonuç görünür ve başlangıç kaybolursa dokunma doğrulanır. En fazla iki kural.",CloudTextStyle.CAPTION))
        val configured = automation.rules()
        configured.forEach { rule ->
            val from = automation.reference(rule.trigger)?.topic ?: "Eksik görsel"
            val to = automation.reference(rule.outcome)?.topic ?: "Eksik görsel"
            val h = automation.experience(rule.id)
            ui.add(ruleCard,ui.text("$from → $to • Başarı: ${h.succeeded}, hata: ${h.failed}",CloudTextStyle.CAPTION))
        }
        ui.add(ruleCard,ui.text("Bekleyen başlangıç: " + (automation.pending()?.let { automation.reference(it)?.topic } ?: "Yok"),CloudTextStyle.CAPTION))
        ui.add(ruleCard,ui.button("Kuralları ve deneyimi temizle",CloudKind.SECONDARY) {
            ui.dialog("Kuralları temizle","Kayıtlı görev kuralları ve deneyim sayıları silinecek; görseller korunacak.",listOf("Temizle" to {
                automation.clearRules(); render()
            }))
        })
        ui.add(shell.body,ruleCard)
        val selected = cloudApp.selectedVisualReference()
        ui.add(shell.body,ui.text("Seçili görsel: " + (selected?.topic ?: "Yok"),CloudTextStyle.SUBTITLE))
        ui.add(shell.body,ui.text("Kendi ekran görüntünü seç ve nesneyi kırp. En az 16 × 16; en fazla 1024 piksel kenar ve 256.000 piksel alan. Yalnız seçilen bölge cihazda kalır.",CloudTextStyle.CAPTION))
        ui.add(shell.body,ui.text("Yerel referans: " + cloudApp.visualReferences.referenceCount(),CloudTextStyle.CAPTION))
        if (referenceBusy) {
            ui.add(shell.body,ui.text("Görsel işleniyor…",CloudTextStyle.CAPTION))
            return
        }
        catalog.modules.groupBy { it.area }.forEach { (area,modules) ->
            val card = ui.card()
            ui.add(card,ui.text(area,CloudTextStyle.SUBTITLE))
            modules.forEach { module ->
                ui.add(card,ui.setting(module.title,module.mechanics.size.toString() + " konu",R.drawable.ic_info) {
                    ui.dialog(module.title,"Görsel eklemek, seçmek veya silmek için konuyu seç.",module.mechanics.map { topic ->
                        val ref = VisualReference(module.id,topic)
                        val label = topic + if (cloudApp.visualReferences.has(ref)) " • Görsel var" else ""
                        label to { showReference(ref) }
                    })
                })
            }
            ui.add(shell.body,card)
        }
    }

    private fun showReference(ref: VisualReference) {
        if (referenceBusy) return
        val store = cloudApp.visualReferences
        val exists = store.has(ref)
        val options = mutableListOf<Pair<String,() -> Unit>>()
        if (exists) {
            options.add("Test için seç" to {
                try { store.select(ref); render() }
                catch (e: Exception) { reportActionFailure(ErrorCode.REFERENCE_FAILED,e) }
            })
            if (ref.moduleId != "scene_domain") {
            options.add("Görev başlangıcı olarak seç" to {
                try { com.bulut.cloudbot.automation.AutomationKnowledge(cloudApp).selectTrigger(ref); render() }
                catch (e: Exception) { reportActionFailure(ErrorCode.DECISION_FAILED,e) }
            })
            options.add("Görev sonucu olarak kaydet" to {
                try {
                    com.bulut.cloudbot.automation.AutomationKnowledge(cloudApp).saveOutcome(ref)
                    render()
                } catch (e: Exception) {
                    errors.record(ErrorCode.DECISION_FAILED,e)
                    ui.dialog("Kural kaydedilemedi","Farklı bir başlangıç görseli seç; en fazla iki kural kaydedilebilir.",emptyList())
                }
            })
            }
            options.add("Görseli değiştir" to { pickReference(ref) })
            options.add("Görseli sil" to {
                ui.dialog("Görseli sil","Yerel referans silinecek.",listOf("Sil" to {
                    referenceWork { store.delete(ref) }
                }))
            })
        } else options.add("Görsel ekle" to { pickReference(ref) })
        ui.dialog(ref.topic,if (exists) "Yerel referans mevcut." + (store.calibration(ref)?.let { " Kaynak: ${it.width} × ${it.height}." } ?: "") else "Henüz referans yok.",options)
    }

    @Suppress("DEPRECATION")
    private fun pickReference(ref: VisualReference) {
        if (referenceBusy || pendingReference != null) return
        pendingReference = ref
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
            }, 72)
        } catch (e: Exception) {
            pendingReference = null
            reportActionFailure(ErrorCode.REFERENCE_FAILED,e)
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int,resultCode: Int,data: Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode==73) {
            val uri=data?.data
            if(resultCode==RESULT_OK && uri!=null && !yoloImporting) {
                yoloImporting=true;render()
                cloudApp.yoloVision.install(uri) { ok ->
                    yoloImporting=false
                    if(!isFinishing && !isDestroyed) {
                        render()
                        ui.dialog(if(ok) "YOLO hazır" else "Model doğrulanamadı",
                            if(ok) "SHA-256 doğrulandı. Model yerel olarak etkin." else "Yalnızca doğrulanmış CloudBot ONNX dosyası kabul edilir.",emptyList())
                    }
                }
            }
            return
        }
        if (requestCode != 72) return
        val ref = pendingReference
        pendingReference = null
        val uri = data?.data
        if (resultCode != RESULT_OK || ref == null || uri == null) return
        val store = cloudApp.visualReferences
        if (referenceBusy) return
        referenceBusy = true
        render()
        store.worker.execute {
            val preview = try { store.preview(uri) }
            catch (e: Exception) { errors.record(ErrorCode.REFERENCE_FAILED,e); null }
            catch (e: OutOfMemoryError) { errors.record(ErrorCode.REFERENCE_FAILED,e); null }
            runOnUiThread {
                referenceBusy = false
                if (isFinishing || isDestroyed || page !in setOf(Page.VISUAL,Page.KNOWLEDGE)) {
                    preview?.bitmap?.recycle()
                } else if (preview == null) {
                    render()
                    ui.dialog("Görsel açılamadı","Geçerli bir ekran görüntüsü seç.",emptyList())
                } else {
                    render()
                    try {
                        cropDialog = ui.cropDialog(preview,{ region ->
                            referenceWork {
                                store.importCrop(ref,uri,region,preview.sourceWidth,preview.sourceHeight)
                                store.select(ref)
                            }
                        },{
                            preview.bitmap.recycle()
                            cropDialog = null
                        })
                    } catch (e: Exception) {
                        preview.bitmap.recycle()
                        errors.record(ErrorCode.REFERENCE_FAILED,e)
                    }
                }
            }
        }
    }

    private fun referenceWork(operation: () -> Unit) {
        if (referenceBusy) return
        referenceBusy = true
        render()
        cloudApp.visualReferences.worker.execute {
            val success = try {
                operation()
                true
            } catch (e: Exception) {
                errors.record(ErrorCode.REFERENCE_FAILED,e)
                false
            } catch (e: OutOfMemoryError) {
                errors.record(ErrorCode.REFERENCE_FAILED,e)
                false
            }
            runOnUiThread {
                referenceBusy = false
                if (!isFinishing && !isDestroyed && page in setOf(Page.VISUAL,Page.KNOWLEDGE)) {
                    render()
                    if (!success) ui.dialog("Görsel işlenemedi","Kırpılmış, geçerli ve uygun boyutlu bir görsel seç. Hata günlüğüne bak.",emptyList())
                }
            }
        }
    }

    private fun renderUpdate(shell: CloudUi.Shell) {
        val updater = cloudApp.updates
        val state = updater.state
        ui.add(shell.body,ui.text("Güncelleme",CloudTextStyle.TITLE))
        ui.add(shell.body,ui.text("Yüklü sürüm: 0.1." + updater.currentBuild(),CloudTextStyle.CAPTION))
        val card = ui.card()
        ui.add(card,ui.text(state.message,CloudTextStyle.SUBTITLE))
        if (state.total > 0) {
            val percent = (state.done*100/state.total).coerceIn(0,100)
            ui.add(card,ui.text(percent.toString() + "% • " + sizeLabel(state.done) + " / " + sizeLabel(state.total)))
        }
        if(state.phase==UpdatePhase.DOWNLOADING && state.total>0) ui.add(card,ui.text("Hız: "+sizeLabel(state.bytesPerSecond)+"/sn • kalan: "+sizeLabel((state.total-state.done).coerceAtLeast(0))))
        val offer = state.offer
        if (offer != null) {
            ui.add(card,ui.text("Yeni sürüm: 0.1." + offer.build,CloudTextStyle.CAPTION))
            ui.add(card,ui.text("Tam APK: " + sizeLabel(offer.apk.size),CloudTextStyle.CAPTION))
            offer.delta?.let { ui.add(card,ui.text("Delta: " + sizeLabel(it.asset.size),CloudTextStyle.CAPTION)) }
            offer.deltaUnavailable?.let { ui.add(card,ui.text("Delta yok: " + it.explanation,CloudTextStyle.CAPTION)) }
        }
        when (state.phase) {
            UpdatePhase.OFFER, UpdatePhase.FAILURE, UpdatePhase.PAUSED -> {
                if (offer != null) {
                    if (offer.delta != null)
                        ui.add(card,ui.button("Delta indir / devam et") { updater.download(false);downloadNotifications() })
                    ui.add(card,ui.button("Tam APK indir / devam et",CloudKind.SECONDARY) { updater.download(true);downloadNotifications() })
                }
                ui.add(card,ui.button("Tekrar kontrol et",CloudKind.SECONDARY) { updater.check() })
                ui.add(card,ui.button("GitHub erişim anahtarı",CloudKind.SECONDARY) { setUpdateCredential() })
            }
            UpdatePhase.DOWNLOADING, UpdatePhase.PATCHING, UpdatePhase.VERIFYING -> ui.add(card,ui.button("Duraklat",CloudKind.SECONDARY) { updater.pause() })
            UpdatePhase.IDLE, UpdatePhase.CURRENT -> {
                ui.add(card,ui.button("Güncellemeleri kontrol et") { updater.check() })
                ui.add(card,ui.button("GitHub erişim anahtarı",CloudKind.SECONDARY) { setUpdateCredential() })
            }
            UpdatePhase.READY -> ui.add(card,ui.button("Güncellemeyi kur") {
                if (!updater.canInstall() && Build.VERSION.SDK_INT >= 26) {
                    try { startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:" + packageName))) }
                    catch (e: Exception) { reportActionFailure(ErrorCode.PERMISSION_FAILED,e) }
                } else {
                    CloudAccessService.stopSession()
                    stopService(Intent(this,OverlayService::class.java))
                    updater.install()
                }
            })
            UpdatePhase.CONFIRM -> ui.add(card,ui.button("Android kurulumunu onayla") {
                val confirmation = updater.confirmationIntent()
                if (confirmation != null) {
                    try { startActivity(confirmation) }
                    catch (e: Exception) { reportActionFailure(ErrorCode.UPDATE_FAILED,e) }
                }
            })
            else -> Unit
        }
        ui.add(shell.body,card)
        if (state.phase in setOf(UpdatePhase.IDLE,UpdatePhase.CURRENT,UpdatePhase.OFFER,UpdatePhase.FAILURE,UpdatePhase.PAUSED)) {
            ui.add(shell.body,ui.button("Kayıtlı GitHub anahtarını unut",CloudKind.SECONDARY) {
                updater.credentials.clear()
                render()
            })
            ui.add(shell.body,ui.button("GitHub Releases",CloudKind.SECONDARY) {
                try { startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/bulutaltun-tech/Cloudbot/releases"))) }
                catch (e: Exception) { reportActionFailure(ErrorCode.UPDATE_FAILED,e) }
            })
        }
        ui.add(shell.body,ui.button("Ayarlara dön",CloudKind.SECONDARY) { navigate(Page.SETTINGS) })
    }

    private fun downloadNotifications() {
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED &&
            !preferences.getBoolean("download_notification_asked",false)) {
            preferences.edit().putBoolean("download_notification_asked",true).apply()
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),52)
        }
    }

    private fun setUpdateCredential() {
        ui.updateCredentialDialog { token,remember ->
            try {
                cloudApp.updates.credentials.set(token,remember)
                cloudApp.updates.check()
            } catch (_: Exception) {
                errors.record(ErrorCode.UPDATE_FAILED,IllegalStateException("Local update credential rejected"))
                ui.dialog("Erişim anahtarı","Geçerli bir GitHub okuma anahtarı gir.",emptyList())
            }
        }
    }
    private fun sizeLabel(bytes: Long): String =
        String.format(java.util.Locale.ROOT,"%.2f MB",bytes/1_000_000.0)

    private fun renderErrors(shell: CloudUi.Shell) {
        ui.add(shell.body,ui.text("Hata günlüğü",CloudTextStyle.TITLE))
        ui.add(shell.body,ui.button("Ayarlara dön",CloudKind.SECONDARY) { navigate(Page.SETTINGS) })
        val tools = ui.card()
        val entries = try {
            errors.read()
        } catch (_: Exception) {
            null
        }
        ui.add(tools,ui.text(
            if (entries == null) "Günlük okunamadı" else entries.size.toString() + " kayıt",
            CloudTextStyle.SUBTITLE))
        ui.add(tools,ui.text("Kayıtlar cihazda saklanır. Son " + ErrorJournal.MAX_ENTRIES +
            " hata tutulur; hassas hata mesajları maskelenir.",CloudTextStyle.CAPTION))
        ui.add(tools,ui.button("Yenile",CloudKind.SECONDARY) { render() })
        if (!entries.isNullOrEmpty()) {
            val report = entries.joinToString("\n\n") { it.report() }
            ui.add(tools,ui.button("Tümünü kopyala",CloudKind.SECONDARY) { copyReport(report) })
            ui.add(tools,ui.button("Tümünü paylaş",CloudKind.SECONDARY) { shareReport(report) })
        }
        if (entries == null || entries.isNotEmpty()) {
            ui.add(tools,ui.button("Günlüğü temizle",CloudKind.DANGER) {
                ui.dialog("Günlüğü temizle","Tüm hata kayıtları silinecek. Bu işlem geri alınamaz.",listOf(
                    "Temizle" to {
                        if (errors.clear()) render()
                        else ui.dialog("Hata","Günlük temizlenemedi.",emptyList())
                    }
                ))
            })
        }
        ui.add(shell.body,tools)
        if (entries == null) {
            ui.add(shell.body,ui.text("Yerel kayıt dosyası okunamadı. Yenileyebilir veya onay vererek günlüğü temizleyebilirsin.",CloudTextStyle.CAPTION))
        } else if (entries.isEmpty()) {
            ui.add(shell.body,ui.text("Henüz hata kaydı yok.",CloudTextStyle.CAPTION))
        } else {
            entries.forEach { entry -> renderErrorEntry(shell,entry) }
        }
    }

    private fun renderErrorEntry(shell: CloudUi.Shell, entry: ErrorEntry) {
        val card = ui.card()
        ui.add(card,ui.chip(entry.code.id + " · " + entry.code.module))
        ui.add(card,ui.text(entry.code.description,CloudTextStyle.SUBTITLE))
        ui.add(card,ui.text(entry.timeLabel(),CloudTextStyle.CAPTION))
        ui.add(card,ui.button("Hata detayları",CloudKind.SECONDARY) {
            val report = entry.report()
            ui.dialog("Hata detayları",report,listOf(
                "Kopyala" to { copyReport(report) },
                "Paylaş" to { shareReport(report) }
            ))
        })
        ui.add(shell.body,card)
    }

    private fun copyReport(report: String) {
        try {
            val clipboard = getSystemService(ClipboardManager::class.java)
                ?: throw IllegalStateException()
            clipboard.setPrimaryClip(ClipData.newPlainText("CloudBot hata günlüğü",report))
            ui.dialog("Hata günlüğü","Kayıt panoya kopyalandı.",emptyList())
        } catch (e: Exception) {
            reportActionFailure(ErrorCode.CLIPBOARD_FAILED,e)
        }
    }

    private fun shareReport(report: String) {
        try {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT,"CloudBot hata günlüğü")
                putExtra(Intent.EXTRA_TEXT,report)
            }
            startActivity(Intent.createChooser(intent,"Hata günlüğünü paylaş"))
        } catch (e: Exception) {
            reportActionFailure(ErrorCode.SHARE_FAILED,e)
        }
    }

    private fun reportActionFailure(code: ErrorCode, error: Exception) {
        val saved = errors.record(code,error)
        render()
        ui.dialog(code.id,code.description + if (saved) "" else " Hata kaydı da saklanamadı.",emptyList())
    }
}


