# Otonom çiftlik yönetimi
- Sabit görev kuyruğu ve görev tikleri yoktur. Her yeni sahne mevcut rutinleri, güvenilir hafızayı ve stok ihtiyacını birlikte değerlendirir. Başlat/Durdur ana kontrollerdir; öğretme ayrı ve isteğe bağlıdır.
- Hasat ve ekim, doğrulanmış RF-DETR ve görsel seçici geçişlerine bağlıdır. Son tohum ekilebilir; sıfır veya bilinmeyen stokta ekim yapılmaz.
- Hayvan, üretim, kamyon ve gemi için açık OCR bağlamı, eylem ve gereken hazır/stok kanıtları veya onaylı görsel geçişler gereklidir. Standart oyun ekranındaki gerçek etiketler ve hareketler fiziksel cihazda ayrıca doğrulanmalıdır.
- Satın alma yalnızca görünen, ürünle eşleşen, açıkça altın cinsinden belirtilmiş teklif, bilinen ihtiyaç ve yeterli bakiye ile mümkündür. Elmas, gerçek para, belirsiz fiyat ve öğretilmiş satın alma reddedilir. Sonuç iki yeni sahnede stok artışı ve tam bakiye düşüşü ile doğrulanır; belirsizlikte oturum durur. Otomatik market keşfi eklenmemiştir.
- Hedef başına tekrar sınırı/başarısızlık karantinası oturum içinde tutulur. Boş sahnede 2–60 saniye artan bekleme, başarılı eylemde sıfırlama ve yaşa göre önceliklendirme uygulanır.
- RF-DETR 712 sınıfı, katalog, OCR, OpenCV, mevcut imza, delta ve onaylı öğrenme verileri değişmez. Sentetik testler fiziksel cihazın yerini tutmaz.
