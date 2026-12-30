# CloudBot merkezi tasarım sistemi

Referans: Viozey1/KAMERA, docs/UI_DESIGN_SYSTEM.md, UI_SOZLUK.md, BulutUi.kt ve scripts/check_theme_gate.py.
Bulut Kamera'nın yaklaşımı korunur; kamera kodu, video yüzeyi, bağımlılıkları, marka logosu ve kaynakları taşınmaz.

- CloudTokens: renk paleti, boyutlar, köşeler, boşluklar, yazı rolleri ve tema seçimi.
- CloudUi: tek programatik View üretim/stil noktası. Kart, yazı, buton, giriş, ikon, ayar satırı, diyalog, navigasyon, ekran kabuğu.
- MainActivity: yalnızca ekran kompozisyonu, gezinme ve tema tercihleri.
- SVG-benzeri Android VectorDrawable ikonları; bitmap yok.
- Açık/koyu/sistem tercihi, yeniden oluşturma sırasında korunur.
- Android 16 hedefi; sistem çubukları ve ekran kesikleri için inset yönetimi.
- Ekranlar kaydırılabilir ve geniş ekranda içerik sütunu sınırlandırılır.
- Yeni ekranlar ortak fabrikadan üretilir; stil kodu ekrana gömülmez. CI tema kapısı sıfır ihlal şartı uygular.

| Tarif | Bileşen |
|---|---|
| Ana / ikincil / tehlikeli buton | CloudUi.button, CloudKind |
| Başlık / alt başlık / normal / küçük | CloudUi.text, CloudTextStyle |
| Kart / etiket / giriş | CloudUi.card / chip / input |
| Ayar / pencere | CloudUi.setting / dialog |
| Ekran kabuğu | CloudUi.shell / attach |

CI: tema kapısı, JUnit kontrast/tema testleri, Android lint, debug APK. Gerçek cihaz testi ayrı yapılır.
Bu sürüm hiçbir otomasyon servisi veya özel izin içermez; kalıcı yayın imzası da kapsam dışıdır.
