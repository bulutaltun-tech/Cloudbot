# CloudBot
Rootsuz Android ekran otomasyonu araştırması için arayüz ve proje altyapısı.
Bu sürüm (0.1.0) yalnızca programatik Kotlin View tabanlı arayüzü içerir; motor yoktur.

- Android min 24 / hedef 36, JDK 17, Gradle 8.13.
- Merkezi tema ve ortak bileşenler: [Tasarım standardı](docs/UI_DESIGN_SYSTEM.md).
- CI: python3 scripts/check_theme_gate.py, gradle :app:testDebugUnitTest :app:lintDebug :app:assembleDebug.
- GitHub Actions çıktısı: CloudBot-debug. Debug imzası geçicidir; fiziksel cihaz testi ayrıca gerekir.
