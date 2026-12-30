package com.bulut.cloudbot

import android.app.Activity
import android.content.res.Configuration
import android.os.Bundle
import com.bulut.cloudbot.ui.CloudTokens
import com.bulut.cloudbot.ui.CloudUi
import com.bulut.cloudbot.ui.CloudTextStyle
import com.bulut.cloudbot.ui.ThemeMode

class MainActivity : Activity() {
    private val preferences by lazy { getSharedPreferences("cloudbot_ui", MODE_PRIVATE) }
    private var settingsPage = false
    private var mode = ThemeMode.SYSTEM
    private lateinit var ui: CloudUi

    override fun onCreate(savedInstanceState: Bundle?) {
        mode = ThemeMode.from(preferences.getString("theme", null))
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val dark = CloudTokens.isDark(mode, systemDark)
        setTheme(if (dark) R.style.CloudThemeDark else R.style.CloudTheme)
        super.onCreate(savedInstanceState)
        settingsPage = savedInstanceState?.getBoolean("settings") ?: false
        ui = CloudUi(this,dark)
        render()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("settings",settingsPage); super.onSaveInstanceState(outState)
    }
    private fun navigate(settings: Boolean) { settingsPage = settings; render() }
    private fun render() {
        val shell = ui.shell(settingsPage,{ navigate(false) },{ navigate(true) })
        if (settingsPage) {
            ui.add(shell.body, ui.text("Ayarlar",CloudTextStyle.TITLE))
            val appearance = ui.card()
            ui.add(appearance,ui.text("Görünüm",CloudTextStyle.SUBTITLE))
            ui.add(appearance, ui.setting("Tema",mode.label,R.drawable.ic_moon) {
                ui.dialog("Tema","Uygulama görünümünü seç.",ThemeMode.entries.map { item ->
                    item.label to { preferences.edit().putString("theme",item.name).apply(); recreate() }
                })
            })
            ui.add(shell.body,appearance)
            val about=ui.card()
            ui.add(about,ui.setting("Uygulama bilgisi","0.1.0",R.drawable.ic_info) {
                ui.dialog("CloudBot 0.1.0","Yalnızca arayüz altyapısı. Ekran yakalama ve dokunma motorları henüz eklenmedi.",emptyList())
            })
            ui.add(shell.body,about)
        } else {
            ui.add(shell.body,ui.text("Kontrol merkezi",CloudTextStyle.TITLE))
            val state = ui.card()
            ui.add(state,ui.chip("Kurulum aşaması"))
            ui.add(state,ui.text("Otomasyon motoru hazır değil",CloudTextStyle.SUBTITLE))
            ui.add(state,ui.text("Bu sürüm yalnızca arayüz ve tema sistemini içerir.",CloudTextStyle.CAPTION))
            ui.add(shell.body,state)
            val components=ui.card()
            ui.add(components,ui.text("Altyapı",CloudTextStyle.SUBTITLE))
            ui.add(components,ui.text("Ortak arayüz bileşenleri"))
            ui.add(components,ui.divider())
            ui.add(components,ui.text("Ekran yakalama: eklenmedi",CloudTextStyle.CAPTION))
            ui.add(components,ui.text("Dokunma motoru: eklenmedi",CloudTextStyle.CAPTION))
            ui.add(shell.body,components)
        }
        ui.attach(this,shell)
    }
}
