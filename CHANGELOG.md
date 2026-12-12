# Changelog

## 0.16.5

### Müzik çalar (Ortak Paylaşım üzerinde)
- Yeni **Müzik** bölümü: Ortak Paylaşım'a (torrent veya elle) inen müzikler taranır ve indirmeden, HTTP Range (206) destekli akışla çalınır. Desteklenen biçimler: mp3, flac, m4a, aac, ogg, opus, wav. Yarım torrent dosyaları (.part) ve iç dizin (.trdriver) hiç gösterilmez.
- Klasör bazlı dinleme, tüm şarkılar ve arama; **Beğendiklerim** (kalp) ve kişisel **Çalma Listelerim** (oluştur, yeniden adlandır, sil, şarkı/klasör ekle, çıkar, sırala).
- İzinler Ortak Paylaşım ile aynıdır ve her istekte yeniden denetlenir: erişilemeyen klasörün şarkısı kütüphanede, beğenilerde veya listelerde görünmez; taşınan/silinen dosya "bulunamadı" olarak işaretlenir.
- Sunucu: `/api/music/` uçları (library, stream, favorites, playlists), yeni tablolar `music_playlists`, `music_playlist_items`, `music_favorites` (yalnızca ekleme).
- Web: menüde **Müzik**, Spotify tarzı alt mini oynatıcı (önceki/sonraki, sarma, karışık, tekrar, ses, beğeni); Ortak Paylaşım'da ses dosyası doğrudan çalınır.
- Android: alt çubukta **Yıldızlı** yerine **Müzik** (Yıldızlı "Diğer" menüsünde); çalma sırası, önceki/sonraki, karışık, tekrar (kapalı/tümü/tek), çalışan ilerleme çubuğu, bildirim ve kilit ekranında Önceki/Oynat/Sonraki, Bluetooth medya tuşları. Ortak Klasör'de ses dosyasına dokununca indirmeden çalar ve klasördeki diğer sesleri sıraya alır. LocalTel araması gelince müzik yine duraklatılır.

## 0.16.4 — Hata düzeltmeleri ve iyileştirmeler

Uygulama içi güncelleme notu: "Hata düzeltmeleri ve iyileştirmeler".

### Changed
- Arka plan yedek bildirimi sadeleştirildi: Wi‑Fi beklenirken yalnızca "Wi-Fi bekleniyor" yazar ("Medya Wi‑Fi bekliyor · rehber/SMS/arama her ağda" ve "Rehber/SMS/arama yedeği hazır" kaldırıldı). "Yedek güncel · Wi‑Fi izleniyor" → "Yedekleme hazır"; yedek işçisinin bildirimi "TR Driver yedekleme (medya · rehber · SMS)…" → "Yedekleniyor…".
- Arka plandaki davranış değişmedi: rehber/SMS/arama/kullanım her ağda, medya yalnız Wi‑Fi'da.
- Sürüm 0.16.4, Android versionCode 56.

## 0.16.3 — Hata düzeltmeleri ve iyileştirmeler

Uygulama içi güncelleme notu: "Hata düzeltmeleri ve iyileştirmeler".

### Fixed
- **Rehber/SMS/arama/kullanım yedeği bazı durumlarda yine Wi‑Fi bekliyordu.** 0.16.2'de kişisel yedek döngüsü her ağda çalışıyordu ama yalnızca kalıcı arka plan servisi ayaktayken. Servis sistem tarafından kapatılıp Android 12+ arka plandan yeniden başlatmayı reddedince yedek, yalnız Wi‑Fi'da çalışan medya işçisine (`UNMETERED`) devrediliyordu; mobil veride 15 dk'lık işçi de Doze'da gecikiyordu. Ayrıca ayarlardaki **Yedekle** düğmesi mobil veride tamamen engelliyor ve durum satırı "Wi‑Fi bekleniyor" diyordu.
  - Servis başlatılamadığında hemen `CONNECTED` (her ağ) kişisel yedek işi kuyruğa alınır.
  - SMS, arama kaydı ve rehber sağlayıcılarına WorkManager içerik tetikleyicisi (content URI trigger) eklendi: yeni SMS/arama/kişi değişikliği uygulama kapalıyken bile saniyeler içinde her ağda yedeklenir.
  - Medya işçisi içinde kalan kişisel iş artık her ağda devam eder (`schedulePersonalContinue`).
  - **Yedekle** düğmesi mobil veride rehber/SMS/arama/kullanımı hemen gönderir; medya Wi‑Fi bekler.
- Medya (fotoğraf, video, ses, dosya) yedeği **yalnız Wi‑Fi** olarak aynen kalır.

### Added
- Arka planda kalıcılık: son uygulamalardan kaydırınca (`onTaskRemoved`) veya sistem servisi kapatınca (`onDestroy`) `AlarmManager.setAndAllowWhileIdle` ile tek seferlik yeniden başlatma; ağ kısıtı olmayan 15 dk'lık `KeepAliveWatchdogWorker` bekçisi (mobil veride ve çevrimdışıyken de çalışır). Mevcut `START_STICKY`, `dataSync` ön plan servisi ve açılış/güncelleme alıcıları korunur.
- Kalıcı bildirim yeni **sessiz kanalda** (`IMPORTANCE_MIN`): ses, titreşim, rozet ve kilit ekranı gösterimi yok.
- Web **Telefon yedeği**: "Tümü" zaman çizelgesi, tür filtresi, tarih aralığı (Bugün, Son 7 gün, Son 30 gün, özel başlangıç–bitiş), en yeni/en eski sıralama, metin arama, her satırda net tarih/saat ve tüm sayfaların otomatik yüklenmesi.

### Changed
- Sürüm `0.16.3`, Android `versionCode` `55`. Release manifest notu genel: "Hata düzeltmeleri ve iyileştirmeler".

## 0.16.2 — Kişisel yedek düzeltmeleri ve iyileştirmeler

### Fixed
- **Rehber ve SMS yedeği hesapta görünmüyordu.** Yedekler sunucuya yazılıyordu ama web panelinde gösteren bir ekran yoktu. Web paneline **Telefon yedeği** bölümü eklendi: tür başına kayıt sayısı, son yedek zamanı ve kayıt listesi (arama kutusu ile). Kayıtlar yalnızca hesap sahibine, sunucuda şifre çözülerek gösterilir.
- Rehber/SMS yedeği yalnızca Wi‑Fi'da ve medya yedeği bittikten sonra çalışıyordu; mobil veride hiç çalışmıyor, uzun bir medya yüklemesi sırasında dakikalarca bekliyordu. Artık kendi döngüsünde, değişiklikten birkaç saniye sonra ve **her ağda (mobil veri dahil)** sessizce çalışır.

### Added
- **Arama kayıtları yedeği** (gelen, giden, cevapsız, reddedilen): numara, kayıtlı ad, tarih, süre ve tür; sunucuda şifreli. İzin: `READ_CALL_LOG` (açıklama diyaloğundan sonra istenir, varsayılan kapalı).
- **Uygulama kullanım günlüğü**: gün gün hangi uygulamanın kaç kez açıldığı ve ne kadar süre ekranda kaldığı. Yalnızca uygulama adı/paketi, açılış sayısı ve süre; ekran içeriği okunmaz. Android'in “Kullanım erişimi” izni gerekir (ayar ekranı uygulamadan açılır). 15 dakikada bir güncellenir.
- Sunucu: `/api/personal-backup/calls` ve `/api/personal-backup/app_usage` (aynı şifreleme, hız sınırı ve artımlı gönderim kuralları). Mevcut kurulumlarda veritabanı tür kısıtı açılışta kendiliğinden güncellenir.
- Android: yalnızca “bağlı ağ” isteyen `PersonalBackupWorker` (15 dk yedek tetikleyici); medya işçisi Wi‑Fi kısıtıyla aynen kalır.

### Changed
- Fotoğraf/video/dosya (medya) yedeği **yalnız Wi‑Fi** olarak kalır; değişen yalnızca küçük kişisel veridir.
- Kişisel yedek anahtarlarından biri açılınca pil optimizasyonu / otomatik başlatma yönlendirmesi gösterilir (arka planda açık kalma için).
- Kalıcı bildirim kişisel yedek için ayrıca bildirim göstermez (sessiz).
- Sürüm `0.16.2`, Android `versionCode` `54`.

## 0.16.1 — Seed, yedek süzgeci, Ortak Klasör ve mobil arama

### Fixed
- Torrent yeniden başlatma ve "veriyi silmeden kaldırıp aynı torrent'i ekleme" artık parçaları gerçekten doğrular. Tamamlanmış görünen eski kayıt, doğrulama bitmeden torrent'i kapatmıyor; bozuk parça yeniden indirilir, sağlam parçalar korunur. İndirme hiç başlamadan yeniden başlatılan torrent "Doğrulanıyor"da takılmaz.
- Dosya "Atla" seçimi, atlanan dosyanın parçaları yüzünden torrent'i erken "bitti" saymaz. İstenen dosyalar diske yazılır, atlanan dosya indirilmez, tercih yeniden başlatmada durur.
- Android **Dosyalarım**: geri tuşu klasör ağacında yukarı çıkar (Ortak Klasör ile aynı). Yalnızca kökte uygulamadan çıkar.
- Telefon yedeği artık sistem, uygulama, gizli ve önbellek klasörlerini (`Android/data`, `Android/obb`, nokta ile başlayan klasörler, `cache`) yüklemez. Yalnızca kullanıcı dosyaları gider: fotoğraf, video, ses, ofis, PDF, zip/rar, exe/apk. Daha önce yüklenmiş sistem dosyaları sunucuda kalır, sadece yeni yükleme yapılmaz. Yedek Wi‑Fi ve mevcut hız sınırıyla, arka planda çalışmaya devam eder.

### Changed
- **Seed varsayılan olarak açık.** İndirme bitince torrent oran/süre sınırına veya "Seed'i durdur"a kadar paylaşılır. Panel durumu **Seed** olarak gösterir, yükleme hızını (↑) yazar; bitmiş bir torrent elle "Seed başlat" / "Seed'i durdur" ile açılıp kapanır. Dinlenen port panelde görünür. Yönlendiricide bu port **TCP ve UDP** olarak iletilmelidir (varsayılan **42069**).
- Android alt çubukta **Ortak Klasör** sekmesi: klasör gezme ve dosya açma. Ekran başlığı da "Ortak Klasör".
- LocalTel sinyal ve sesi yedeklemenin Wi‑Fi kilidinden ayrıldı. Arama soketi Wi‑Fi veya mobil veriyi kullanır, süreç tek ağa bağlanmaz. Wi‑Fi düşünce mobil veriye geçişte bağlantı kısa sürede yeniden kurulur. Medya ayrı bir UDP portu açmaz; WSS üzerinden sunucuda aktarılır, bu yüzden ek STUN/TURN gerekmez. Ev dışından arama için sunucunun HTTPS/WSS portu (genelde 443/TCP) ve geçerli bir genel adres (`PUBLIC_BASE_URL` / `LOCAL_TEL_DOMAIN`) gerekir. Ayrıntı: `docs/LOCALTEL_CALLING.md`.
- Sürüm `0.16.1`, Android `versionCode` `53`.

## 0.16.0 — LocalTel aramaları GSM gibi çalar

### Added
- **Sunucu tarafı ring orkestrasyonu**: davet, yanıtlanana kadar ~6 sn'de bir aranan cihazlara yeniden gönderilir; **45 sn** sonra çağrı iki taraf için de biter. Arayan `reject (no_answer)` alır, aranan tarafa **cevapsız arama** sinyali gider — anında (bağlıysa) ya da cihaz bağlantı kurduğunda (sunucu kuyruğunda 24 saate kadar).
- Çağrı ortasında kopan bağlantıda da cevapsız kaydı oluşur; `ringing` alan cihaz davet tekrarlarını durdurur, süre sayacı işlemeye devam eder.
- **İsteğe bağlı FCM yüksek öncelikli push**: `FIREBASE_SERVICE_ACCOUNT` tanımlıysa davet anında cihaz uyanır; WebSocket + davet tekrarları normal şekilde çalmaya devam eder. `POST /api/localtel/fcm-token` ile token kaydı (kullanıcı başına son 5 token). Firebase tanımlı değilse ya da `google-services.json` yoksa hiçbir şey değişmez.
- **Android**: `missed` sinyali → "Cevapsız arama" bildirimi (mevcut self-managed `ConnectionService`, tam ekran intent ve 45 sn istemci timeout ile birlikte); arayan tarafa `no_answer` → "Cevapsız: kimse cevap vermedi".
- **E2E sinyal testleri** (`internal/localtel/ring_test.go`): davet tekrarları, süre sonunda `no_answer` + `missed`, `accept` tekrarları durdurur, cevapsızda çevrimdışı-kopma + yeniden bağlanınca teslim, `cancel` sonrası tekrar yok; FCM sender birim testi (RS256 JWT + `android.priority: HIGH`).

### Changed
- Sürüm `0.16.0`, Android `versionCode` `52`.
- Yeni ortam değişkeni: `FIREBASE_SERVICE_ACCOUNT` (isteğe bağlı; bkz. `docs/LOCALTEL_CALLING.md`).
- Android'e isteğe bağlı `com.google.firebase:firebase-messaging` bağımlılığı; Google Services eklentisi yalnızca `android/app/google-services.json` dosyası varsa uygulanır (CI ve varsayılan derleme değişmez).

### Security
- Ring yeniden gönderimi, süre aşımı ve push kayıtlarında yalnızca anon hash'ler/sayaçlar loglanır; numara, görüntü adı, FCM token'ı ve push gövdesi hiçbir loga yazılmaz.

## 0.15.0 — Torrent'te güvenilir indirme, seed ve dosya seçimi

### Added
- **Torrent tablosu** (yönetim paneli): ad, boyut, ilerleme çubuğu, durum (İndiriliyor / **Seed** / Duraklatıldı / Tamamlandı / Doğrulanıyor / Hata), ↓/↑ hız, eş/tohum, oran, ETA. Süzgeçler: **Tümü / İndirilen / Seed / Tamamlanan**. Dar ekranlarda tablo karta dönüşür, yatay taşma olmaz.
- **Torrent ayrıntı çekmecesi** (satıra tıkla): dosyalar (öncelik seçimi), trackler (yalnızca `scheme://host`, yol/anahtar gizli), bağlı eşler, yüklenen/seed süresi ve yol/hash bilgisi.
- **Torrent başına hız sınırları**: indirme/gönderme KB/sn, ayrı panel formu; anında uygulanır ve yeniden başlatmada korunur. Parçalara yazma/okuma bu sınırla akar; parça doğrulama sınırsız kalır.
- **Seed oranı ve süresi sınırı** (torrent başına, 0 = kapalı): sınır dolunca seed kendiliğinden durur, `SeedStopped` olarak saklanır ve sunucu yeniden başlayınca kendiliğinden başlamaz. `POST /{id}/stopseeding` ile elle durdurma, `POST /{id}/resume` ile yeniden başlatma (sayaçlar sıfırlanır).
- **Dosya önceliği**: Normal / Yüksek / **Atla** (`PUT /api/admin/torrents/{id}/files`). Atlanan dosyalar indirilmez; diğerleri bitince torrent "Tamamlandı" sayılır. Tercih saklanır ve her eklemede yeniden uygulanır.
- **Kaldır – veriyi silmeden** (mevcut seçenek): kayıt gizlenir ama dosyalar yerinde kalır. Aynı magnet/.torrent **tekrar eklenince** kayıt geri gelir, mevcut parçalar **tek tek doğrulanır** ve indirme kaldığı yerden sürer. Bozulan bir parça algılanıp yeniden indirilir (testte kanıtlanmıştır).
- **Yeniden başlatmada doğrulama**: `DATA_DIR/torrent-state` altında kalıcı parça durumu (bolt) tutulur; içerik varken açılışta bir kez parça doğrulaması yapılır, doğrulanmış veri indirilmez. Durum dizini Ortak Paylaşım klasörünün dışında kalır.
- Yeni uçlar: `GET /api/admin/torrents/{id}` (ayrıntı), `PUT …/{id}/limits`, `PUT …/{id}/files`, `POST …/{id}/stopseeding`; `resume` tamamlanmış torrentte seed'i de başlatır. Hepsi yöneticiye özel (test kapsamındadır).

### Changed
- Sürüm `0.15.0`, Android `versionCode` `51`.
- Durum listesi: `verifying` (Doğrulanıyor) eklendi; seed durumu `Seed` adıyla gösterilir.
- Paneldeki **Bağlı cihazlar** bölümü: kullanıcı bazlı gruplama, tekilleştirme (aynı cihaz iki kez görünmez), arama ve ilk 10 kayıt + **Tümünü göster**.
- **Sunucu yedekleri** kartı duyarlı hâle getirildi: "✓ Aktif / Kapalı / Hazır" gibi değerler artık kırpılmaz, butonlar satırı taşmaz.
- Pause, dosyalar yerindeyken beklemeyi sürdürüyor; yeniden sürdürmede önce parçalar doğrulanır.

### Security
- Ayrıntı uçları da dahil hiçbir yanıtta magnet bağlantısı, tracker yolu/anahtarı (passkey) bulunmaz; trackler yalnızca `scheme://host` olarak döner. `TestTorrentDetailRedactsTrackerSecrets` bunu API seviyesinde doğrular.
- Parça doğrulama/parça durumu verisi `DATA_DIR` içinde, Ortak Paylaşım'ın dışında tutulur.

## 0.14.0 — Ortak Paylaşım ve torrent indirme

### Added
- **Ortak Paylaşım** (`internal/sharedspace`, `/api/shared/…`): sunucudaki `SHARED_DIR` klasörü (Docker'da `/data/paylasim`) izin verilen kullanıcılarla paylaşılır. Listeleme, indirme, yükleme, klasör oluşturma, yeniden adlandırma ve silme.
- **Klasör bazlı izinler ve gruplar** (`/api/admin/shared/…`): okuma / yazma izni kullanıcıya ya da gruba verilir, alt klasörler devralır. İzin verilmeyen kullanıcı alanı hiç görmez.
- **Herkese açık bağlantılar** (`/p/<token>`): isteğe bağlı parola, geçerlilik süresi ve indirme sayısı sınırı; liste ve iptal.
- **Alan kotası ve uyarı**: `SHARED_QUOTA_BYTES` / panelden ayarlanabilir kota, uyarı eşiği, dolulukta yöneticilere e-posta; alan doluyken yükleme `507`.
- **Torrent indirme** (`internal/torrents`, `/api/admin/torrents`, yalnızca yönetici): magnet ve `.torrent` ekleme, duraklatma / sürdürme / kaldırma, hız sınırı; indirilenler Ortak Paylaşım'a iner ve yeniden başlatmada kaldığı yerden devam eder.
- **Web**: sol menüde **Ortak Paylaşım** görünümü; Yönetim panelinde **Ortak Paylaşım** (izinler, gruplar, kota) ve **Torrent indirme** bölümleri.
- **Android**: **Ortak Paylaşım** ekranı (listeleme, indirip açma, yükleme, klasör oluşturma, yeniden adlandırma, silme).
- Yeni ortam değişkenleri: `SHARED_DIR`, `SHARED_QUOTA_BYTES`, `SHARED_QUOTA_WARN_PERCENT`, `SHARED_LINK_MAX_TTL`, `TORRENT_ENABLED`, `TORRENT_LISTEN_PORT`, `TORRENT_DOWNLOAD_LIMIT_KBPS`, `TORRENT_UPLOAD_LIMIT_KBPS`, `TORRENT_SEED_AFTER_COMPLETE`, `TORRENT_DISABLE_DHT`. Belge: `docs/SHARED_SPACE.md`.

### Changed
- Sürüm `0.14.0`, Android `versionCode` `50` (`48` ve `49`, 0.13.1 ve 0.13.2 tarafından kullanıldı).
- Compose dosyaları ve `Dockerfile`: `/data/paylasim` volume'u, torrent portu `42069` (TCP + UDP) ve yeni ortam değişkenleri. **Yükseltirken** sunucuda `paylasim` klasörünü oluşturup stack'i yeni Compose ile güncelleyin; volume eklenmezse dosyalar konteynerle birlikte kaybolur.
- Yeni bağımlılık: `github.com/anacrolix/torrent` (saf Go, `CGO_ENABLED=0` ile derlenir).
- Ortak Paylaşım klasörü yerleşik sunucu yedeğine (`BACKUP_*`) dahil **değildir**; yalnızca izin, grup ve bağlantı kayıtları veritabanıyla yedeklenir.

### Security
- Tüm dosya işlemleri alan köküne sabitlenmiş (`os.Root`) erişimle yapılır; `..`, mutlak yol ve sembolik bağlantıyla alan dışına çıkılamaz.
- Bağlantı token'ları sunucuda yalnızca özet olarak saklanır, adres yalnızca oluşturulurken gösterilir; token, parola, magnet ve tracker adresleri loglanmaz (`/p/[redacted]`).
- İndirmeler her zaman `Content-Disposition: attachment`, `nosniff` ve kısıtlayıcı CSP ile gönderilir.
- Parola denemeleri, bağlantı indirmeleri ve yazma işlemleri hız sınırlıdır; yönetim uçları cihaz token'ıyla çağrılamaz.
- Torrent HTTP tracker bağlantıları loopback ve özel ağ adreslerine yönlendirilemez (UDP tracker ve DHT bu korumanın dışındadır).
## 0.13.2 — "Meşgul" yanılgısı ve aranabilirlik

### Fixed
- Çözülemeyen hedef, çevrimdışı karşı taraf ve gerçek meşgul artık ayrı: istemci "Bulunamadı", "Çevrimdışı", "Meşgul", "Reddedildi" metinlerini gösterir (0.13.1'de her `reject` "meşgul" görünüyordu).
- Sunucuda gerçek meşgul tespiti (yanıtlanmış ya da 90 sn içinde çalan çağrı); bayat çağrı kayıtları son oturum kapanınca silinir ve karşı tarafa `hangup` gider, kimse kalıcı "meşgul" kalmaz. Kendini arama reddedilir.
- Davet, karşı kullanıcının tüm açık oturumlarında çalar.

### Added
- WhatsApp tarzı rehber eşleşmesi: rehber yüklenince numaralar (son 10 hane, SHA-256 hash'li) sunucuyla eşleştirilir (`POST /api/localtel/contacts/match`), TR Driver kullanan kişiler listede "✔ TR Driver" ile işaretlenir ve rehberden aranınca doğru hesaba gider. Eşleşmeyen numara için "Bu numara kimin?" seçimi (bir kez, kalıcı) veya "TR Driver kullanmıyor" mesajı.
- Kendi numaranı girmek ilk açılışta zorunlu tek adım (SIM'den öneri, izin varsa); kayıtlı numara yoksa Ana ekran ve Aramalar bu adımı sorar.
- Aramalar ekranında "TR Driver kullanıcıları" listesi (`GET /api/localtel/directory`, ad + dahili + çevrimiçi durumu); numara bilmeden tek dokunuşla arama.
- İki sahte WS istemcili uçtan uca entegrasyon testi (davet/çalıyor/kabul/ses/kapat, çoklu oturum, meşgul, çevrimdışı, bulunamadı, bayat durum).

## 0.13.1 — Arka planda ve kilit ekranında güvenilir gelen arama

### Fixed
- WSS çağrı geçidi yaklaşık 50 saniyede bir kopuyordu (sunucu, protokol ping'ine pong yazarken süresi dolmuş yazma zaman aşımı yüzünden bağlantıyı kapatıyordu); bu aralarda gelen arama kayboluyordu. Zaman aşımı kaldırıldı, regresyon testi eklendi.
- Ulaşılamayan hedefte veya çevrimdışı karşı tarafta davet sessizce düşmüyor; arayana `reject` dönüyor. Davet sonucu anonim günlüğe yazılıyor.
- Dinleyici servisi `specialUse` ön plan servis türüne taşındı (Android 15'te `dataSync` 6 saat sonra sonlandırılıyordu); CPU ve Wi‑Fi kilidi ile ekran kapalıyken bağlantı korunuyor.
- Beklenmedik bağlantı kapanışı artık hızlı yeniden bağlanmayı (3 sn → 60 sn) tetikliyor; sağlıklı bağlantı uygulama açılışında/token yenilemede yeniden başlatılmıyor.
- Gelen arama tam ekran bildirimi doğrudan da yayımlanıyor; ön plan servisi arka planda başlatılamasa bile kilit ekranında görünür.

### Added
- Arama ayarlarında "Kendi numaram" (`GET|PUT /api/localtel/phone`): numaranı kaydedince rehberindeki numarayla aranabilirsin, karşı taraf seni rehber adınla görür. Numara ile hedef çözümleme son 10 haneye bakar.

## 0.13.0 — Sıfır yapılandırmalı LocalTel ve yönlendirmeli izinler

### Added
- TR Driver alan adındaki WSS çağrı geçidi, kullanıcı başına otomatik LocalTel hesabı, kısa ömürlü token ve kullanıcılar arası izole sinyal/PCMU ses aktarımı.
- Telefon numarasıyla opsiyonel hesap/dahili eşleştirmesi; parola `LOCAL_TEL_KEY` ile AES‑256‑GCM şifreli saklanır.
- İlk açılışta ve Ayarlar → İzinler altında Türkçe durum/açıklamalı izin sihirbazı; Android 13+ kısıtlı SMS ayarları rehberi ve ana ekranda eksik izin kartı.
- Android `ROLE_SMS` ile geçici varsayılan SMS rolü isteyen SMS yedeği geri yükleme akışı ve rol uygunluğu için gereken minimum alıcı/servis/aktivite.
- LocalTel ayarları normal akıştan kaldırılıp Arama Durumu → Gelişmiş altında gizlendi; durum ve yeniden bağlanma görünür.

### Changed
- Android sürüm adı `0.13.0`, `versionCode` `47`; çağrı ayarları sunucudan giriş sonrası otomatik alınır.
- Mevcut yedekleme akışı (Wi‑Fi-only, hız sınırlaması ve arka plan davranışı) korunmuştur.

### Security
- Gateway token'ları kısa ömürlü, HMAC imzalı ve kullanıcıya bağlıdır; çağrı rotaları yalnız katılımcılar arasında çalışır.
- Kimlik bilgileri/token'lar loglanmaz; authenticated config endpoint no-store ve rate-limited.

## 0.12.0 — LocalTel IP sesli arama, rehber eşleştirme ve kilit ekranı deneyimi

### Added
- **LocalTel IP/SIP sesli arama sağlayıcı arayüzü** (`LocalTelCallProvider`):
  - Doğrudan **RFC 3261 SIP** (`SipLocalTelProvider`: UDP/TCP/TLS, Digest MD5/SHA-256 kimlik doğrulama, SDP + G.711 PCMU/PCMA RTP, RFC 2833 DTMF ve simetrik NAT)
  - **WebSocket / HTTP Ağ Geçidi** (`GatewayLocalTelProvider`: `/api/localtel/ws` veya özel `wss://` LocalTel sunucusu üzerinden sinyalizasyon ve ses köprüsü)
- **Numara normalizasyonu ve rehber eşleştirme** (`PhoneNumberNormalizer`, `ContactMatcher`, `AndroidContactDirectory`):
  - Türkiye (`+90`, `0090`, `05xx`, `5xx`, sabit hat, `444`), uluslararası E.164, kısa dahili (`2–6` hane) ve SIP URI normalizasyonu; farklı ülke kodları arasında hatalı eşleşme koruması
  - Mevcut Aşama 2 `READ_CONTACTS` izniyle gelen/giden çağrılarda ve çeviricide otomatik kişi adı + etiket gösterimi, Türkçe karakter katlamalı arama
- **Kilit ekranı gelen arama deneyimi ve Android Telecom entegrasyonu**:
  - `CallActivity` (`showWhenLocked`, `turnScreenOn`) ve `NotificationCompat.CallStyle` tam ekran bildirimiyle kilitliyken dahi kaymayan sabit büyük **Aç** / **Reddet** düğmeleri
  - `TrConnectionService` (`PhoneAccount.CAPABILITY_SELF_MANAGED`), `TrCallService` (`phoneCall|microphone` — Android 14 uyumlu aşamalı izin kontrolü), `CallAudioController` (AudioFocus, zil sesi/geri çalma tonu, hoparlör/Bluetooth yönlendirme, yakınlık sensörü kilidi ve çağrı bitince eksiksiz temizlik)
  - Android 14 `USE_FULL_SCREEN_INTENT`, `RECORD_AUDIO`, `POST_NOTIFICATIONS` ve `READ_CONTACTS` için Türkçe açıklama diyaloglu izin akışları
- **Sunucu tarafı LocalTel yapılandırma kasası ve sinyal aktarıcısı** (`internal/localtel`):
  - `GET|PUT|DELETE /api/localtel/config`, `GET /api/localtel/config/provision`, `POST /api/localtel/signal`, `GET /api/localtel/ws`
  - Kimlik bilgileri veritabanında kullanıcıya bağlı AES‑256‑GCM (`LOCAL_TEL_KEY` veya `PERSONAL_BACKUP_KEY`) ile şifreli saklanır; UI uçları düz metin parolayı asla döndürmez
- **Yeni ekranlar**: Ana ekranda **Aramalar** (`CallsActivity` — çevirici, rehber arama, yerel test çağrısı, LocalTel sağlayıcı ayarları) ve tam ekran **CallActivity**
- **Birim ve entegrasyon testleri**: `PhoneNumberNormalizerTest`, `ContactMatcherTest`, `CallStateMachineTest`, `SipAndG711CodecTest`, `internal/localtel/localtel_test.go`, `internal/integration/localtel_test.go`

### Changed
- Mevcut yedekleme davranışı (yalnız Wi‑Fi, sürekli arka plan servisi, bant genişliği/hız sınırı) olduğu gibi korundu; LocalTel dinleyicisi (`LocalTelListenerService`) Wi‑Fi ve mobil veri üzerinde yedeklemeden bağımsız çalışır

### Security
- SIP/LocalTel parolaları yalnızca Keystore destekli `SessionStore` ve sunucu AES‑256‑GCM kasasında tutulur; günlüklere, `toString()` çıktılarına veya UI özet yanıtlarına yazılmaz
- Çağrı sinyalleri ve yapılandırma kayıtları oturum açmış kullanıcı kapsamıyla sıkı biçimde izole edilir

## 0.11.0 — Rehber ve SMS yedeği (şifreli, Wi‑Fi, artımlı)

### Added
- Android rehber yedeği (`READ_CONTACTS`): ad, telefon, e‑posta, adres, kurum, not, takma ad, doğum günü, web sitesi ve yıldız bilgisi
- Android SMS yedeği (`READ_SMS`): numara, mesaj metni, tarih, tür, okundu bilgisi ve thread kimliği
- İzinler her zaman açıklama diyaloğuyla istenir (ne okunuyor, neden, nerede saklanıyor, nasıl kapatılır); ayarlardan rehber ve SMS anahtarları ayrı ayrı açılıp kapatılabilir
- Sunucu API'si: `GET /api/personal-backup/status`, `GET|POST|DELETE /api/personal-backup/{contacts,sms}` (artımlı senkron, geri yükleme listesi, tek tıkla silme)
- Kişisel veriler sunucuda AES‑256‑GCM ile şifreli saklanır; satır anahtarı HMAC tabanlı kör indekstir, şifre çözme kullanıcı + tür bağlıdır
- Android ayarlarına "Sunucudaki rehber/SMS yedeğini sil" düğmesi ve tür başına son eşitleme durumu

### Changed
- Yedek türleri artık rehber ve SMS'i de kapsar; arka plan servisi ve WorkManager yedeği aynı Wi‑Fi penceresinde medya → rehber → SMS sırasıyla çalışır
- Rehber/SMS gönderimi küçük partiler hâlinde ve aralarda bekleme ile yapılır; mevcut yükleme hız sınırı ve Wi‑Fi zorunluluğu aynen korunur
- Artımlı çalışma: değişmeyen kayıtlar içerik hash'i ile atlanır, silinenler yalnızca tam tarama sonrası bildirilir
- Sunucu kopyası eksikse (başka cihazdan silinmiş ya da geri yüklenmiş veritabanı) uygulama bunu altı saatte bir fark eder ve kayıtları kendiliğinden yeniden yükler

### Security
- Kişisel veri (PII) günlüklere yazılmaz; API hataları istek gövdesini yansıtmaz
- Tüm uç noktalar oturum/cihaz token'ı ister ve yalnızca çağıranın kendi kayıtlarını döndürür; yazma uçlarında kullanıcı başına hız sınırı vardır
- Gövde boyutu ve kayıt boyutu sunucu tarafında sınırlandırılır (4 MiB istek, 16 KiB kişi, 64 KiB SMS)
- `PERSONAL_BACKUP_KEY` ile şifreleme anahtarı `SESSION_SECRET`'ten ayrılabilir; boşsa oturum sırrı türetilir

## 0.10.0 — Tüm dosya türü yedeği, artımlı yükleme ve güçlü güncelleme

### Added
- Yerel tür anahtarları (fotoğraf, video, ses, dosya) için ayrı açma/kapatma anahtarları
- Hızlı klasör seçimi (İndir, DCIM, Pictures, Documents, Music, Movies, WhatsApp) ve kullanıcı klasörü seçimi
- Manuel "Güncelle" düğmesi; imza sertifikası doğrulaması artı APK SHA-256
- Artımlı yedekleme ve devam ettirilebilir (parçalı) yükleme API'si
- Yükleme başına dosya boyutu sınırı ve yollar için geçersizlik doğrulaması
- Tüm dosya erişimi (MANAGE_EXTERNAL_STORAGE) isteği ve açıklama diyaloğu

### Changed
- Güncelleme kontrolü oturum açmadan da çalışır; arka plan indirmeleri yalnız Wi-Fi, manuel indirme kullanıcı onayıyla mobil veriye izin verir
- Dosya taramaları tüm uzantıları kapsar (pdf, doc, xls, zip, apk vb.)
- Yedekleme yalnızca yeni/değişen dosyaları yükler (artımlı)

### Fixed
- Büyük dosyaların ağ kesintisinde kaldığı yerden devam etmemesi
- Aynı dosyanın birden fazla kaynaktan iki kez yüklenmesi
- İzin verilmeyen ses/dosya kaynaklarının gereksiz yeniden taranması


## 0.9.0 — Drive benzeri arayüz + sunucu yedekleme

### Added
- Android çöp kutusu: liste, tekli/toplu geri yükleme ve kalıcı silme (üst klasör uyarısıyla)
- Android hesap kartında depolama göstergesi (kullanılan/kota/yüzde)
- Android uygulama-içi salt-okunur PDF önizleme (kaydırmalı sayfalar)
- Yedek durumu ekranında bekleyen dosya sayısı + son tam yedek zamanı
- Her gece otomatik şifreli sunucu yedeği: `pg_dump -Fc` + `DATA_DIR`, artımlı `restic` snapshot'ları
- S3 offsite replikasyonu (Wasabi/B2/Hetzner/MinIO/AWS uyumlu) + kısmi-başarı takibi
- Saklama politikası (keep-daily/weekly/monthly + prune) ve tekrar-çalışma koruması
- Her çalışta geri-yükleme provası: `restic check`, `pg_restore --list`, sonda dosya SHA-256, opsiyonel tam restore
- Admin paneli "Sunucu yedekleri" bölümü: durum, zamanlayıcı, son 10 çalışma, manuel yedek/doğrulama
- Admin API: `status/runs/run/verify/snapshots` + CLI: `necipdrive backup run|verify|status|snapshots|restore`
- Webhook bildirimleri (başarı/başarısız/bayat) + kapsamlı runbook: `docs/BACKUP.md`

### Changed
- Android silme akışı artık "çöp kutusuna taşı" olarak adlandırılıyor (davranış aynı: sunucu zaten soft-delete yapıyordu)
- Android yedekleme yalnız Wi-Fi kuralı, pil muafiyeti istemi ve hız sınırlaması aynen korundu

## 0.8.24 — Android: daima çalışan yedek, tam kütüphane taraması, arka plan güncellemesi

### Added
- Kalıcı yedek servisi: ağ değişimi + yeni medya tetikleyicileri, 15 dakikalık watchdog, tek-uçuş kilidi
- Açılış/güncelleme sonrası otomatik yeniden başlatma (boot + quick-boot + paket değişimi)
- Uzun süre duran yedek için günlük uyarı bildirimi; ayar ekranında arka plan sağlığı satırı
- Sunucu tarafı bütünlük doğrulaması: kaybolan uzak dosyalar yeniden yedek kuyruğuna alınır
- Uygulama kapalıyken bile periyodik güncelleme kontrolü; `minSupportedCode` zorlaması
- İndirilen APK’nın yayın sertifikasıyla eşleşme doğrulaması (imza pinning)

### Changed
- Galeri taraması limitsiz (eski 4000 öğe sınırı eski fotoğrafları atlıyordu); SAF klasörleri derin + tam tarama
- WorkManager artık yalnızca sınırlı yedek görevi; periyodik iş 15 dakikada bir denetçi olarak çalışır
- 401/403 yanıtları “dosya silinmiş” sayılmaz; doğrulama belirsiz cevapta kayıt silmez

### Fixed
- Process ölünce kaybolan Wi‑Fi tetikleyicisi; Android 12+ arka plan servis başlatma hatası
- 24 batch sonrası kapanan yedek döngüsü; periyodik işin sürekli sıfırlanması

## 0.8.23 — Kalıcı cihaz oturumu, kalan güvenlik düzeltmeleri ve Android güncellemesi

### Added
- Android/cihaz token’ları varsayılan olarak süresiz; yalnızca cihaz iptali, çıkış veya şifre sıfırlama ile sonlanır
- WebDAV Basic auth ile cihaz token’ı desteği (2FA kullanıcıları için)
- `/readyz` veritabanı hazır olma endpoint’i
- Sync yüklemelerinde SHA-256 içerik doğrulaması
- WebDAV spool dosyaları için başlangıç/periyodik temizlik ve boyut sınırı
- PostgreSQL entegrasyon testleri (CI): kalıcı cihaz oturumu, recursive trash/purge/kota, changelog drive_id, legacy OTP migrasyonu
- İmzalı Android APK workflow’u: mevcut yayın sertifikasıyla uyum doğrulaması ve `web/public/apps` yayınlama

### Changed
- `DEVICE_TOKEN_TTL=0` varsayılan; pozitif değer isteğe bağlı süre
- Şifre sıfırlama tüm cihaz token’larını da iptal eder
- Klasör purge/restore alt ağacı ve doğru kota sahibini işler
- Paylaşım şifresi denemeleri ve güvenlik onayları hız sınırlandı
- E-posta OTP kodları sunucu secret’ına bağlı HMAC-SHA256 ile saklanır; legacy unsalted challenge’lar migrasyonda kapatılır

### Fixed
- View-only paylaşım bağlantılarında indirme yetkisi bypass’ı kapatıldı
- Android 403 yanıtları oturumu kapatmaz; yalnızca gerçek 401 kimlik iptali sayılır
- Shared drive değişimleri sync üyelerine drive_id ile iletilir

## 0.8.22 — CI/sürüm birliği, depolama temizliği ve güvenlik sertleştirme

### Added
- Tek `VERSION` kaynağı; backend/Docker/Android/release workflow sürüm damgası
- CI (backend/web/Android/Docker) ve tag release workflow
- TOTP (authenticator) 2FA kurulum/etkinleştirme/kapatma; web ayarlar UI
- `TRUSTED_PROXY_CIDRS`, `FILE_CHANGE_RETENTION` yapılandırması
- Android EncryptedSharedPreferences migrasyonu

### Changed
- CSRF token’ları oturuma bağlı HMAC; paylaşım parolaları Argon2id + HMAC unlock cookie
- WebDAV yazmaları RAM yerine disk spool ile stream
- Sync değişim geçmişi budanır; eski cursor güvenli snapshot bootstrap ister

### Fixed
- Versiyon blob GC, çöp kutusu purge sonrası blob temizliği, login limiter sweep
- Public share dosyalarında Range desteği
- Android `allowBackup=false`

## 0.7.2 — Android yedek progress + widget

### Added
- Ana ekranda ince yedekleme progress bar (aktif dosya + kalan)
- Ana ekran widget: TR Driver Yedek durumu

## 0.7.1 — Android in-app APK güncelleme

### Added
- `GET /api/android/version` + `web/public/apps/android-version.json`
- Android: açılışta soft güncelleme diyaloğu; İşlemler → Güncellemeyi kontrol et
- `android/scripts/publish-apk.ps1` — APK + sürüm JSON yayınlama
- Web APK kartı sürümü API’den okur

## Web UI polish — yükleme çubuğu, paylaşım, kart aksiyonları

### Added
- Topbar altında minimal yükleme ilerleme çubuğu; kompakt yükleme dock’u
- Paylaşım: e-posta veya görünen ad ile kullanıcı bulma; SMTP kapalıysa net uyarı

### Fixed
- Sidebar alt (APK/QR/profil) kısa pencerede kırpılma
- Yorumlar paneli dış tık / Escape / Kapat ile kapanır
- Dosya kartlarında ⋮ menü; ayırıcı çizgiler netleştirildi
- Paylaşım e-posta konu satırı UTF-8 encoding

## 0.7.0 — Android UI sadeleştirme

### Added
- Ana ekran: profil hesabı, tek **İşlemler** menüsü, pull-to-refresh, mini müzik çalar
- Yedekleme ayarları ekranı + SAF ile ek klasör yedekleme (`TR Backup / cihaz / klasör`)
- QR bağlantı formu doldurma (`server` / `email` / `password`)
- Upload throttle: aynı anda 1 yükleme, dosyalar arası 1.5–3 sn

### Changed
- Dosya satırında tek ⋮ menü; dosya adları geniş alan
- Galeri yedek paneli ana ekrandan ayrıldı

## Free edition — ücretlendirme kaldırıldı

### Changed
- Koltuk paketleri / yıllık lisans fiyatları iptal; kullanıcı sayısı sınırı yok
- Web «Paketler» menüsü ve admin lisans satın alma UI kaldırıldı
- Plan seed: yalnızca Free aktif (`price_cents=0`); Pro/Team pasif
- Varsayılan kota: `DATA_DIR` disk kapasitesi (`FREE_QUOTA_BYTES=0`); Admin’den ayarlanabilir

## 0.5.0 — WebDAV, paketler UI, mail, bonus kota

### Added
- FS-backed WebDAV (`/dav`) + `packaging/windows/mount-drive.ps1` (Windows `net use` birincil yol)
- Admin SMTP mail ayarları; paylaşım modalında link e-posta gönderme
- Kullanıcı `bonus_quota_bytes` (etkin kota = plan + bonus); Admin Bonus butonu
- Açık/koyu tema (localStorage); kurumsal renk değişkenleri
- Yükleme: görünür progress, aynı isim çakışmasında üzerine yazma onayı + `targetEntryId`
- Paketler görünümü: koltuk lisans kataloğu (`/api/license`); depolama plan kartları kullanıcıdan kaldırıldı

### Changed
- Lisans fiyatları: free 1 kullanıcı; small 2–20 @ 499; medium 21–100 @ 1499; unlimited @ 2999
- Public README / LICENSE_SALES: keygen/private-key satış adımları temizlendi
- `healthz` version → 0.5.0

## 0.4.1 — Lisans talep/yanıt + kurulum kılavuzları

### Added
- Instance-bound license flow: customer `TRDR1` request → vendor `TRD1` response
- Admin: talep kodu üret / etkinleştir; `LICENSE_VENDOR_MODE` ile satıcı yanıt paneli
- `docs/INSTALL_DOCKER.md`, `docs/INSTALL_VPS.md`; lisans satışı dokümanı güncellendi
- CLI: `trdriver-licensegen -request TRDR1...`

## 0.4.0 — TR Driver, lisans, güvenlik

### Added
- Ürün markası: **TR Driver**
- Kullanıcı koltuğu lisansları (`instance_license`, Ed25519 anahtar `TRD1.…`)
  - 1 / 10 / 50 / sınırsız — 99 / 499 / 1499 / 2999 TL / yıl
- Admin lisans etkinleştirme UI + `GET/POST /api/admin/license`, public `GET /api/license`
- Merkezi güncelleme: `GET /api/updates/check` + `UPDATE_MANIFEST_URL`
- `cmd/trdriver-licensegen`
- CONTRIBUTING.md, SECURITY.md, update manifest örneği

### Security
- Public share IDOR (fileId / parentId ağaç sınırı)
- Share browse XSS (innerHTML → textContent / createElement)
- Şifreli share meta sızıntısı azaltıldı; indirme limiti atomik; sabit zamanlı parola karşılaştırması
- Compose dosyalarından hardcode secret kaldırıldı; production placeholder kontrolü
- `content_manager` drive üyelik/silme yükseltemez (`ActionAdminDrive`)
- Device bearer ile admin API engellendi
- İlk admin ataması advisory lock; kayıt koltuk limiti + `ALLOW_REGISTRATION`
- Temel güvenlik başlıkları

## 0.3.0 — Collaboration (Google Drive / OneDrive parity core)

### Added
- Shared Drives (`drives`, `drive_members`) with roles: viewer, commenter, contributor, content_manager, manager
- Central access control (`internal/access`) for personal ownership, drive membership, and inherited ACL
- User-to-user file/folder permissions (`file_permissions`) and Shared with me
- Enhanced public share links: folder browse, password page, expiry, max downloads, list/revoke
- Stars, recent files, server-side name search
- File version snapshots + restore, comments, activity feed, in-app notifications
- Devices settings UI; trash UI; share modal; collab sidebar in web client
- Sync snapshot/changes include shared drive memberships
- MIT LICENSE

### Notes
- Shared drive storage counts against the drive owner’s user quota
- Billing gateway / OAuth / MFA / real-time co-edit intentionally out of scope
