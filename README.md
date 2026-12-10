# OBES

OBES, Proliz tabanlı öğrenci bilgi sistemleri için çevrimdışı kullanılabilen bir Android istemcisidir. Samsun Üniversitesi OBS profili uygulamayla birlikte gelir. OBES bağımsız bir açık kaynak projedir. Üniversitenin resmî uygulaması değildir.

## Kurulum

[GitHub Releases’ten son APK’yı indirin](https://github.com/MMustafaAydemir/obes/releases/latest). Android 8.0 ve üzeri desteklenir. İlk açılışta OBS hesabınızla giriş yapabilir veya **Demo Modu ile İncele** seçeneğini kullanabilirsiniz.

Yeni sürümleri **Ayarlar → Güncelleştirmeleri denetle** üzerinden kontrol edin. OBES indirmeden önce onayınızı alır. Aynı yayın anahtarıyla imzalanmış yerinde güncellemeler, kayıtlı hesapları ve tercihleri korur.

## Neler yapabilirsiniz?

- **Özet ve Notlar** ekranlarında dönem ortalamalarını, AGNO’yu ve sınav notlarını görün. Not simülatörü ile olası değişimleri deneyin.
- **Program, Devamsızlık ve Duyurular** sekmelerinden haftanızı ve OBS’deki gelişmeleri takip edin. Daha önce eşitlenen akademik verileri çevrimdışı açın.
- Sağ üst köşeden **Birincil Bölüm** ve **İkincil Bölüm** arasında geçiş yapın. Örneğin ana dalınızı ve ÇAP hesabınızı ayrı tutun.

## Ekran görüntüleri

| Özet | Notlar | Haftalık program |
| --- | --- | --- |
| <img src="docs/screenshots/demo-summary.png" width="230" alt="Demo modunda dönem ve yıl ortalamalarını gösteren Özet ekranı"> | <img src="docs/screenshots/demo-grades.png" width="230" alt="Demo modunda dönem seçimi ve AGNO simülatörü bulunan Notlar ekranı"> | <img src="docs/screenshots/demo-schedule.png" width="230" alt="Örnek ders ve öğretim elemanı adlarıyla haftalık program"> |

Demo ekranlarındaki ders, not, derslik ve öğretim elemanı bilgileri sentetiktir.

| Birincil Bölüm | İkincil Bölüm |
| --- | --- |
| <img src="docs/screenshots/primary.png" width="330" alt="Sağ üst menüde Birincil Bölüm seçili"> | <img src="docs/screenshots/secondary.png" width="330" alt="Sağ üst menüde İkincil Bölüm seçili"> |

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

## Güncelleme yayını

[GitHub Releases](https://github.com/MMustafaAydemir/obes/releases) için artırılmış `versionCode` ve yeni `versionName` ile paket oluşturun. Önceki resmî APK ile aynı anahtarı kullanarak imzalayın. APK içindeki sürümü doğrulayıp `vX.Y.Z` etiketi altına `obes-vX.Y.Z-release.apk` adıyla yükleyin. Güncelleyici GitHub'ın yayımladığı SHA-256 özetini, APK sürümünü, paket adını ve sertifikasını denetler. Android, güncelleştirmeyi mevcut kurulumun üzerine yazar ve uygulama verilerini korur.

## Lisans

[MIT Lisansı](LICENSE). OBS arayüzü değişebilir. Resmî kayıtlar ve işlemler için üniversitenin OBS'sini esas alın.
