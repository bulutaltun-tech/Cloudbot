# CloudBot yüzen panel
- Açılışta izin yoksa kurulum görünür; izin verildiğinde kullanıcı ön plandayken servis başlatılır. İzin varsa normal açılış doğrudan simgeyi gösterir. Bildirim izni Android 13+ üzerinde bir kez istenir; reddedilmesi paneli engellemez.
- Android 8+ uygulama overlay tipi, Android 7 için eski pencere tipi; Android 14+ specialUse foreground service tipi. Servis dışarıya açık değildir ve kendiliğinden/cihaz açılışında yeniden başlamaz.
- Buğday simgesinin konumu kalıcıdır. Dokunmak paneli açar; küçültme simgeye döner. Paneli kapatma, bildirim veya ayarlar üzerinden servisi durdurur.
- Ekran yakalama ve erişilebilirlik izinleri bu aşamada istenmez. Motor bağlı olmadığı için Başlat/Duraklat/Durdur devre dışıdır. AutomationBackend gerçek motorla bağlandığında durum yalnızca başarılı komutla değişir.
- İzin/pencere/komut hataları mevcut maskelenmiş yerel günlüğe kaydedilir (CB-PERM-001, CB-OVER-001, CB-DEC-001). Başlatma hatasından sonra uygulama tekrar açıldığında kurulum ve hata günlüğü erişilebilir kalır.
- Telefon testi: izin reddi/verme/geri alma; bildirim reddi; simge sürükleme ve yeniden açışta konum; dikey/yatay ekran; panel dışındaki dokunuşlar; ayarlar ve hata günlüğü; kapatınca pencere ve bildirim temizliği. Android 16 ve RedMagic üzerinde henüz cihaz testi yapılmadı.
