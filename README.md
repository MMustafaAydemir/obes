# OBES

OBES, Proliz tabanlı öğrenci bilgi sistemleri için çevrimdışı kullanılabilen bir Android istemcisidir. Samsun Üniversitesi OBS profili uygulamayla birlikte gelir. OBES bağımsız bir açık kaynak projedir. Üniversitenin resmî uygulaması değildir.

## Özellikler

- Dönem notları, haftalık ders programı ve devamsızlık takibi
- Kesinleşmiş harf notlarından yerel kredi veya AKTS ağırlıklı dönem, yıl ve genel ortalamalar
- Harf notu ve ağırlıklı sınav puanıyla canlı AGNO simülasyonu
- Kayıtlı verilerle çevrimdışı kullanım ve ayrı bir sentetik Demo modu
- İsteğe bağlı arka plan not kontrolü ve yerel Android bildirimleri

## Mahremiyet

OBES local-first çalışır. Akademik veriler Room'da, oturum çerezleri Android Keystore destekli Tink ile şifrelenmiş DataStore'da saklanır. Samsun Üniversitesi profilinde güvenlik görselini yanıtlayarak uygulama içinden giriş yapabilirsiniz. WebView, e-Devlet ve üniversitenin diğer kimlik sağlayıcıları için kullanılabilir. Giriş bilgilerini cihazda şifreli saklama varsayılan olarak kapalıdır ve açık onay gerektirir. Bu seçeneği açarsanız oturum süresi dolduğunda güvenlik kodunu girerek bulunduğunuz ekranda eşitlemeye devam edebilirsiniz. Ayarlar'dan kayıtlı bilgileri silebilirsiniz. OBS istekleri cihazdan üniversitenin sistemine gider. OBES'in ayrı bir sunucusu, analitiği veya telemetrisi yoktur. Demo modu internet ya da hesap gerektirmez.

## Üniversite profilleri

[Profil dizini](app/src/main/assets/profiles), OBS adresini, giriş ve iç sayfa yollarını, menü/iframe seçicilerini ve not katsayılarını JSON üzerinden tanımlar. Yeni üniversite profilleri için [profil şemasını](app/src/main/assets/profiles/schema/university-profile.schema.json) ve [Samsun örneğini](app/src/main/assets/profiles/samsun-universitesi.json) temel alın. Parser testleri ve Demo için yalnızca sentetik HTML örnekleri kullanılır.

## Derleme

JDK 17, Android SDK Platform 35, Build Tools 35.0.0 ve Platform Tools gerekir. `JAVA_HOME` ile JDK'yı, `ANDROID_HOME` veya yerel `local.properties` içindeki `sdk.dir` ile SDK'yı seçin. Uygulama Android 8.0 ve üzerini destekler.

```sh
./gradlew testDebugUnitTest
./gradlew assembleDebug
./gradlew assembleRelease
```

İlk derlemede Gradle bağımlılıkları indirilir. Bağımlılıklar önbelleğe alındıktan sonra komutları `--offline` ile çalıştırabilirsiniz. Release APK yerel imza yapılandırması olmadan imzasız üretilir.

## Lisans

[MIT Lisansı](LICENSE). OBS arayüzü değişebilir. Resmî kayıtlar ve işlemler için üniversitenin OBS'sini esas alın.
