# Build 14 — Görüntü tanıma motoru

## Akış
- Android AccessibilityService, mevcut hedef pencere/oturum, güvenli ekran ve koordinat doğrulamalarından geçerek tek kare sağlar.
- VisionEngine tek işçi ve tek istek kapısı kullanır. Aynı batch için ekran gri/HSV dönüşümü yalnızca bir kez yapılır. Native Mat ve alt Mat'lar her iş sonunda bırakılır; kareler saklanmaz.
- Gri şekil korelasyonu ve HSV renk benzerliği birlikte aranır. Android piksel kopyası sRGB int renkleri kullanır; yeni referanslar desteklenen API'lerde sRGB olarak çözümlenir. Düşük dokulu şablonlar reddedilir.
- Elle seçilen referans için 3 ölçek ve ölçek başına en fazla 8 şekil zirvesi kontrol edilir. Örtüşen ölçek adayları IoU/merkez karşılaştırmasıyla birleştirilir. Panelde en güçlü aday ve sınırlı aday sayısı gösterilir; sayı kesin envanter/nesne sayımı değildir.
- Kaynak ekran boyutu biliniyorsa benzer en-boy oranlı hedef ekran için göreli ölçek tahmini yapılır; değilse standart ölçekler kullanılır. Oyun zoom'u ve fiziksel renk kalibrasyonu ölçülmüş değildir.
- Yedi motorun mevcut otomasyon yolu korunur: en fazla 4 referans, sabit 1.0 ölçek, .94 şekil / .95 HSV, birden çok farklı nesne veya birbiriyle örtüşen farklı kimlikler varsa batch başarısız olur. İncelenemeyen rakip şekil zirvesi veya geçersiz şablon da belirsizlik sayılır. OCR ve çoklu manuel adaylar dokunma üretmez.

## Kaynak ve bellek
- Arama 4 milyon piksel, referans 256 bin piksel, ölçeklenmiş referans 512 bin piksel ile sınırlı.
- Yerel referanslar 8 MiB'lık erişim sıralı bitmap önbelleğinde tutulur. Her çağıran bağımsız bitmap kopyasının sahibidir; değiştir/sil ve bellek baskısı durumunda önbellek temizlenir. Native Mat ve ekran kareleri cache'e girmez.
- Yerel kaynak görselleri kullanıcı seçer. Build 13'ün iki SQLite sentetik tanılama görseli yalnızca tanılama amaçlıdır. BuddyDesk yaklaşımından (ortak kare, sınırlı cache, karar öncesi/sonrası doğrulama) ve diğer proje araştırmasından genel mimari fikirler değerlendirilmiştir; hiçbir üçüncü taraf oyun görseli veya projesinden kod kopyalanmamıştır.

## OCR
- Panelde Hay Day oturumuna özel **OCR sayaç testi**. Paketlenmiş Google ML Kit Latin model bağımlılığı (com.google.mlkit:text-recognition:16.0.1); model indirme veya harici AI çıkarımı gerekmez. Kaynak: https://developers.google.com/ml-kit/vision/text-recognition/v2/android
- Yalnızca sınırları geçerli olan ve sayısal biçime uyan en fazla 32 aday, görüntü ve ekran koordinatları ile geçici olarak döner. Panel yalnız ilk dört adayı gösterir. Sayılar semantik olarak doğrulanmamıştır; metin ve ekran görüntüsü diske veya hata günlüğüne yazılmaz.
- OCR tek kareyi kopyalar, 15 saniyelik sonuç kapısı kullanır, sonuç geç veya oturum değişmişse atılır. Asenkron işlem bitmeden sonraki analiz açılmaz. Bitmap ve istemci sonuçta serbest bırakılır.

## Doğrulama
- Birim testleri: ölçek uyumu, kırpma sınırları, tekrar eden ve farklı nesnelerin ayrımı, renk yanlış eşleşmesi, OCR biçimi. Sentetik tanılama görselleri gerçek Hay Day nesneleri değildir.
- Android / OpenCV / OCR / kırpma UX'i gerçek cihazda denenmelidir. Doğruluk, RAM, CPU, pil ve hız ölçümleri elde edilmeden üretim başarısı iddia edilmez.
- Hesap güvenliği: Supercell otomasyon kullanımı nedeniyle yaptırım uygulayabilir; kullanıcı riski değerlendirmelidir.
