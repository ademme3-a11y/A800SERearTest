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
GitHub Actions, `main` dalına push edildiğinde veya `workflow_dispatch` ile çalıştırıldığında iki debug APK üretir ve artifact olarak yükler:
- `app/` → **A800SE Direct Rear** (`com.aldanmaz.a800setest`)
- `fotokapan/` → **Fotokapan**, bağımsız uygulama (`com.aldanmaz.fotokapan`, bkz. [fotokapan/README.md](fotokapan/README.md))

Her iki APK de kökteki `shared.keystore` ile imzalanır; böylece yeni sürümler eskisinin üzerine güncelleme olarak kurulur. Giriş gerektirmeden indirme linkleri (her derlemede yenilenir):
- https://github.com/ademme3-a11y/A800SERearTest/releases/download/latest/Fotokapan.apk
- https://github.com/ademme3-a11y/A800SERearTest/releases/download/latest/A800SE-Direct-Rear.apk
