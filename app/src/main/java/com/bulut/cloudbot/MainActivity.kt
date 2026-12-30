package com.bulut.cloudbot

import android.app.Activity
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
    private enum class Page { HOME, SETTINGS, ERRORS }
    private val preferences by lazy { getSharedPreferences("cloudbot_ui", MODE_PRIVATE) }
    private var page = Page.HOME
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
            ?.let { runCatching { Page.valueOf(it) }.getOrNull() } ?: Page.HOME
        ui = CloudUi(this,dark)
        render()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("page",page.name); super.onSaveInstanceState(outState)
    }
    private fun navigate(destination: Page) { page = destination; render() }
    private fun render() {
        val shell = ui.shell(page != Page.HOME,{ navigate(Page.HOME) },{ navigate(Page.SETTINGS) })
        if (page == Page.ERRORS) {
            renderErrors(shell)
        } else if (page == Page.SETTINGS) {
            ui.add(shell.body, ui.text("Ayarlar",CloudTextStyle.TITLE))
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
            ui.add(shell.body,ui.text("Kontrol merkezi",CloudTextStyle.TITLE))
            val state = ui.card()
            ui.add(state,ui.chip("Kurulum aşaması"))
            ui.add(state,ui.text("Otomasyon motoru hazır değil",CloudTextStyle.SUBTITLE))
            ui.add(state,ui.text("Arayüz, tema ve hata günlüğü altyapısı hazır.",CloudTextStyle.CAPTION))
            ui.add(shell.body,state)
            val components=ui.card()
            ui.add(components,ui.text("Altyapı",CloudTextStyle.SUBTITLE))
            ui.add(components,ui.text("Ortak arayüz bileşenleri"))
            ui.add(components,ui.text("Kalıcı hata günlüğü",CloudTextStyle.CAPTION))
            ui.add(components,ui.divider())
            ui.add(components,ui.text("Ekran yakalama: eklenmedi",CloudTextStyle.CAPTION))
            ui.add(components,ui.text("Dokunma motoru: eklenmedi",CloudTextStyle.CAPTION))
            ui.add(shell.body,components)
        }
        ui.attach(this,shell)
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
