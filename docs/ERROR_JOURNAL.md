# CloudBot hata günlüğü

Ayarlar → Tanılama → Hata günlüğü. Son 60 kayıt, en yeni ilk sırada, uygulamaya özel
dosyada atomik olarak saklanır. Uygulama yeniden açıldığında kayıtlar kalır;
uygulama verilerini silmek veya uygulamayı kaldırmak kayıtları siler.

Her kayıt sabit hata kodu, yerel saat gösterimi için zaman damgası, modül,
sabit açıklama ve sınıf/metot/satırdan oluşan sınırlandırılmış stack trace içerir.
Exception mesajları, dosya adları, suppressed exception içeriği ve kullanıcı
girdisi saklanmaz. Hiçbir kayıt kendiliğinden ağ üzerinden gönderilmez.
Kullanıcı tek kaydı veya tüm kayıtları kopyalayabilir/paylaşabilir. Temizleme
geri alınamaz ve onay gerektirir.

## Yeni motorlar

Uygulama genelinde tek ErrorJournal örneğini kullanın:

```kotlin
val app = context.applicationContext as CloudBotApplication
app.errors.record(ErrorCode.CAPTURE_FAILED, exception)
```

Yeni hata tiplerini ErrorCode içine benzersiz ve kalıcı bir kodla ekleyin.
Ham mesajları, ekran görüntülerini, giriş verilerini, erişim tokenlarını veya
parolaları hata açıklamasına eklemeyin. Yakalanan hataları bu API ile kaydedin;
yakalanmayan JVM hataları Application içindeki işleyici tarafından kaydedilir.
İşleyici Android'in normal çökme mekanizmasını korur.

Native çökme, ANR, süreç öldürme veya disk dolması gibi durumlarda kayıt garanti
edilmez; log yazılamaması uygulamanın ikinci kez çökmesine yol açmamalıdır.
Henüz eklenmemiş motorlara ayrılan kodlar bu motorların çalıştığı anlamına gelmez.

## Cihaz testi (APK derlemesinden sonra)

1. Açık ve koyu tema ile Ayarlar → Hata günlüğünü açın.
2. Kontrollü JVM hata kaydından sonra uygulamayı yeniden açın; zaman, kod,
   modül ve detayları doğrulayın, hata mesajındaki deneme parolasının
   görünmediğinden emin olun.
3. Tek kayıt ve tüm kayıtları kopyalayın/paylaşın; temizlemeyi iptal edin,
   ardından onaylayın ve boş durumu doğrulayın.
4. Cihazda yeniden açınca temizlenen kayıtların geri gelmediğini doğrulayın.
