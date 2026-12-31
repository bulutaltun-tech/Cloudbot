package com.bulut.cloudbot.diagnostics

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Stable, predefined explanations only. Never put credentials or user input into a code. */
enum class ErrorCode(val id: String, val module: String, val description: String) {
    APP_CRASH("CB-APP-001", "Uygulama", "Beklenmeyen uygulama hatası."),
    CLIPBOARD_FAILED("CB-UI-001", "Arayüz", "Hata kaydı panoya kopyalanamadı."),
    SHARE_FAILED("CB-UI-002", "Arayüz", "Hata kaydı paylaşılamadı."),
    PERMISSION_FAILED("CB-PERM-001", "İzinler", "İzin işlemi başarısız."),
    CAPTURE_FAILED("CB-CAP-001", "Ekran yakalama", "Ekran yakalama işlemi başarısız."),
    VISION_FAILED("CB-VIS-001", "Görüntü analizi", "Görüntü analizi başarısız."),
    GESTURE_FAILED("CB-GEST-001", "Dokunma motoru", "Dokunma işlemi başarısız."),
    OVERLAY_FAILED("CB-OVER-001", "Kontrol paneli", "Kontrol paneli işlemi başarısız."),
    DECISION_FAILED("CB-DEC-001", "Karar motoru", "Karar işlemi başarısız."),
    KNOWLEDGE_FAILED("CB-KNOW-001", "Bilgi kataloğu", "Mekanik kataloğu okunamadı."),
    REFERENCE_FAILED("CB-VIS-002", "Görsel kütüphane", "Görsel referans işlemi başarısız."),
    UPDATE_FAILED("CB-UPD-001", "Güncelleme", "Güncelleme işlemi başarısız.")
}

data class ErrorEntry(val timeMillis: Long, val code: ErrorCode, val trace: String) {
    fun timeLabel(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.ROOT).format(Date(timeMillis))

    fun report(): String = listOf(
        code.id, timeLabel(), code.module, code.description,
        if (trace.isBlank()) "Stack trace yok." else trace
    ).joinToString("\n")
}
