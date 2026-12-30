# CloudBot
Rootsuz Android ekran otomasyonu araştırması için arayüz ve proje altyapısı.
Bu sürüm (0.1.0) yalnızca programatik Kotlin View tabanlı arayüzü içerir; motor yoktur.

- Android min 24 / hedef 36, JDK 17, Gradle 8.13.
- Merkezi tema ve ortak bileşenler: [Tasarım standardı](docs/UI_DESIGN_SYSTEM.md).
- CI: python3 scripts/check_theme_gate.py, gradle :app:testDebugUnitTest :app:lintRelease :app:assembleRelease.
- Her başarılı main CI çalışması, `v0.1.<run_number>` sürümünde doğrudan `CloudBot.apk` dosyasını [Releases](https://github.com/Viozey1/CloudBot/releases) bölümüne test ön sürümü olarak yayımlar. APK için ZIP artifact yoktur. Sürüm kodu CI run numarasıdır; yeniden çalıştırmalar aynı sürümü korur. Kalıcı imzalama için iki zorunlu repository secret kullanılır: `CLOUDBOT_KEYSTORE_B64` ve `CLOUDBOT_KEYSTORE_PASSWORD`. Bunlar yoksa CI yayın yapmaz. Fiziksel cihaz testi ayrıca gerekir.
