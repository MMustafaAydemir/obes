# OBES

OBES, Proliz tabanlı öğrenci bilgi sistemleri için çevrimdışı kullanılabilen bir Android istemcisidir. Samsun Üniversitesi OBS profili uygulamayla birlikte gelir. OBES bağımsız bir açık kaynak projedir. Üniversitenin resmî uygulaması değildir.

## Kurulum

[GitHub Releases’ten son APK’yı indirin](https://github.com/MMustafaAydemir/obes/releases/latest). Android 8.0 ve üzeri desteklenir. İlk açılışta OBS hesabınızla giriş yapabilir veya **Demo Modu ile İncele** seçeneğini kullanabilirsiniz.

Yeni sürümleri **Ayarlar → Güncelleştirmeleri denetle** üzerinden kontrol edin. OBES indirmeden önce onayınızı alır. Aynı yayın anahtarıyla imzalanmış yerinde güncellemeler, kayıtlı hesapları ve tercihleri korur.

## Neler yapabilirsiniz?

- **Özet ve Notlar** ekranlarında dönem ortalamalarını, AGNO’yu ve sınav notlarını görün. Not simülatörü ile olası değişimleri deneyin.
- **Program, Devamsızlık ve Duyurular** sekmelerinden haftanızı ve OBS’deki gelişmeleri takip edin. Daha önce eşitlenen akademik verileri çevrimdışı açın.
- Sağ üst köşeden **Birincil Bölüm** ve **İkincil Bölüm** arasında geçiş yapın. Örneğin ana dalınızı ve ÇAP hesabınızı ayrı tutun.

## Senkronizasyon

**Ayarlar → Senkronizasyon → Şimdi eşitle** seçili hesabın akademik verilerini yeniler. Arka plan eşitlemesi kapalıyken de çalışır. İki elle yenileme arasında 30 saniye bekleyin.

**Arka planda eşitle** varsayılan olarak kapalıdır. Açınca 15 veya 30 dakika, 1, 3, 6 veya 12 saat seçebilirsiniz. Telefon internete bağlıyken Android, oturumu açık hesapları sırayla eşitler. Pil tasarrufu ve ağ koşulları çalışmayı geciktirebilir. Bildirim izni kapalıyken de veriler güncellenir.

- **Notlar ve sınıf ortalamaları** önceki sürümdeki saat ayarını korur ve daha az veri kullanır.
- **Tüm akademik veriler** ayrıca devamsızlığı, ders programını, mevcut resmî ortalamaları, seçilmiş bölümün sınav takvimini ve OBS duyurularını yeniler. Bölüm ve üniversite web duyuruları kendi sekmelerinden yenilenir.

## Sınıf ortalamaları

**Notlar** ekranında OBS’den alınabilen sınıf ortalamaları sınav puanlarının altında görünür. **Yenile** ile güncel dönemin ortalamalarını topluca yenileyebilirsiniz. İlk eşitleme geçmiş dönemlerdeki eksik ortalamaları da aldığı için daha uzun sürebilir.

Arka planda not kontrolü açıksa OBES eksik ortalamaları ve puanı değişen sınavları tekrar kontrol eder. Ayrıntılı karşılaştırma veya tek bir sınavı yenilemek için puana dokunun. Bağlantı kesildiğinde son kaydedilen değerler korunur.

Yeni veya değişen sınav notu bildiriminde ders adı, sınav türü, puanınız ve varsa sınıf ortalaması görünür. Aynı kontrolde birden fazla not geldiyse bildirimi genişletin. Yalnızca sınıf ortalamasının değişmesi bildirim oluşturmaz.

## Sınav takvimi ve hatırlatıcılar

**Duyurular** ekranında üç sekme bulunur. **OBS** kişisel duyurularınızı ve okunma durumunu gösterir. **Bölüm** sınav takviminde seçtiğiniz bölümün arşivini, **Üniversite** ise [Samsun Üniversitesi duyurularını](https://samsun.edu.tr/k/duyurular/) gösterir. Bölüm seçmediyseniz Duyurular üzerinden de onaylayabilirsiniz.

İki web sekmesinde bir başlığa dokunarak tarih, kaynak ve varsa kısa özeti görüntüleyin. **Devamı için tıklayınız** bağlantısı ilgili resmî duyuruyu tarayıcıda açar. **Daha fazla göster** önceki duyuruları listeye ekler. Yenileme seçili kaynağın ilk sayfasını getirir. OBS oturumu sona erdiğinde web duyuruları çalışmaya devam eder. Daha önce yüklenen başlıklar ve özetler çevrimdışı açılabilir. [Arşiv test raporu](docs/samsun-duyuru-test-raporu.md).

**Program → Sınavlar** ekranında bölümünüzü seçip onaylayın. OBES, ders kodlarından bir öneri sunabiliyorsa bunu gösterir. Seçim her hesap için ayrı saklanır. Takvim, Samsun Üniversitesi bölüm ve MYO duyurularından alınır. Üniversitenin bağladığı herkese açık Google Docs ve Sheets belgeleri de çerezsiz okunabilir. Ders listeniz cihazda kalır.

**Tümü, Vize, Final, Bütünleme ve Mazeret** filtreleri kayıtlı sınavları uygulama içinde listeler. Filtre değiştirirken tarayıcı açılmaz ve yeni istek gönderilmez. Kartlarda yayımlanan tarih, saat, süre ve derslik ile sınava kalan süre gösterilir. Bölüm veya hatırlatma tercihinizi **Takvim ayarları** üzerinden değiştirebilirsiniz.

OBES güncel dönemdeki derslerinizi kod ve varsa şubeyle eşleştirir. Kod olmayan satırlarda yalnızca tek bir dersle eşleşen adları kullanır. Mazeret ve bütünleme kayıtları dersin sınav tarihini gösterir. Sınava katılma hakkınızı üniversiteden doğrulayın.

Bölüm onayı, tam eşitleme veya bu ekrandaki yenileme düğmesi takvimi günceller. Dersler cihazda kayıtlıysa takvimi OBS oturumunuz sona erdikten sonra da yenileyebilirsiniz. Ağ hatasında son kayıtlar korunur. Kısmen okunabilen belgelerde veya duyuru bulunamadığında ekrandaki **Tekrar dene** düğmesini kullanabilirsiniz. PDF metni okumak için Android 15 veya desteklenen PDF uzantısına sahip Android 12 ve üzeri gerekir. [Bölüm bazında test raporu](docs/samsun-sinav-takvimi-test-raporu.md).

**Sınav hatırlatıcısı** varsayılan olarak kapalıdır. Her bölüm için ayrı ayrı 30 dakika, 1 saat veya 1 gün öncesini seçebilirsiniz. Bildirim izni gerekir. Yalnızca tarihi ve saati belli olan, seçtiğiniz hatırlatma zamanı geçmemiş sınavlar planlanır. Aynı saatteki sınavlar tek bildirimde birleştirilir. Android bildirimi geciktirebilir. Bölümün yayımladığı değişikliklerin hatırlatıcılara yansıması için takvimi yenileyin.

## Oturumu yenileme

OBES cihazda geçerli oturum bulamadığında veya OBS oturumu sona erdiğinde ekranda nedeni ve varsa son tam eşitleme zamanını gösterir. Önceden eşitlenmiş verileri kullanmaya devam edebilirsiniz. Arka planda not kontrolü o hesap için sessizce durur.

**Yeniden giriş** düğmesine dokunduğunuzda OBES kayıtlı oturumu korumalı not sayfasında kontrol eder. Aynı hesabın eşzamanlı kontrolleri sonucu paylaşır. OBS oturumu kabul ederse işlem güvenlik kodu sorulmadan sürer.

Bir alt sayfa beklenmedik şekilde giriş ekranına yönlendirirse OBES not sayfasından erişimi doğrular. Başarılı olursa okumayı bir kez yeniden başlatır. Eşitleme boyunca en fazla bir kez bu yolu dener. Ağ hatası giriş ekranı açmaz. OBS oturumu sonlandırdıysa veya oturum çerezi yoksa ilgili hesabın arka plan kontrolleri durur. Samsun Üniversitesi için iki seçenek sunulur.

- **e-Devlet ile yeni giriş** [Samsun Üniversitesi’nin resmî OBS hizmetini](https://www.turkiye.gov.tr/samsun-unicersitesi-obs-7873) açar. OBES bu seçenekte OBS güvenlik görselini istemez. e-Devlet kendi kimlik doğrulamasını ister. Başarılı yeni giriş seçili hesaptaki önceki oturumun yerini alır ve o hesaba ait kayıtlı OBS giriş bilgilerini siler. Bölümünüzü tekrar seçmeniz gerekebilir.
- **OBS ile devam et** hızlı girişe veya normal OBS giriş ekranına gider. Bilgilerinizi şifreli saklamayı seçtiyseniz hızlı girişte yalnızca güvenlik kodunu girersiniz. Aynı hesapla hızlı giriş başarılı olduğunda OBES açık sınav ayrıntısını veya duyuruyu yeniden yükler.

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
