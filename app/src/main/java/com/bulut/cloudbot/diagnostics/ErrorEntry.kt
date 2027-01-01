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
    AGENT_TRACE("CB-AI-TRACE", "Qwen ajanı", "Karar ve eylem denetim kaydı."),
    DECISION_FAILED("CB-DEC-001", "Karar motoru", "Karar işlemi başarısız."),
    KNOWLEDGE_FAILED("CB-KNOW-001", "Bilgi kataloğu", "Mekanik kataloğu okunamadı."),
    REFERENCE_FAILED("CB-VIS-002", "Görsel kütüphane", "Görsel referans işlemi başarısız."),
    QWEN_FAILED("CB-AI-001", "Yerel görsel yapay zekâ", "Qwen indirme veya çıkarım işlemi başarısız."),
    UPDATE_FAILED("CB-UPD-001", "Güncelleme", "Güncelleme işlemi başarısız."),
    UPDATE_AUTH_MISSING("CB-UPD-002", "Güncelleme", "GitHub erişimi reddedildi; kayıtlı veya oturumluk anahtar yok."),
    UPDATE_AUTH_REJECTED("CB-UPD-003", "Güncelleme", "GitHub HTTP 401: anahtar geçersiz, iptal edilmiş veya süresi dolmuş."),
    UPDATE_AUTH_FORBIDDEN("CB-UPD-004", "Güncelleme", "GitHub HTTP 403: depo okuma izni veya hesap politikası engeli."),
    UPDATE_REPO_NOT_FOUND("CB-UPD-005", "Güncelleme", "GitHub HTTP 404: depo veya dosya bulunamadı ya da anahtar erişemiyor."),
    UPDATE_RATE_LIMIT("CB-UPD-006", "Güncelleme", "GitHub istek sınırına ulaşıldı; daha sonra tekrar dene."),
    UPDATE_ASSET_ACCESS("CB-UPD-007", "Güncelleme", "Yayın dosyası bağlantısı erişilemedi; tekrar kontrol et."),
    UPDATE_CHECK_FAILED("CB-UPD-008", "Güncelleme", "Sürüm bilgisi kontrolü veya yayın manifesti doğrulaması başarısız."),
    UPDATE_DOWNLOAD_FAILED("CB-UPD-009", "Güncelleme", "APK veya delta indirme/doğrulaması başarısız."),
    UPDATE_INSTALL_FAILED("CB-UPD-010", "Güncelleme", "Android APK kurulum oturumu başarısız."),
    UPDATE_HTTP_FAILED("CB-UPD-011", "Güncelleme", "GitHub beklenmeyen bir HTTP yanıtı verdi."),
    UPDATE_NETWORK_FAILED("CB-UPD-012", "Güncelleme", "GitHub bağlantısı kurulamadı veya ağ aktarımı kesildi.")
}

data class ErrorEntry(val timeMillis: Long, val code: ErrorCode, val trace: String, val build: Long? = null) {
    fun timeLabel(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.ROOT).format(Date(timeMillis))

    fun report(): String = listOf(
        code.id, timeLabel(), code.module, code.description,
        "Build: " + (build?.toString() ?: "bilinmiyor"),
        if (trace.isBlank()) "Stack trace yok." else trace
    ).joinToString("\n")
}
