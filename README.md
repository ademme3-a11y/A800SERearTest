# A800SE Direct Rear

70mai A800 SE için AldDrive'dan tamamen bağımsız Android 16 / Jetpack Compose uygulaması.

## Özellikler
- Kamera arka akışını `rtsp://192.168.1.1/liveRTSP/livestream/12` adresinden Media3 ExoPlayer RTSP ile oynatır.
- Düşük gecikme için 250–600 ms aralığında ExoPlayer buffer ayarları.
- `WifiNetworkSpecifier` ile doğrudan kamera Wi-Fi ağına bağlanır ve `bindProcessToNetwork` ile uygulama trafiğini bu ağa yönlendirir.
- SSID ve parola uygulamanın özel SharedPreferences alanında saklanır; kayıtlı SSID varsa açılışta otomatik bağlantı isteği başlatılır.
- RTSP hata, yayın durması/bitmesi ve 4 saniyeyi aşan buffering durumlarında otomatik yeniden deneme.
- Manuel “Yayını Sıfırla” ve yatay ayna modu.
- Ekran açık tutulur; yatay ekran kullanır.

## Fotokapan (3.2)
Aynı uygulamanın içinde ayrı bir "Fotokapan" simgesi/ekranı bulunur. Telefon kamerasıyla hareket algılar ve fotoğraf çeker ya da 10 sn video kaydeder.

- CameraX `ImageAnalysis` ile ~4 kare/sn düşük çözünürlüklü kare farkı analizi (`MotionDetector`).
- Hareket algılanınca **fotoğraf** (`Pictures/Fotokapan`) veya **10 sn video** (720p, ses yok, `Movies/Fotokapan`) kaydedilir ve bildirim gönderilir.
- **Flaş**: Kapalı / Oto (karanlıkta) / Açık (her kayıtta) / Sürekli (nöbet boyunca meşale). Videoda flaş, kayıt süresince meşale olarak yanar.
- **Gece modu**: pozlama telafisini en yükseğe alır, algılamada blok ortalamasıyla gürültüyü azaltır ve eşiği düşürür. Kızılötesi değildir; tam karanlıkta flaşla birlikte kullanılmalıdır.
- Kamera, `camera` türünde ön plan servisinde (`TrapService`) çalışır; servis yalnızca uygulama ekranı açıkken **Başlat**'a basılarak başlatılabilir (Android 14+ kuralı).
- Ayarlar: hassasiyet (1–10), kayıtlar arası bekleme, ön/arka kamera.
- Kullanım: şarjda tut, pil optimizasyonunu kapat, kamerayı sabitle. Başlangıçtaki ilk 3 sn pozlama otursun diye yok sayılır.

### Google Drive'a yükleme (bir kerelik kurulum)
Kayıtlar Drive'ında **Fotokapan** klasörüne yüklenir. Yalnızca `drive.file` yetkisi kullanılır: uygulama sadece kendi oluşturduğu dosyaları görür. Google, uygulamayı paket adı + imza ile tanıdığı için Google Cloud'da bir OAuth kaydı gerekir:

1. [console.cloud.google.com](https://console.cloud.google.com) → yeni proje oluştur.
2. **APIs & Services → Library → Google Drive API → Enable**.
3. **OAuth consent screen**: User type *External*, uygulama adı ve e-postanı gir, kapsam olarak `.../auth/drive.file` ekle. Test kullanıcısı olarak kendi Gmail adresini ekle. Tercihen **Publish app** ile üretime al; `drive.file` hassas kapsam olmadığı için doğrulama istemez. "Testing" durumunda izin ~7 günde düşer ve yeniden bağlanmak gerekir.
4. **Credentials → Create credentials → OAuth client ID → Android**:
   - Package name: `com.aldanmaz.a800setest`
   - SHA-1: `9C:B1:2E:25:FC:F8:01:DB:17:0D:89:2B:5F:05:81:0A:47:5D:6F:73` (`app/shared.keystore`)
5. Uygulamada Fotokapan → **Drive'a bağlan** → izni onayla → **Google Drive'a yükle** anahtarını aç.

Telefon internete bağlı olmalı; yükleme başarısız olursa durum satırında hata görünür (otomatik yeniden deneme henüz yok, dosya yine galeride kalır).

### Telegram: bildirim ve uzaktan takip
Hareket kayıtları (fotoğraf/video) Telegram'a gönderilir; ayrıca komutlarla anlık ve "canlı" görüntü alınır.

**Kurulum**
1. Telegram'da **@BotFather** → `/newbot` → ad ve kullanıcı adı ver → verdiği **token**'ı kopyala.
2. Yeni botuna git ve `/start` yaz.
3. Uygulamada Fotokapan → token'ı yapıştır → **Chat ID'yi bul** → **Test mesajı**.
4. "Kayıtları Telegram'a gönder" ve/veya "Telegram'dan uzaktan kontrol" anahtarlarını aç, **Başlat**.

**Komutlar** (yalnızca bağlanan sohbetten çalışır, diğer herkes yok sayılır)

| Komut | Ne yapar |
|---|---|
| `/foto` | Anlık görüntü gönderir (kameradan o anki kare, ~1280x960) |
| `/canli [sn] [dk]` | Tek bir mesajın görüntüsünü her `sn` saniyede günceller (varsayılan 3 sn, 10 dk; en az 2 sn, en çok 60 dk) |
| `/dur` | Canlı görüntüyü durdurur |
| `/video` | 10 sn video kaydedip gönderir (yalnızca "10 sn video" modunda) |
| `/flas ac` / `/flas kapat` | Flaşı (meşale) açar/kapatır |
| `/durum` | Pil, ortam ışığı, kayıt sayısı, mod |

**Sınırlar**
- Telegram bot API'si gerçek video akışı sunmaz; `/canli` birkaç saniyede bir yenilenen bir fotoğraftır, kesintisiz video değildir.
- Komutları yalnızca nöbet çalışırken (bildirimde "Fotokapan çalışıyor" varken) dinler; kapalı kamerayı Telegram'dan başlatmak Android 14+ kuralları yüzünden mümkün değildir.
- Telefonun internete bağlı olması gerekir. Token'ı kimseyle paylaşma; sızarsa BotFather'da `/revoke` ile yenile.
- Token cihazda uygulamanın özel alanında düz metin saklanır.

### Eski sürümün üzerine güncelleme
- `applicationId` değişmez (`com.aldanmaz.a800setest`), `versionCode` her sürümde artırılır (şu an 5).
- GitHub Actions her derlemede rastgele debug anahtarı üretirdi; bu yüzden güncelleme "imza uyuşmazlığı" ile reddedilirdi. Artık her derleme `app/shared.keystore` ile imzalanır.
- **Tek seferlik:** 2.0 ve öncesi rastgele anahtarla imzalandığı için 3.0'ı ilk kurarken eski uygulamayı bir kez kaldırmak gerekir (kayıtlı Wi-Fi bilgileri silinir). Bundan sonraki sürümler üzerine kurulur.
- Not: anahtar herkese açık depoda durduğu için kişisel kullanım içindir; ileride GitHub Secrets'a taşınabilir.

## Android Wi-Fi onayı
Android 10 ve üzeri, `WifiNetworkSpecifier` ile uygulamanın istediği yerel Wi-Fi ağına bağlanırken sistem onayı gösterebilir. Uygulama kayıtlı SSID/parola ile isteği kendiliğinden başlatır; Android'in gösterdiği sistem onayını kullanıcı vermelidir. Bu, uygulamanın aşamayacağı Android güvenlik kuralıdır.

Android 13+ cihazlarda Yakındaki Wi-Fi Cihazları izni, Android 12L ve öncesinde Konum izni istenir. Wi-Fi durumu ve ağ değiştirme izinleri manifestte normal izin olarak tanımlıdır.

## Kullanım
1. Telefonu uygulamanın istediği 70mai kamera Wi-Fi ağına bağlama isteğini onaylayın.
2. İlk açılışta SSID ve şifreyi girip **Kaydet ve Bağlan** seçin. Bilgiler sonraki açılışlarda otomatik kullanılır.
3. Android sistem onay penceresi çıkarsa kamera ağına katılmayı onaylayın.
4. RTSP arka kamera görüntüsü açılmalıdır. Görüntü gelmezse **Yayını Sıfırla** düğmesini kullanın.
5. Görüntüyü aynalamak için **Ayna modu** anahtarını açın.

> Önemli: RTSP uç noktası daha önce resmi 70mai uygulamasında arka kamera seçiliyken test edilmiştir. Bu proje doğrudan RTSP bağlantısını ve oynatımı test eder; kameranın ön/arka kaynak seçimini değiştiren özel 70mai komut protokolü bu sürüme dahil değildir. Kamera RTSP kaynağının arka kamera olarak yayın yapması gerekir.

## Derleme
GitHub Actions, `main` dalına push edildiğinde veya `workflow_dispatch` ile çalıştırıldığında debug APK üretir ve artifact olarak yükler.
