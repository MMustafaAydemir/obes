# OBES geliştirme kuralları

OBES, Proliz tabanlı öğrenci bilgi sistemleri için Android istemcisidir. Faz sırası ve kabul ölçütleri [PLANS.md](PLANS.md) dosyasında yer alır. Her faz sonunda ilgili kontrolleri çalıştır, sonuçları ve açık noktaları bildir, sonraki faza geçmeden önce kullanıcı onayını bekle.

## Platform ve derleme

- Uygulama adı `OBES`, paket ve application ID `com.obes.app`, Hilt uygulama sınıfı `ObesApp`. Android yapılandırması minSdk 26, compileSdk 35, targetSdk 35 ve JVM 17.
- Kotlin 2.x, Gradle Kotlin DSL, `gradle/libs.versions.toml` sürüm kataloğu ve KSP kullan. Arayüzde Compose, Material 3 dinamik renk, saf siyah AMOLED tema, Navigation Compose ve Hilt Navigation kullan.
- Derleme için `JAVA_HOME` ile JDK 17'yi, `ANDROID_HOME` ile Android SDK'yı seç. SDK'da Android 35 platformu, Build Tools 35.0.0 ve Platform Tools bulunmalı. Proje kökünden şu komutları çalıştır:

  | Amaç | Komut |
  | --- | --- |
  | Debug APK derle | `./gradlew assembleDebug` |
  | Debug birim testlerini çalıştır | `./gradlew testDebugUnitTest` |
  | Debug APK'yı USB cihazına kur | `./gradlew installDebug` |

- Test yığını JUnit 5, MockK, Turbine ve Robolectric. Parser testleri kayıtlı HTML ile deterministik ve ağsız çalışır. Gradle bağımlılıkları önbelleğe alındıktan sonra çevrimdışı derleme doğrulaması için `./gradlew --offline testDebugUnitTest` kullan.
- `JAVA_HOME` ve `ANDROID_HOME` değerlerini yerel kurulumuna göre ayarla. SDK dizinini yerel `local.properties` dosyasında da tanımlayabilirsin. Makineye özel ayar ve imzalama dosyalarını Git'e ekleme.

## Mimari ve veri akışı

- `core/`, `data/`, `domain/`, `ui/` ve `di/` sınırlarını koru. MVVM ve tek yönlü veri akışı kullan. Ekran durumunu `StateFlow`, tek seferlik olayları `SharedFlow` ile yayınla. Asenkron işlerde Kotlinx Coroutines kullan.
- Room, öğrenci verileri için tek doğruluk kaynağıdır. Ekranlar verileri Room kaynaklı `Flow` üzerinden alır. Ağ senkronizasyonu ve Demo sağlayıcısı Room'a yazar. Oturum süresi dolduğunda önbelleği koru ve tek dokunuşla yeniden giriş sun.
- Üniversiteye özgü adresler, URL yolları ve CSS seçicileri `app/src/main/assets/profiles/` altındaki `UniversityProfile` JSON profillerinde tanımlanır. Profilleri Kotlinx Serialization ile oku. Ağ ve HTML işleme için OkHttp 4 ve Jsoup kullan.
- OBS'ye en fazla iki eşzamanlı istek gönder. Ardışık sayfa isteklerinin başlangıçları arasında en az 400 ms bırak. Manuel yenilemeler arasında 30 saniye bekleme uygula.
- Kök `fixtures/` yerel çalışma alanıdır ve Git dışında kalır. Canlı OBS çıktısını test kaynaklarına veya Demo varlıklarına taşımadan, gerekli DOM yapısını sentetik verilerle yeniden oluştur. Test kaynakları `app/src/test/resources/fixtures/proliz/`, paketlenen sentetik Demo varlıkları `app/src/main/assets/demo/` altında durur.

## Oturum, ağ ve gizlilik

- OBS için native Compose girişini sun. Güvenlik kodunu kullanıcı girer. Etkileşimli giriş veya kimlik sağlayıcı yönlendirmelerinde gömülü WebView kullan. Başarılı oturum çerezlerini Android Keystore destekli Tink ile şifreleyerek DataStore'da sakla ve OkHttp'de `PersistentCookieJar` üzerinden kullan. WebView oturumu doğrulanıp aktarılınca WebView'ı temizleyip kapat.
- Şifreler düz metin olarak asla saklanmaz ve loglanmaz. Kullanıcı adı ve şifre yalnızca kullanıcının açık onayıyla Android Keystore ve Google Tink kullanılarak cihazda şifreli tutulabilir. Kullanıcı adı, şifre, güvenlik kodu ve giriş POST gövdesini debug dahil hiçbir loga yazma. Oturum kapandığında veya kullanıcı istediğinde kayıtlı kimlik bilgilerini sil.
- `WebFormsPostBackClient` sayfanın WebForms alanlarını yönetir. `SessionExpiryInterceptor` girişe 302 yönlendirmesini ve giriş DOM imzasını algılar, `SessionExpiredException` üretir.
- Uygulamanın ağ trafiği cihazdan doğrudan seçilen üniversitenin OBS'sine gider. WebView, üniversitenin giriş akışının gerektirdiği kimlik sağlayıcısına yönlendirmeyi destekler. Sınav takvimi ve kamuya açık duyurular için profildeki üniversite sitelerine çerezsiz istek gönderilebilir. Takvim için bu sitelerin doğrudan bağladığı herkese açık Google Docs ve Sheets belgeleri de okunabilir. Ders eşleştirmesi yalnızca cihazda yapılır. Harici backend, aracı API, analitik ve telemetri ekleme.
- Manifest'te `android:usesCleartextTraffic="false"` ve `android:allowBackup="false"` kullan. Uygulama loglarında çerez, T.C. kimlik numarası, öğrenci numarası ve ad-soyadı maskele. Release uygulama loglamasını kapat.
- `ObesSync` yalnızca debug derlemesinde teknik hata kodunu, exception sınıfını, HTTP durumunu ve profilde izin verilen URL yollarını yazar. Sorgu, çerez, gövde ve exception mesajını loga ekleme.
- WorkManager ve Hilt ile periyodik not senkronizasyonu yap. `GradeSyncWorker` Room'daki not değişiklikleri için yerel bildirim gönderir. Oturum süresi dolduğunda yeniden giriş durumunu işaretler ve sessizce durur.

## Fiziksel cihaz ve MCP

- OBES fiziksel cihaz testinden önce güncel kaynaklardan debug APK'yı derle ve bağlı cihaza kur. Cihaz testinin sonucunu doğrulamadan değişiklikleri cihazda doğrulanmış olarak bildirme.
- `adb devices`, cihaz erişimi için izinli salt okunur keşif komutudur. Aşağıdaki Proliz istisnası dışında sonraki tüm ADB ve mobile-mcp işlemlerini `com.obes.app` ile sınırla. Uygulamayı kurma, başlatma ve durdurma, uygulama ekran hiyerarşisini okuma, uygulama içinde dokunma ve kaydırma, uygulama PID/etiketine filtreli Logcat okuma ve uygulama verisini temizleme bu kapsamdadır.
- Kullanıcının istediği karşılaştırmalarda kurulu Proliz Mobil (`com.prolizyazilim.mobil`) için yalnızca uygulamayı açma, ön plandaki paketi ve sürümü doğrulama, ekran hiyerarşisini okuma ve uygulama içinde salt okunur gezinme izni vardır. Hesapta işlem yapma, oturumu değiştirme, uygulama verilerine veya oturum sırlarına erişme. Kişisel ekran içeriğini kaydetme veya rapora ekleme.
- Uygulamanın dışına çıkan mobil otomasyonu durdur. Başka uygulamaları açma. Telefon bildirimlerini okuma, sistem ayarlarını değiştirme veya kişisel dosyalara erişme.
- Fiziksel cihaz UI ve E2E doğrulamasında mobile-mcp ve ADB kullan. Güncel Compose, Hilt, Room, Tink ve WorkManager API'leri için gerektiğinde Context7 MCP kullan. Canlı OBS DOM veya ağ incelemesi için Chrome DevTools MCP'yi yalnızca kullanıcı onayından sonra kullan.
