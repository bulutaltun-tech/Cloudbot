# Erişilebilirlik ve dokunma altyapısı

- Ayarlar > Erişilebilirlik ayarları: Android'in kendi ekranında CloudBot servisini kullanıcı açar. Servis Android tarafından bağlanır; kendi iznini vermez.
- Yüzen panelde Başlat, o anda erişilebilir aktif uygulamaya manuel dokunma oturumu bağlar. Duraklat yeni komutları engeller; Durdur oturumu kapatır. Panel kapanışı, ayar/günlük açılışı, ön planın başka uygulamaya geçtiği algılandığında, OS kesintisi ve servis bağlantı kaybı oturumu sonlandırır.
- GestureSpec.tap/swipe/drag piksel koordinatlarıyla tek bir hareket tanımlar. Drag uzun süreli sürekli hareket yoludur; ayrı uzun basma/taşıma dizisi bu aşamada yoktur. CloudAccessService.dispatch yalnızca ana iş parçacığında, açık ve duraklatılmamış oturumda, hedef paket güncel ön plan paketiyle eşleştiğinde ve geçerli koordinatlarda kabul edilir.
- Tek hareket aynı anda; kuyruk, tekrar veya otomatik görev yok. Android tamamlanma/iptal callback'i verir. Gönderilmiş hareketi doğrudan iptal eden API yok; durdurma yeni komutları keser, mevcut hareket en fazla 750 ms planlanır. Callback eski oturumda başarılı sayılmaz.
- Kilit ekranında, kendi uygulamasında ve bilinen sistem izin/kurulum ekranlarında komut kabul edilmez. Metin, şifre, ekran içeriği veya uygulama geçmişi kaydedilmez. Erişilebilirlik düğümünden yalnızca canlı paket adı okunur.
- Android reddi/iptali ve istisnalar mevcut maskeli hata günlüğünde CB-GEST-001, izin ekranı hataları CB-PERM-001 olarak kaydedilir.
- Görev motoru, görüntü tanıma ve ekran yakalama henüz eklenmedi; oturum açılması telefonun otomatik hareket edeceği anlamına gelmez.
- Cihaz testi: izin açma/kapatma, başka uygulamaya geçme, başlat/duraklat/durdur, kapatma ve kesinti durumunda yeni komut reddi, sınır koordinatları, Android hareket callback'i. Android 16 üzerinde henüz test edilmedi.
