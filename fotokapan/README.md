# Fotokapan

Telefon kamerasını hareket algılayan bir fotokapana çeviren bağımsız Android uygulaması (paket: `com.aldanmaz.fotokapan`). A800SE uygulamasından tamamen ayrıdır; yanına ayrı bir uygulama olarak kurulur.

## Özellikler
- CameraX `ImageAnalysis` ile ~4 kare/sn kare farkı analizi (`MotionDetector`).
- Hareket algılanınca **fotoğraf** (`Pictures/Fotokapan`) veya **10 sn video** (720p, ses yok, `Movies/Fotokapan`) kaydedilir ve bildirim gönderilir.
- **Flaş**: Kapalı / Oto (karanlıkta) / Açık (her kayıtta) / Sürekli (nöbet boyunca meşale). Videoda flaş, kayıt süresince meşale olarak yanar.
- **Gece modu**: pozlama telafisini en yükseğe alır, algılamada blok ortalamasıyla gürültüyü azaltır ve eşiği düşürür. Kızılötesi değildir; tam karanlıkta flaşla birlikte kullanılmalıdır.
- **Google Drive** ve **Telegram**'a otomatik gönderim, Telegram'dan uzaktan kontrol.
- Kamera, `camera` türünde ön plan servisinde (`TrapService`) çalışır; servis yalnızca uygulama ekranı açıkken **Başlat**'a basılarak başlatılabilir (Android 14+ kuralı).
- Ayarlar: hassasiyet (1–10), kayıtlar arası bekleme, ön/arka kamera.
- Kullanım: şarjda tut, pil optimizasyonunu kapat, kamerayı sabitle. Başlangıçtaki ilk 3 sn pozlama otursun diye yok sayılır.

## Telegram: bildirim ve uzaktan takip
Hareket kayıtları (fotoğraf/video) Telegram'a gönderilir; ayrıca komutlarla anlık ve "canlı" görüntü alınır.

**Kurulum**
1. Telegram'da **@BotFather** → `/newbot` → ad ve kullanıcı adı ver → verdiği **token**'ı kopyala.
2. Yeni botuna git ve `/start` yaz.
3. Uygulamada token'ı yapıştır → **Chat ID'yi bul** → **Test mesajı**.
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

## Google Drive'a yükleme (bir kerelik kurulum)
Kayıtlar Drive'ında **Fotokapan** klasörüne yüklenir. Yalnızca `drive.file` yetkisi kullanılır: uygulama sadece kendi oluşturduğu dosyaları görür. Google, uygulamayı paket adı + imza ile tanıdığı için Google Cloud'da bir OAuth kaydı gerekir:

1. [console.cloud.google.com](https://console.cloud.google.com) → yeni proje oluştur.
2. **APIs & Services → Library → Google Drive API → Enable**.
3. **OAuth consent screen**: User type *External*, uygulama adı ve e-postanı gir, kapsam olarak `.../auth/drive.file` ekle. Test kullanıcısı olarak kendi Gmail adresini ekle. Tercihen **Publish app** ile üretime al; `drive.file` hassas kapsam olmadığı için doğrulama istemez. "Testing" durumunda izin ~7 günde düşer ve yeniden bağlanmak gerekir.
4. **Credentials → Create credentials → OAuth client ID → Android**:
   - Package name: `com.aldanmaz.fotokapan`
   - SHA-1: `9C:B1:2E:25:FC:F8:01:DB:17:0D:89:2B:5F:05:81:0A:47:5D:6F:73` (kökteki `shared.keystore`)
5. Uygulamada **Drive'a bağlan** → izni onayla → **Google Drive'a yükle** anahtarını aç.

Telefon internete bağlı olmalı; yükleme başarısız olursa durum satırında hata görünür (otomatik yeniden deneme henüz yok, dosya yine galeride kalır).

## Sürüm güncelleme
- `applicationId` değişmez (`com.aldanmaz.fotokapan`), `versionCode` her sürümde artırılır.
- Her derleme kökteki `shared.keystore` ile imzalanır; böylece yeni APK eskisinin üzerine güncelleme olarak kurulur. Anahtar herkese açık depoda durduğu için kişisel kullanım içindir; ileride GitHub Secrets'a taşınabilir.

## İndirme
Son derleme (giriş gerektirmez): `https://github.com/ademme3-a11y/A800SERearTest/releases/download/latest/Fotokapan.apk`
