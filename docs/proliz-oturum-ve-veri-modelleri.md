# Proliz Mobil ve OBES • Oturum yenileme ve altı veri modeli

16 Aralık 2026 · Proliz Mobil 3.6.0 (30060) · OBES 1.3.0 (4) · [İlk inceleme](proliz-obes-karsilastirma.md)

## Karar özeti

**Altı modelin temsil ettiği özellikler OBES’e uyarlanabilir.** İlk iş olarak sınav takvimini öneriyorum. Telefonda veri gösterdiğini gördüm. Yerel OBS menü kaydındaki bağlantıyı da OBES’in mevcut bağlantı kalıbı tanıyor. Müfredat ikinci aday. Sınav sonuçları ve devamsızlık için zaten karşılıklar var. Öğrenci özeti kısmen mevcut. Hızlı menü ise profil yapılandırmasından üretilebilir.

**Yeniden giriş için belirleyici fark oturum türü.** Proliz’in mobil istemcisinde süre kontrolü ve yenileme çağrısı birlikte bulunuyor. OBES, üniversitenin WebForms oturumunu kullanıyor. Sunucu bu oturumu sonlandırırsa çerezi cihazda tutmak erişimi geri getirmiyor. Mevcut kanıtlar OBES’te sessiz yenileme sözü vermek için yetersiz.

## 1. Cihazda doğrulananlar

ADB ile kurulu paketin sürümünü yerel APK ile karşılaştırdım. Mobile MCP ile yalnızca Proliz ön plandayken, açık öğrenci oturumunda ekran başlıklarını ve alan etiketlerini kontrol ettim. İncelemeyi ana sayfada bitirdim. Kullanıcının notları, kimlik bilgileri, programı ve ekran görüntüleri rapora alınmadı.

| Ekran | Gözlem | OBES’e etkisi |
|---|---|---|
| Ana sayfa | Kayıt tarihi, sınıf, ANO ve AGNO etiketleri var | Genel öğrenci özeti için bu dört alan yeterli bir başlangıç. ANO’nun hangi dönemi gösterdiği kaynaktan doğrulanmalı |
| Hızlı menü | Sınav takvimi, alınan dersler, sınav sonuçları, dönem ortalamaları, transkript, devamsızlık, akademik durum, müfredat ve başka seçenekler görünüyor | Menüde görünmek, hedef işlemin her hesapta çalıştığını kanıtlamıyor |
| Sınav takvimi | Liste açıldı. Ara sınav ve sınav tarihi etiketleri var | Saat, salon ve konum her sınav için zorunlu tutulmamalı |
| Müfredat | Sınıf seçimi ile kredi ve AKTS alanları var | Derslerin planlandığı sınıfı ve dönemi öğrencinin dersi aldığı dönemden ayrı sakla |
| Devamsızlık durumu | Teorik ve uygulama için toplam saat ile devamsızlık saati ayrı gösteriliyor | Mevcut iki bileşenli OBES modeli uygun |
| Sınav sonuçları | Dönem seçimi var. Ders kartı açıldığında birden fazla ara sınav satırı ve sınav notu etiketi görüldü | Tek bir vize alanına indirgemek veri kaybettirebilir. Her değerlendirmeyi ayrı sakla |

Telefonun açık oturumu inceleme boyunca çalıştı. Zorla oturum sonlandırma, giriş denemesi, ağ yakalama veya cihazdaki uygulama deposunu okuma yapılmadı. Kurulu sürüm numarasının eşleşmesi iki APK’nın bayt düzeyinde aynı olduğunu göstermez.

## 2. Proliz yeniden giriş ihtiyacını nasıl azaltıyor?

Yerel APK’nın Hermes v98 paketinde sınıf adları ve bunlarla ilişkili alan referansları incelendi. İşlev numaraları bu sürüme ait. Bunlar çalışma zamanı kaydı değil.

| Statik kanıt | Yorum |
|---|---|
| `AccessTokenDto` • işlev 6804 • `ValidTo`, `Value`, `isSuccess`, `message` | Süreli erişim bilgisini temsil eden model var |
| `TokenDto` • 6803 • `Role`, `StudentInformation`, `Token` | Kullanıcı rolü ve erişim bilgisi aynı modelde ilişkilendiriliyor |
| İşlev 24262 • `0x5529d1` başlangıcı • `user.Token`, `isAfter`, `ValidTo`, `Authorization` | İstek hazırlanırken kullanıcı oturumunun geçerliliğinin değerlendirildiğine güçlü işaret |
| Aynı işlev • `0x553031` ve `0x553037` • `authentication`, `refreshToken` ve ardından çağrı, ayrıca `changeUser`, `waitForRehydration` | Mobil istemcide yenileme yolu var. Kayıtlı durumun yüklenmesi ve kullanıcı durumunun güncellenmesiyle ilişkili |

**En olası akış** uygulama durumunu yüklemek, geçerlilik süresini değerlendirmek ve gerektiğinde yenilemeyi deneyerek isteği güncel yetkilendirmeyle hazırlamak. İşlevdeki konumlar yürütme sırasını tek başına vermez. `refreshToken` bir işlem adı. Ayrı ve uzun ömürlü bir yenileme belirteci bulunduğunu, OAuth kullanıldığını, eski şifrenin tekrar gönderildiğini veya oturumun sınırsız olduğunu ispatlamaz. Tam süre, yenilemenin başarısızlık koşulları ve gerçek cihazda yenileme anı doğrulanmadı.

## 3. OBES neden yeniden giriş istiyor?

İncelenen kodda belirli dakika sonunda kullanıcıyı çıkaran yerel bir zamanlayıcı bulamadım. Yeniden giriş ekranı iki farklı sorunu aynı şekilde gösterebiliyor.

| Durum | Kodun tepkisi | Nasıl ayırt edilir? |
|---|---|---|
| İlgili URL için gerekli çerez bulunamıyor | [ObsBrowserHeaders](../app/src/main/java/com/obes/app/data/remote/ObsClientFactory.kt#L108) korumalı isteği göndermeden `COOKIE_MISSING` üretebilir | Yerel süre, çerez yolu, seçili hesap ve WebView aktarımını sentetik testlerle denetle |
| Çerez mevcut ama OBS giriş sayfasına döndürüyor | [SessionExpiryInterceptor](../app/src/main/java/com/obes/app/data/remote/SessionExpiryInterceptor.kt) giriş yönlendirmesini, giriş formunu veya oturum sonu mesajını algılar | `SESSION_EXPIRED` oluştuğunda sunucunun oturumu kabul etmediğine dair kanıt vardır. Nedeni tek başına bu koddan anlaşılamaz |
| Ağ kesintisi, zaman aşımı veya beklenmeyen HTML | [AcademicSyncRepository](../app/src/main/java/com/obes/app/data/academic/AcademicSyncRepository.kt#L257) diğer hataları ayrıca döndürür | Bağlantı veya ayrıştırıcı hatası kullanıcıdan tekrar parola istemek için yeterli gerekçe değildir |

[Samsun profili](../app/src/main/assets/profiles/samsun-universitesi.json) `ASP.NET_SessionId` varlığını arıyor. [Çerez deposu](../app/src/main/java/com/obes/app/data/session/ObsCookieStore.kt#L99) süre belirtilmemiş oturum çerezine kendi son kullanma süresini eklemiyor. [PersistentCookieJar](../app/src/main/java/com/obes/app/data/session/PersistentCookieJar.kt) sunucunun güncellemelerini ve silme yanıtlarını uyguluyor. Uygulamayı kapatıp açmak, tek başına oturumun bitmesi gerektiği anlamına gelmiyor.

**Kullanıcının yaşadığı olayın kesin nedeni henüz belirlenemedi.** Olay anına ait OBES hata kodu bulunmadığından yerel çerez eksikliği ile sunucu oturum sonunu kesin olarak ayırmak mümkün olmadı. 30 saniye manuel yenileme beklemesi ve 1/3/6/12 saatlik not kontrolü oturum ömrünü belirlemiyor.

### Bugün kullanılabilen çözüm

Native girişte isteğe bağlı **Giriş bilgilerimi şifreli sakla** seçeneği var. Bu seçenek açık ve bilgiler geçerliyse [hızlı giriş](../app/src/main/java/com/obes/app/ui/ObesViewModel.kt#L684) yalnızca kullanıcının güvenlik görselini yanıtlamasını gerektirebilir. [NativeSessionRenewal](../app/src/main/java/com/obes/app/data/session/NativeSessionRenewal.kt) geçici oturumla not sayfasını doğruladıktan sonra yeni çerezleri aktarır. Sonra eşitleme sürer. Hatalı kayıtlı bilgiler silinir. Etkileşimli giriş gerekiyorsa tam giriş ekranı açılabilir.

### OBES’te önerilen düzeltmeler

1. **Önce nedeni ayır.** Mevcut debug teşhisinde yalnızca izin verilen teknik kod, HTTP durumu ve profil yolu kullanılsın. `COOKIE_MISSING` için önce hesap ve çerez aktarımını kontrol et. `SESSION_EXPIRED` için giriş yönlendirmesi ile giriş DOM imzasını sentetik örneklerle sınamayı sürdür. Kullanıcı adı, çerez, URL sorgusu ve form içeriği kaydedilmesin.
2. **Arka plan ile ekran durumunu tutarlı yap.** [GradeSyncWorker](../app/src/main/java/com/obes/app/data/background/GradeSyncWorker.kt#L71) gerekli çerez yoksa oturum durumunu işaretlemeden çıkabiliyor. Sunucu oturum sonu döndürdüğünde ise bildirim gönderebiliyor. Hesabın hâlâ etkin olduğunu kilit altında yeniden kontrol edip eksik çerez durumunu da işaretle. Proje kuralına göre çalışan sessizce dursun. Bu fark, oturumun neden bittiğini açıklamaz.
3. **Kullanıcıyı kaldığı yerde tut.** Mevcut Room verisi görünür kalsın. Son başarılı eşitleme zamanını göster. Aynı hesap için eşzamanlı hatalar tek yenileme penceresinde toplansın. Başarıdan sonra yalnız bekleyen okuma işlemini bir kez tekrarla. Şu an [resumeAfterSignIn](../app/src/main/java/com/obes/app/data/academic/AcademicSyncRepository.kt#L97) genel eşitleme başlatıyor.
4. **Tam sessiz yenilemeyi yetkili hizmet desteğine bağla.** Üniversite bağımsız istemciler için belgeli bir yenileme yöntemi sağlarsa ayrı bir oturum sağlayıcısı eklenebilir. Mevcut profil bu desteği tanımlamıyor. Kullanıcının güvenlik kodu girmesi gereken akış korunmalı. Sık istek göndererek oturumu açık tutmak mutlak zaman aşımını çözmez ve OBS’ye gereksiz yük bindirir.

## 4. Altı modeli OBES’e uyarlama

DTO, bir kaynaktan veri taşımak için kullanılan ara nesnedir. Veri kaynağını sağlama görevini üstlenmez. Proliz’deki alan adları ve sınıf adları, OBES’in o servisi doğrudan çağırabileceği anlamına gelmiyor. HTML’den okunan veriyi OBES’in mevcut alanlarına dönüştürmek yeterli. Yeni taşıma sınıfı ancak kaynak biçimi gerektiriyorsa eklenmeli.

| APK modeli ve işlevi | APK’da gözlenen örnek alanlar | OBES için karar |
|---|---|---|
| `ExamResultDto` • 6794 | `SNV_ID`, `S_AD`, `NOT_DEG`, `E_ORAN`, `SNF_ORT` | [PublishedExam ve PublishedGrade](../app/src/main/java/com/obes/app/domain/academic/AcademicModels.kt#L13) kullan. Aynı ders içindeki iki ara sınavı farklı kimlikle koru. Yayınlanmamış notu sıfırdan ayır |
| `ExamCalendarDto` • 6793 | `SINAV_ID`, `SINAV_AD`, `SINAV_TARIH`, `SAAT`, `DERSLIK` | Yeni `ScheduledExam` ve Room tablosu öneriyorum. Hesap, dönem, ders, sınav kimliği, tarih, isteğe bağlı saat ve salon. Tarih değişince aynı kaydı güncelle. Dersin haftalık tekrarından ayrı tut |
| `CurriculumDto` • 6792 | `DERS_KOD`, `DONEM_AD`, `AKTS`, `KREDI`, `GRUP_KOD`, `ZS_AD` | Yeni `CurriculumCourse`. Hesap, müfredat sürümü varsa sürüm, önerilen dönem, ders, seçmeli grup, kredi ve AKTS. Alınan dersler ile müfredat koşullarını ayrı tut. Muafiyeti kaynaktan doğrula |
| `AbsenceDto` • 6787 | `DY_DURUM`, `TEO_SAAT`, `UYG_SAAT`, `LAB_SAAT` | [AttendanceRecord](../app/src/main/java/com/obes/app/domain/academic/AcademicModels.kt#L62) yeterli başlangıç. Laboratuvar ayrı sunulursa ekle. Haftalık ders saatini devamsızlık limiti sayma |
| `UniversityMobileMenuDto` • 6757 | `MENU_AD`, `MENU_ICON_NAME`, `SIRA` | [UniversityProfile](../app/src/main/java/com/obes/app/domain/profile/UniversityProfile.kt) desteklediği ekranları tanımlasın. Compose yalnızca bilinen hedefleri açsın. Menü sırası ve favoriler yerel tercih olabilir |
| `StudentInformationDto` • 6805 | `DepartmentName`, `FacultyName`, `Classroom`, `RegisterDate`, `AGNO`, `ANO` | Mevcut resmî ortalamaları kullan. Gerekirse hesap anahtarlı `StudentSummary` ekle. Sınıf ve bölümle başla. Öğrenci numarasını yeni tablo anahtarı yapma |

### Web kaynağı için somut bulgu

Yerel, Git dışı OBS menü kaydında **Sınav Takvimi**, **Müfredat Durum**, **Müfredat Bilgi Paketi**, **Genel Bilgiler** ve **Özlük Bilgileri** seçenekleri mevcut. Her birinde `href` değeri yalnızca `#`. [WebFormsPostBackClient](../app/src/main/java/com/obes/app/data/remote/WebFormsPostBackClient.kt#L259) içindeki `quotedPage` kalıbını yerel olarak sınadığımda ilgili `onclick` alanlarının her birinde tek bir sayfa referansı eşleşti. Not Listesi aynı bağlantı biçimini kullanıyor.

Bu sonuç menü çözümleme için olumlu. Sayfaların güncel erişim izni, içerik imzası, dönem seçicileri ve veri satırları henüz doğrulanmadı. Samsun profilinde bugün yalnızca `transcript`, `officialAgno`, `grades`, `schedule` ve `attendance` sayfaları tanımlı. Canlı içerik test veya Demo dizinine taşınmadı.

### Uygulama sırası ve doğrulama

- **Oturum teşhisi** için mevcut iki hata yolunu ayır. İki hesap, süresi dolan çerez, bağlantı kesilmesi, yanlış güvenlik kodu ve eşzamanlı yenileme senaryolarını denetle.
- **Sınav takvimi** için önce hedef sayfanın alanlarını doğrula. Profil seçicileri ve sentetik HTML testleri ekle. Aynı dersin iki sınavı, eksik salon, tarih değişikliği, boş dönem ve oturum sonu ayrı test edilsin.
- **Müfredat** için öğrenciye özgü durum ile genel bilgi paketini ayrı değerlendir. Başarısız okuma önceki kayıtları silmesin. Bir modülün hatası diğer verilerin eşitlenmesini engellemesin.
- [Room şeması](../app/src/main/java/com/obes/app/data/local/ObesDatabase.kt) şu an sürüm 9. Yeni tablolar için veri koruyan geçiş, hesap silme, ÇAP izolasyonu ve çevrimdışı yeniden açma testleri gerekli. Ekranlar veriyi Room kaynaklı Flow üzerinden alsın.

## 5. Kontroller ve kapsam

16 Aralık 2026 tarihinde JDK 17 ile `./gradlew --offline testDebugUnitTest --rerun` çalıştırıldı. **28 test sınıfında 143 test geçti. Hata, başarısızlık veya atlanan test yok.** Bunlar mevcut OBES kodunun testleridir. Önerilen yeni özelliklerin çalıştığını göstermez.

[AGENTS.md](../AGENTS.md) yalnızca açıkça istenen Proliz karşılaştırmalarında salt okunur gezinmeye izin verecek şekilde güncellendi. OBES kaynak kodu, cihazdaki uygulamalar ve hesap ayarları değiştirilmedi. Canlı OBS DOM veya ağ incelemesi yapılmadı. Yeni geliştirme fazına geçilmedi.
