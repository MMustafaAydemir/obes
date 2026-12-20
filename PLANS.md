# OBES uygulama planı

Her faz sonunda ilgili doğrulamaları çalıştır, sonucu özetle ve bir sonraki faz için açık onay bekle.

## Faz 0 · Planlama, keşif ve yönetişim

- [x] Çalışma alanını ve kök Proliz fixture'larını salt okunur incele.
- [x] `adb devices` ile USB erişimini doğrula. Komut bir cihazı `device` durumunda listeledi.
- [x] `AGENTS.md` ve `PLANS.md` dosyalarını oluştur.
- [x] Samsun Üniversitesi hedefini ve OBS giriş adresini kullanıcıyla netleştir. Faz 1 onayını al.

| Dosya | Boyut | Yapı |
| --- | ---: | --- |
| `login.html` | 14.440 bayt | POST giriş formu, parola alanları ve WebForms gizli alanları |
| `not_listesi.html` | 72.597 bayt | Ortak öğrenci sayfası ve ayrı sayfaya işaret eden iframe |
| `ders_programı.html` | 72.597 bayt | Not listesi dosyasıyla aynı SHA-256 özeti |
| `devamsizlik.html` | 72.597 bayt | Not listesi dosyasıyla aynı SHA-256 özeti |

Tablo Faz 0 anlık görüntüsünü gösterir. Faz 1 başında kökteki program dosyasının adı `ders_programi.html` idi. Not, program ve devamsızlık örnekleri farklı içerikler ve doğrudan tablo satırları içeriyordu. Dördü de kökteki içerik değiştirilmeden test kaynaklarına kopyalandı.

Faz 2 öncesinde not, program ve devamsızlık örnekleri ile OBS iç sayfa yolları kullanıcıyla teyit edilecek. Samsun Üniversitesi profilinde giriş yolu yapılandırılabilir. İç sayfa yolları ve CSS seçicileri Faz 2'de aynı JSON üzerinden tanımlanacak. Transkript ve duyurular v1.1'e ertelendi.

## Faz 1 · Proje iskeleti ve temel altyapı

- [x] Gradle wrapper, Kotlin DSL, sürüm kataloğu, Kotlin 2.x, KSP ve Android yapılandırmasını kur.
- [x] `ObesApp`, `MainActivity`, paket sınırları, Hilt, Room şeması, Keystore/Tink destekli şifreli DataStore ve `UniversityProfile` JSON şemasını oluştur.
- [x] Material 3 dinamik renk ve AMOLED tema ile Navigation Compose başlangıç akışını oluştur.
- [x] Dört kök fixture'ı test kaynaklarına kopyala. Bayt eşitliğini doğrula.
- [x] `./gradlew assembleDebug` ve `./gradlew installDebug` başarılı. `com.obes.app/.MainActivity` USB telefonda soğuk başlatmada açıldı. Uygulama PID'sine filtreli AndroidRuntime kaydında çökme görülmedi.
- [x] `./gradlew testDebugUnitTest` başarılı. İç sayfa URL çözümlemesini ve OBS sunucusu dışına çıkan yolların reddedilmesini doğrulayan iki profil testi geçti.
- [x] Faz 2 için kullanıcı onayını al.

## Faz 2 · Scraping çekirdeği ve fixture testleri

- [x] Güncel not, program ve devamsızlık fixture'larını test kaynaklarına kopyala. Dört dosyanın bayt eşitliğini doğrula.
- [x] `PersistentCookieJar`, `WebFormsPostBackClient`, `SessionExpiryInterceptor`, 400 ms istek aralığı ve iki eşzamanlı istek sınırını uygula.
- [x] Profildeki seçicilerle üç parser'ı gerçek fixture'lara kalibre et. Giriş DOM'u ve WebForms alanları için testleri ekle.
- [x] `./gradlew --offline --rerun-tasks testDebugUnitTest assembleDebug` çalıştır. 17 birim testi geçti ve debug APK yeniden derlendi.
- [x] Faz 3 onayı alındı. Kullanıcı, Faz 4.5 düzeltmesinden sonra Samsun Üniversitesi ile canlı eşitlemeyi doğruladı.

Samsun profili, fixture form hedeflerini giriş adresinin `/oibs/std/` dizinine göre birleştirir. Bu dizin varsayımı canlı OBS'de doğrulanmayı bekliyor. Oturuma bağlı bir yol gerekirse ilgili sayfayı `menu` ile yapılandır. `shellPath` ana kabuğun yolunu, `linkSelector` menü öğesini, `linkAttribute` hedefin okunduğu özniteliği ve isteğe bağlı `iframeSelector` ara sayfadaki çerçeveyi belirler.

## Faz 3 · Domain, çevrimdışı senkronizasyon ve AGNO

- [x] Room v2 akışlarını, OBS eşitlemesini ve ayrı Demo hesabını bağla. Manuel yenileme süresini, oturum durumunu ve son başarılı eşitleme zamanını ayrı sakla.
- [x] `GradeDiff`, AGNO ve harf notu simülatörü, devamsızlık hesaplayıcısı ve sınır testlerini tamamla.
- [x] `./gradlew --offline testDebugUnitTest` ile 28 testi ve `./gradlew --offline assembleDebug` ile APK derlemesini doğrula. Üretilen v1→v2 geçiş SQL'ini örnek veriler üzerinde SQLite ile çalıştır.
- [x] Faz 4 onayını al.

Samsun fixture'ları yerel kredi içeriyor. AGNO motorunun varsayılanı yerel kredi. AKTS seçildiğinde eksik ağırlıklar ayrıca raporlanır. Ham puandan harf önerisi yapılandırılabilir varsayılan eşikleri kullanır. Devamsızlık uyarı ve kritik eşikleri, izinli saatlerin sırasıyla %75 ve %90'ıdır. Demo HTML varlıkları gerçek fixture'lardan türetilmiş sadeleştirilmiş örneklerdir. Öğretim elemanı adları kaldırılmıştır ve AGNO'yu göstermek için üç örnek harf notu eklenmiştir.

## Faz 4 · Compose ekranları ve USB cihazda uçtan uca test

- [x] Üniversite seçimi, WebView girişi, Demo modu ve yeniden giriş şeridini tamamla. Compose ekranlarını Room kaynaklı `StateFlow` ve tek seferlik `SharedFlow` olaylarına bağla.
- [x] Güncel AGNO, son notlar, bugünkü dersler, kritik devamsızlıklar ve son senkronizasyonu gösteren özeti oluştur.
- [x] Dönem bazlı vize, final, bütünleme ve harf notlarını göster. Yerel kredi ve AKTS seçeneklerini, iki simülasyon biçimini ve sıfırlamayı ekle.
- [x] Haftalık program, devamsızlık ve ayarlar ekranlarını tamamla. Tema ve dinamik renk tercihlerini cihazda sakla.
- [x] `./gradlew --offline testDebugUnitTest` ile 31 testi ve `./gradlew --offline assembleDebug` ile APK derlemesini doğrula. `installDebug` ile USB cihaza mevcut debug imzasını kullanarak güncelleme kur.
- [x] Mobile MCP bağlantısı bulunmadığı için yalnızca `com.obes.app` içinde ADB ve debug instrumentasyonuyla beş Demo sekmesini, AGNO 3,50 → 3,71 → 3,50 akışını, Açık ve AMOLED tema geçişini test et. Uygulama penceresi görüntülerini incele ve PID filtreli AndroidRuntime kaydını kontrol et.
- [x] Faz 5 onayını al.

Canlı OBS giriş başarı yolu Samsun profilinde düzenlenebilir. Cihaz kabul testi Demo ile yapıldı. OBS hesap kimliği doğrulanmadığı için yeni WebView oturumu yeni bir yerel hesap kimliği kullanır ve önceki önbelleği korur.

## Faz 4.5 · Canlı OBS teşhisi ve uyumluluk

- [x] Kimlik bilgisi kullanmadan Samsun OBS giriş yolunu doğrula. HTTP 200, TLS 1.3 ve sunucunun sunduğu geçerli ara sertifika zinciri gözlendi.
- [x] Debug `ObesSync` hata kodlarını ve izin verilen yol alanlarını ekle. Release loglayıcısını boş bırak.
- [x] WebView çerez ve User-Agent aktarımını, profil Referer değerini ve korumalı sayfa kontrolünü tamamla. Doğrudan yol başarısızlığında profil menü/iframe akışını çevrimdışı test et.
- [x] 39 çevrimdışı birim testi, debug derleme, release Kotlin derlemesi ve USB güncellemesini doğrula.
- [x] Kullanıcı gerçek Samsun OBS hesabıyla tam canlı eşitlemenin başarılı olduğunu doğruladı.

## Faz 5 · Arka plan işçisi ve güvenlik

- [x] Hilt `GradeSyncWorker`, WorkManager `UPDATE` ve bağlantı kısıtı, ayarlardaki opt-in, Android 13+ izin akışı ve üstel yeniden denemeyi tamamla.
- [x] `GradeDiff`, Notlar sekmesine yönlendirme, Demo/oturumsuz atlama ve giriş başına en fazla bir sessiz oturum bildirimi davranışlarını çevrimdışı test et.
- [x] İzinleri, bileşenleri, profil ve ağ hedeflerini, şifre ve çerez akışını ve logları denetle. Release DEX'inde `ObesSync` ve debug instrumentasyonu yok. Birleştirilmiş manifestte yalnızca başlatıcı ve sistemle sınırlı `BIND_JOB_SERVICE` bileşeni dışa açık.
- [x] 47 çevrimdışı birim testi, `assembleDebug` ve R8 küçültmeli imzasız `assembleRelease` başarılı. APK USB telefonda mevcut imzayla güncellendi. Soğuk açılış ve yalnızca uygulama PID'sindeki AndroidRuntime kaydı doğrulandı.

**MVP tamamlandı.** Faz 5 cihaz kontrolü güncelleme ve soğuk açılışla sınırlıydı. Bildirim davranışları birim testleriyle doğrulandı. Arka plan kontrolü varsayılan olarak kapalıdır.

## Faz 6 · Oturum durumunu ayırma ve yarım kalan işlemi sürdürme

- [x] Zorunlu çerez eksikliği ile OBS'nin oturumu sonlandırmasını Room'da ayrı durumlar olarak sakla. Önbelleği ve son tam eşitleme zamanını koru. Bağlantı hatasında yeniden giriş isteme.
- [x] Arka planda gerekli çerezleri hesap kilidi altında denetle. Yeniden giriş gerektiğinde ilgili hesabın kontrolünü bildirim göndermeden durdur. Diğer hesabın kontrolüne devam et.
- [x] Aynı hesapta hızlı giriş başarıyla tamamlanınca açık sınav ayrıntısını, duyuruyu veya duyuru listesini yeniden yükle. İkinci oturum hatasında otomatik giriş döngüsü başlatma.
- [x] 18 Aralık 2026 tarihinde 148 çevrimdışı birim testi, debug APK derlemesi ve release Kotlin derlemesi başarılı.
- [x] İmza uyuşmazlığı nedeniyle kullanıcının onayıyla ayrı `com.obes.app.debug` paketini kur. ADB ve Mobile MCP ile bellekteki sentetik Room kayıtlarında iki uyarıyı, önbelleği ve yeniden giriş düğmesini doğrula.
- [x] Kullanıcının giriş yaptığı test sürümünde beş akademik sekmeyi, süreci kapatıp açtıktan sonra önbelleği, canlı tam eşitlemeyi ve sınav ortalaması isteğini doğrula. Duyuru listesi boştu.

**Açık nokta** Gerçek OBS oturumu test sırasında sona ermedi. Güvenlik koduyla yenileme ve ayrıntıya devam etme birim testleriyle sınandı. Sunucu oturum ömrü değişmedi. Canlı hesapta doğal zaman aşımından sonraki akış henüz doğrulanmadı.

## Faz 7 · Sınav takvimi ve hatırlatıcılar

- [x] Samsun profilinde Sınav Takvimi menüsünü, WebForms sayfalamayı ve seçili dönemi destekle. Tarihi açıklanmayan sınavlarla eksik saat ve salon alanlarını sentetik örneklerle doğrula.
- [x] Room 9 → 10 geçişiyle her hesabın son takvimini ve eşitleme zamanını sakla. Hatalı sayfada son başarılı verileri koru. Not kontrolü takvimi yenilemesin.
- [x] Program ekranına Dersler ve Sınavlar seçimini, bağımsız yenilemeyi, hızlı giriş sonrası devam etmeyi ve sentetik Demo takvimini ekle.
- [x] Bölüm başına isteğe bağlı WorkManager hatırlatıcılarını ve bildirimin ilgili bölüm takvimine yönlendirilmesini ekle. Varsayılan kapalı. Saat bilgisi olmayan sınavlara iş planlama.
- [x] 18 Aralık 2026 tarihinde 156 çevrimdışı birim testi, debug derlemesi ve release Kotlin derlemesi başarılı. USB cihazdaki OBES Test kurulumu hesap verileri korunarak güncellendi. Gerçek Samsun hesabında takvim okuma, önbellekten tekrar açma, seçenekler ve manuel yenileme doğrulandı. Sentetik WorkManager işleriyle planlama, tekilleştirme, taşıma ve iptal cihazda doğrulandı.

**Açık nokta** Gerçek bildirim teslimi ve bildirime dokunarak açılış fiziksel cihazda denenmedi. Kullanıcının bildirim izni ve hatırlatma tercihi değiştirilmedi. Bu fazdaki OBS takvim kaynağı Faz 7.1 ile değiştirildi.

## Faz 7.1 · Bölüm sitelerinden sınav takvimi

- [x] Samsun profilinde 40 program ve 27 duyuru kaynağı tanımla. Ders kodlarından öneri üret, kullanıcının onayladığı bölümü her gerçek hesap için ayrı sakla.
- [x] OBS çerezlerini kullanmadan üniversitenin HTML, Excel ve metin içeren PDF belgelerini, doğrudan bağlantı verdiği herkese açık Google Docs ve Sheets dosyalarını oku. Demo sentetik veride kalsın.
- [x] Güncel dönem ve derslerle eşleştir. Son başarılı zamanı, kısmi okumaları, tarih ve saat değişikliğini, süreyi ve resmî duyuruları göster. Eski OBS takviminin hatırlatıcılarını geçersiz kıl.
- [x] 165 çevrimdışı test, debug APK ve release Kotlin derlemesi başarılı. Cihazdaki bölüm bazlı örnekleri ve doğrulanamayan programları [test raporunda](docs/samsun-sinav-takvimi-test-raporu.md) kaydet.

## Faz 7.2 · Uygulama içi sınav filtreleri

- [x] Tümü, Vize, Final, Bütünleme ve Mazeret seçeneklerini yerel kayıtlarla çalıştır. Kaynağı metin olarak göster. Bölüm ve hatırlatma seçeneklerini takvim ayarlarında topla.
- [x] Sınav kartlarına kalan süreyi ekle. Eksik veriler için uygulama içinde yeniden deneme sun.
- [x] 168 çevrimdışı test, debug derlemesi ve release Kotlin derlemesi geçti. OBES Test üzerinde beş filtre ve dört sınav türünden örnekler doğrulandı.

## Faz 7.3 · OBS, bölüm ve üniversite duyuruları

- [x] OBS ayrıntılarını ve okunma durumunu koru. Ayrı Bölüm ve Üniversite sekmelerinde başlıkları göster. Tarih, kaynak, varsa özet ve duyuru bağlantısını pencerede sun.
- [x] Takvimle ortak bölüm seçimini ve çerezsiz arşiv erişimini kullan. Room 10 → 11 ile ayrı sayfa önbelleğini, yenilemeyi, sayfalamayı ve sentetik Demo verilerini ekle.
- [x] 175 çevrimdışı test, debug derlemesi ve release Kotlin derlemesi geçti. Telefonun uygulama içi testinde 28 arşiv, iki kaynağın sayfalanması ve yeniden açılış doğrulandı. [Arşiv test raporu](docs/samsun-duyuru-test-raporu.md)
- [x] 19 Aralık 2026 tarihinde OBES Test'te üç sekme, iki web kaynağının ayrıntı pencereleri, pencere kapanınca liste konumu, üniversite duyurularını yenileme ve ek sayfa yükleme dokunarak doğrulandı. OBS listesi boştu. Harici tarayıcı açılmadı.

## Faz 7.4 · Sınav ortalamaları

- [x] Sınav kimliklerini koruyarak vize, mazeret ve numaralı sınav başlıklarını eşleştir. Belirsiz eşleşmelerde başka bir sınavın ortalamasını gösterme.
- [x] İstatistik sayfasına erişilemediğinde veya yanıt okunamadığında, doğrulanmış boş ortalamadan farklı bir mesaj göster.
- [x] 180 çevrimdışı test, debug APK ve release Kotlin derlemesi geçti. OBES Test üzerinde iki hesabın OBS yenilemesini, mazeret ve normal vize ayrımını ve güncelleme sonrası önbelleği doğrula. Numaralı sınavlar sentetik örneklerle sınandı.

## Faz 7.5 · Notlarla birlikte sınıf ortalamaları

- [x] Notları Room’a kaydettikten sonra dersin ortak istatistik yanıtını sınavlar arasında paylaş. Manuel yenilemede güncel dönemi, tüm not eşitlemelerinde eksik ortalamaları ve puanı değişen sınavları kontrol et.
- [x] Notlar ekranında ortalamaları puanların altında göster. Eski değerleri bağlantı hatalarında koru. Ödev, proje, kısa sınav ve uygulama başlıklarını ayrı eşleştir.
- [x] 184 çevrimdışı test, debug APK ve release Kotlin derlemesi geçti. OBES Test’te iki hesapta genel yenileme, geçmiş dönemlerin tamamlanması ve sınav penceresi açmadan liste güncellemesi doğrulandı. Periyodik kontrol akışı çevrimdışı test edildi.

- [x] 20 Aralık 2026 tarihinde uygulama işlemi kapandıktan sonra gecikmeli WorkManager görevinin iki hesabı kontrol ettiğini doğrula. [Arka plan cihaz testi](docs/arka-plan-not-test-raporu.md)

## Yayın öncesi mahremiyet denetimi

Yayımlanacak parser ve Demo örnekleri sentetik HTML ile yeniden oluşturuldu. Yukarıdaki cihaz ve fixture sonuçları, ilgili fazların o tarihteki verilerini anlatır. Kök çalışma fixture dizini, kişisel IDE/Codex ayarları ve yerel SDK/imza dosyaları Git dışında kalır.
