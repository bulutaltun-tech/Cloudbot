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

class MainActivity : Activity() {
    private enum class Page { HOME, SETTINGS, ERRORS, KNOWLEDGE }
    private val preferences by lazy { getSharedPreferences("cloudbot_ui", MODE_PRIVATE) }
    private var page = Page.HOME
    private var awaitingOverlay = false
    private var attemptedLaunch = false
    private var resumed = false
    private var notificationPending = false
    private var mode = ThemeMode.SYSTEM
    private lateinit var ui: CloudUi
    private val errors get() = (application as CloudBotApplication).errors

    override fun onCreate(savedInstanceState: Bundle?) {
        mode = ThemeMode.from(preferences.getString("theme", null))
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val dark = CloudTokens.isDark(mode, systemDark)
        setTheme(if (dark) R.style.CloudThemeDark else R.style.CloudTheme)
        super.onCreate(savedInstanceState)
        page = savedInstanceState?.getString("page")
            ?.let { runCatching { Page.valueOf(it) }.getOrNull() } ?: when (intent.getStringExtra(OverlayService.EXTRA_PAGE)) {
                "settings" -> Page.SETTINGS
                "errors" -> Page.ERRORS
                else -> Page.HOME
            }
        awaitingOverlay = savedInstanceState?.getBoolean("awaitingOverlay") ?: false
        attemptedLaunch = savedInstanceState?.getBoolean("attemptedLaunch") ?: false
        notificationPending = savedInstanceState?.getBoolean("notificationPending") ?: false
        ui = CloudUi(this,dark)
        render()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("page",page.name)
        outState.putBoolean("awaitingOverlay",awaitingOverlay)
        outState.putBoolean("attemptedLaunch",attemptedLaunch)
        outState.putBoolean("notificationPending",notificationPending)
        super.onSaveInstanceState(outState)
    }
    override fun onResume() {
        super.onResume()
        resumed = true
        if (notificationPending) {
            notificationPending = false
            window.decorView.post { if (resumed && !isFinishing && !isDestroyed) startPanelService() }
            return
        }
        if (page != Page.HOME) { render(); return }
        val returning = awaitingOverlay
        awaitingOverlay = false
        val failed = getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE)
            .getBoolean(OverlayService.FAILED, false)
        if (Settings.canDrawOverlays(this) && (returning || (!attemptedLaunch && !failed))) {
            attemptedLaunch = true
            window.decorView.post { if (resumed && !isFinishing && !isDestroyed && page == Page.HOME) launchPanel() }
        } else render()
    }
    override fun onPause() {
        resumed = false
        super.onPause()
    }
    private fun navigate(destination: Page) {
        page = destination
        if (destination == Page.HOME && Settings.canDrawOverlays(this)) launchPanel()
        else render()
    }
    private fun requestOverlay() {
        if (Settings.canDrawOverlays(this)) { launchPanel(); return }
        try {
            page = Page.HOME
            attemptedLaunch = true
            awaitingOverlay = true
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            awaitingOverlay = false
            reportActionFailure(ErrorCode.PERMISSION_FAILED,e)
        }
    }
    private fun launchPanel() {
        if (!Settings.canDrawOverlays(this)) { render(); return }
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
        try {
            val service = Intent(this, OverlayService::class.java)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(service) else startService(service)
            finish()
        } catch (e: Exception) {
            reportActionFailure(ErrorCode.OVERLAY_FAILED,e)
        }
    }
    private fun render() {
        val shell = ui.shell(page != Page.HOME,{ navigate(Page.HOME) },{ navigate(Page.SETTINGS) })
        if (page == Page.ERRORS) {
            renderErrors(shell)
        } else if (page == Page.KNOWLEDGE) {
            renderKnowledge(shell)
        } else if (page == Page.SETTINGS) {
            ui.add(shell.body, ui.text("Ayarlar",CloudTextStyle.TITLE))
            val overlay = ui.card()
            ui.add(overlay,ui.text("Yüzen kontrol paneli",CloudTextStyle.SUBTITLE))
            ui.add(overlay,ui.text(if (Settings.canDrawOverlays(this)) "Ekran üstü izin açık" else "Ekran üstü izin gerekli",CloudTextStyle.CAPTION))
            ui.add(overlay,ui.button("Paneli aç") { requestOverlay() })
            ui.add(overlay,ui.button("Paneli kapat",CloudKind.SECONDARY) {
                stopService(Intent(this,OverlayService::class.java))
                render()
            })
            ui.add(shell.body,overlay)
            val access = ui.card()
            ui.add(access,ui.text("Erişilebilirlik servisi",CloudTextStyle.SUBTITLE))
            ui.add(access,ui.text(if (CloudAccessService.connected) "Bağlı" else "İzin gerekli veya servis henüz bağlı değil",CloudTextStyle.CAPTION))
            ui.add(access,ui.text("Dokunma izni yalnızca Android ayarlarından verilir. Başlat, açık uygulamaya bir oturum bağlar; hiçbir görev kendiliğinden başlamaz."))
            ui.add(access,ui.button("Erişilebilirlik ayarları",CloudKind.SECONDARY) {
                try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                catch (e: Exception) { reportActionFailure(ErrorCode.PERMISSION_FAILED,e) }
            })
            ui.add(access,ui.button("Durumu yenile",CloudKind.SECONDARY) { render() })
            ui.add(shell.body,access)
            val knowledge = ui.card()
            ui.add(knowledge,ui.setting("Oyun bilgi kataloğu","Mekanikler",R.drawable.ic_info) {
                navigate(Page.KNOWLEDGE)
            })
            ui.add(shell.body,knowledge)
            val appearance = ui.card()
            ui.add(appearance,ui.text("Görünüm",CloudTextStyle.SUBTITLE))
            ui.add(appearance, ui.setting("Tema",mode.label,R.drawable.ic_moon) {
                ui.dialog("Tema","Uygulama görünümünü seç.",ThemeMode.entries.map { item ->
                    item.label to { preferences.edit().putString("theme",item.name).apply(); recreate() }
                })
            })
            ui.add(shell.body,appearance)
            val diagnostics = ui.card()
            ui.add(diagnostics,ui.text("Tanılama",CloudTextStyle.SUBTITLE))
            ui.add(diagnostics,ui.setting("Hata günlüğü","Kayıtlar",R.drawable.ic_info) {
                navigate(Page.ERRORS)
            })
            ui.add(shell.body,diagnostics)
            val about=ui.card()
            ui.add(about,ui.setting("Uygulama bilgisi","0.1.0",R.drawable.ic_info) {
                ui.dialog("CloudBot 0.1.0","Arayüz ve hata günlüğü altyapısı. Ekran yakalama ve dokunma motorları henüz eklenmedi.",emptyList())
            })
            ui.add(shell.body,about)
        } else {
            ui.add(shell.body,ui.text("Yüzen kontrol paneli",CloudTextStyle.TITLE))
            val state = ui.card()
            ui.add(state,ui.text("Buğday simgesi",CloudTextStyle.SUBTITLE))
            ui.add(state,ui.text("CloudBot ekran kenarında çalışır. Simgeyi sürükleyebilir veya dokunarak kontrol panelini açabilirsin."))
            ui.add(state,ui.text(if (Settings.canDrawOverlays(this)) "Ekran üstü izin açık." else "Panel için diğer uygulamaların üzerinde gösterme izni gerekiyor.",CloudTextStyle.CAPTION))
            ui.add(state,ui.button(if (Settings.canDrawOverlays(this)) "Paneli aç" else "İzin ver") { requestOverlay() })
            ui.add(state,ui.button("Hata günlüğü",CloudKind.SECONDARY) { navigate(Page.ERRORS) })
            ui.add(shell.body,state)
        }
        ui.attach(this,shell)
    }

    private fun renderKnowledge(shell: CloudUi.Shell) {
        ui.add(shell.body,ui.text("Oyun bilgi kataloğu",CloudTextStyle.TITLE))
        ui.add(shell.body,ui.button("Ayarlara dön",CloudKind.SECONDARY) { navigate(Page.SETTINGS) })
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
