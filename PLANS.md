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

## Yayın öncesi mahremiyet denetimi

Yayımlanacak parser ve Demo örnekleri sentetik HTML ile yeniden oluşturuldu. Yukarıdaki cihaz ve fixture sonuçları, ilgili fazların o tarihteki verilerini anlatır. Kök çalışma fixture dizini, kişisel IDE/Codex ayarları ve yerel SDK/imza dosyaları Git dışında kalır.
