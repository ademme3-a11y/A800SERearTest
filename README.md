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

## Fotokapan (3.0)
Aynı uygulamanın içinde ayrı bir "Fotokapan" simgesi/ekranı bulunur. Telefon kamerasıyla hareket algılar ve fotoğraf çeker.

- CameraX `ImageAnalysis` ile ~4 kare/sn düşük çözünürlüklü kare farkı analizi (`MotionDetector`).
- Hareket algılanınca `ImageCapture` ile tam çözünürlüklü fotoğraf çekilir, galeride `Pictures/Fotokapan` klasörüne kaydedilir ve bildirim gönderilir.
- Kamera, `camera` türünde ön plan servisinde (`TrapService`) çalışır; servis yalnızca uygulama ekranı açıkken **Başlat**'a basılarak başlatılabilir (Android 14+ kuralı).
- Ayarlar: hassasiyet (1–10), fotoğraflar arası bekleme, ön/arka kamera.
- Kullanım: şarjda tut, pil optimizasyonunu kapat, kamerayı sabitle. Başlangıçtaki ilk 3 sn pozlama otursun diye yok sayılır.

### Eski sürümün üzerine güncelleme
- `applicationId` değişmez (`com.aldanmaz.a800setest`), `versionCode` her sürümde artırılır (şu an 3).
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
